package studio.catdad.jr.buildlogic.security

import studio.catdad.jr.classguard.CallSite
import studio.catdad.jr.classguard.ClassFile
import studio.catdad.jr.classguard.ConstantCallCheck
import studio.catdad.jr.classguard.DiagnosticsCalls
import java.io.File
import java.util.zip.ZipFile

/**
 * The guards every app module ships (00-shared-platform §13 WP-C08), checked by the build so that an app cannot leave
 * them out (`catdadGuardCheck<Variant>`):
 *
 * 1. **Diagnostics hold constants only** (00 §9.3): `DiagLog.d/i/w/e` and `DiagnosticsEvent.define` take string
 *    constants at every call site of **every class that ships with the variant**: the app's own, its modules' and
 *    its libraries' ([ConstantCallCheck], the check behind `:core:testing`'s `DiagnosticsCallGuard`). No compiled
 *    class at all fails: the check would have read nothing.
 *    A class jar that the variant lists and that is missing fails too ([auditClassJars]): it is not skipped.
 * 2. **The classes read are the app's** ([auditLaunchers]): the activity that the merged manifest starts the app with is
 *    among them. A check that was pointed at other classes does not find it.
 * 3. **The app runs the parent-UI guards** (00 §6.1, §6.5): `src/test` holds the template's `AppGuardsTest.kt`, with
 *    the calls that check the app's parent sections ([REQUIRED_GUARD_CALLS]). Those guards load the app's classes and
 *    the platform's, so they run as a unit test and not here; this only makes sure the test is there.
 */
internal object GuardAuditor {
    private const val SPEC = "00-shared-platform §9.3, §6.1, §6.5, §13 WP-C08"

    const val GUARD_TEST_NAME = "AppGuardsTest.kt"

    /**
     * What `AppGuardsTest.kt` must call (outside comments): the window rule and the exit rule of parent UI, and the kit
     * rule for every other class of the app (no window or text field but the kit's).
     */
    val REQUIRED_GUARD_CALLS: List<String> =
        listOf("ParentUiClassGuard.assertNoRawWindows(", "ParentExitGuard.assertGatedExits(", "ParentUiClassGuard.assertOnlyKitWindows(")

    /** `R`, `R$string`, …: generated, and present in a module without any source. */
    private val GENERATED = Regex("""(.*/)?R(\$[A-Za-z_]+)?""")

    /**
     * Whether the jar entry [path] is a class the app runs: not a module descriptor, and not the copy of a class for
     * another Java release (`META-INF/versions/…`, which Android never loads).
     */
    fun isClassOfTheRuntime(path: String): Boolean =
        path.endsWith(".class") && !path.startsWith("META-INF/") && path.substringAfterLast('/') != "module-info.class"

    /**
     * The class files of [directories] and [jars], one at a time, as (path without `.class`, bytes): what
     * [readClasses] takes. A jar that is not there yields nothing here and fails in [auditClassJars]; a folder that is
     * not there holds no class (a module without Java sources has no javac folder).
     */
    fun classesIn(directories: List<File>, jars: List<File>): Sequence<Pair<String, ByteArray>> = sequence {
        for (directory in directories) {
            for (file in directory.walkTopDown().filter { it.isFile && it.extension == "class" }.sortedBy { it.path }) {
                yield(file.relativeTo(directory).invariantSeparatorsPath.removeSuffix(".class") to file.readBytes())
            }
        }
        for (jar in jars.filter { it.isFile }) {
            ZipFile(jar).use { zip ->
                for (entry in zip.entries().asSequence().filter { !it.isDirectory && isClassOfTheRuntime(it.name) }) {
                    yield(entry.name.removeSuffix(".class") to zip.getInputStream(entry).use { it.readBytes() })
                }
            }
        }
    }

    /** Every class jar the variant lists must be there: one that is missing would be skipped, and its classes with it. */
    fun auditClassJars(jars: List<File>): AuditResult {
        val out = AuditCollector()
        out.fact("class jars of the variant: ${jars.size}")
        for (jar in jars.filterNot { it.isFile }) {
            out.violation(
                rule = "guards.missing-classes",
                what = "The class jar ${jar.path} is listed for the variant and is not there.",
                why = "The classes in it ship with the app. A jar the check cannot open is code whose diagnostics calls " +
                    "nobody checked, so it must not be skipped.",
                fix = "Build again from a clean state (./gradlew clean). If a build script deletes or moves the jar, stop it.",
                spec = SPEC,
            )
        }
        return out.result()
    }

    /** What [readClasses] found: the internal names of the classes it read, and the diagnostics audit of them. */
    class ShippedClasses(val names: Set<String>, val result: AuditResult)

    /** [classes]: every compiled class of the variant, as (where it was read from, its bytes). */
    fun auditClasses(classes: List<Pair<String, ByteArray>>): AuditResult = readClasses(classes.asSequence()).result

    /**
     * Reads [classes] one at a time (an app ships tens of thousands with its libraries): every class that ships with
     * the variant, as (its path without `.class`, its bytes).
     */
    fun readClasses(classes: Sequence<Pair<String, ByteArray>>): ShippedClasses {
        val out = AuditCollector()
        val names = LinkedHashSet<String>()
        val sites = ArrayList<CallSite>()
        var generated = 0
        var own = 0
        for ((where, bytes) in classes) {
            try {
                val file = ClassFile.parse(where, bytes)
                names += file.name
                if (GENERATED.matches(file.name)) generated++ else own++
                sites += ConstantCallCheck.check(listOf(file), DiagnosticsCalls.CALLS)
            } catch (e: Exception) {
                out.violation(
                    rule = "guards.unreadable-class",
                    what = "$where cannot be read as a class file (${e.message}).",
                    why = "A class the check cannot read is a class whose diagnostics calls nobody checked.",
                    fix = "Build again from a clean state (./gradlew clean). If the class comes from a tool, find out what writes it.",
                    spec = SPEC,
                )
            }
        }
        out.fact("compiled classes of the variant: $own (and $generated generated R classes)")
        if (own == 0) {
            out.violation(
                rule = "guards.no-classes",
                what = "The variant has no compiled class of its own, so the diagnostics check read nothing.",
                why = "An app always has code (its activity). An empty class list means the check looked in the wrong " +
                    "place, and a check that reads nothing passes whatever the code does.",
                fix = "Do not redirect or empty the variant's class output. Build again from a clean state (./gradlew clean).",
                spec = SPEC,
            )
        }
        out.fact("DiagLog / DiagnosticsEvent.define call sites: ${sites.size}")
        for (site in sites) {
            val problem = site.problem
            if (problem == null) {
                out.fact("  ${site.where}: ${site.constants}")
            } else {
                out.violation(
                    rule = "guards.diagnostics-constants",
                    what = "${site.where}: $problem.",
                    why = "${DiagnosticsCalls.RULE}. A computed text could carry a child's words, a name or a file " +
                        "path into the diagnostics log, which a parent may copy out of the app.",
                    fix = "Pass a string literal or a const val as the tag, the message and the event code. Put what " +
                        "varies into a typed field of the event, never into its text.",
                    spec = SPEC,
                )
            }
        }
        return ShippedClasses(names, out.result())
    }

    /**
     * The activities that [manifest] (the variant's merged manifest) starts the app with: every activity with a `MAIN`
     * intent filter, and the target of such an alias. Each must be among [classNames], the classes [readClasses] read.
     */
    fun auditLaunchers(manifest: ManifestModel, classNames: Set<String>): AuditResult {
        val out = AuditCollector()
        val launchers = manifest.components
            .filter { it.kind == ComponentKind.ACTIVITY || it.kind == ComponentKind.ACTIVITY_ALIAS }
            .filter { component -> component.intentFilters.any { SecurityPolicy.ACTION_MAIN in it.actions } }
            .map { if (it.kind == ComponentKind.ACTIVITY_ALIAS) it.targetActivity ?: it.name else it.name }
            .distinct()
        if (launchers.isEmpty()) {
            out.violation(
                rule = "guards.launcher-activity",
                what = "The merged manifest has no activity with a MAIN intent filter.",
                why = "The check knows that it read the app's classes by finding the app's entry activity among them. " +
                    "Without one there is nothing to find.",
                fix = "Keep the template's entry activity (MAIN + LAUNCHER) in src/main/AndroidManifest.xml.",
                spec = SPEC,
            )
        }
        for (launcher in launchers) {
            if (launcher.replace('.', '/') in classNames) {
                out.fact("entry activity, among the classes read: $launcher")
            } else {
                out.violation(
                    rule = "guards.launcher-activity",
                    what = "The app's entry activity $launcher is not among the ${classNames.size} classes this check read.",
                    why = "The classes that were checked are then not the classes that ship: the check was pointed " +
                        "somewhere else, or the activity does not exist. Either way the app's own code went unchecked.",
                    fix = "Do not redirect the inputs of catdadGuardCheck. Make sure the manifest names the app's real " +
                        "activity class, and build again from a clean state (./gradlew clean).",
                    spec = SPEC,
                )
            }
        }
        return out.result()
    }

    /** [guardTests]: every `AppGuardsTest.kt` under the module's `src/test`, as (path, text). */
    fun auditGuardTests(guardTests: List<Pair<String, String>>): AuditResult {
        val out = AuditCollector()
        val complete = guardTests.filter { (_, text) -> REQUIRED_GUARD_CALLS.all { it in code(text) } }
        for ((path, _) in guardTests) out.fact("guard test: $path" + if (complete.any { it.first == path }) "" else " (incomplete)")
        if (complete.isEmpty()) {
            out.violation(
                rule = "guards.app-guards-test",
                what = if (guardTests.isEmpty()) {
                    "The app has no src/test/**/$GUARD_TEST_NAME."
                } else {
                    "${guardTests.joinToString { it.first }} does not call ${REQUIRED_GUARD_CALLS.joinToString(" and ") { "$it…)" }}."
                },
                why = "Every app checks its own parent sections: windows only through the secure wrappers (FLAG_SECURE), and " +
                    "no way out of the app that is not behind the PIN; and its other classes: no window or text field but " +
                    "the kit's. Without the test nothing looks at them.",
                fix = "Copy templates/app/src/test/kotlin/$GUARD_TEST_NAME to src/test/kotlin/<the app's package path>/ and " +
                    "change only its package line (${SecurityReport.DOCS} §6).",
                spec = SPEC,
            )
        }
        return out.result()
    }

    /** The source without comments and string literals: a call in a comment is no call. */
    private fun code(text: String): String = text
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), " ")
        .replace(Regex("""//[^\n]*"""), " ")
        .replace(Regex(""""(\\.|[^"\\\n])*""""), "\"\"")
}
