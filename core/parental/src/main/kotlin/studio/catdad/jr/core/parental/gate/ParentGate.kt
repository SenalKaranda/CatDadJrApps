package studio.catdad.jr.core.parental.gate

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parental.store.ParentGrant
import studio.catdad.jr.core.parental.store.ParentalStore
import java.util.concurrent.atomic.AtomicInteger

/** Why the PIN is asked (the PIN prompt's title). */
enum class GateReason {
    /** The parent button: entering the parent area. */
    OpenParentArea,

    /** Leaving the app for somewhere else: a store link, `mailto:` (the About screen's contact), system settings. */
    ExternalExit,

    /** One share (`ShareGate`). */
    Share,

    /** One photo import (`ImportGate`). */
    ImportPhoto,

    /** Deleting all of the child's creations or data. */
    DeleteAll,

    /** Changing the PIN. */
    ChangePin,

    /** Making a new recovery code. */
    NewRecoveryCode,

    /** An app-specific protected action (e.g. the Launcher's, 04). */
    AppAction,
}

/**
 * The per-action PIN gate (00-shared-platform §6.5): leaving the app, deleting everything, changing the PIN and the
 * apps' protected actions ask for the PIN **every time**, also inside a parent session.
 */
fun interface ParentGate {
    /**
     * Shows the PIN prompt for [reason] and suspends until it is answered. True only when the correct PIN was entered
     * for this call; the approval is spent at once and never covers another call. False when the parent cancels, when
     * no PIN is set ([PinStatus.Unset]: the gate never opens), when `parental.pb` cannot be read, when another
     * prompt is already showing, or when no `ParentGateHost` is on screen to show the prompt.
     */
    suspend fun requirePin(reason: GateReason): Boolean
}

/**
 * The [ParentGate] of an app. `ParentGateHost`, composed once at the root of the app's UI, shows the pending request
 * in a secure dialog; only a [ParentGrant] from a correct PIN approves it, and each grant approves one request.
 */
internal class PinGate(
    private val store: ParentalStore,
    private val loadTimeoutMillis: Long = LOAD_TIMEOUT_MILLIS,
) : ParentGate {

    /** One `requirePin` call waiting for its answer. */
    class Request(val reason: GateReason) {
        internal val answer = CompletableDeferred<Boolean>()
    }

    private val pendingFlow = MutableStateFlow<Request?>(null)
    private val hosts = AtomicInteger(0)

    /** The request the host should show, if any. */
    val pending: StateFlow<Request?> = pendingFlow.asStateFlow()

    override suspend fun requirePin(reason: GateReason): Boolean {
        val status = withTimeoutOrNull(loadTimeoutMillis) { store.status.first { it != PinStatus.Loading } }
        if (status != PinStatus.Set) return false
        if (hosts.get() <= 0) return false
        val request = Request(reason)
        if (!pendingFlow.compareAndSet(null, request)) return false
        try {
            return request.answer.await()
        } finally {
            // A caller that went away leaves no approval behind, and the prompt closes.
            request.answer.complete(false)
            pendingFlow.compareAndSet(request, null)
        }
    }

    /** The host's "correct PIN": approves [request] if [grant] is a fresh, unspent PIN grant (spending it). */
    fun approve(request: Request, grant: ParentGrant): Boolean {
        if (pendingFlow.value !== request) return false
        if (!store.redeem(grant)) return false
        return request.answer.complete(true)
    }

    /** The host's "cancel". */
    fun deny(request: Request) {
        request.answer.complete(false)
    }

    /** Says no to whatever is pending: the app went to the background. */
    fun cancelPending() {
        pendingFlow.value?.answer?.complete(false)
    }

    fun attachHost() {
        hosts.incrementAndGet()
    }

    fun detachHost() {
        hosts.decrementAndGet()
    }

    companion object {
        /** How long a gate waits for `parental.pb` to be read before it says no. */
        const val LOAD_TIMEOUT_MILLIS: Long = 10_000
    }
}
