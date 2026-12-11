package studio.catdad.jr.core.diagnostics.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.testing.CompiledClasses
import studio.catdad.jr.core.testing.GatedExit
import studio.catdad.jr.core.testing.ParentExitGuard

/**
 * The exit rule of parent UI (00-shared-platform §6.5; docs/build/README.md §3.8) on the diagnostics viewer, which the
 * parent area shows: its one way out of the app is the clipboard of "Copy diagnostics", behind the PIN. The rule also
 * follows the viewer's code into the rest of this module.
 */
class DiagnosticsUiExitGuardTest {

    private val copy = "studio/catdad/jr/core/diagnostics/ui/DiagnosticsScreenKt"

    @Test
    fun theViewersOnlyWayOutIsTheClipboardBehindThePin() {
        val checked = ParentExitGuard.assertGatedExits(
            DiagnosticsTestTags::class.java,
            allowed = listOf(
                GatedExit(
                    className = copy,
                    method = "copyToClipboard",
                    references = setOf(
                        "android/content/ClipboardManager",
                        "android/content/ClipboardManager.setPrimaryClip",
                        "android/content/ClipData.newPlainText",
                    ),
                    reason = "\"Copy diagnostics\": its one caller, DiagnosticsScreen's copy(), runs it only after " +
                        "gate.requirePin(GateReason.AppAction) returned true; DiagnosticsScreenTest shows that nothing " +
                        "reaches the clipboard when the PIN is refused.",
                ),
            ),
        )
        assertTrue("the viewer's classes were read: $checked", checked >= 5)
    }

    @Test
    fun copyToClipboardIsCalledFromOnePlaceOnly() {
        // What the exit rule cannot see: who calls the allowed method.
        val callers = CompiledClasses.of(DiagnosticsTestTags::class.java, packagePath = "").flatMap { file ->
            file.methods.filter { method ->
                method.name != "copyToClipboard" && method.name != "access\$copyToClipboard" && method.instructions.any { insn ->
                    insn.poolIndex >= 0 && file.memberAt(insn.poolIndex).orEmpty().let { it.endsWith(".copyToClipboard") || it.endsWith(".access\$copyToClipboard") }
                }
            }.map { "${file.name}.${it.name}" }
        }
        assertEquals("$callers", 1, callers.size)
        assertTrue("$callers", callers.single().startsWith("$copy\$DiagnosticsScreen"))
    }
}
