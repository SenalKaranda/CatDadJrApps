package studio.catdad.jr.buildlogic

import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.Lint
import com.android.build.api.variant.AndroidComponents
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.ApplicationVariant
import com.android.build.api.variant.DynamicFeatureAndroidComponentsExtension
import com.android.build.api.variant.GeneratesApk
import com.android.build.api.variant.CanMinifyAndroidResources
import com.android.build.api.variant.CanMinifyCode
import com.android.build.api.variant.CanProduceConsumerProguardFiles
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import com.android.build.api.variant.ScopedArtifacts
import com.android.build.api.variant.Variant
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedArtifactResult
import org.gradle.api.artifacts.type.ArtifactTypeDefinition
import org.gradle.api.execution.TaskExecutionGraph
import org.gradle.api.internal.TaskInternal
import org.gradle.api.plugins.JavaPlugin
import org.gradle.api.tasks.TaskProvider
import org.gradle.language.base.plugins.LifecycleBasePlugin
import studio.catdad.jr.buildlogic.security.ClasspathArtifact
import studio.catdad.jr.buildlogic.security.GuardAuditor
import studio.catdad.jr.buildlogic.security.LintPolicy
import studio.catdad.jr.buildlogic.security.SecurityPolicy
import java.io.File

/**
 * `catdad.security` — the build-failing security checks of 00-shared-platform §9.6.
 *
 * Applied automatically by `catdad.android.application`, `catdad.android.library` and
 * `catdad.jvm.library` (00 §3: "every module applies the security convention plugin").
 *
 * Applied automatically by the convention plugins; a module without one applies it directly. The root
 * project's `catdad.root` ([RootGuardPlugin]) makes sure that no code module goes without it.
 *
 * Tasks per module:
 *  - `catdadSecurityCheck<Variant>` — see [CatdadSecurityCheckTask]. For Android modules it sits in the
 *    manifest pipeline, so every packaging task depends on it. It cannot be disabled or excluded.
 *  - `catdadPackageCheck<Variant>Apk` / `...Bundle` (app modules) — see [CatdadPackageCheckTask]: the
 *    compiled manifest of the final APK / AAB. `assemble<Variant>` / `bundle<Variant>` depend on them.
 *  - `catdadGuardCheck<Variant>` (app modules) — see [CatdadGuardCheckTask]: the diagnostics-constants check on the
 *    variant's compiled classes, and that the app has its guard test. `catdadSecurityCheck` and packaging depend on it.
 *  - `catdadR8Check<Variant>` (minified app and library variants) — see [CatdadR8CheckTask]: every rule R8
 *    used. It finalizes `minify<Variant>WithR8`, and packaging depends on it.
 *  - `catdadSecurityCheck` — all variants; `check` depends on it.
 *  - `catdadSecurityReport` — all variants, then prints the reports.
 *
 * The only way to relax a rule is the per-module `catdadSecurity { }` allowlist ([CatdadSecurityExtension]).
 */
class SecurityConventionPlugin : Plugin<Project> {

    override fun apply(project: Project) {
        requireRootGuard(project)
        val extension = project.extensions.create(EXTENSION_NAME, CatdadSecurityExtension::class.java)
        val buildDirectory = project.layout.buildDirectory
        val modulePath = project.path

        val checkAll = project.tasks.register(CHECK_TASK) {
            group = LifecycleBasePlugin.VERIFICATION_GROUP
            description = "Runs the CatDad Jr security checks (00-shared-platform §9.6) for every variant."
        }
        val report = project.tasks.register(REPORT_TASK, CatdadSecurityReportTask::class.java) {
            group = LifecycleBasePlugin.VERIFICATION_GROUP
            description = "Runs the CatDad Jr security checks for every variant and prints the reports."
            projectPath.set(modulePath)
            combinedReport.set(buildDirectory.file("$REPORT_DIR/security-report.txt"))
            outputs.upToDateWhen { false }
        }
        project.plugins.withType(LifecycleBasePlugin::class.java).configureEach {
            project.tasks.named(LifecycleBasePlugin.CHECK_TASK_NAME) { dependsOn(checkAll) }
        }

        val guarded = Guarded()
        fun register(check: TaskProvider<CatdadSecurityCheckTask>, reportName: String) {
            guarded.checks += check
            // The path is computed again here (not read from the task) so the ledger holds no task output provider.
            val reportPath = project.layout.buildDirectory.file("$REPORT_DIR/$reportName.txt")
            SecurityLedger.guard(project, taskPath(project, check.name), reportPath.map { listOf(it.asFile.path) })
            checkAll.configure { dependsOn(check) }
            report.configure { variantReports.from(check.flatMap { it.reportFile }) }
        }
        project.gradle.taskGraph.whenReady { guardChecksNotSkipped(project, this, guarded) }

        withAndroidPlugin(project, "application") {
            val baseRules = registerBaseRules(project)
            val components = project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java)
            configureSecurityLint(project)
            components.finalizeDsl { android ->
                guardSecurityLint(project, android.lint)
                guardAaptParameters(project, android.androidResources.additionalParameters)
            }
            components.onVariants(components.selector().all()) { variant ->
                // 00 §9.3: Log.v/d/i stripping. Added here so that a module cannot forget or drop it.
                variant.proguardFiles.add(baseRules.flatMap { it.outputFile })
                register(registerAndroidCheck(project, extension, variant, CatdadSecurityCheckTask.KIND_APPLICATION, baseRules), variant.name)
                registerPackageChecks(project, extension, components, variant, guarded, report)
                registerGuardCheck(project, variant, guarded, checkAll, report)
                registerR8Check(project, variant, CatdadSecurityCheckTask.KIND_APPLICATION, guarded, report)
                if (!variant.debuggable) guarded.lintVariants += variant.name
            }
        }
        withAndroidPlugin(project, "library") {
            val components = project.extensions.getByType(LibraryAndroidComponentsExtension::class.java)
            configureSecurityLint(project)
            components.finalizeDsl { android -> guardSecurityLint(project, android.lint) }
            components.onVariants(components.selector().all()) { variant ->
                register(registerAndroidCheck(project, extension, variant, CatdadSecurityCheckTask.KIND_LIBRARY, baseRules = null), variant.name)
                registerR8Check(project, variant, CatdadSecurityCheckTask.KIND_LIBRARY, guarded, report)
                if (!variant.debuggable) guarded.lintVariants += variant.name
            }
        }
        // Dynamic features ship inside the app's AAB (WP-C01 review H3): same merged-manifest check as a
        // library, and the app's bundle check audits their compiled manifests in the AAB.
        withAndroidPlugin(project, "dynamic-feature") {
            val components = project.extensions.getByType(DynamicFeatureAndroidComponentsExtension::class.java)
            configureSecurityLint(project)
            components.finalizeDsl { android ->
                guardSecurityLint(project, android.lint)
                guardAaptParameters(project, android.androidResources.additionalParameters)
            }
            components.onVariants(components.selector().all()) { variant ->
                register(registerAndroidCheck(project, extension, variant, CatdadSecurityCheckTask.KIND_FEATURE, baseRules = null), variant.name)
                if (!variant.debuggable) guarded.lintVariants += variant.name
            }
        }
        // com.android.test modules build instrumentation APKs (macrobenchmarks, baseline profiles) that are
        // never shipped or installed outside a test run; the app they test is audited. They apply the plugin
        // so that the module guard (catdad.root) holds for every Android module, and get no check.
        withAndroidPlugin(project, "test") {
            project.logger.info("catdad.security: ${project.path} is a com.android.test module; it never ships, so it has no security check.")
        }
        // Module types without a CatDad Jr check yet (WP-C01 re-review N4): refused instead of passing unaudited.
        for (unsupported in UNSUPPORTED_PLUGINS) {
            project.pluginManager.withPlugin(unsupported) {
                throw GradleException(
                    "CatDad Jr build stopped: ${project.path} applies ${unsupported.replace(".internal.", ".")}, which catdad.security cannot audit " +
                        "yet (00-shared-platform §3, §9.6). Asset packs, AI packs, fused libraries, SDK bundles and Kotlin " +
                        "Multiplatform modules can carry code and manifests into the app.\n" +
                        "Fix: use an Android library or app module, or extend catdad.security for this module type " +
                        "first (with the security review, briefing §5).",
                )
            }
        }
        // AGP does not apply the `java` plugin, so this branch is for pure-JVM modules only.
        project.plugins.withType(JavaPlugin::class.java).configureEach {
            register(registerJvmCheck(project, extension), "jvm")
        }
    }

    /**
     * Runs [action] once when `com.android.<type>` or AGP's internal plugin behind it
     * (`com.android.internal.<type>`, which the public one applies) is applied: a module that applies the
     * internal id directly must not escape the checks (WP-C01 fix pass 3).
     */
    private fun withAndroidPlugin(project: Project, type: String, action: () -> Unit) {
        var done = false
        for (id in listOf("com.android.$type", "com.android.internal.$type")) {
            project.pluginManager.withPlugin(id) {
                if (!done) {
                    done = true
                    action()
                }
            }
        }
    }

    /** The tasks the skip guard protects, collected while variants are configured. */
    private class Guarded {
        val checks = ArrayList<TaskProvider<out UnskippableSecurityTask>>()

        /** Non-debuggable variants whose lint tasks (lintVital*, lint*) must not be excluded or disabled. */
        val lintVariants = LinkedHashSet<String>()

        /**
         * Task name -> the checks that must be in the graph with it: the tasks that write or ship a package (or run
         * R8) and the checks that audit what they wrote or read (WP-C01 fix pass 3, finding 2; WP-C01-fix2). Judged
         * by name in the graph, so removing a finalizer or a dependency in a build script does not help.
         */
        val packageGates = LinkedHashMap<String, MutableList<Gate>>()

        fun gate(task: String, check: String, after: Boolean, why: String = "every package must be audited") {
            packageGates.getOrPut(task) { ArrayList() } += Gate(check, after, why)
        }
    }

    /** [check] must be in the graph with the gated task, and run after it ([after]) or before it. */
    private class Gate(val check: String, val after: Boolean, val why: String)

    /** The root project must apply `catdad.root`, which makes every module apply this plugin (WP-C01 review H3). */
    private fun requireRootGuard(project: Project) {
        if (project === project.rootProject) return
        if (!project.rootProject.pluginManager.hasPlugin(RootGuardPlugin.ID)) {
            throw GradleException(
                "CatDad Jr build stopped: the root project does not apply ${RootGuardPlugin.ID}, so modules without " +
                    "catdad.security would not be noticed (00-shared-platform §9.6).\n" +
                    "Fix: add alias(libs.plugins.catdad.root) to the plugins { } block of the root build.gradle.kts.",
            )
        }
    }

    /** aapt2 parameters change the package after the audit (`--debug-mode` makes a release debuggable): none are allowed. */
    private fun guardAaptParameters(project: Project, parameters: List<String>) {
        if (parameters.isEmpty()) return
        throw GradleException(
            "CatDad Jr security check FAILED for ${project.path}: android.androidResources.additionalParameters is " +
                "set: $parameters (00-shared-platform §9.6(6)).\n" +
                "aapt2 parameters change the APK after the merged-manifest audit: --debug-mode makes a release " +
                "debuggable, --rename-manifest-package / -R / --non-final-ids / --allow-reserved-package-id change what " +
                "ships. No CatDad Jr module needs any, so none are allowed.\n" +
                "Fix: remove additionalParameters from the module's build file.\n" +
                "Never weaken a security check to make a build pass (${SecurityPolicy.BRIEFING} §1.10).",
        )
    }

    /**
     * A check that is excluded with `-x` does not run, but the copy of the manifest that it verified in
     * an earlier build is still there, and packaging would use it without any audit of what changed
     * since. So a build stops when a scheduled task needs a check that is not part of the build.
     * (`enabled = false` and `onlyIf` are refused by [UnskippableSecurityTask] itself.)
     *
     * The same holds for the lint tasks of non-debuggable variants (`lintVital*`, `lint*`; WP-C01 review L1):
     * excluding or disabling one while a scheduled task needs it fails the build.
     */
    private fun guardChecksNotSkipped(project: Project, graph: TaskExecutionGraph, guarded: Guarded) {
        val order = graph.allTasks
        val scheduled = order.filter { it.project === project }
        if (scheduled.isEmpty()) return
        val position = order.withIndex().associate { (index, task) -> task to index }
        val excludedChecks = guarded.checks.map { it.get() }.filterNot { graph.hasTask(it) }.toSet()
        // Every reason for every task, in graph order (a check can be both needed and a finalizer).
        val problems = LinkedHashSet<Pair<String, String>>()
        for (task in scheduled) {
            for (gate in guarded.packageGates[task.name].orEmpty()) {
                val check = project.tasks.findByName(gate.check)
                when {
                    check == null || !graph.hasTask(check) -> problems += (taskPath(project, gate.check) to
                        "is not part of the build, but ${task.path} is (${gate.why})")
                    gate.after && position.getValue(check) < position.getValue(task) ->
                        problems += (check.path to "runs before ${task.path}, but must audit what it wrote")
                    !gate.after && position.getValue(check) > position.getValue(task) ->
                        problems += (check.path to "runs after ${task.path}, but must run before it")
                }
            }
            if (isReleaseLintTask(task.name, guarded.lintVariants) && !task.enabled) {
                problems += (task.path to "is disabled (enabled = false), but it is part of the build")
            }
            // Exactly the task's own action (WP-C01 re-review N1): anything added through Gradle's internal API
            // could stop or replace the audit.
            if (task is UnskippableSecurityTask) {
                val actions = (task as TaskInternal).taskActions.size
                if (actions != 1) problems += (task.path to "has $actions actions instead of its own one")
            }
            for (needed in task.taskDependencies.getDependencies(task)) {
                if (needed.project !== project) continue
                val skipped = needed in excludedChecks || (isReleaseLintTask(needed.name, guarded.lintVariants) && !graph.hasTask(needed))
                if (skipped) problems += (needed.path to "is excluded, but ${task.path} needs its result")
            }
            for (finalizer in task.finalizedBy.getDependencies(task)) {
                if (finalizer in excludedChecks) problems += (finalizer.path to "is excluded, but ${task.path} is finalized by it")
            }
        }
        if (problems.isNotEmpty()) {
            throw GradleException(
                "CatDad Jr security check FAILED for ${project.path}: a security check was excluded from the build (-x) or disabled " +
                    "(CatDad checks, and the lint tasks of non-debuggable variants).\n" +
                    problems.joinToString("\n") { (check, why) -> "  - $check $why." } + "\n" +
                    "A check that does not run would let packaging reuse the manifest that an earlier build verified, " +
                    "without auditing what changed since, and a skipped lintVital task ships code that the fatal " +
                    "security lints never saw (00-shared-platform §9.6).\n" +
                    "Fix: remove -x / --exclude-task for these tasks. Fix the finding itself, or declare an exception " +
                    "that a spec allows in catdadSecurity { } (docs/build/README.md).\n" +
                    "Never weaken a security check to make a build pass (${SecurityPolicy.BRIEFING} §1.10).",
            )
        }
    }

    /** `lintVitalRelease`, `lintVitalAnalyzeRelease`, `lintReportRelease`, … for a non-debuggable variant. */
    private fun isReleaseLintTask(name: String, variants: Set<String>): Boolean {
        if (!name.startsWith("lint")) return false
        return variants.any { variant ->
            val suffix = variant.replaceFirstChar { it.uppercaseChar() }
            name.endsWith(suffix) && name.removeSuffix(suffix).let { it == "lint" || it.startsWith("lintVital") || it.startsWith("lintAnalyze") || it.startsWith("lintReport") || it.startsWith("lintFix") }
        }
    }

    /**
     * 00 §9.6 check 5: security lints fail the build. They are `fatal`, so they also fail
     * `lintVital<Variant>`, which is part of every release build. `UnknownIssueId` is fatal too: a
     * typo or a check that a lint update removed breaks the build instead of silently checking nothing.
     */
    private fun configureSecurityLint(project: Project) {
        val lint = project.extensions.getByType(CommonExtension::class.java).lint
        lint.abortOnError = true
        lint.checkReleaseBuilds = true
        lint.fatal += LintPolicy.requiredFatal
        lint.disable += LintPolicy.NETWORK_LINT_IDS
    }

    /** Runs after the module's build file: the module must not have undone [configureSecurityLint]. */
    private fun guardSecurityLint(project: Project, lint: Lint) {
        val rootDir = project.rootDir
        val lintXmlFiles = (
            listOfNotNull(lint.lintConfig) +
                generateSequence(project.projectDir) { it.parentFile }
                    .takeWhile { it.startsWith(rootDir) }
                    .map { File(it, "lint.xml") }
            ).filter { it.isFile }.distinct()
        val problems = LintPolicy.weakenings(
            LintPolicy.Settings(
                abortOnError = lint.abortOnError,
                checkReleaseBuilds = lint.checkReleaseBuilds,
                checkOnly = lint.checkOnly.toSet(),
                fatal = lint.fatal.toSet(),
                weakerSets = linkedMapOf(
                    "disable" to lint.disable.toSet(),
                    // Deprecated synonym of `disable`; still a way to switch a check off.
                    "ignore" to @Suppress("DEPRECATION") lint.ignore.toSet(),
                    "informational" to lint.informational.toSet(),
                    "warning" to lint.warning.toSet(),
                    "error" to lint.error.toSet(),
                ),
                baseline = lint.baseline,
                lintXmlFiles = lintXmlFiles,
            ),
        )
        if (problems.isNotEmpty()) {
            throw GradleException(
                "CatDad Jr security check FAILED for ${project.path}: the lint configuration weakens the security " +
                    "lints (00-shared-platform §9.6 check 5).\n" +
                    problems.joinToString("\n") { "  - $it" } + "\n" +
                    "Fix: remove these settings from the module. Fix the finding itself; if it is a false positive, " +
                    "suppress that one occurrence in the code with a comment that says why (docs/build/README.md).\n" +
                    "Never weaken a security check to make a build pass (${SecurityPolicy.BRIEFING} §1.10).",
            )
        }
    }

    private fun registerBaseRules(project: Project): TaskProvider<WriteR8BaseRulesTask> {
        val resource = requireNotNull(SecurityConventionPlugin::class.java.getResource(BASE_RULES_RESOURCE)) {
            "build-logic is missing $BASE_RULES_RESOURCE"
        }
        val text = resource.readText()
        val target = project.layout.buildDirectory.file("generated/catdad/r8/${CatdadSecurityCheckTask.BASE_RULES_FILE}")
        return project.tasks.register("writeCatdadR8BaseRules", WriteR8BaseRulesTask::class.java) {
            description = "Writes the CatDad base R8 rules (Log stripping, 00-shared-platform §9.3)."
            rules.set(text)
            outputFile.set(target)
        }
    }

    private fun registerAndroidCheck(
        project: Project,
        extension: CatdadSecurityExtension,
        variant: Variant,
        kind: String,
        baseRules: TaskProvider<WriteR8BaseRulesTask>?,
    ): TaskProvider<CatdadSecurityCheckTask> {
        val variantLabel = variant.name
        val runtimeClasspath = variant.runtimeConfiguration
        val modulePath = project.path
        val moduleDir = project.projectDir
        val rootDir = project.rootDir
        val isDebuggable = variant.debuggable
        val catalogTargetSdk = catalogTargetSdk(project)
        val dependencyResources = runtimeClasspath.incoming.artifactView {
            attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, ANDROID_RES_ARTIFACT_TYPE) }
        }.files
        // The consumer R8 rules of every library and module on the runtime classpath, as R8 reads them (WP-C01-fix2):
        // the same artifact type and configuration as AGP's R8 task (ProguardConfigurableTask: RUNTIME_CLASSPATH,
        // ALL, FILTERED_PROGUARD_RULES; checked with AGP 9.5.3).
        val libraryRules = runtimeClasspath.incoming.artifactView {
            attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, FILTERED_PROGUARD_RULES_ARTIFACT_TYPE) }
        }.artifacts
        val check = project.tasks.register(
            "$CHECK_TASK${variantLabel.replaceFirstChar { it.uppercaseChar() }}",
            CatdadSecurityCheckTask::class.java,
        ) {
            group = LifecycleBasePlugin.VERIFICATION_GROUP
            description = "CatDad Jr security checks for the $variantLabel variant (00-shared-platform §9.6)."
            projectPath.set(modulePath)
            variantName.set(variantLabel)
            moduleKind.set(kind)
            debuggable.set(isDebuggable)
            targetSdk.set(catalogTargetSdk)
            buildType.set(variant.buildType)
            minifyEnabled.set((variant as? CanMinifyCode)?.isMinifyEnabled)
            shrinkResources.set((variant as? CanMinifyAndroidResources)?.shrinkResources)
            variant.sources.res?.let { res -> resourceDirectories.from(res.all) }
            dependencyResourceDirectories.from(dependencyResources)
            variantRuleFiles.set(variant.proguardFiles.map { files -> files.map { it.asFile.name } })
            // Audit the content of every rule file of the variant, including those under build/ (AGP's default
            // rules, generated files; WP-C01 review L3), and of the base rules.
            proguardFiles.from(variant.proguardFiles)
            // AGP's default rule files come out of extractProguardFiles, but variant.proguardFiles does not
            // carry that task dependency.
            dependsOn(project.tasks.named { it == EXTRACT_PROGUARD_FILES_TASK })
            if (baseRules != null) proguardFiles.from(baseRules.flatMap { it.outputFile })
            libraryRuleArtifacts.addAll(libraryRules.resolvedArtifacts.map { set -> set.map { describe(it, moduleDir, rootDir) } })
            libraryRuleFiles.from(libraryRules.artifactFiles)
            (variant as? CanProduceConsumerProguardFiles)?.let { consumerRuleFiles.from(it.consumerProguardFiles) }
            variant.sources.keepRules?.let { keepRuleDirectories.from(it.all) }
            rootComponent.set(runtimeClasspath.incoming.resolutionResult.rootComponent)
            wireClasspathArtifacts(this, runtimeClasspath, listOf(ARTIFACT_TYPE_JAR, ARTIFACT_TYPE_AAR), moduleDir, rootDir)
            if (variant is GeneratesApk) aaptAdditionalParameters.set(variant.androidResources.aaptAdditionalParameters)
            moduleDirectory.set(project.layout.projectDirectory)
            variant.sources.java?.let { suppressionSourceDirectories.from(it.all) }
            variant.sources.kotlin?.let { suppressionSourceDirectories.from(it.all) }
            variant.sources.res?.let { suppressionSourceDirectories.from(it.all) }
            manifestSources.from(variant.sources.manifests.all)
            wireAllowlist(this, extension, isDebuggable)
            reportFile.set(project.layout.buildDirectory.file("$REPORT_DIR/$variantLabel.txt"))
            lockInputs(this)
        }
        // Pass-through transform: packaging consumes the verified copy, so it cannot run without the audit.
        variant.artifacts.use(check)
            .wiredWithFiles(CatdadSecurityCheckTask::mergedManifest, CatdadSecurityCheckTask::verifiedManifest)
            .toTransform(SingleArtifact.MERGED_MANIFEST)
        return check
    }

    private fun registerJvmCheck(project: Project, extension: CatdadSecurityExtension): TaskProvider<CatdadSecurityCheckTask> {
        val runtimeClasspath = project.configurations.named(JavaPlugin.RUNTIME_CLASSPATH_CONFIGURATION_NAME)
        val modulePath = project.path
        val moduleDir = project.projectDir
        val rootDir = project.rootDir
        val check = project.tasks.register("${CHECK_TASK}Jvm", CatdadSecurityCheckTask::class.java) {
            group = LifecycleBasePlugin.VERIFICATION_GROUP
            description = "CatDad Jr dependency deny-list for this JVM module (00-shared-platform §9.6 check 3)."
            projectPath.set(modulePath)
            variantName.set("jvm")
            moduleKind.set(CatdadSecurityCheckTask.KIND_JVM)
            debuggable.set(false)
            rootComponent.set(runtimeClasspath.flatMap { it.incoming.resolutionResult.rootComponent })
            wireClasspathArtifacts(this, runtimeClasspath.get(), listOf(ARTIFACT_TYPE_JAR), moduleDir, rootDir)
            moduleDirectory.set(project.layout.projectDirectory)
            wireAllowlist(this, extension, false)
            reportFile.set(project.layout.buildDirectory.file("$REPORT_DIR/jvm.txt"))
            lockInputs(this)
        }
        // The jar is what other modules consume: it must not exist without the audit.
        project.tasks.named(JavaPlugin.JAR_TASK_NAME) { dependsOn(check) }
        return check
    }

    private fun wireAllowlist(task: CatdadSecurityCheckTask, extension: CatdadSecurityExtension, includeDebuggableEntries: Boolean) {
        for (list in extension.all) {
            val prefix = list.name + ":"
            task.allowlist.putAll(list.entries.map { entries -> entries.mapKeys { prefix + it.key } })
            if (includeDebuggableEntries) {
                task.allowlist.putAll(list.debuggableEntries.map { entries -> entries.mapKeys { prefix + it.key } })
            }
        }
    }

    /**
     * The resolved artifacts of [configuration] (WP-C01 review H3, M2): every jar, AAR classes jar and AAR
     * the variant will compile into the app, including `files()` jars of other modules.
     */
    private fun wireClasspathArtifacts(
        task: CatdadSecurityCheckTask,
        configuration: Configuration,
        artifactTypes: List<String>,
        moduleDir: File,
        rootDir: File,
    ) {
        for (type in artifactTypes) {
            val artifacts = configuration.incoming.artifactView {
                attributes { attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, type) }
            }.artifacts
            task.classpathArtifacts.addAll(artifacts.resolvedArtifacts.map { set -> set.map { describe(it, moduleDir, rootDir) } })
            task.classpathArtifactFiles.from(artifacts.artifactFiles)
        }
    }

    /**
     * The level every manifest that ships must target (`manifest.target-sdk`): `android-targetSdk` of the version
     * catalog, the one place where it is pinned (00 §2). Read here, never from the module's own `targetSdk`,
     * which is what the check is about.
     */
    private fun catalogTargetSdk(project: Project): Int = project.libs.intVersion("android-targetSdk")

    /** The task inputs that decide which rules apply cannot be changed after the plugin set them. */
    private fun lockInputs(task: CatdadSecurityCheckTask) {
        listOf(task.projectPath, task.variantName, task.moduleKind, task.debuggable, task.buildType, task.minifyEnabled, task.shrinkResources)
            .forEach { it.disallowChanges() }
        task.targetSdk.disallowChanges()
        // The R8 rule inputs (WP-C01-fix2): a script must not empty them to hide a rule.
        task.variantRuleFiles.disallowChanges()
        task.libraryRuleArtifacts.disallowChanges()
        listOf(task.proguardFiles, task.libraryRuleFiles, task.consumerRuleFiles, task.keepRuleDirectories).forEach { it.disallowChanges() }
        // The allowlist only comes from catdadSecurity { } (validated there and again when the task runs).
        task.allowlist.disallowChanges()
    }

    /** The package-check counterpart of [registerAndroidCheck]: the final APK and AAB of an app variant. */
    private fun registerPackageChecks(
        project: Project,
        extension: CatdadSecurityExtension,
        components: AndroidComponents,
        variant: ApplicationVariant,
        guarded: Guarded,
        report: TaskProvider<CatdadSecurityReportTask>,
    ) {
        val variantLabel = variant.name
        val capitalized = variantLabel.replaceFirstChar { it.uppercaseChar() }
        val modulePath = project.path
        val isDebuggable = variant.debuggable
        val catalogTargetSdk = catalogTargetSdk(project)
        val aapt2Executable = components.sdkComponents.aapt2.flatMap { it.executable }
        // What packaging reads besides the public artifacts (WP-C01 fix pass 4); looked up once per variant.
        val dexDirectories = AgpInternals.dexDirectories(variant.artifacts)
        val javaResources = AgpInternals.mergedJavaResources(variant.artifacts)
        fun register(kind: String, configure: CatdadPackageCheckTask.() -> Unit): TaskProvider<CatdadPackageCheckTask> =
            project.tasks.register("$PACKAGE_CHECK_TASK$capitalized$kind", CatdadPackageCheckTask::class.java) {
                group = LifecycleBasePlugin.VERIFICATION_GROUP
                description = "CatDad Jr release package check of the final $kind of the $variantLabel variant (00-shared-platform §9.6(6))."
                projectPath.set(modulePath)
                variantName.set(variantLabel)
                debuggable.set(isDebuggable)
                targetSdk.set(catalogTargetSdk)
                aapt2.set(aapt2Executable)
                nativeLibraries.set(extension.nativeLibraries)
                for (list in extension.all) {
                    val prefix = list.name + ":"
                    allowlist.putAll(list.entries.map { entries -> entries.mapKeys { prefix + it.key } })
                    if (isDebuggable) allowlist.putAll(list.debuggableEntries.map { entries -> entries.mapKeys { prefix + it.key } })
                }
                reportFile.set(project.layout.buildDirectory.file("$REPORT_DIR/$variantLabel-${kind.lowercase()}.txt"))
                dexOutputs.from(dexDirectories)
                mergedJavaResources.from(javaResources)
                configure()
                listOf(projectPath, variantName, debuggable).forEach { it.disallowChanges() }
                targetSdk.disallowChanges()
                // A script must not swap the audited files for a decoy (WP-C01 fix pass 4).
                listOf(dexOutputs, mergedJavaResources, derivedOutputs).forEach { it.disallowChanges() }
                allowlist.disallowChanges()
                aapt2.disallowChanges()
                nativeLibraries.disallowChanges()
                apkDirectory.disallowChanges()
                bundleFile.disallowChanges()
            }
        val apk = register("Apk") { apkDirectory.set(variant.artifacts.get(SingleArtifact.APK)) }
        val bundle = register("Bundle") { bundleFile.set(variant.artifacts.get(SingleArtifact.BUNDLE)) }
        guarded.checks += apk
        guarded.checks += bundle
        // Report first, then the package to delete when a check did not complete its audit. Only locations are
        // read here (the artifact providers are not mapped), when the configuration is stored.
        val reportDir = project.layout.buildDirectory.dir(REPORT_DIR)
        val apkLocation = variant.artifacts.get(SingleArtifact.APK)
        val bundleLocation = variant.artifacts.get(SingleArtifact.BUNDLE)
        SecurityLedger.guard(
            project, taskPath(project, apk.name),
            project.provider { listOf(reportDir.get().file("$variantLabel-apk.txt").asFile.path, apkLocation.get().asFile.path) },
        )
        SecurityLedger.guard(
            project, taskPath(project, bundle.name),
            project.provider { listOf(reportDir.get().file("$variantLabel-bundle.txt").asFile.path, bundleLocation.get().asFile.path) },
        )
        // APKs made from the bundle (WP-C01 fix pass 3, finding 1): the universal APK, the .apks sets for
        // install and for tests. Each producer is finalized by a check that audits what it wrote.
        for ((producer, kind) in derivedProducers(capitalized)) {
            val check = register(kind) {
                derivedOutputs.from(project.tasks.named { it == producer })
                producerName.set(producer)
                producerName.disallowChanges()
            }
            guarded.checks += check
            guarded.gate(producer, check.name, after = true)
            SecurityLedger.guard(
                project, taskPath(project, check.name),
                project.provider { listOf(reportDir.get().file("$variantLabel-${kind.lowercase()}.txt").asFile.path) },
            )
            project.tasks.named { it == producer }.configureEach { finalizedBy(check) }
        }
        guarded.gate("package$capitalized", apk.name, after = true)
        guarded.gate("assemble$capitalized", apk.name, after = false)
        guarded.gate("install$capitalized", apk.name, after = false)
        guarded.gate("sign${capitalized}Bundle", bundle.name, after = true)
        guarded.gate("bundle$capitalized", bundle.name, after = false)
        project.tasks.named { it == "assemble$capitalized" }.configureEach { dependsOn(apk) }
        project.tasks.named { it == "bundle$capitalized" }.configureEach { dependsOn(bundle) }
        // The tasks that write the package also run the check (WP-C01 re-review N2): `packageRelease` or
        // `signReleaseBundle` on their own must not leave an unaudited package behind.
        project.tasks.named { it == "package$capitalized" }.configureEach { finalizedBy(apk) }
        project.tasks.named { it == "sign${capitalized}Bundle" }.configureEach { finalizedBy(bundle) }
        variant.lifecycleTasks.registerPreInstallation(apk)
        report.configure { mustRunAfter(apk, bundle) }
    }

    /**
     * The post-R8 check of a minified app or library variant (WP-C01-fix2), see [CatdadR8CheckTask]. It is bound to
     * R8 (a finalizer of `minify<Variant>WithR8`) and to packaging (a dependency), not to `catdadSecurityCheck`, so
     * `check` does not run R8; every build that runs R8 runs it.
     */
    private fun registerR8Check(
        project: Project,
        variant: Variant,
        kind: String,
        guarded: Guarded,
        report: TaskProvider<CatdadSecurityReportTask>,
    ) {
        if ((variant as? CanMinifyCode)?.isMinifyEnabled != true) return
        val variantLabel = variant.name
        val capitalized = variantLabel.replaceFirstChar { it.uppercaseChar() }
        val modulePath = project.path
        val r8Task = "minify${capitalized}WithR8"
        val configuration = AgpInternals.r8Configuration(variant.artifacts)
        val check = project.tasks.register("$R8_CHECK_TASK$capitalized", CatdadR8CheckTask::class.java) {
            group = LifecycleBasePlugin.VERIFICATION_GROUP
            description = "CatDad Jr audit of every rule R8 used for the $variantLabel variant (R8's printed configuration, WP-C01-fix2)."
            projectPath.set(modulePath)
            variantName.set(variantLabel)
            moduleKind.set(kind)
            printedConfiguration.from(configuration)
            reportFile.set(project.layout.buildDirectory.file("$REPORT_DIR/$variantLabel-r8.txt"))
            listOf(projectPath, variantName, moduleKind).forEach { it.disallowChanges() }
            printedConfiguration.disallowChanges()
        }
        guarded.checks += check
        val reportDir = project.layout.buildDirectory.dir(REPORT_DIR)
        SecurityLedger.guard(
            project, taskPath(project, check.name),
            project.provider { listOf(reportDir.get().file("$variantLabel-r8.txt").asFile.path) },
        )
        guarded.gate(r8Task, check.name, after = true, why = "every rule R8 used must be audited")
        val packaging = setOf("package$capitalized", "package${capitalized}Bundle", "bundle${capitalized}Aar")
        for (name in packaging) {
            guarded.gate(name, check.name, after = false, why = "nothing may be packaged from R8 output whose rules were not audited")
        }
        project.tasks.named { it == r8Task }.configureEach { finalizedBy(check) }
        project.tasks.named { it in packaging }.configureEach { dependsOn(check) }
        report.configure { mustRunAfter(check) }
    }

    /**
     * The guards every app ships (WP-C08 review), see [CatdadGuardCheckTask]: bound to `catdadSecurityCheck` (so to
     * `check`) and to packaging, so neither a verified build nor a package exists without it.
     */
    private fun registerGuardCheck(
        project: Project,
        variant: ApplicationVariant,
        guarded: Guarded,
        checkAll: TaskProvider<*>,
        report: TaskProvider<CatdadSecurityReportTask>,
    ) {
        val variantLabel = variant.name
        val capitalized = variantLabel.replaceFirstChar { it.uppercaseChar() }
        val modulePath = project.path
        val testSources = project.fileTree(project.layout.projectDirectory.dir("src/test")) { include("**/${GuardAuditor.GUARD_TEST_NAME}") }
        val check = project.tasks.register("$GUARD_CHECK_TASK$capitalized", CatdadGuardCheckTask::class.java) {
            group = LifecycleBasePlugin.VERIFICATION_GROUP
            description = "CatDad Jr guards of the $variantLabel variant: diagnostics constants in its compiled classes, and the app's guard test."
            projectPath.set(modulePath)
            variantName.set(variantLabel)
            guardTests.from(testSources)
            reportFile.set(project.layout.buildDirectory.file("$REPORT_DIR/$variantLabel-guards.txt"))
            listOf(projectPath, variantName).forEach { it.disallowChanges() }
            guardTests.disallowChanges()
        }
        // Every class that ships with the variant: the module's own, the project's other modules' and the external
        // libraries' (public AGP API; read only, nothing is transformed). A library module's diagnostics call ships
        // in the app like the app's own (WP-C08 fix pass 2, L3).
        variant.artifacts.forScope(ScopedArtifacts.Scope.ALL).use(check)
            .toGet(ScopedArtifact.CLASSES, CatdadGuardCheckTask::classJars, CatdadGuardCheckTask::classDirectories)
        // The manifest that catdadSecurityCheck<Variant> verified: it names the entry activity, which must be among
        // the classes read. And nothing a build script does later re-points the check (L2): AGP's wiring above and
        // this come after anything a script registered for every task, and whatever comes after this fails.
        val manifest = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST)
        check.configure {
            mergedManifest.set(manifest)
            mergedManifest.disallowChanges()
            classJars.disallowChanges()
            classDirectories.disallowChanges()
        }
        guarded.checks += check
        val reportDir = project.layout.buildDirectory.dir(REPORT_DIR)
        SecurityLedger.guard(
            project, taskPath(project, check.name),
            project.provider { listOf(reportDir.get().file("$variantLabel-guards.txt").asFile.path) },
        )
        checkAll.configure { dependsOn(check) }
        report.configure { variantReports.from(check.flatMap { it.reportFile }) }
        val packaging = setOf("package$capitalized", "package${capitalized}Bundle")
        for (name in packaging) {
            guarded.gate(name, check.name, after = false, why = "nothing may be packaged from classes whose diagnostics calls were not checked")
        }
        project.tasks.named { it in packaging }.configureEach { dependsOn(check) }
    }

    /** Tasks that make APKs out of the bundle -> the suffix of the check that audits their output. */
    private fun derivedProducers(capitalized: String): List<Pair<String, String>> = listOf(
        "package${capitalized}UniversalApk" to "UniversalApk",
        "makeApkFromBundleFor$capitalized" to "ApksFromBundle",
        "extractApksFor$capitalized" to "ExtractedApks",
        "extractApksFromBundleFor$capitalized" to "ExtractedApksFromBundle",
    )

    private fun taskPath(project: Project, name: String): String =
        if (project.path == ":") ":$name" else "${project.path}:$name"

    private fun describe(artifact: ResolvedArtifactResult, moduleDir: File, rootDir: File): ClasspathArtifact {
        val file = artifact.file
        return when (val id = artifact.id.componentIdentifier) {
            is ModuleComponentIdentifier ->
                ClasspathArtifact("${id.group}:${id.module}:${id.version}", "${id.group}:${id.module}", localFile = false, fileKey = null, file = file)
            is ProjectComponentIdentifier ->
                ClasspathArtifact("project ${id.projectPath}", null, localFile = false, fileKey = null, file = file)
            else -> {
                val key = file.relativeToOrNull(moduleDir)?.invariantSeparatorsPath?.takeUnless { it.startsWith("..") }
                    ?: file.relativeToOrNull(rootDir)?.invariantSeparatorsPath?.takeUnless { it.startsWith("..") }
                ClasspathArtifact(id.displayName, null, localFile = true, fileKey = key, file = file)
            }
        }
    }

    internal companion object {
        const val EXTENSION_NAME = "catdadSecurity"
        const val CHECK_TASK = "catdadSecurityCheck"
        const val REPORT_TASK = "catdadSecurityReport"
        const val PACKAGE_CHECK_TASK = "catdadPackageCheck"
        const val R8_CHECK_TASK = "catdadR8Check"
        const val GUARD_CHECK_TASK = "catdadGuardCheck"
        private const val ARTIFACT_TYPE_JAR = "jar"
        private const val ARTIFACT_TYPE_AAR = "aar"
        private const val EXTRACT_PROGUARD_FILES_TASK = "extractProguardFiles"

        /** Module types that catdad.security cannot audit yet; they are refused (WP-C01 re-review N4). */
        private val UNSUPPORTED_PLUGINS = listOf(
            "com.android.asset-pack",
            "com.android.asset-pack-bundle",
            "com.android.ai-pack",
            "com.android.fused-library",
            "com.android.privacy-sandbox-sdk",
            "com.android.kotlin.multiplatform.library",
            "com.android.internal.asset-pack",
            "com.android.internal.asset-pack-bundle",
            "com.android.internal.ai-pack",
            "com.android.internal.fused-library",
            "com.android.internal.kotlin.multiplatform.library",
            "org.jetbrains.kotlin.multiplatform",
        )
        const val REPORT_DIR = "reports/catdad-security"
        private const val BASE_RULES_RESOURCE = "/studio/catdad/jr/buildlogic/catdad-base-rules.pro"

        /** AGP's artifact type for the `res` directory of an Android library (AAR or project). */
        private const val ANDROID_RES_ARTIFACT_TYPE = "android-res"

        /**
         * AGP's artifact type for the consumer R8 rules of a dependency after AGP filtered them for R8
         * (`AndroidArtifacts.ArtifactType.FILTERED_PROGUARD_RULES`, `FilterShrinkerRulesTransform`; AGP 9.5.3).
         */
        private const val FILTERED_PROGUARD_RULES_ARTIFACT_TYPE = "android-filtered-proguard-rules"
    }
}
