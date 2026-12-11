package studio.catdad.jr.core.testing

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * The process lifecycle of a Robolectric test (WP-C08).
 *
 * `ProcessLifecycleOwner` is attached to the application by an `androidx.startup` initializer, which Robolectric does
 * not run (it creates a manifest's content providers only when something resolves them): in a local test the process
 * lifecycle stays INITIALIZED, the app never counts as in the foreground, and nothing that waits for that (a parent
 * session, speech) ever starts. And it is one object for the whole JVM, so nothing a test did to it may stay.
 *
 * [install] drives the real object from the test application's activities, by the rule the library follows: the process
 * is started while one activity is, resumed while one is, and an activity that stops only to be created again (a
 * rotation) does not stop it. One difference: the library waits 700 ms before it reports a pause or a stop; here it is
 * reported at once, so a test needs no clock for it.
 *
 * Install it before the first activity starts and [close] it when the test is over (it puts the lifecycle back to
 * CREATED, where every test starts).
 */
class TestProcessLifecycle private constructor(private val application: Application) : AutoCloseable {
    private val registry: LifecycleRegistry = (ProcessLifecycleOwner.get().lifecycle as? LifecycleRegistry)
        ?: error("ProcessLifecycleOwner's lifecycle is not a LifecycleRegistry any more: TestProcessLifecycle needs another way in")

    private var started = 0
    private var resumed = 0

    private val callbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

        override fun onActivityStarted(activity: Activity) {
            if (++started == 1) registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }

        override fun onActivityResumed(activity: Activity) {
            if (++resumed == 1) registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        override fun onActivityPaused(activity: Activity) {
            resumed = (resumed - 1).coerceAtLeast(0)
            if (resumed == 0 && !activity.isChangingConfigurations && registry.currentState == Lifecycle.State.RESUMED) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            }
        }

        override fun onActivityStopped(activity: Activity) {
            started = (started - 1).coerceAtLeast(0)
            if (started == 0 && !activity.isChangingConfigurations && registry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
        }

        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    init {
        registry.currentState = Lifecycle.State.CREATED
        application.registerActivityLifecycleCallbacks(callbacks)
    }

    /** The state of the process lifecycle right now. */
    val state: Lifecycle.State get() = registry.currentState

    override fun close() {
        application.unregisterActivityLifecycleCallbacks(callbacks)
        registry.currentState = Lifecycle.State.CREATED
    }

    companion object {
        /** Starts driving the process lifecycle from [application]'s activities. Call on the main thread. */
        fun install(application: Application): TestProcessLifecycle = TestProcessLifecycle(application)
    }
}
