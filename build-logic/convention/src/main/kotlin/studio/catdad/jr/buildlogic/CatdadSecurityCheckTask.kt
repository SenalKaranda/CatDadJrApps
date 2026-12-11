package studio.catdad.jr.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedComponentResult
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileTree
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import studio.catdad.jr.buildlogic.security.AllowCategory
import studio.catdad.jr.buildlogic.security.Allowlist
import studio.catdad.jr.buildlogic.security.AuditCollector
import studio.catdad.jr.buildlogic.security.AuditResult
import studio.catdad.jr.buildlogic.security.BackupRulesAuditor
import studio.catdad.jr.buildlogic.security.ArchiveScanner
import studio.catdad.jr.buildlogic.security.ClasspathArtifact
import studio.catdad.jr.buildlogic.security.LintSuppressionScanner
import studio.catdad.jr.buildlogic.security.ClasspathComponent
import studio.catdad.jr.buildlogic.security.DependencyAuditor
import studio.catdad.jr.buildlogic.security.FileProviderPathsAuditor
import studio.catdad.jr.buildlogic.security.ManifestAuditor
import studio.catdad.jr.buildlogic.security.ManifestModel
import studio.catdad.jr.buildlogic.security.ManifestParser
import studio.catdad.jr.buildlogic.security.ManifestPolicy
import studio.catdad.jr.buildlogic.security.ModuleKind
import studio.catdad.jr.buildlogic.security.R8Policy
import studio.catdad.jr.buildlogic.security.R8RulesAuditor
import studio.catdad.jr.buildlogic.security.ReportSection
import studio.catdad.jr.buildlogic.security.SecureXml
import studio.catdad.jr.buildlogic.security.SecurityReport
import studio.catdad.jr.buildlogic.security.TestCodeScope
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/**
 * The build-failing security checks of 00-shared-platform §9.6 for one variant of one module.
 *
 * For Android modules this task is a *transform* of the merged manifest (AGP Artifacts API): it only
 * writes [verifiedManifest] — a byte-for-byte copy of [mergedManifest] — after every check passed,
 * and everything that packages the module consumes that copy. So no APK, bundle or AAR can be built
 * from a manifest that was not audited, and the checks cannot be skipped with `-x check`.
 *
 * The task itself cannot be switched off either. A check that does not run would leave the copy it
 * verified in an earlier build in place, and packaging would use it without any audit of what changed
 * since. So `enabled = false` and `onlyIf` are refused here, and excluding the task with `-x` is
 * refused by [SecurityConventionPlugin].
 *
 * For JVM modules (`catdad.jvm.library`) only the dependency deny-list runs.
 *
 * R8 rules (WP-C01-fix2): every rule input R8 reads for the variant is audited with [R8Policy] — the variant's rule
 * files, the consumer rules of every library and module on the runtime classpath ([libraryRuleFiles], what R8
 * reads), a library's own [consumerRuleFiles], the keep-rule source directories, and the rule files inside
 * dependency archives. Directories are read recursively; a missing or unreadable input fails. What R8 finally used
 * is audited again after R8 by [CatdadR8CheckTask].
 *
 * The task reads nothing from the `Project` at execution time, so it is configuration-cache safe.
 */
@DisableCachingByDefault(because = "Verification task: the only build output is a copy of its input")
abstract class CatdadSecurityCheckTask : UnskippableSecurityTask() {

    @get:Input
    abstract val projectPath: Property<String>

    @get:Input
    abstract val variantName: Property<String>

    /** One of [KIND_APPLICATION], [KIND_LIBRARY], [KIND_JVM]. */
    @get:Input
    abstract val moduleKind: Property<String>

    @get:Input
    abstract val debuggable: Property<Boolean>

    /**
     * `android-targetSdk` of the version catalog: the level the merged manifest must target (`manifest.target-sdk`).
     * Set for every Android module; a JVM module has no manifest.
     */
    @get:Input
    @get:Optional
    abstract val targetSdk: Property<Int>

    @get:Input
    @get:Optional
    abstract val buildType: Property<String>

    @get:Input
    @get:Optional
    abstract val minifyEnabled: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val shrinkResources: Property<Boolean>

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @get:OutputFile
    @get:Optional
    abstract val verifiedManifest: RegularFileProperty

    /** The module's `res` directories for this variant (main, build type, flavours, generated). */
    @get:Internal
    abstract val resourceDirectories: ConfigurableFileCollection

    /** Only `res/xml*` matters here: backup rules and FileProvider paths. */
    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val xmlResources: FileTree
        get() = resourceDirectories.asFileTree.matching { include("xml*/*.xml") }

    /** `res` directories of every Android library on the runtime classpath (AARs and project modules). */
    @get:Internal
    abstract val dependencyResourceDirectories: ConfigurableFileCollection

    /** A dependency could shadow the module's rules with a more specific qualifier (e.g. `xml-v36`). */
    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val dependencyXmlResources: FileTree
        get() = dependencyResourceDirectories.asFileTree.matching { include("xml*/*.xml") }

    /** Names of every R8 / ProGuard rule file of the variant, as AGP will pass them to R8. */
    @get:Input
    abstract val variantRuleFiles: ListProperty<String>

    /**
     * The rule files of the variant whose content is audited: the module's own files, AGP's default rules and the
     * CatDad base rules. A directory is read recursively; a missing file fails (WP-C01-fix2).
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val proguardFiles: ConfigurableFileCollection

    /**
     * The library each file of [libraryRuleFiles] comes from: the consumer R8 rules of every library and module on
     * the runtime classpath, as R8 reads them (AGP's `android-filtered-proguard-rules`; WP-C01-fix2).
     */
    @get:Internal
    abstract val libraryRuleArtifacts: ListProperty<ClasspathArtifact>

    /** The files (or directories) of [libraryRuleArtifacts]; their content is the input. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val libraryRuleFiles: ConfigurableFileCollection

    /** A library's own consumer rules (`consumerProguardFiles`): what every app that uses it gives R8. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val consumerRuleFiles: ConfigurableFileCollection

    /** The variant's keep-rule source directories (`src/<source set>/keepRules`), which R8 reads too. May not exist. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val keepRuleDirectories: ConfigurableFileCollection

    /** Root of the resolved runtime classpath graph. */
    @get:Input
    abstract val rootComponent: Property<ResolvedComponentResult>

    /**
     * Every resolved runtime-classpath artifact (WP-C01 review H3, M2): jars, the classes jars of AARs and
     * the AARs themselves, from every module and every `files()` dependency on the graph.
     */
    @get:Internal
    abstract val classpathArtifacts: ListProperty<ClasspathArtifact>

    /** The files of [classpathArtifacts], for up-to-date checks and task dependencies. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.ABSOLUTE)
    abstract val classpathArtifactFiles: ConfigurableFileCollection

    /** The module directory; report paths are relative to it. */
    @get:Internal
    abstract val moduleDirectory: DirectoryProperty

    /** `androidResources.aaptAdditionalParameters` of the variant, as aapt2 will get them (review H1). */
    @get:Input
    @get:Optional
    abstract val aaptAdditionalParameters: ListProperty<String>

    /** The module's own sources, manifests and XML resources, scanned for inline security-lint suppressions (review L1). */
    @get:Internal
    abstract val suppressionSourceDirectories: ConfigurableFileCollection

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    val suppressionSources: FileTree
        get() = suppressionSourceDirectories.asFileTree.matching {
            include("**/*.kt", "**/*.java", "**/*.kts", "**/*.xml")
        }

    /** The manifest source files of the variant (main, build type, flavours), scanned like [suppressionSources]. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifestSources: ConfigurableFileCollection

    /** `<category>:<name>` -> reason, from `catdadSecurity { }`. */
    @get:Input
    abstract val allowlist: MapProperty<String, String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun check() {
        val kind = moduleKind.get()
        val allow = parseAllowlist(allowlist.get())
        val sections = ArrayList<ReportSection>()

        // Never leave an earlier, verified copy behind when this run might fail.
        verifiedManifest.orNull?.asFile?.delete()

        if (kind != KIND_JVM) {
            val manifestFile = mergedManifest.get().asFile
            val model = parseManifest(manifestFile, sections)
            if (model != null) {
                val policy = ManifestPolicy(
                    moduleKind = when (kind) {
                        KIND_APPLICATION -> ModuleKind.APPLICATION
                        KIND_FEATURE -> ModuleKind.FEATURE
                        else -> ModuleKind.LIBRARY
                    },
                    debuggable = debuggable.get(),
                    allowlist = allow,
                    targetSdk = targetSdk.get(),
                )
                sections += ReportSection("merged manifest", ManifestAuditor.audit(model, policy))
                sections += ReportSection("backup rules (dataExtractionRules)", auditBackupRules(model, kind))
                sections += ReportSection("FileProvider paths", auditFileProviderPaths(model))
            }
            sections += ReportSection("release hardening (debuggable, R8, shrinking, aapt2)", auditR8(kind, allow) + auditAaptParameters())
            sections += ReportSection(
                "inline security-lint suppressions",
                LintSuppressionScanner.audit((suppressionSources.files + manifestSources.files.filter { it.isFile }).distinct().sortedBy { it.path }, moduleDirectory.get().asFile),
            )
        }
        sections += ReportSection("dependencies (runtime classpath deny-list)", auditDependencies(allow, testCodeScope(kind)))
        sections += ReportSection("dependencies (content of the runtime classpath archives)", auditContent(allow))

        val used = sections.flatMap { it.result.usedAllowlistEntries }.toSet()
        sections += ReportSection("allowlist hygiene", SecurityReport.unusedAllowlistEntries(allow, used))

        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        report.writeText(SecurityReport.render(projectPath.get(), variantName.get(), kind, sections, allow))

        val violations = sections.flatMap { it.result.violations }
        if (violations.isNotEmpty()) {
            throw GradleException(
                SecurityReport.failureMessage(projectPath.get(), variantName.get(), violations, report.absolutePath),
            )
        }

        verifiedManifest.orNull?.asFile?.let { target ->
            target.parentFile.mkdirs()
            Files.copy(mergedManifest.get().asFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        auditCompleted()
    }

    // ---------------------------------------------------------------------------------------------

    private fun parseManifest(file: File, sections: MutableList<ReportSection>): ManifestModel? =
        try {
            file.inputStream().use(ManifestParser::parse)
        } catch (e: Exception) {
            val out = AuditCollector()
            out.violation(
                rule = "manifest.malformed",
                what = "The merged manifest could not be read: ${e.message}",
                why = "A manifest that cannot be parsed cannot be audited (DOCTYPEs and entities are refused on purpose).",
                fix = "Check ${file.name} for a DOCTYPE, entity or syntax error introduced by a manifest in the build.",
                spec = "00-shared-platform §9.6",
            )
            sections += ReportSection("merged manifest", out.result())
            null
        }

    /** `res/xml*` files of this module and of its dependencies whose resource name is [name]. */
    private fun filesNamed(name: String): Pair<List<File>, List<File>> {
        val own = xmlResources.files.filter { it.nameWithoutExtension == name }.sortedBy { it.path }
        val fromDependencies = dependencyXmlResources.files.filter { it.nameWithoutExtension == name }.sortedBy { it.path }
        return own to fromDependencies
    }

    /** All `res/xml*` files (own and dependencies') whose root element is [rootTag]. */
    private fun filesWithRoot(rootTag: String): List<File> =
        (xmlResources.files + dependencyXmlResources.files).filter { file ->
            runCatching { file.inputStream().use { SecureXml.parse(it).documentElement.tagName } }.getOrNull() == rootTag
        }

    private fun label(file: File): String {
        val own = file in xmlResources.files
        val relative = listOfNotNull(file.parentFile?.parentFile?.name, file.parentFile?.name, file.name).joinToString("/")
        return if (own) relative else "$relative (from a dependency: ${file.path})"
    }

    private fun auditBackupRules(model: ManifestModel, kind: String): AuditResult {
        val out = AuditCollector()
        val toAudit = LinkedHashSet<File>()
        val attribute = model.applicationAttributes?.get("dataExtractionRules")
        val name = attribute?.let(BackupRulesAuditor::resourceName)
        if (name != null) {
            val (own, fromDependencies) = filesNamed(name)
            if (own.isEmpty()) {
                out.violation(
                    rule = "backup.rules-file-missing",
                    what = "android:dataExtractionRules=\"$attribute\" but this module has no res/xml/$name.xml.",
                    why = "The rules that keep the parent PIN out of backups must live in the module that declares " +
                        "them, where this check can read them.",
                    fix = "Copy templates/app/src/main/res/xml/data_extraction_rules.xml to src/main/res/xml/$name.xml.",
                    spec = "00-shared-platform §8.8, §9.6(4)",
                )
            }
            toAudit += own
            toAudit += fromDependencies
        } else if (kind == KIND_APPLICATION) {
            out.fact("(no @xml/ rules resource to audit: see the manifest violation)")
        }
        // Any other rules file in the module or its dependencies must be safe too: a resource with a more
        // specific qualifier, or one referenced later, must never be weaker than the audited one.
        toAudit += filesWithRoot("data-extraction-rules")
        if (toAudit.isEmpty() && name == null && kind != KIND_APPLICATION) out.fact("(library module without backup rules)")
        var result = out.result()
        for (file in toAudit) {
            val fileLabel = label(file)
            val header = AuditCollector().apply { fact(fileLabel) }.result()
            result = result + header + file.inputStream().use { BackupRulesAuditor.audit(fileLabel, it) }
        }
        return result
    }

    private fun auditFileProviderPaths(model: ManifestModel): AuditResult {
        val out = AuditCollector()
        val toAudit = LinkedHashSet<File>()
        for (reference in model.fileProviderPathResources) {
            val name = BackupRulesAuditor.resourceName(reference)
            if (name == null) {
                out.violation(
                    rule = "fileprovider.unreadable",
                    what = "FileProvider meta-data android.support.FILE_PROVIDER_PATHS is \"$reference\"; expected an @xml/ resource.",
                    why = "The shareable paths cannot be verified.",
                    fix = "Use android:resource=\"@xml/file_paths\" (see templates/app/src/main/AndroidManifest.xml).",
                    spec = "00-shared-platform §8.6",
                )
                continue
            }
            val (own, fromDependencies) = filesNamed(name)
            if (own.isEmpty()) {
                out.violation(
                    rule = "fileprovider.paths-file-missing",
                    what = "FileProvider points at $reference but this module has no res/xml/$name.xml.",
                    why = "The FileProvider paths must live in the module that declares the provider, where this " +
                        "check can read them.",
                    fix = "Copy templates/app/src/main/res/xml/file_paths.xml to src/main/res/xml/$name.xml.",
                    spec = "00-shared-platform §8.6",
                )
            }
            toAudit += own
            toAudit += fromDependencies
        }
        toAudit += filesWithRoot("paths")
        if (toAudit.isEmpty() && model.fileProviderPathResources.isEmpty()) out.fact("(no FileProvider)")
        var result = out.result()
        for (file in toAudit) {
            result = result + file.inputStream().use { FileProviderPathsAuditor.audit(label(file), it) }
        }
        return result
    }

    private fun auditR8(kind: String, allow: Allowlist): AuditResult {
        val out = AuditCollector()
        val spec = "00-shared-platform §3.1, §9.3"
        // Every input R8 reads, read in full (WP-C01-fix2): directories recursively, a missing file is a violation.
        val variantRules = proguardFiles.files.sortedBy { it.name }.flatMap { readRules(it.name, it, out) }
        val libraryRules = libraryRuleArtifacts.get().sortedWith(compareBy({ it.component }, { it.file.path }))
            .flatMap { readRules("consumer rules of ${it.component} (${it.file.name})", it.file, out) }
        val consumerRules = consumerRuleFiles.files.sortedBy { it.name }.flatMap { readRules("consumer rules of this module (${it.name})", it, out) }
        val keepRules = keepRuleDirectories.files.sortedBy { it.path }.filter { it.exists() }.flatMap { readRules("keep rules ${it.name}", it, out) }
        if (buildType.orNull == RELEASE_BUILD_TYPE && debuggable.get()) {
            out.violation(
                rule = "manifest.release-debuggable",
                what = "The release build type is debuggable (isDebuggable = true).",
                why = "A debuggable release lets anyone with adb read the app's private data, PIN hash included, " +
                    "and it would switch the release-only checks off.",
                fix = "Remove isDebuggable from the release build type in the module's build file.",
                spec = "00-shared-platform §3.1, §9.6(6)",
            )
        }
        if (kind == KIND_APPLICATION && !debuggable.get()) {
            val minify = minifyEnabled.orNull
            val shrink = shrinkResources.orNull
            val type = buildType.orNull ?: variantName.get()
            out.fact("build type $type: minifyEnabled=$minify shrinkResources=$shrink")
            if (minify != true || shrink != true) {
                val allowedReason = allow.reason(AllowCategory.UNMINIFIED_BUILD_TYPE, type)
                if (allowedReason != null) {
                    out.used(AllowCategory.UNMINIFIED_BUILD_TYPE, type)
                    out.fact("  [unminified build type allowlisted: $allowedReason]")
                } else {
                    out.violation(
                        rule = "r8.minify-disabled",
                        what = "Non-debuggable build type \"$type\" has isMinifyEnabled=$minify, isShrinkResources=$shrink.",
                        why = "Release builds must run R8 with code and resource shrinking. Without R8 the " +
                            "Log.v/d/i calls are not stripped and could leak a child's content to logcat.",
                        fix = "Remove the isMinifyEnabled / isShrinkResources overrides from the module's build file " +
                            "(catdad.android.application sets both to true for release). For a build type that never " +
                            "ships: catdadSecurity { unminifiedBuildTypes.allow(\"$type\", reason = \"…\") }",
                        spec = spec,
                    )
                }
            } else if (BASE_RULES_FILE !in variantRuleFiles.get() || variantRules.none { LOG_STRIP_RULE.containsMatchIn(it.text) }) {
                out.violation(
                    rule = "r8.log-stripping-missing",
                    what = "No R8 rule file of this variant strips android.util.Log v/d/i.",
                    why = "Release builds must not log (00 §9.3). The catdad.security plugin adds the rule itself, " +
                        "so something removed it from the variant's proguardFiles.",
                    fix = "Do not clear proguardFiles in the module's build file or in a variant callback.",
                    spec = spec,
                )
            }
        }
        out.fact("rule files of the variant: " + variantRuleFiles.get().ifEmpty { listOf("(none)") })
        out.fact("audited rule files: " + variantRules.map { it.label }.ifEmpty { listOf("(none)") })
        out.fact("consumer R8 rules on the runtime classpath (what R8 reads from libraries and modules): ${libraryRules.size} file(s)")
        libraryRules.forEach { out.fact("  ${it.label}") }
        if (consumerRules.isNotEmpty()) out.fact("consumer R8 rules this module exports: " + consumerRules.map { it.label })
        if (keepRules.isNotEmpty()) out.fact("keep-rule source files: " + keepRules.map { it.label })
        var result = out.result()
        val seen = HashSet<File>()
        for (rules in variantRules + libraryRules + consumerRules + keepRules) result = result + auditRules(rules, depth = 0, seen)
        return result
    }

    /** A rule file and its text. */
    private class RuleText(val label: String, val file: File, val text: String)

    /**
     * [root] (a file, or every file under a directory), read in full. Fail closed (WP-C01-fix2): a missing,
     * unreadable or oversized input is a violation, never skipped. R8 reads these files, so the audit must too.
     */
    private fun readRules(label: String, root: File, out: AuditCollector): List<RuleText> {
        fun unreadable(what: String) = out.violation(
            rule = "r8.rules-unreadable",
            what = "$label: $what",
            why = "R8 reads this rule input, so the audit must read it too: what cannot be read cannot be checked.",
            fix = "Build again from a clean state (./gradlew clean). If it persists, find what removes, locks or replaces " +
                "the file, and remove that.",
            spec = R8Policy.SPEC,
        )
        val base = root.toPath()
        if (!Files.exists(base)) {
            unreadable("${root.path} does not exist")
            return emptyList()
        }
        val paths = if (Files.isDirectory(base)) {
            try {
                Files.walk(base).use { stream -> stream.filter { it != base }.sorted().toList() }
            } catch (e: IOException) {
                unreadable("${root.path} cannot be listed: ${e.message}")
                return emptyList()
            }
        } else {
            listOf(base)
        }
        val texts = ArrayList<RuleText>()
        for (path in paths) {
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue
            val name = if (path == base) label else "$label ${base.relativize(path).toString().replace('\\', '/')}"
            try {
                when {
                    !Files.isRegularFile(path) -> unreadable("$path is not a regular file")
                    Files.size(path) > ArchiveScanner.MAX_RULE_FILE_BYTES -> unreadable("$path is larger than ${ArchiveScanner.MAX_RULE_FILE_BYTES} bytes")
                    else -> texts += RuleText(name, path.toFile(), Files.readAllBytes(path).toString(Charsets.UTF_8))
                }
            } catch (e: IOException) {
                unreadable("$path cannot be read: ${e.message}")
            }
        }
        return texts
    }

    /** Audits [rules], and the files its (forbidden) -include / @file lines name, so the report shows what they hold. */
    private fun auditRules(rules: RuleText, depth: Int, seen: MutableSet<File>): AuditResult {
        val inspection = R8RulesAuditor.inspect(rules.label, rules.text)
        var result = inspection.result
        for (include in inspection.includes.filter { it.isNotBlank() }) {
            val out = AuditCollector()
            val target = File(include).let { if (it.isAbsolute) it else File(rules.file.parentFile, include) }.absoluteFile.normalize()
            when {
                depth >= MAX_INCLUDE_DEPTH -> out.fact("${rules.label}: $include is not followed (includes nested deeper than $MAX_INCLUDE_DEPTH)")
                !seen.add(target) -> Unit
                !target.isFile -> out.fact("${rules.label}: the included file $include was not found (the include fails the check on its own)")
                else -> readRules("${rules.label} -> included ${target.path}", target, out).forEach { result = result + auditRules(it, depth + 1, seen) }
            }
            result = result + out.result()
        }
        return result
    }

    /**
     * Test code (WP-C03 security review L3): apps and dynamic features only, since libraries ship through them.
     * A release build type counts as shipping even if it is debuggable (that fails `manifest.release-debuggable`
     * as well).
     */
    private fun testCodeScope(kind: String): TestCodeScope = when {
        kind != KIND_APPLICATION && kind != KIND_FEATURE -> TestCodeScope.NONE
        !debuggable.get() || buildType.orNull == RELEASE_BUILD_TYPE -> TestCodeScope.SHIPPING_APP
        else -> TestCodeScope.DEBUGGABLE_APP
    }

    private fun auditDependencies(allow: Allowlist, testCode: TestCodeScope): AuditResult {
        val root = rootComponent.get()
        val components = ArrayList<ClasspathComponent>()
        val unresolved = ArrayList<String>()
        val seen = HashSet<Any>()
        val queue = ArrayDeque<Pair<ResolvedComponentResult, List<String>>>()
        seen += root.id
        queue += root to listOf(root.id.displayName)
        // Breadth-first, so every component is reported with its shortest path from the module.
        while (queue.isNotEmpty()) {
            val (component, path) = queue.removeFirst()
            if (component !== root) {
                val id = component.id
                val module = component.moduleVersion
                components += ClasspathComponent(
                    group = module?.group.orEmpty(),
                    name = module?.name ?: id.displayName,
                    version = module?.version.orEmpty(),
                    path = path,
                    projectPath = (id as? ProjectComponentIdentifier)?.projectPath,
                )
            }
            for (dependency in component.dependencies) {
                when (dependency) {
                    is ResolvedDependencyResult -> {
                        val selected = dependency.selected
                        if (seen.add(selected.id)) queue += selected to (path + selected.id.displayName)
                    }

                    is UnresolvedDependencyResult ->
                        unresolved += "${dependency.attempted.displayName} (${dependency.failure.message?.lineSequence()?.firstOrNull()})"
                }
            }
        }
        return DependencyAuditor.audit(components, unresolved, DependencyAuditor.localFileKeys(classpathArtifacts.get()), allow, testCode)
    }

    private fun auditContent(allow: Allowlist): AuditResult {
        val artifacts = classpathArtifacts.get()
        val scans = artifacts.map { it.file }.distinct().associateWith { file -> ArchiveScanner.scan(file.name, file) }
        return DependencyAuditor.auditContent(artifacts, scans, allow)
    }

    private fun auditAaptParameters(): AuditResult {
        val out = AuditCollector()
        val parameters = aaptAdditionalParameters.orNull.orEmpty()
        if (parameters.isNotEmpty()) {
            out.violation(
                rule = "aapt2.additional-parameters",
                what = "The variant passes extra parameters to aapt2: $parameters",
                why = "aapt2 parameters change the APK after this audit: --debug-mode makes a release debuggable, " +
                    "--rename-manifest-package and -R change what ships. No CatDad Jr module needs any.",
                fix = "Remove androidResources.additionalParameters (or aaptAdditionalParameters in a variant callback). " +
                    "This cannot be allowlisted.",
                spec = "00-shared-platform §9.6(6)",
            )
        }
        return out.result()
    }


    private fun parseAllowlist(raw: Map<String, String>): Allowlist {
        val entries = LinkedHashMap<AllowCategory, MutableMap<String, String>>()
        for ((key, reason) in raw) {
            val category = AllowCategory.entries.firstOrNull { key.startsWith(it.dslName + ":") }
                ?: throw GradleException("Unknown catdadSecurity allowlist entry \"$key\".")
            val name = key.removePrefix(category.dslName + ":")
            // Defence in depth (WP-C01 review M3): the DSL validates entries already; validate them again here,
            // when the check runs, in case the task's allowlist property was filled some other way.
            SecurityAllowList.validate(category.dslName, name, reason)?.let { problem ->
                throw GradleException("CatDad Jr security check refused the allowlist of ${projectPath.get()}: $problem")
            }
            entries.getOrPut(category) { LinkedHashMap() }[name] = reason
        }
        return Allowlist(entries)
    }

    internal companion object {
        const val KIND_APPLICATION = "application"
        const val KIND_LIBRARY = "library"
        const val KIND_JVM = "jvm"
        const val KIND_FEATURE = "dynamic-feature"

        const val RELEASE_BUILD_TYPE = "release"

        /** File name of the generated copy of build-logic's base rules (Log stripping). */
        const val BASE_RULES_FILE = "catdad-base-rules.pro"

        private val LOG_STRIP_RULE = Regex("""-assumenosideeffects\s+class\s+android\.util\.Log\b""")

        /** How deep the audit follows -include chains to show what they hold (the include itself always fails). */
        private const val MAX_INCLUDE_DEPTH = 4
    }
}
