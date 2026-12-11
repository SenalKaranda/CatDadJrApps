package studio.catdad.jr.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import studio.catdad.jr.core.diagnostics.log.LogFormat
import studio.catdad.jr.core.testing.CallSite
import studio.catdad.jr.core.testing.ClassFile
import studio.catdad.jr.core.testing.CompiledClasses
import studio.catdad.jr.core.testing.DiagnosticsCallGuard

/**
 * The capture and logging rules (00-shared-platform §9.3; WP-C06), checked on this module's **compiled** classes, so
 * that no spelling of a call escapes (a fully qualified name, an import alias, a Kotlin property for a Java getter, an
 * inlined function from elsewhere):
 *
 * - of `ApplicationExitInfo`, only `getReason`, `getStatus`, `getImportance` and `getTimestamp` are ever called, and
 *   only by ExitReasons.kt (never `getDescription`, `getTraceInputStream`, `getProcessName`, …);
 * - no exception's text is ever read (`getMessage`, `getLocalizedMessage`, `printStackTrace`, Kotlin's
 *   `stackTraceToString`), nor a thread's name;
 * - `android.util.Log` is called by [DiagLog] only, and every [DiagLog] call passes two string constants and every
 *   [DiagnosticsEvent.define] one (`DiagnosticsCallGuard` of :core:testing, which app modules run too), so nothing
 *   computed (a message, a name, a path) can reach the log; no `println`, `System.out` or `System.err`;
 * - windows open only through :core:parental's secure wrappers (FLAG_SECURE), never a Compose or platform window;
 * - no networking.
 */
class CompiledClassGuardTest {

    private val compiled: List<ClassFile> by lazy { CompiledClasses.of(Diagnostics::class.java, PACKAGE) }

    /** The probes compiled with these tests (below), read the same way. */
    private fun probe(name: String): List<ClassFile> =
        CompiledClasses.of(CompiledClassGuardTest::class.java, PACKAGE).filter { it.name == "$PACKAGE/$name" || it.name.startsWith("$PACKAGE/$name$") }

    private fun hits(rule: (String) -> Boolean, except: (ClassFile) -> Boolean = { false }): List<String> =
        compiled.filterNot(except).flatMap { file -> file.all.filter(rule).map { "${file.name} (${file.sourceFile}): $it" } }

    @Test
    fun theCompiledClassesAreRead() {
        assertTrue("too few classes: ${compiled.size}", compiled.size >= 30)
        val exits = compiled.filter { it.sourceFile == EXIT_READER }.flatMap { it.members }.toSet()
        for (call in ALLOWED_EXIT_GETTERS + "android/app/ActivityManager.getHistoricalProcessExitReasons") {
            assertTrue("the scan sees $call in $EXIT_READER", call in exits)
        }
        val viewer = compiled.filter { it.sourceFile == "DiagnosticsScreen.kt" }.flatMap { it.members }.toSet()
        assertTrue("the viewer opens its dialogs through SecureDialog", viewer.any { it.startsWith("studio/catdad/jr/core/parental/ui/SecureWindowsKt.SecureDialog") })
        assertTrue("and holds FLAG_SECURE on the activity", viewer.any { it.startsWith("studio/catdad/jr/core/parental/ui/SecureWindowsKt.SecureActivityWindow") })
        assertTrue("DiagLog calls are found", DiagnosticsCallGuard.check(compiled).count { it.call.owner == DIAGLOG } >= 1)
    }

    @Test
    fun onlyTheFourAllowedExitFieldsAreRead() {
        val members = hits({ it.startsWith("android/app/ApplicationExitInfo.") })
        val disallowed = members.filter { hit -> ALLOWED_EXIT_GETTERS.none { hit.endsWith(": $it") } }
        assertEquals("ApplicationExitInfo members other than the four", emptyList<String>(), disallowed)
        val elsewhere = hits({ it.startsWith("android/app/ApplicationExitInfo.") || it.startsWith("android/app/ActivityManager.getHistoricalProcessExitReasons") }) { it.sourceFile == EXIT_READER }
        assertEquals("exit reasons read outside $EXIT_READER", emptyList<String>(), elsewhere)
    }

    @Test
    fun noExceptionTextAndNoThreadNameIsEverRead() {
        val forbidden = hits({ ref ->
            val member = ref.substringAfter('.', "")
            member in TEXT_GETTERS || ref in FORBIDDEN_REFS || ref.startsWith("kotlin/ExceptionsKt.stackTraceToString")
        })
        assertEquals(emptyList<String>(), forbidden)
    }

    @Test
    fun logsGoThroughDiagLogWithConstantStringsOnly() {
        val direct = hits({ ref -> LOGGING.any { ref == it || ref.startsWith("$it.") } }) { it.name == DIAGLOG }
        assertEquals("logging outside DiagLog", emptyList<String>(), direct)
        // DiagLog and DiagnosticsEvent.define take string constants only (fails with every call site that does not).
        DiagnosticsCallGuard.assertConstantArguments(compiled)
    }

    @Test
    fun theConstantCheckSeesComputedArguments() {
        // The positive control, on probes compiled with the tests against the real DiagLog and DiagnosticsEvent.
        assertEquals(
            mapOf("constant" to null, "computed" to NOT_CONSTANT, "templated" to NOT_CONSTANT, "branchedTag" to JUMP),
            problems(probe("LogProbe")),
        )
        assertEquals(
            mapOf(
                "literal" to null, "constVal" to null, "templated" to NOT_CONSTANT, "parameter" to NOT_CONSTANT,
                "branch" to JUMP, "badFormat" to "not a valid code: [Launcher Failed]",
            ),
            problems(probe("EventProbe")),
        )
    }

    @Test
    fun theGuardsEventFormatIsTheLogsFormat() {
        assertEquals(LogFormat.EVENT_CODE.pattern, DiagnosticsCallGuard.EVENT_CODE.pattern)
        assertEquals("$PACKAGE/DiagLog", DiagnosticsCallGuard.DIAG_LOG)
        assertEquals(DiagnosticsEvent::class.java.name.replace('.', '/'), DiagnosticsCallGuard.DIAGNOSTICS_EVENT)
    }

    @Test
    fun windowsOpenOnlyThroughTheSecureWrappers() {
        val windows = hits({ ref -> WINDOW_OWNERS.any { ref == it || ref.startsWith("$it.") } || PLATFORM_WINDOWS.any { ref == it || ref.startsWith("$it.") } })
        assertEquals(emptyList<String>(), windows)
    }

    @Test
    fun nothingTalksToTheNetwork() {
        val network = hits({ ref -> NETWORK.any { ref.startsWith(it) } })
        assertEquals(emptyList<String>(), network)
    }

    /** Each probe function with the problem of its call site (null: none). */
    private fun problems(classes: List<ClassFile>): Map<String, String?> {
        val sites: List<CallSite> = DiagnosticsCallGuard.check(classes)
        return sites.associate { site -> site.where.substringAfter('.').substringBefore(' ') to site.problem }
    }

    private companion object {
        const val PACKAGE = "studio/catdad/jr/core/diagnostics"
        const val DIAGLOG = "$PACKAGE/DiagLog"
        const val EXIT_READER = "ExitReasons.kt"
        const val NOT_CONSTANT = "an argument is not a string constant"
        const val JUMP = "another path jumps in between the constants and the call"

        val ALLOWED_EXIT_GETTERS = listOf("getReason", "getStatus", "getImportance", "getTimestamp").map { "android/app/ApplicationExitInfo.$it" }

        /** Exception and thread text, under any owner. */
        val TEXT_GETTERS = setOf("getMessage", "getLocalizedMessage", "printStackTrace")
        val FORBIDDEN_REFS = setOf("java/lang/Thread.getName", "java/lang/Throwable.toString", "java/lang/StackTraceElement.toString")

        val LOGGING = listOf("android/util/Log", "kotlin/io/ConsoleKt", "java/lang/System.out", "java/lang/System.err", "android/util/Slog", "android/util/EventLog")

        val WINDOW_OWNERS = listOf(
            "androidx/compose/ui/window/AndroidDialog_androidKt",
            "androidx/compose/ui/window/AndroidPopup_androidKt",
            "androidx/compose/ui/window/DialogProperties",
            "androidx/compose/ui/window/PopupProperties",
            "androidx/compose/ui/window/SecureFlagPolicy",
            "androidx/compose/material3/ModalBottomSheetKt",
            "androidx/compose/material3/ModalBottomSheet_androidKt",
            "androidx/compose/material3/AlertDialogKt",
            "androidx/compose/material3/AndroidAlertDialog_androidKt",
            "androidx/compose/material3/AndroidMenu_androidKt",
            "androidx/compose/material3/MenuKt",
            "androidx/compose/material3/ExposedDropdownMenuKt",
            "androidx/compose/material3/ExposedDropdownMenu_androidKt",
            "androidx/compose/material3/TooltipKt",
            "androidx/compose/foundation/BasicTooltip_androidKt",
            "androidx/compose/foundation/BasicTooltipKt",
        )

        val PLATFORM_WINDOWS = listOf(
            "android/app/Dialog",
            "android/app/AlertDialog",
            "androidx/activity/ComponentDialog",
            "android/widget/PopupWindow",
            "android/widget/PopupMenu",
            "android/widget/ListPopupWindow",
            "android/widget/Toast",
            "android/view/WindowManager.addView",
            "android/view/ViewManager.addView",
        )

        val NETWORK = listOf("java/net/", "javax/net/", "android/net/", "okhttp3/", "com/google/firebase/")
    }
}

/** The constant check's probe (CompiledClassGuardTest.theConstantCheckSeesComputedArguments): never called. */
@Suppress("unused")
internal object LogProbe {
    private const val TAG = "CatDadProbe"

    fun constant() = DiagLog.d(TAG, "a constant")

    fun computed(text: String) = DiagLog.w(TAG, text)

    fun templated(count: Int) = DiagLog.i(TAG, "count $count")

    fun branchedTag(flag: Boolean, tag: String) = DiagLog.e(if (flag) tag else TAG, "a constant")
}

/** The event probe (same test): an app would define its events like `literal` or `constVal`, never like the rest. */
@Suppress("unused")
internal object EventProbe {
    private const val CODE = "probe.from-a-const-val"

    fun literal() = DiagnosticsEvent.define("launcher.oem-failure")

    fun constVal() = DiagnosticsEvent.define(CODE)

    fun templated(pkg: String) = DiagnosticsEvent.define("launcher.launch-failed.$pkg")

    fun parameter(code: String) = DiagnosticsEvent.define(code)

    fun branch(flag: Boolean, code: String) = DiagnosticsEvent.define(if (flag) code else CODE)

    fun badFormat() = DiagnosticsEvent.define("Launcher Failed")
}
