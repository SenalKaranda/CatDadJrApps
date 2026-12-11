package studio.catdad.jr.core.testing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

/**
 * The constant-argument check of [DiagnosticsCallGuard] on a probe compiled with these tests, against stand-ins for
 * DiagLog and DiagnosticsEvent (this module does not depend on :core:diagnostics; its own tests run the real preset).
 */
class DiagnosticsCallGuardTest {

    private val calls = listOf(
        ConstantCall("$PACKAGE/FakeLog", "d", 2),
        ConstantCall("$PACKAGE/FakeEvent", "define", 1, DiagnosticsCallGuard.EVENT_CODE),
        ConstantCall("$PACKAGE/FakeEvent\$Companion", "define", 1, DiagnosticsCallGuard.EVENT_CODE),
    )

    private val probe: List<ClassFile> by lazy {
        CompiledClasses.of(GuardProbe::class.java).filter { it.name.startsWith("$PACKAGE/GuardProbe") }
    }

    private fun sites(): List<CallSite> = DiagnosticsCallGuard.check(probe, calls)

    /** The probe method a call site is in (a lambda or reference class counts as the function that made it). */
    private fun CallSite.function(): String =
        PROBE_FUNCTIONS.firstOrNull { where.contains(".$it ") || where.contains("$$it") || where.contains("${it}$") } ?: where

    @Test
    fun constantsPassAndEverythingElseIsFound() {
        val byFunction = sites().groupBy { it.function() }
        assertTrue("every probe function is seen: ${byFunction.keys}", byFunction.keys.containsAll(PROBE_FUNCTIONS))
        // A method reference outside a probe function (none with this compiler) would always fail.
        (byFunction.keys - PROBE_FUNCTIONS.toSet()).forEach { key -> assertTrue(key, byFunction.getValue(key).all { it.problem != null }) }
        val failing = byFunction.filterValues { sites -> sites.any { it.problem != null } }.keys.intersect(PROBE_FUNCTIONS.toSet())
        assertEquals(
            setOf("logComputed", "logTemplated", "logBranchedTag", "eventComputed", "eventBranch", "eventBadFormat", "eventReference"),
            failing,
        )
        assertEquals(listOf("launcher.oem-failure"), byFunction.getValue("eventConstant").single().constants)
        assertEquals(listOf("launcher.from-a-constant"), byFunction.getValue("eventConst").single().constants)
        assertEquals(listOf("CatDadProbe", "a constant"), byFunction.getValue("logConstant").single().constants)
    }

    @Test
    fun theJumpRuleAndTheFormatRuleHaveTheirOwnMessages() {
        val problems = sites().filter { it.problem != null }.associate { it.function() to it.problem }
        assertEquals("another path jumps in between the constants and the call", problems["eventBranch"])
        assertEquals("another path jumps in between the constants and the call", problems["logBranchedTag"])
        assertTrue(problems["eventBadFormat"].orEmpty(), problems["eventBadFormat"].orEmpty().startsWith("not a valid code"))
        assertEquals("an argument is not a string constant", problems["eventComputed"])
    }

    @Test
    fun theAssertionNamesEveryBadCallSite() {
        val error = assertThrows(AssertionError::class.java) { DiagnosticsCallGuard.assertConstantArguments(probe, calls) }
        val message = error.message.orEmpty()
        for (function in listOf("logComputed", "logTemplated", "logBranchedTag", "eventComputed", "eventBranch", "eventBadFormat")) {
            assertTrue("$function is named: $message", "GuardProbe.$function " in message)
        }
        assertFalse("constant calls are not named: $message", "GuardProbe.eventConstant " in message || "GuardProbe.logConstant " in message)
        // With the real preset, this test package calls neither DiagLog nor DiagnosticsEvent: nothing to report.
        assertEquals(emptyList<CallSite>(), DiagnosticsCallGuard.assertConstantArguments(GuardProbe::class.java))
    }

    @Test
    fun aReferenceToTheMethodIsFound() {
        // A reference whose calls nobody can see: whether compiled to a method handle or to a bridge, it fails.
        val classes = CompiledClasses.of(ReferenceProbe::class.java).filter { it.name.startsWith("$PACKAGE/ReferenceProbe") }
        val sites = DiagnosticsCallGuard.check(classes, calls)
        assertTrue("the reference is found: $sites", sites.isNotEmpty())
        assertTrue("and fails: $sites", sites.all { it.problem != null })
    }

    @Test
    fun classesInAJarAreReadTheSameWay() {
        // A module's classes may come as a jar on the test classpath: the probe's classes, put in one, give the same sites.
        val jar = File.createTempFile("guard-probe", ".jar").apply { deleteOnExit() }
        JarOutputStream(jar.outputStream()).use { out ->
            for (file in probe) {
                out.putNextEntry(JarEntry("${file.name}.class"))
                out.write(GuardProbe::class.java.getResourceAsStream("/${file.name}.class")!!.use { it.readBytes() })
                out.closeEntry()
            }
        }
        URLClassLoader(arrayOf(jar.toURI().toURL()), null).use { loader ->
            val anchor = Class.forName(GuardProbe::class.java.name, false, loader)
            assertEquals("read from the jar", "jar", anchor.getResource("/${probe.first().name}.class")!!.protocol)
            val fromJar = CompiledClasses.of(anchor)
            assertEquals(probe.map { it.name }.sorted(), fromJar.map { it.name }.sorted())
            val sites = { classes: List<ClassFile> -> DiagnosticsCallGuard.check(classes, calls).map { it.where to it.problem }.sortedBy { it.first } }
            assertEquals(sites(probe), sites(fromJar))
        }
        jar.delete()
    }

    @Test
    fun aPackageWithoutClassesIsAnError() {
        // A wrong packagePath must not check nothing and pass.
        assertThrows(IllegalStateException::class.java) { CompiledClasses.of(GuardProbe::class.java, "$PACKAGE/nothing/here") }
    }

    @Test
    fun theReaderFindsJumpTargetsAndHandlers() {
        val method = probe.flatMap { it.methods }.single { it.name == "eventBranch" }
        assertTrue("a branch has targets: ${method.jumpTargets}", method.jumpTargets.isNotEmpty())
        val guarded = probe.flatMap { it.methods }.single { it.name == "guarded" }
        assertTrue("an exception handler is a target", guarded.handlerOffsets.isNotEmpty() && guarded.handlerOffsets.all { it in guarded.jumpTargets })
    }

    private companion object {
        const val PACKAGE = "studio/catdad/jr/core/testing"
        val PROBE_FUNCTIONS = listOf(
            "logConstant", "logComputed", "logTemplated", "logBranchedTag",
            "eventConstant", "eventConst", "eventComputed", "eventBranch", "eventBadFormat", "eventReference",
        )
    }
}

/** A probe with a reference to the method, passed on (never called). */
@Suppress("unused")
object ReferenceProbe {
    fun indirect(): (String) -> FakeEvent = FakeEvent::define
}

/** Stand-in for :core:diagnostics' DiagLog. */
object FakeLog {
    @JvmStatic
    @Suppress("UNUSED_PARAMETER")
    fun d(tag: String, message: String) = Unit
}

/** Stand-in for :core:diagnostics' DiagnosticsEvent. */
class FakeEvent private constructor(val code: String) {
    companion object {
        @JvmStatic
        fun define(code: String): FakeEvent = FakeEvent(code)
    }
}

/** The probe: never called, only read as compiled code. */
@Suppress("unused")
object GuardProbe {
    private const val TAG = "CatDadProbe"
    private const val CODE = "launcher.from-a-constant"

    fun logConstant() = FakeLog.d(TAG, "a constant")

    fun logComputed(text: String) = FakeLog.d(TAG, text)

    fun logTemplated(count: Int) = FakeLog.d(TAG, "count $count")

    fun logBranchedTag(flag: Boolean, tag: String) = FakeLog.d(if (flag) tag else TAG, "a constant")

    fun eventConstant() = FakeEvent.define("launcher.oem-failure")

    fun eventConst() = FakeEvent.define(CODE)

    fun eventComputed(pkg: String) = FakeEvent.define("launcher.launch-failed.$pkg")

    fun eventBranch(flag: Boolean, code: String) = FakeEvent.define(if (flag) code else CODE)

    fun eventBadFormat() = FakeEvent.define("Launcher Failed")

    fun eventReference(codes: List<String>) = codes.map(FakeEvent::define)

    fun guarded(text: String): Int = try {
        text.toInt()
    } catch (e: NumberFormatException) {
        0
    }
}
