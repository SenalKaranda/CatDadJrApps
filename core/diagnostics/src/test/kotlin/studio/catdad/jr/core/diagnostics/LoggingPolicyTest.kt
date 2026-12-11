package studio.catdad.jr.core.diagnostics

import android.content.pm.ApplicationInfo
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLog
import studio.catdad.jr.core.storage.AtomicFiles
import studio.catdad.jr.core.storage.QuarantineStore
import java.io.File
import java.lang.reflect.Modifier

/**
 * The logging policy (00-shared-platform §9.3; WP-C06 scope 5): this module's consumer rules make R8 strip `Log.v/d/i`
 * and every [DiagLog] call from the release build of every app that uses it, and hold nothing else (no rule for any
 * other class, no keep rule, no -include, no global option: nothing that could switch optimisation off or strip other
 * calls); [DiagLog] is silent unless the app is debuggable. That this module's own code logs only through [DiagLog],
 * with constant strings, is checked on its compiled classes (CompiledClassGuardTest) and sources (SourceGuardTest).
 */
@RunWith(RobolectricTestRunner::class)
class LoggingPolicyTest {

    private var original: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        original = Thread.getDefaultUncaughtExceptionHandler()
        ShadowLog.clear()
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(original)
        DiagLog.enabled = false
    }

    /** The consumer rules file, as written. */
    private val rulesFile: String by lazy {
        val file = File("consumer-rules.pro")
        assertTrue("run from the module directory: ${file.absolutePath}", file.isFile)
        file.readText().replace("\r\n", "\n")
    }

    /**
     * What is wrong with [text] as this module's consumer rules, or null if nothing: once comments and whitespace are
     * set aside, it must be a sequence of `-assumenosideeffects class <name> { <member>; … }` rules and nothing else (no
     * other directive or option, no modifier, wildcard or return value), for exactly the classes and members of
     * [EXPECTED], each once.
     */
    private fun problemWith(text: String): String? {
        val rules = text.lines().joinToString("\n") { it.substringBefore('#').trim() }.replace(Regex("\\s+"), " ").trim()
        val rule = Regex("""-assumenosideeffects class ([A-Za-z0-9_.$]+) \{([^{}]*)\}""")
        val found = ArrayList<Pair<String, List<String>>>()
        var at = 0
        while (at < rules.length) {
            val match = rule.find(rules, at)?.takeIf { it.range.first == at }
                ?: return "not an -assumenosideeffects rule: ${rules.substring(at).take(80)}"
            val body = match.groupValues[2].trim()
            if (body.isNotEmpty() && !body.endsWith(";")) return "a member of ${match.groupValues[1]} without ';'"
            found += match.groupValues[1] to body.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            at = match.range.last + 1
            if (at < rules.length && rules[at] == ' ') at++
        }
        val classes = found.map { it.first }
        if (classes.sorted() != EXPECTED.keys.sorted()) return "rules for $classes, not for ${EXPECTED.keys}"
        for ((name, members) in found) {
            if (members.sorted() != EXPECTED.getValue(name).sorted()) return "$name: $members, not ${EXPECTED.getValue(name)}"
        }
        return null
    }

    @Test
    fun theConsumerRulesStripLogAndDiagLogCallsAndNothingElse() {
        assertNull(problemWith(rulesFile))
    }

    @Test
    fun theRulesCheckRefusesAnythingElse() {
        val window = "-assumenosideeffects class android.view.Window { setFlags(int,int); addFlags(int); }"
        val plants = mapOf(
            "a block for another class (a Window plant)" to "$rulesFile\n$window\n",
            "an -include" to "$rulesFile\n-include more-rules.pro\n",
            "a keep rule" to "$rulesFile\n-keep class studio.catdad.jr.** { *; }\n",
            "a global option" to "-dontoptimize\n$rulesFile",
            "a file reference" to "$rulesFile\n@more-rules.pro\n",
            "a second Log block" to "$rulesFile\n-assumenosideeffects class android.util.Log { public static int v(...); }\n",
            "an extra member" to rulesFile.replace("public static int i(...);", "public static int i(...);\n    public static int w(...);"),
            "a missing member" to rulesFile.replace("    public static void e(...);\n", ""),
            "a repeated member" to rulesFile.replace("public static int d(...);", "public static int d(...);\n    public static int d(...);"),
            "a wildcard member" to rulesFile.replace("public static int v(...);", "*;"),
            "a return value" to rulesFile.replace("public static int v(...);", "public static int v(...) return 0;"),
            "a class modifier" to rulesFile.replace("-assumenosideeffects class android", "-assumenosideeffects public class android"),
        )
        for ((what, text) in plants) {
            assertNotEquals("the plant applies: $what", rulesFile, text)
            assertNotNull(what, problemWith(text))
        }
    }

    @Test
    fun theRuleMatchesEveryDiagLogMethod() {
        val methods = DiagLog::class.java.declaredMethods.filter { Modifier.isPublic(it.modifiers) && Modifier.isStatic(it.modifiers) }
        assertEquals(setOf("d", "i", "w", "e"), methods.map { it.name }.toSet())
        for (method in methods) {
            assertEquals(method.name, Void.TYPE, method.returnType)
            assertEquals(method.name, listOf(String::class.java, String::class.java), method.parameterTypes.toList())
        }
        assertEquals("there is no Throwable overload", 4, methods.size)
    }

    @Test
    fun diagLogIsSilentUnlessEnabled() {
        DiagLog.enabled = false
        DiagLog.d(TAG, "d")
        DiagLog.i(TAG, "i")
        DiagLog.w(TAG, "w")
        DiagLog.e(TAG, "e")
        assertEquals(emptyList<Any>(), ShadowLog.getLogsForTag(TAG))

        DiagLog.enabled = true
        DiagLog.d(TAG, "d")
        DiagLog.i(TAG, "i")
        DiagLog.w(TAG, "w")
        DiagLog.e(TAG, "e")
        assertEquals(listOf("d", "i", "w", "e"), ShadowLog.getLogsForTag(TAG).map { it.msg })
    }

    @Test
    fun installEnablesDiagLogOnlyInADebuggableApp() {
        val context = RuntimeEnvironment.getApplication()
        val quarantine = QuarantineStore.create(context, Dispatchers.IO)
        val files = AtomicFiles(Dispatchers.IO, quarantine)

        context.applicationInfo.flags = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        DiagLog.enabled = true
        Diagnostics.install(context, files, quarantine, Dispatchers.IO)
        assertFalse("a release app logs nothing", DiagLog.enabled)

        context.applicationInfo.flags = context.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
        Diagnostics.install(context, files, quarantine, Dispatchers.IO)
        assertTrue("a debug app may", DiagLog.enabled)
    }

    private companion object {
        const val TAG = "CatDadLogTest"

        /** The consumer rules' classes and their members, exactly. */
        val EXPECTED = mapOf(
            "android.util.Log" to listOf("public static int v(...)", "public static int d(...)", "public static int i(...)"),
            "studio.catdad.jr.core.diagnostics.DiagLog" to
                listOf("public static void d(...)", "public static void i(...)", "public static void w(...)", "public static void e(...)"),
        )
    }
}
