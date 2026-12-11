package studio.catdad.jr.core.parentarea

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import studio.catdad.jr.core.testing.CompiledClasses
import studio.catdad.jr.core.testing.GatedExit
import studio.catdad.jr.core.testing.ParentExitGuard
import studio.catdad.jr.core.testing.ParentUiClassGuard
import java.io.File

/**
 * The window rule of parent UI on this module (00-shared-platform §6.1, §9.4; docs/build/README.md §3.5): windows only
 * through `:core:parental`'s `SecureDialog` / `SecureBottomSheet` / `SecurePopup`, no text field, no logger. Checked on
 * the compiled classes (every spelling of a call ends up there) and on the sources (which say where). Robolectric: the
 * class rule loads every class the module refers to, platform classes included.
 */
@RunWith(RobolectricTestRunner::class)
class ParentAreaClassGuardTest {

    @Test
    fun theCompiledClassesOpenNoWindowHaveNoTextFieldAndDoNotLog() {
        val checked = ParentUiClassGuard.assertNoRawWindows(ParentAreaServices::class.java)
        assertTrue("every class of the module was read: $checked", checked >= 20)
    }

    @Test
    fun theCompiledClassesOpenNoWindowOrTextFieldThatIsNotTheKits() {
        // The kit rule, as every app runs it over all of its classes (the template's AppGuardsTest).
        val checked = ParentUiClassGuard.assertOnlyKitWindows(ParentAreaServices::class.java)
        assertTrue("every class of the module was read: $checked", checked >= 20)
    }

    @Test
    fun theOnlyWayOutOfTheAppIsTheAboutContactBehindThePin() {
        // 00 §6.5: every other start of an activity, service or broadcast, every intent, link, URI handler and
        // selectable text in this module fails here.
        val checked = ParentExitGuard.assertGatedExits(
            ParentAreaServices::class.java,
            allowed = listOf(
                GatedExit(
                    className = "studio/catdad/jr/core/parentarea/SectionsKt",
                    method = "openMail",
                    references = setOf("android/content/Intent.<init>", "android/content/Context.startActivity"),
                    reason = "The About contact (mailto:). Its one caller, AboutSection's onContactClick, runs it only after " +
                        "parentGate.requirePin(GateReason.ExternalExit) returned true; ParentAreaScreenTest shows that no " +
                        "intent leaves before, after a cancelled or after a wrong PIN.",
                ),
            ),
        )
        assertTrue("every class of the module was read: $checked", checked >= 20)
    }

    @Test
    fun openMailIsCalledFromOnePlaceOnly() {
        // What the exit rule cannot see: who calls the allowed method. One call site, in the About section's own classes.
        val callers = CompiledClasses.of(ParentAreaServices::class.java).filter { file ->
            file.methods.any { method ->
                method.name != "access\$openMail" && method.instructions.any { insn ->
                    insn.poolIndex >= 0 && file.memberAt(insn.poolIndex).orEmpty().let { it.endsWith(".openMail") || it.endsWith(".access\$openMail") }
                }
            }
        }.map { it.name }
        assertEquals("$callers", 1, callers.size)
        assertTrue("$callers", callers.single().startsWith("studio/catdad/jr/core/parentarea/SectionsKt"))
    }

    @Test
    fun theDialogOfTheModuleIsTheSecureOne() {
        // The positive control of "no raw window": the module does open a dialog, and it is :core:parental's.
        val classes = CompiledClasses.of(ParentAreaServices::class.java)
        val secure = classes.filter { file -> file.all.any { it.startsWith("studio/catdad/jr/core/parental/ui/SecureWindowsKt.SecureDialog") } }
        assertTrue("delete-all asks in a SecureDialog", secure.any { it.name.contains("ParentSectionScope") })
    }

    private val root = File("src/main/kotlin/studio/catdad/jr/core/parentarea")

    private val sources: Map<File, String> by lazy {
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.associateWith { code(it.readText()) }
    }

    /** The source without comments and string literals. */
    private fun code(text: String): String = text
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("""//[^\n]*"""), " ")
        .replace(Regex(""""(\\.|[^"\\\n])*""""), "\"\"")

    @Test
    fun theSourcesAreRead() {
        assertTrue("run from the module directory: ${root.absolutePath}", root.isDirectory)
        assertEquals(6, sources.size)
    }

    @Test
    fun theSourcesNameNoWindowButTheSecureOnes() {
        val window = Regex(
            """(?<![\w.])(Dialog|Popup|ModalBottomSheet|AlertDialog|BasicAlertDialog|DatePickerDialog|TimePickerDialog|""" +
                """DropdownMenu|ExposedDropdownMenuBox|TooltipBox|PopupWindow|Toast|KidDialog|KidConfirm|KidTextField|""" +
                """TextField|OutlinedTextField|BasicTextField)\s*[({]""",
        )
        val qualified = Regex(
            """\bandroidx\.compose\.ui\.window\.\w+|\bandroid\.app\.(Alert)?Dialog\b|\bandroid\.widget\.(PopupWindow|PopupMenu|Toast)\b|""" +
                """\bSecureFlagPolicy\b|\baddView\s*\(|\bandroid\.util\.Log\b|\bprintln\s*\(""",
        )
        for ((file, text) in sources) {
            assertEquals("${file.name} opens a window or a text field", emptyList<String>(), window.findAll(text).map { it.value.trim() }.toList())
            assertEquals("${file.name} names a window API or a logger", emptyList<String>(), qualified.findAll(text).map { it.value }.toList())
        }
    }

    @Test
    fun nothingGoesToTheClipboardOrToSavedStateButWhereTheScreenIs() {
        // What the UI keeps across a rotation or in saved state is where it is (a section's id, a choice, "asking"):
        // never anything the parent typed. The PIN and the recovery code never leave :core:parental.
        val forbidden = Regex("""\b(Clipboard\w*|ClipData|SavedStateHandle|onSaveInstanceState|Bundle|Parcelable|Parcelize)\b""")
        val saved = Regex("""rememberSaveable[^\n]*""")
        val allowed = setOf("asking", "openId", "sub", "choice")
        for ((file, text) in sources) {
            assertEquals(file.name, emptyList<String>(), forbidden.findAll(text).map { it.value }.toList())
            for (line in text.lines().filter { saved.containsMatchIn(it) && !it.trimStart().startsWith("import") }) {
                val name = Regex("""va[lr]\s+(\w+)""").find(line)?.groupValues?.get(1)
                assertTrue("${file.name}: saved state holds something new: $line", name in allowed)
            }
        }
    }
}
