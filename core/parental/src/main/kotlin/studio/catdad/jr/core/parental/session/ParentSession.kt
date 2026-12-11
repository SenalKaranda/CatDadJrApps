package studio.catdad.jr.core.parental.session

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Why a parent session ended (00-shared-platform §6.5). */
enum class SessionEndReason {
    /** The parent tapped "Done" or left the parent area. */
    Done,

    /** The app went to the background: the activity stopped (not for a configuration change) or the whole process did. */
    Background,

    /** The screen turned off. */
    ScreenOff,

    /** No touch or key for [ParentSession.INACTIVITY_TIMEOUT_MILLIS]. */
    Inactivity,
}

/**
 * The parent session (00-shared-platform §6.5): it starts when the parent area is entered with the PIN (or right after
 * the first-run setup) and ends on the first of
 * - the app going to the background: the process lifecycle's `ON_STOP` (registered here) and the activity's `ON_STOP`
 *   (`ParentArea` reports it; a configuration change does not count),
 * - the screen turning off (`ACTION_SCREEN_OFF`, a receiver registered only while the session runs,
 *   `RECEIVER_NOT_EXPORTED`),
 * - [INACTIVITY_TIMEOUT_MILLIS] without a touch or key in the parent area ([onUserActivity]),
 * - [end] with [SessionEndReason.Done].
 *
 * Ending calls the hook given to `ParentalControls.create` once (WP-C08 wires it to `FeatureFlags.applyPendingChanges()`)
 * and [isActive] becomes false, so the parent area closes. Nothing of a session survives the process: after process
 * death there is none. A session is never an approval for a per-action gate: those ask every time.
 *
 * Only this module starts a session (a correct PIN in `openParentArea()`, or the end of the first-run setup), and only
 * while the app is in the foreground: the process lifecycle and one of the activities showing parent UI
 * (`ParentGateHost`, `FirstRunPinSetup`) must be at least STARTED. A PIN approved just before the app went to the
 * background therefore starts nothing (WP-C02 review L3). Outside code can only read [isActive] and [end] it.
 *
 * Main thread only: [start], [end] and [onUserActivity] are called from UI code, lifecycle observers and the receiver.
 */
class ParentSession internal constructor(
    private val appContext: Context,
    private val processLifecycle: Lifecycle,
    private val elapsedRealtime: () -> Long,
    private val mainScope: CoroutineScope,
    private val onEnded: (SessionEndReason) -> Unit,
    private val inactivityTimeoutMillis: Long = INACTIVITY_TIMEOUT_MILLIS,
) {
    private val activeFlow = MutableStateFlow(false)
    private var lastActivity = 0L
    private var timer: Job? = null
    private var screenOffReceiver: BroadcastReceiver? = null
    private val activities = ArrayList<Lifecycle>()

    private val processObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_STOP) end(SessionEndReason.Background)
    }

    /** True while a parent session runs. The parent area shows nothing without one. */
    val isActive: StateFlow<Boolean> = activeFlow.asStateFlow()

    /**
     * Starts a session (a running one just counts as activity), unless the app is not in the foreground: then nothing
     * starts and the answer is false.
     */
    internal fun start(): Boolean {
        if (!inForeground()) return false
        if (activeFlow.value) {
            onUserActivity()
            return true
        }
        activeFlow.value = true
        lastActivity = elapsedRealtime()
        processLifecycle.addObserver(processObserver)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) end(SessionEndReason.ScreenOff)
            }
        }
        appContext.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        screenOffReceiver = receiver
        timer = mainScope.launch { watchInactivity() }
        return true
    }

    /** An activity whose UI can start a session (the PIN prompt's, the first-run setup's) is on screen. */
    internal fun attachActivity(lifecycle: Lifecycle) {
        activities += lifecycle
    }

    internal fun detachActivity(lifecycle: Lifecycle) {
        activities.remove(lifecycle)
    }

    /** A touch or key in the parent area (reported by `ParentArea` and the secure windows): the timeout starts again. */
    internal fun onUserActivity() {
        if (activeFlow.value) lastActivity = elapsedRealtime()
    }

    /** Ends the session, if one runs, and calls the hook once. */
    fun end(reason: SessionEndReason) {
        if (!activeFlow.value) return
        activeFlow.value = false
        timer?.cancel()
        timer = null
        processLifecycle.removeObserver(processObserver)
        screenOffReceiver?.let { receiver ->
            try {
                appContext.unregisterReceiver(receiver)
            } catch (e: IllegalArgumentException) {
                // Not registered any more: nothing to do.
            }
        }
        screenOffReceiver = null
        onEnded(reason)
    }

    /** The process is at least STARTED, and so is one of the attached activities. */
    private fun inForeground(): Boolean =
        processLifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
            activities.any { it.currentState.isAtLeast(Lifecycle.State.STARTED) }

    private suspend fun watchInactivity() {
        while (true) {
            val left = lastActivity + inactivityTimeoutMillis - elapsedRealtime()
            if (left <= 0) {
                end(SessionEndReason.Inactivity)
                return
            }
            delay(left)
        }
    }

    companion object {
        /** 00 §6.5: two minutes without a touch or key end the session. */
        const val INACTIVITY_TIMEOUT_MILLIS: Long = 2 * 60_000L
    }
}
