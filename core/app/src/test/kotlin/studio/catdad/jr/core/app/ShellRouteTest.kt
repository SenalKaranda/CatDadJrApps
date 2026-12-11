package studio.catdad.jr.core.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.parental.PinStatus
import studio.catdad.jr.core.parentarea.firstrun.SetupState

/**
 * [shellRoute] over every combination of its inputs (docs/build/README.md §3.5 REQUIRED, §3.8): the kid UI exists only
 * with a PIN set, the first run finished, everything read and no parent session; every other state leads to a parent
 * screen or to nothing.
 */
class ShellRouteTest {

    private class Case(
        val pin: PinStatus,
        val setup: SetupState,
        val session: Boolean,
        val lookLoaded: Boolean,
        val pinFlow: Boolean,
        val finishing: Boolean,
    ) {
        val route: ShellRoute get() = shellRoute(pin, setup, session, lookLoaded, pinFlow, finishing)

        override fun toString(): String =
            "pin=$pin setup=$setup session=$session lookLoaded=$lookLoaded pinFlow=$pinFlow finishing=$finishing"
    }

    private val booleans = listOf(false, true)

    private val all: List<Case> = PinStatus.entries.flatMap { pin ->
        SetupState.entries.flatMap { setup ->
            booleans.flatMap { session ->
                booleans.flatMap { look ->
                    booleans.flatMap { pinFlow -> booleans.map { finishing -> Case(pin, setup, session, look, pinFlow, finishing) } }
                }
            }
        }
    }

    @Test
    fun everyCombinationIsCovered() {
        assertEquals(3 * 3 * 2 * 2 * 2 * 2, all.size)
    }

    @Test
    fun theKidUiNeedsAPinAFinishedSetupEverythingReadAndNoSession() {
        for (case in all) {
            val allowed = case.pin == PinStatus.Set && case.setup == SetupState.Complete && !case.session &&
                case.lookLoaded && !case.pinFlow
            assertEquals("$case", allowed, case.route == ShellRoute.Kid)
        }
        assertTrue("some state leads to the kid UI", all.any { it.route == ShellRoute.Kid })
    }

    @Test
    fun noPinMeansTheFirstRunWhateverElseIsStored() {
        for (case in all.filter { it.pin == PinStatus.Unset && it.setup != SetupState.Loading && it.lookLoaded }) {
            assertEquals("$case", ShellRoute.FirstRun, case.route)
        }
    }

    @Test
    fun nothingIsDecidedWhileSomethingIsNotRead() {
        for (case in all.filter { it.pin == PinStatus.Loading || it.setup == SetupState.Loading || !it.lookLoaded }) {
            assertEquals("$case", ShellRoute.Loading, case.route)
        }
    }

    @Test
    fun thePinSetupStaysUntilItCallsBack() {
        // The PIN reads as set the moment it is saved; the flow still has to start the session and say so.
        assertEquals(ShellRoute.FirstRun, shellRoute(PinStatus.Set, SetupState.Incomplete, false, true, pinFlow = true, finishing = false))
        assertEquals(ShellRoute.FirstRun, shellRoute(PinStatus.Set, SetupState.Incomplete, true, true, pinFlow = true, finishing = false))
    }

    @Test
    fun anUnfinishedSetupNeedsAParentSession() {
        for (setup in listOf(SetupState.Incomplete)) {
            assertEquals(ShellRoute.FinishSetup, shellRoute(PinStatus.Set, setup, session = false, lookLoaded = true, pinFlow = false, finishing = false))
            assertEquals(ShellRoute.SetupSteps, shellRoute(PinStatus.Set, setup, session = true, lookLoaded = true, pinFlow = false, finishing = false))
        }
    }

    @Test
    fun theLastStepStaysOnScreenUntilTheSessionHasEnded() {
        assertEquals(ShellRoute.SetupSteps, shellRoute(PinStatus.Set, SetupState.Complete, session = true, lookLoaded = true, pinFlow = false, finishing = true))
        assertEquals(ShellRoute.Kid, shellRoute(PinStatus.Set, SetupState.Complete, session = false, lookLoaded = true, pinFlow = false, finishing = true))
    }

    @Test
    fun aSessionAfterTheSetupIsTheParentArea() {
        assertEquals(ShellRoute.ParentArea, shellRoute(PinStatus.Set, SetupState.Complete, session = true, lookLoaded = true, pinFlow = false, finishing = false))
    }
}
