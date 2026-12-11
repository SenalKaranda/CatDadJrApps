package studio.catdad.jr.core.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The capture and logging rules (00-shared-platform §9.3; WP-C06 scope 5), read from this module's main sources
 * (comments and string literals stripped where noted); CompiledClassGuardTest checks the same on the compiled classes.
 *
 * - `android.util.Log` only in DiagLog.kt; every `DiagLog` call has two constant arguments (string literals or
 *   UPPER_CASE constants), never a variable, a template or an expression;
 * - no exception text (`message`, `localizedMessage`, `stackTraceToString`, `printStackTrace`), no thread name, no
 *   `ApplicationExitInfo` field beyond reason, status, importance and timestamp;
 * - windows only through :core:parental's secure wrappers; no networking.
 */
class SourceGuardTest {

    private val root = File("src/main/kotlin/studio/catdad/jr/core/diagnostics")

    private val raw: Map<File, String> by lazy { root.walkTopDown().filter { it.isFile && it.extension == "kt" }.associateWith { it.readText() } }

    private val sources: Map<File, String> by lazy { raw.mapValues { code(it.value) } }

    @Test
    fun theSourcesAreRead() {
        assertTrue("run from the module directory: ${root.absolutePath}", root.isDirectory)
        assertTrue(sources.size >= 10)
        assertTrue(sources.keys.any { it.name == "DiagLog.kt" })
    }

    @Test
    fun onlyDiagLogTouchesTheLogAndEveryCallIsConstant() {
        val logger = Regex("""\bandroid\.util\.Log\b|(?<![\w.])Log\.(v|d|i|w|e|wtf|println)\(|\bprintln\(|\bprint\(|\bprintStackTrace\b|\bSystem\.(out|err)\b|\bTimber\b""")
        for ((file, text) in sources) {
            if (file.name == "DiagLog.kt") continue
            val hits = logger.findAll(text).map { it.value }.toList()
            assertEquals(file.name, emptyList<String>(), hits)
        }
        val call = Regex("""\bDiagLog\.(\w+)\(""")
        val constant = Regex("""\bDiagLog\.[diwe]\(\s*([A-Z][A-Z0-9_]*|"[^"$\\]*")\s*,\s*([A-Z][A-Z0-9_]*|"[^"$\\]*")\s*\)""")
        var calls = 0
        for ((file, text) in raw) {
            if (file.name == "DiagLog.kt") continue
            val withoutComments = code(text, keepStrings = true)
            for (match in call.findAll(withoutComments)) {
                if (match.groupValues[1] == "enabled") continue
                calls++
                val at = constant.matchAt(withoutComments, match.range.first)
                assertTrue("${file.name}: a DiagLog call with a computed argument: ${withoutComments.substring(match.range.first).lineSequence().first()}", at != null)
            }
        }
        assertTrue("DiagLog calls are found", calls >= 1)
    }

    @Test
    fun noExceptionTextNoThreadNameAndOnlyFourExitFields() {
        val forbidden = Regex(
            """\.message\b|\blocalizedMessage\b|\bgetMessage\b|\bgetLocalizedMessage\b|\bstackTraceToString\b|""" +
                """\bThread\.currentThread\(\)\.name\b|\bthread\.name\b|\.getName\(\)|""" +
                """\bdescription\b|\bgetDescription\b|\btraceInputStream\b|\bgetTraceInputStream\b|\bprocessName\b|""" +
                """\bprocessStateSummary\b|\bdefiningUid\b|\bpackageUid\b|\brealUid\b|\bpss\b|\brss\b""",
        )
        for ((file, text) in sources) {
            val hits = forbidden.findAll(text).map { it.value }.toList()
            assertEquals(file.name, emptyList<String>(), hits)
        }
    }

    @Test
    fun windowsOnlyThroughTheSecureWrappersAndNoNetwork() {
        val window = Regex(
            """(?<![\w.])(Dialog|Popup|ModalBottomSheet|AlertDialog|BasicAlertDialog|DropdownMenu|TooltipBox|PopupWindow|Toast|KidDialog|KidConfirm)\s*[({]""",
        )
        // Qualified names and imports too: a fully qualified call has a '.' before its name, which the pattern above
        // leaves alone (in review a source scan was beaten that way, README §3.5).
        val windowPackages = Regex(
            """\bandroidx\.compose\.ui\.window\b|\bandroid\.app\.(Alert)?Dialog\b|\bandroidx\.activity\.ComponentDialog\b|""" +
                """\bandroid\.widget\.(PopupWindow|PopupMenu|ListPopupWindow|Toast)\b|""" +
                """\bandroidx\.compose\.material3\.(AlertDialog|BasicAlertDialog|ModalBottomSheet|DropdownMenu|ExposedDropdownMenuBox|TooltipBox)\b""",
        )
        val network = Regex("""\bjava\.net\b|\bjavax\.net\b|\bHttpURLConnection\b|\bSocket\b|\bokhttp3\b|\bandroid\.net\b""")
        for ((file, text) in sources) {
            assertEquals(file.name, emptyList<String>(), window.findAll(text).map { it.value }.toList())
            assertEquals(file.name, emptyList<String>(), windowPackages.findAll(text).map { it.value }.toList())
            assertEquals(file.name, emptyList<String>(), network.findAll(text).map { it.value }.toList())
        }
    }

    @Test
    fun theStripperKeepsCodeAndDropsCommentsAndStrings() {
        val stripped = code("val a = Dialog(x) // Popup(\n/* .message */ val s = \"Toast(\" + '\"'")
        assertTrue(stripped.contains("Dialog(x)"))
        assertTrue(!stripped.contains("Popup(") && !stripped.contains(".message") && !stripped.contains("Toast("))
        assertTrue(code("DiagLog.w(TAG, \"x\") // y", keepStrings = true).contains("\"x\""))
    }

    private companion object {
        /** [text] with comments (and, unless [keepStrings], string and char literals) blanked out; lines kept. */
        fun code(text: String, keepStrings: Boolean = false): String {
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
                        out.append(if (keepStrings) text.substring(i, end) else "\"\"")
                        i = end
                    }
                    c == '"' || c == '\'' -> {
                        var j = i + 1
                        while (j < text.length && text[j] != c && text[j] != '\n') j += if (text[j] == '\\') 2 else 1
                        out.append(if (keepStrings) text.substring(i, minOf(j + 1, text.length)) else "$c$c")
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
