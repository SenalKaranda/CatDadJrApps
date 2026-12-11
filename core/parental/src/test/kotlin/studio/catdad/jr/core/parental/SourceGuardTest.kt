package studio.catdad.jr.core.parental

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Rules the compiler cannot check, read from this module's main sources (comments and string literals stripped):
 * - windows open only through SecureWindows.kt, and each of its windows asks for SecureFlagPolicy.SecureOn itself
 *   (00-shared-platform §6.1: FLAG_SECURE is per window; Inherit would follow the activity's flag);
 * - secrets are compared in constant time (MessageDigest.isEqual; never contentEquals / Arrays.equals);
 * - nothing is logged, nothing goes to saved state or the clipboard, there is no text field (00 §6.1, §9).
 */
class SourceGuardTest {

    private val root = File("src/main/kotlin/studio/catdad/jr/core/parental")

    private val sources: Map<File, String> by lazy {
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.associateWith { code(it.readText()) }
    }

    private fun source(name: String): String = sources.entries.single { it.key.name == name }.value

    @Test
    fun theSourcesAreRead() {
        assertTrue("run from the module directory: ${root.absolutePath}", root.isDirectory)
        assertTrue(sources.size >= 20)
        assertTrue(source("SecureWindows.kt").contains("Dialog("))
    }

    @Test
    fun windowsOpenOnlyThroughTheSecureWrappers() {
        val window = Regex(
            """(?<![\w.])(Dialog|Popup|ModalBottomSheet|AlertDialog|BasicAlertDialog|DatePickerDialog|TimePickerDialog|""" +
                """DropdownMenu|ExposedDropdownMenuBox|TooltipBox|PopupWindow|Toast|KidDialog|KidConfirm|KidTextField)\s*[({]""",
        )
        val windowImport = Regex(
            """import\s+(android\.app\.(Alert)?Dialog|android\.widget\.(PopupWindow|Toast)|""" +
                """androidx\.compose\.ui\.window\.(Dialog|Popup)\b|androidx\.compose\.material3\.(ModalBottomSheet|AlertDialog|DropdownMenu|TooltipBox))""",
        )
        // A fully qualified name needs no import and slips past the call pattern (WP-C02 review M2, plant P3); the
        // compiled-class scan (CompiledClassGuardTest) is the backstop for every other spelling.
        val qualified = Regex(
            """\bandroidx\.compose\.ui\.window\.\w+|\bandroidx\.compose\.material3\.(ModalBottomSheet\w*|\w*AlertDialog|""" +
                """\w*DropdownMenu\w*|TooltipBox|\w*PickerDialog)\b|\bandroid\.app\.(Alert)?Dialog\b|""" +
                """\bandroid\.widget\.(PopupWindow|PopupMenu|ListPopupWindow|Toast)\b|\bSecureFlagPolicy\b|\baddView\s*\(""",
        )
        for ((file, text) in sources) {
            if (file.name == "SecureWindows.kt") continue
            val calls = window.findAll(text).map { it.value.trim() }.toList()
            assertTrue("${file.name} opens a window outside SecureWindows.kt: $calls", calls.isEmpty())
            val imports = windowImport.findAll(text).map { it.value }.toList()
            assertTrue("${file.name} imports a window: $imports", imports.isEmpty())
            val names = qualified.findAll(text).map { it.value }.toList()
            assertTrue("${file.name} names a window API outside SecureWindows.kt: $names", names.isEmpty())
        }
    }

    @Test
    fun everySecureWindowAsksForFlagSecureItself() {
        val text = source("SecureWindows.kt")
        val properties = Regex("""\b(DialogProperties|ModalBottomSheetProperties|PopupProperties)\(([^()]*)\)""").findAll(text).toList()
        assertEquals(
            "one properties object per wrapper",
            listOf("DialogProperties", "ModalBottomSheetProperties", "PopupProperties"),
            properties.map { it.groupValues[1] }.sorted(),
        )
        for (match in properties) {
            assertTrue(
                "${match.groupValues[1]} must set securePolicy = SecureFlagPolicy.SecureOn: ${match.value}",
                Regex("""\bsecurePolicy\s*=\s*SecureFlagPolicy\.SecureOn\b""").containsMatchIn(match.groupValues[2]),
            )
        }
        val policies = Regex("""SecureFlagPolicy\.(\w+)""").findAll(text).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("SecureOn"), policies)
        // Each platform window is opened once, with those properties.
        for (call in listOf("Dialog", "ModalBottomSheet", "Popup")) {
            assertEquals(call, 1, Regex("""(?<![\w.])$call\s*\(""").findAll(text).count())
        }
        assertTrue(Regex("""properties\s*=\s*DialogProperties\(""").containsMatchIn(text))
        assertTrue(Regex("""properties\s*=\s*ModalBottomSheetProperties\(""").containsMatchIn(text))
        assertTrue(Regex("""properties\s*=\s*PopupProperties\(""").containsMatchIn(text))
    }

    @Test
    fun secretsAreComparedInConstantTime() {
        val hasher = source("PinHasher.kt")
        assertTrue("PinHasher compares with MessageDigest.isEqual", hasher.contains("MessageDigest.isEqual("))
        val variableTime = Regex("""\bcontentEquals\b|\bArrays\.equals\b|\bcontentDeepEquals\b|\bsameElements\b""")
        for ((file, text) in sources) {
            val hits = variableTime.findAll(text).map { it.value }.toList()
            assertTrue("${file.name} compares arrays with an early exit: $hits", hits.isEmpty())
        }
    }

    @Test
    fun nothingIsLoggedSavedCopiedOrTypedIntoAField() {
        val forbidden = Regex(
            """\bandroid\.util\.Log\b|\bLog\.(v|d|i|w|e|wtf|println)\(|\bprintln\(|\bprint\(|\bprintStackTrace\(|\bTimber\b|""" +
                """\brememberSaveable\b|\bSavedStateHandle\b|\bonSaveInstanceState\b|\bBundle\b|\bParcelize\b|\bParcelable\b|""" +
                """\bClipboardManager\b|\bLocalClipboard\b|\bLocalClipboardManager\b|\bClipData\b|\bSelectionContainer\b|""" +
                """\bTextField\(|\bBasicTextField\(|\bOutlinedTextField\(|\bSecureTextField\(""",
        )
        for ((file, text) in sources) {
            val hits = forbidden.findAll(text).map { it.value }.toList()
            assertTrue("${file.name}: $hits", hits.isEmpty())
        }
    }

    @Test
    fun theStripperKeepsCodeAndDropsCommentsAndStrings() {
        val stripped = code("val a = Dialog(x) // Popup(\n/* AlertDialog( */ val s = \"Toast(\" + '\"'")
        assertTrue(stripped.contains("Dialog(x)"))
        assertTrue(!stripped.contains("Popup(") && !stripped.contains("AlertDialog(") && !stripped.contains("Toast("))
    }

    private companion object {
        /** [text] with comments and string / char literals blanked out (lines kept). */
        fun code(text: String): String {
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val next = text.getOrNull(i + 1)
                when {
                    c == '/' && next == '/' -> {
                        while (i < text.length && text[i] != '\n') i++
                    }
                    c == '/' && next == '*' -> {
                        val end = text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 }
                        text.substring(i, end).forEach { if (it == '\n') out.append('\n') }
                        i = end
                    }
                    c == '"' && text.startsWith("\"\"\"", i) -> {
                        val end = text.indexOf("\"\"\"", i + 3).let { if (it < 0) text.length else it + 3 }
                        out.append("\"\"")
                        i = end
                    }
                    c == '"' || c == '\'' -> {
                        var j = i + 1
                        while (j < text.length && text[j] != c && text[j] != '\n') j += if (text[j] == '\\') 2 else 1
                        out.append(c).append(c)
                        i = j + 1
                    }
                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
            return out.toString()
        }
    }
}
