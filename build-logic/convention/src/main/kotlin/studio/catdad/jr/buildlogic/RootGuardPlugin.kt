package studio.catdad.jr.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.build.event.BuildEventsListenerRegistry
import java.io.File
import javax.inject.Inject

/**
 * `catdad.root` — the module guard (WP-C01 review H3, 00-shared-platform §3 "every module applies the security
 * convention plugin"). Applied to the root project only.
 *
 * Every project that applies an Android plugin (application, library, test, dynamic-feature, KMP library) or a
 * JVM / Kotlin plugin that produces a jar must also apply `catdad.security` (directly or through a
 * `catdad.*` convention plugin). A module that does not is never audited, and its jars and manifests reach the
 * app unchecked, so configuration stops. Exempt: the root project (it has no code) and the included
 * `build-logic` build (a separate build, not a subproject).
 *
 * `catdad.security` in turn refuses to run when the root project does not apply this plugin, so the guard
 * cannot be dropped without the build noticing.
 *
 * The guard runs when all projects are evaluated and again when the task graph is ready, so a plugin applied
 * late (in `afterEvaluate`, in a `projectsEvaluated` hook) is still seen (WP-C01 re-review N4). Included builds
 * other than `build-logic`, and a `buildSrc` directory, are refused: their code would reach the build without
 * the dependency verification and checks of the root build. The plugin also registers [SecurityLedger].
 */
abstract class RootGuardPlugin @Inject constructor(private val registry: BuildEventsListenerRegistry) : Plugin<Project> {

    override fun apply(project: Project) {
        if (project !== project.rootProject) {
            throw GradleException("$ID must be applied to the root project only, not to ${project.path}.")
        }
        refuseOtherBuilds(project)
        SecurityLedger.register(project, registry)
        val gradle = project.gradle
        gradle.projectsEvaluated { project.subprojects.forEach(::guard) }
        gradle.taskGraph.whenReady { project.subprojects.forEach(::guard) }
    }

    private fun refuseOtherBuilds(project: Project) {
        val problems = ArrayList<String>()
        val buildSrc = File(project.rootDir, "buildSrc")
        if (buildSrc.exists()) problems += "a buildSrc directory exists ($buildSrc)"
        val buildLogicDir = File(project.rootDir, BUILD_LOGIC).canonicalFile
        val others = project.gradle.includedBuilds
            .filterNot { it.name == BUILD_LOGIC && it.projectDir.canonicalFile == buildLogicDir }
            .map { "${it.name} (${it.projectDir})" }
        if (others.isNotEmpty()) problems += "included build(s) other than $BUILD_LOGIC: $others"
        if (problems.isEmpty()) return
        throw GradleException(
            "CatDad Jr build stopped: ${problems.joinToString("; ")}. Build logic lives in $BUILD_LOGIC only; other " +
                "builds would bring code and plugins that the CatDad Jr checks never see (00-shared-platform §3, §9.6).\n" +
                "Fix: move the code into build-logic/ or a module that applies catdad.security, and remove the directory " +
                "or includeBuild(...).",
        )
    }

    private fun guard(module: Project) {
        val codePlugins = GUARDED_PLUGINS.filter { module.pluginManager.hasPlugin(it) }
        if (codePlugins.isEmpty()) return
        if (module.pluginManager.hasPlugin(SECURITY_ID)) return
        throw GradleException(
            "CatDad Jr build stopped: ${module.path} applies ${codePlugins.joinToString()} but not $SECURITY_ID, so " +
                "nothing audits its manifest, dependencies or jars (00-shared-platform §3, §9.6; WP-C01 review H3).\n" +
                "Fix: apply the matching CatDad convention plugin (alias(libs.plugins.catdad.android.application), " +
                "catdad.android.library, catdad.jvm.library), or alias(libs.plugins.catdad.security) directly.\n" +
                "Never weaken a security check to make a build pass (SUBAGENT-BRIEFING §1.10).",
        )
    }

    internal companion object {
        const val ID = "catdad.root"
        const val SECURITY_ID = "catdad.security"
        const val BUILD_LOGIC = "build-logic"

        /** Plugin ids that make a project produce code or packages. `java-base` alone does not (AGP applies it). */
        val GUARDED_PLUGINS = listOf(
            "com.android.application",
            "com.android.library",
            "com.android.test",
            "com.android.dynamic-feature",
            "com.android.asset-pack",
            "com.android.asset-pack-bundle",
            "com.android.ai-pack",
            "com.android.fused-library",
            "com.android.privacy-sandbox-sdk",
            "com.android.kotlin.multiplatform.library",
            // AGP's internal ids, which the public ones apply; a module could apply them directly.
            "com.android.internal.application",
            "com.android.internal.library",
            "com.android.internal.test",
            "com.android.internal.dynamic-feature",
            "com.android.internal.asset-pack",
            "com.android.internal.asset-pack-bundle",
            "com.android.internal.ai-pack",
            "com.android.internal.fused-library",
            "com.android.internal.kotlin.multiplatform.library",
            "java",
            "java-library",
            "application",
            "org.jetbrains.kotlin.jvm",
            "org.jetbrains.kotlin.multiplatform",
        )
    }
}
