// Spec: docs/specs/00-shared-platform.md §9.3 (diagnostics hold constants only), §6.1 (FLAG_SECURE on every parent
//       window), §6.5 (every way out of the app asks for the PIN), §13 WP-C08 (every app ships the guards);
//       docs/build/README.md §3.6, §3.8, §6.
// Copy to src/test/kotlin/<the app's package path>/AppGuardsTest.kt and change the package line below to the app's
// namespace (where its MainActivity is). Change nothing else, except `gatedExits` when a parent section of the app has
// a way out behind the PIN; add the app's own guards in other files. catdad.security fails the build of an app that has
// no AppGuardsTest.kt with the two parent-section checks and the kit rule (catdadGuardCheck<Variant>).
package studio.catdad.jr.template

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.testing.CompiledClasses
import studio.catdad.jr.core.testing.DiagnosticsCallGuard
import studio.catdad.jr.core.testing.GatedExit
import studio.catdad.jr.core.testing.ParentExitGuard
import studio.catdad.jr.core.testing.ParentUiClassGuard

/**
 * The guards every app module runs on its own compiled classes (`testImplementation(project(":core:testing"))`).
 *
 * **Diagnostics.** `DiagLog` and `DiagnosticsEvent.define` take string constants only: a computed text could carry a
 * child's words or a file name into the diagnostics log. The check reads **every** class this module compiled, whatever
 * its package (`packagePath = ""`: the whole class folder next to `MainActivity`), and fails when it finds none, so a
 * moved or renamed package cannot leave it checking nothing. (The build runs the same check on every variant.)
 *
 * **Parent sections.** What the app shows inside the parent area and the first run (its `ParentAreaConfig`: the
 * Creations and app sections, the feature previews, the first-run step) lives in the sub-package `parent` of the
 * app's namespace. There, as in the shared parent area: windows only through `:core:parental`'s `SecureDialog` /
 * `SecureBottomSheet` / `SecurePopup` (FLAG_SECURE is per window), no text field, no logger; and nothing that leads out
 * of the app (an intent, a link, a URI handler, selectable text) except at the places listed in [gatedExits]. Both
 * checks fail when the package holds no class, and both follow the sections' code into the app's other classes.
 * Robolectric: the rules load the classes the app refers to.
 *
 * **Every other class of the app** (kid UI, the activity, helpers) opens windows and text fields only through the kit:
 * `KidDialog`, `KidTextField` and the kit's menus, or the secure wrappers. No `Dialog`, `Popup`, `DropdownMenu`,
 * `AlertDialog`, tooltip, bottom sheet, `Toast` or text field of its own: the kit guards its windows against the exit
 * keys where it makes them, and its text field has no platform text menu (Share, Web search).
 */
@RunWith(RobolectricTestRunner::class)
class AppGuardsTest {

    /** `<the app's namespace>/parent`, as a class path. */
    private val parentPackage: String = MainActivity::class.java.name.substringBeforeLast('.').replace('.', '/') + "/parent"

    /**
     * The ways out of the app in its parent sections, each with the reason why it is behind the PIN
     * (`gate.requirePin(…)` before it, every time). None in most apps.
     */
    private val gatedExits: List<GatedExit> = emptyList()

    @Test
    fun diagnosticsCallsAreConstantInEveryPackageOfTheApp() {
        val classes = CompiledClasses.of(MainActivity::class.java, packagePath = "")
        assertTrue("the app's activity is among the classes read", classes.any { it.name == MainActivity::class.java.name.replace('.', '/') })
        DiagnosticsCallGuard.assertConstantArguments(classes)
    }

    @Test
    fun theParentSectionsOpenNoWindowOfTheirOwnHaveNoTextFieldAndDoNotLog() {
        ParentUiClassGuard.assertNoRawWindows(MainActivity::class.java, packagePath = parentPackage)
    }

    @Test
    fun theParentSectionsLeadOutOfTheAppOnlyBehindThePin() {
        ParentExitGuard.assertGatedExits(MainActivity::class.java, packagePath = parentPackage, allowed = gatedExits)
    }

    @Test
    fun noClassOfTheAppOpensAWindowOrATextFieldThatIsNotTheKits() {
        ParentUiClassGuard.assertOnlyKitWindows(MainActivity::class.java)
    }
}
