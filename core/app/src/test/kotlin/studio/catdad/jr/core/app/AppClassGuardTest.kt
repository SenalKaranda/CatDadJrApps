package studio.catdad.jr.core.app

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.testing.ParentExitGuard
import studio.catdad.jr.core.testing.ParentUiClassGuard

/**
 * The shell shows parent UI (the first run, the parent area), so its compiled classes obey the window rule of parent
 * UI (00-shared-platform §6.1, §9.4; docs/build/README.md §3.5): no window of its own, no text field, no logger; and
 * its exit rule (00 §6.5; README §3.8): no way out of the app.
 * Robolectric: the rule loads every class the shell refers to, platform classes included.
 */
@RunWith(RobolectricTestRunner::class)
class AppClassGuardTest {

    @Test
    fun theShellOpensNoWindowHasNoTextFieldAndDoesNotLog() {
        val checked = ParentUiClassGuard.assertNoRawWindows(CatDadJrApp::class.java)
        assertTrue("every class of the module was read: $checked", checked >= 8)
    }

    @Test
    fun theShellOpensNoWindowOrTextFieldThatIsNotTheKits() {
        // The kit rule, as every app runs it over all of its classes (the template's AppGuardsTest).
        val checked = ParentUiClassGuard.assertOnlyKitWindows(CatDadJrApp::class.java)
        assertTrue("every class of the module was read: $checked", checked >= 8)
    }

    @Test
    fun theShellLeadsNowhereOutOfTheApp() {
        // 00 §6.5: the shell starts no activity, service or broadcast and makes no intent; nothing is allowed.
        val checked = ParentExitGuard.assertGatedExits(CatDadJrApp::class.java)
        assertTrue("every class of the module was read: $checked", checked >= 8)
    }
}
