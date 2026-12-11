package studio.catdad.jr.buildlogic.security

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.jupiter.api.io.TempDir

/**
 * [GuardAuditor] on class files and guard tests built here: what `catdadGuardCheck<Variant>` fails on (WP-C08 review
 * item 7). The call-site rule itself (`ConstantCallCheck`) has its tests in `:core:testing`, on compiled Kotlin; the
 * TestKit tests run the task on a real variant (`GuardCheckFunctionalTest`).
 */
class GuardAuditorTest {

    /** A well-formed class file that declares [internalName]; no members. */
    private fun emptyClass(internalName: String): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(0xCAFEBABE.toInt())
            out.writeShort(0)
            out.writeShort(52)
            out.writeShort(3)
            out.writeByte(1)
            out.writeUTF(internalName)
            out.writeByte(7)
            out.writeShort(1)
            out.writeShort(0x21)
            out.writeShort(2)
            repeat(5) { out.writeShort(0) }
        }
    }.toByteArray()

    private fun rules(result: AuditResult): List<String> = result.violations.map { it.rule }

    @Test
    fun `an app with classes and constant diagnostics passes`() {
        val result = GuardAuditor.auditClasses(listOf("app/Main" to emptyClass("app/Main"), "app/R\$string" to emptyClass("app/R\$string")))
        assertEquals(emptyList<String>(), rules(result))
        assertTrue(result.facts.any { "compiled classes of the variant: 1 (and 1 generated R classes)" in it }, result.facts.toString())
    }

    @Test
    fun `no class of its own fails, whatever R holds`() {
        assertEquals(listOf("guards.no-classes"), rules(GuardAuditor.auditClasses(emptyList())))
        val onlyGenerated = listOf("app/R" to emptyClass("app/R"), "app/R\$string" to emptyClass("app/R\$string"), "R\$id" to emptyClass("R\$id"))
        assertEquals(listOf("guards.no-classes"), rules(GuardAuditor.auditClasses(onlyGenerated)))
        // A class that only looks like R is the app's own.
        assertEquals(emptyList<String>(), rules(GuardAuditor.auditClasses(listOf("app/Rx" to emptyClass("app/Rx")))))
        assertEquals(emptyList<String>(), rules(GuardAuditor.auditClasses(listOf("app/R\$1" to emptyClass("app/R\$1")))))
    }

    @Test
    fun `a class that cannot be read fails`() {
        val result = GuardAuditor.auditClasses(listOf("app/Main" to emptyClass("app/Main"), "app/Broken" to byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)))
        assertEquals(listOf("guards.unreadable-class"), rules(result))
        assertTrue("app/Broken" in result.violations.single().what)
        val truncated = emptyClass("app/Cut").copyOf(12)
        assertEquals(listOf("guards.unreadable-class"), rules(GuardAuditor.auditClasses(listOf("app/Main" to emptyClass("app/Main"), "app/Cut" to truncated))))
    }

    private fun manifest(activities: String): ManifestModel = ManifestParser.parse(
        """
        <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="app.demo">
            <application>$activities</application>
        </manifest>
        """.trimIndent().byteInputStream(),
    )

    private val mainFilter = """<intent-filter><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.LAUNCHER" /></intent-filter>"""

    @Test
    fun `the entry activity of the manifest is among the classes read, or the check fails`() {
        val model = manifest("""<activity android:name=".MainActivity" android:exported="true">$mainFilter</activity>""")
        val own = GuardAuditor.readClasses(sequenceOf("app/demo/MainActivity" to emptyClass("app/demo/MainActivity")))
        assertEquals(setOf("app/demo/MainActivity"), own.names)
        val found = GuardAuditor.auditLaunchers(model, own.names)
        assertEquals(emptyList<String>(), rules(found))
        assertTrue(found.facts.any { "app.demo.MainActivity" in it }, found.facts.toString())
        // Another module's classes, however many and however clean (review L2).
        val others = GuardAuditor.readClasses(sequenceOf("lib/A" to emptyClass("lib/A"), "lib/MainActivity" to emptyClass("lib/MainActivity")))
        assertEquals(emptyList<String>(), rules(others.result))
        val missing = GuardAuditor.auditLaunchers(model, others.names)
        assertEquals(listOf("guards.launcher-activity"), rules(missing))
        assertTrue("app.demo.MainActivity is not among the 2 classes" in missing.violations.single().what, missing.violations.single().what)
    }

    @Test
    fun `an alias counts as its target, every entry counts, and no entry at all fails`() {
        val aliased = manifest(
            """
            <activity android:name=".RealActivity" android:exported="false" />
            <activity-alias android:name=".Entry" android:targetActivity=".RealActivity" android:exported="true">$mainFilter</activity-alias>
            <activity android:name="other.pkg.Second" android:exported="true">$mainFilter</activity>
            """,
        )
        assertEquals(emptyList<String>(), rules(GuardAuditor.auditLaunchers(aliased, setOf("app/demo/RealActivity", "other/pkg/Second"))))
        val one = GuardAuditor.auditLaunchers(aliased, setOf("app/demo/RealActivity", "app/demo/Entry"))
        assertEquals(listOf("guards.launcher-activity"), rules(one))
        assertTrue("other.pkg.Second" in one.violations.single().what)
        assertEquals(listOf("guards.launcher-activity"), rules(GuardAuditor.auditLaunchers(aliased, setOf("other/pkg/Second"))))
        val none = GuardAuditor.auditLaunchers(manifest("""<activity android:name=".MainActivity" android:exported="false" />"""), setOf("app/demo/MainActivity"))
        assertEquals(listOf("guards.launcher-activity"), rules(none))
        assertTrue("no activity with a MAIN intent filter" in none.violations.single().what)
    }

    @Test
    fun `classes are read one at a time, and only those an app runs`() {
        var read = 0
        val classes = sequence {
            for (name in listOf("a/A", "a/B", "a/C")) {
                read++
                yield(name to emptyClass(name))
            }
        }
        assertEquals(0, read)
        assertEquals(setOf("a/A", "a/B", "a/C"), GuardAuditor.readClasses(classes).names)
        assertTrue(GuardAuditor.isClassOfTheRuntime("a/b/C.class"))
        for (path in listOf("module-info.class", "META-INF/versions/9/module-info.class", "META-INF/versions/11/a/B.class", "a/b/c.txt")) {
            assertTrue(!GuardAuditor.isClassOfTheRuntime(path), path)
        }
    }

    @Test
    fun `a class jar that is missing fails, it is not skipped`(@TempDir dir: File) {
        val folder = File(dir, "classes/app").apply { mkdirs() }
        File(folder, "Main.class").writeBytes(emptyClass("app/Main"))
        val jar = File(dir, "lib.jar")
        ZipOutputStream(jar.outputStream()).use { zip ->
            for (name in listOf("lib/Code.class", "META-INF/versions/9/lib/Code.class", "lib/notes.txt")) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(emptyClass("lib/Code"))
                zip.closeEntry()
            }
        }
        val gone = File(dir, "gone.jar")
        val noFolder = File(dir, "no-javac-output")
        assertEquals(emptyList<String>(), rules(GuardAuditor.auditClassJars(listOf(jar))))
        val missing = GuardAuditor.auditClassJars(listOf(jar, gone))
        assertEquals(listOf("guards.missing-classes"), rules(missing))
        assertTrue("gone.jar" in missing.violations.single().what, missing.violations.single().what)
        // What is there is read all the same, from folders and jars.
        val read = GuardAuditor.classesIn(listOf(File(dir, "classes"), noFolder), listOf(jar, gone)).map { it.first }.toList()
        assertEquals(listOf("app/Main", "lib/Code"), read)
    }

    private val complete = """
        class AppGuardsTest {
            @Test fun windows() { ParentUiClassGuard.assertNoRawWindows(MainActivity::class.java, packagePath = parentPackage) }
            @Test fun exits() { ParentExitGuard.assertGatedExits(MainActivity::class.java, packagePath = parentPackage, allowed = gatedExits) }
            @Test fun kit() { ParentUiClassGuard.assertOnlyKitWindows(MainActivity::class.java) }
        }
    """.trimIndent()

    @Test
    fun `the guard test must be there and call both parent-section guards`() {
        assertEquals(emptyList<String>(), rules(GuardAuditor.auditGuardTests(listOf("AppGuardsTest.kt" to complete))))
        val missing = GuardAuditor.auditGuardTests(emptyList())
        assertEquals(listOf("guards.app-guards-test"), rules(missing))
        assertTrue("has no src/test/**/AppGuardsTest.kt" in missing.violations.single().what)
        assertEquals(3, GuardAuditor.REQUIRED_GUARD_CALLS.size)
        for (call in GuardAuditor.REQUIRED_GUARD_CALLS) {
            val without = complete.lines().filterNot { call in it }.joinToString("\n")
            assertEquals(listOf("guards.app-guards-test"), rules(GuardAuditor.auditGuardTests(listOf("AppGuardsTest.kt" to without))), call)
        }
    }

    @Test
    fun `a call in a comment or in a string is no call`() {
        val lineComment = complete.replace("ParentExitGuard.assertGatedExits(", "// ParentExitGuard.assertGatedExits(")
        val blockComment = complete.replace("ParentUiClassGuard.assertNoRawWindows(MainActivity::class.java, packagePath = parentPackage)", "/* ParentUiClassGuard.assertNoRawWindows(x) */")
        val string = complete.replace("ParentExitGuard.assertGatedExits(MainActivity::class.java, packagePath = parentPackage, allowed = gatedExits)", "println(\"ParentExitGuard.assertGatedExits(\")")
        for (text in listOf(lineComment, blockComment, string)) {
            assertEquals(listOf("guards.app-guards-test"), rules(GuardAuditor.auditGuardTests(listOf("AppGuardsTest.kt" to text))), text)
        }
        // One complete file is enough when a module has two.
        assertEquals(emptyList<String>(), rules(GuardAuditor.auditGuardTests(listOf("AppGuardsTest.kt" to lineComment, "AppGuardsTest.kt" to complete))))
    }
}
