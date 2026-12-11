package studio.catdad.jr.buildlogic

import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.gradle.work.DisableCachingByDefault
import studio.catdad.jr.buildlogic.security.AllowCategory
import studio.catdad.jr.buildlogic.security.Allowlist
import studio.catdad.jr.buildlogic.security.AuditCollector
import studio.catdad.jr.buildlogic.security.AuditResult
import studio.catdad.jr.buildlogic.security.ManifestPolicy
import studio.catdad.jr.buildlogic.security.ModuleKind
import studio.catdad.jr.buildlogic.security.PackageAuditor
import studio.catdad.jr.buildlogic.security.PackageContents
import studio.catdad.jr.buildlogic.security.ReportSection
import studio.catdad.jr.buildlogic.security.SecurityReport
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject

/**
 * `catdadPackageCheck<Variant>` (00-shared-platform §9.6(6), WP-C01 review H1/H2): audits the compiled manifest
 * of the final APKs ([apkDirectory]) or of every module of the final AAB ([bundleFile]) with the same policy
 * as the merged-manifest check. `assemble<Variant>` and `bundle<Variant>` depend on it; it finalizes
 * `package<Variant>` and `sign<Variant>Bundle` (WP-C01 re-review N2). The `dataExtractionRules` that ship are
 * resolved through the package's resource table and audited too (N5). On a violation the package is deleted.
 *
 * aapt2 is the one AGP uses (`androidComponents.sdkComponents.aapt2`): it converts the AAB's proto manifests
 * to the binary format (as bundletool does) and gives an independent reading (`dump badging`) to compare with.
 */
@DisableCachingByDefault(because = "Verification of the final package")
abstract class CatdadPackageCheckTask : UnskippableSecurityTask() {

    @get:Inject
    abstract val execOperations: ExecOperations

    @get:Input
    abstract val projectPath: Property<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:Input
    abstract val debuggable: Property<Boolean>

    /** `android-targetSdk` of the version catalog: the level every manifest in the package must target (`manifest.target-sdk`). */
    @get:Input
    abstract val targetSdk: Property<Int>

    /** The APK output directory of the variant (`SingleArtifact.APK`). */
    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val apkDirectory: DirectoryProperty

    /** The final bundle of the variant (`SingleArtifact.BUNDLE`). */
    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val bundleFile: RegularFileProperty

    /**
     * The outputs of a task that makes APKs out of the bundle (`package<V>UniversalApk`, `makeApkFromBundleFor<V>`,
     * `extractApksFor<V>`, …; WP-C01 fix pass 3): every `.apk` in them, and every `.apk` inside an `.apks`, is audited.
     */
    @get:InputFiles
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val derivedOutputs: ConfigurableFileCollection

    /**
     * The directories D8 / R8 / L8 write the variant's packaged DEX into (WP-C01 fix pass 4): the DEX in the
     * package must be exactly these files. Wired from AGP's artifacts ([AgpInternals]).
     */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val dexOutputs: ConfigurableFileCollection

    /** The variant's merged Java resources (copied to the APK root by packaging), scanned for code. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val mergedJavaResources: ConfigurableFileCollection

    /** The task whose outputs [derivedOutputs] are; set for those checks only. */
    @get:Input
    @get:Optional
    abstract val producerName: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val aapt2: RegularFileProperty

    /** `catdadSecurity { nativeLibraries }`: the `.so` names allowed under `lib/<abi>/` (00 §4). */
    @get:Input
    abstract val nativeLibraries: SetProperty<String>

    /** `<category>:<name>` -> reason, from `catdadSecurity { }` (same entries as the merged-manifest check). */
    @get:Input
    abstract val allowlist: MapProperty<String, String>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun check() {
        val allow = parseAllowlist(allowlist.get())
        val sections = ArrayList<ReportSection>()
        val apks = apkDirectory.orNull?.asFile?.listFiles { file -> file.isFile && file.name.endsWith(".apk") }?.sortedBy { it.name }
        val bundle = bundleFile.orNull?.asFile
        val packages = ArrayList<File>()
        val nativeLibs = nativeLibraries.get()
        nativeLibs.filterNot { PackageContents.NATIVE_LIBRARY_NAME.matches(it) }.takeIf { it.isNotEmpty() }?.let { bad ->
            throw GradleException(
                "CatDad Jr security check refused catdadSecurity { nativeLibraries } of ${projectPath.get()}: $bad are not " +
                    "library file names (lib<name>.so).",
            )
        }
        val producer = producerName.orNull
        val writtenDex = PackageContents.writtenDex(dexOutputs.files)
        sections += ReportSection("Java resources", PackageContents.auditJavaResources("merged Java resources", mergedJavaResources.files))
        when {
            apks != null -> {
                if (apks.isEmpty()) sections += missing("the APK directory ${apkDirectory.get().asFile} contains no .apk file")
                for (apk in apks) {
                    packages += apk
                    sections += ReportSection(
                        "APK ${apk.name}",
                        auditApk(apk.name, apk, ModuleKind.APPLICATION, allow) + PackageContents.auditApk(apk.name, apk, nativeLibs) +
                            compareDex(apk.name, apk, null, writtenDex),
                    )
                }
            }
            bundle != null -> {
                packages += bundle
                sections += ReportSection("AAB ${bundle.name}", auditBundle(bundle, allow, nativeLibs))
            }
            producer != null -> auditDerived(producer, allow, nativeLibs, writtenDex, sections, packages)
            else -> sections += missing("neither an APK directory nor a bundle was wired")
        }

        val label = "${variantName.get()} " + when {
            bundle != null -> "bundle"
            producer != null -> "APKs of $producer"
            else -> "APK"
        }
        val report = reportFile.get().asFile
        report.parentFile.mkdirs()
        report.writeText(SecurityReport.render(projectPath.get(), label, "package", sections, allow))
        val violations = sections.flatMap { it.result.violations }
        if (violations.isNotEmpty()) {
            // Never leave an unaudited package where someone could pick it up and ship it. The whole APK output
            // directory is emptied (its output-metadata.json too), so packaging cannot be UP-TO-DATE next time.
            packages.forEach { it.delete() }
            apkDirectory.orNull?.asFile?.listFiles()?.forEach { it.deleteRecursively() }
            if (producer != null) derivedOutputs.files.forEach { it.deleteRecursively() }
            throw GradleException(
                SecurityReport.failureMessage(projectPath.get(), label, violations, report.absolutePath) +
                    "\nThe package was deleted: ${packages.joinToString { it.name }}. After fixing the finding, run " +
                    "./gradlew clean before building again.",
            )
        }
        auditCompleted()
    }

    private fun missing(what: String): ReportSection = ReportSection(
        "package",
        AuditCollector().apply {
            violation(
                rule = "package.unreadable",
                what = "Nothing to audit: $what.",
                why = "The final package must be audited before it can ship.",
                fix = "Rebuild from a clean checkout.",
                spec = SPEC,
            )
        }.result(),
    )

    /** Every APK the producer wrote: plain `.apk` files, and each `.apk` inside an `.apks` set. */
    private fun auditDerived(
        producer: String,
        allow: Allowlist,
        nativeLibs: Set<String>,
        writtenDex: List<String>,
        sections: MutableList<ReportSection>,
        packages: MutableList<File>,
    ) {
        val work = File(temporaryDir, "derived").apply { deleteRecursively(); mkdirs() }
        val files = derivedOutputs.asFileTree.files.sortedBy { it.path }
        var found = 0
        for (file in files) {
            val lower = file.name.lowercase()
            when {
                lower.endsWith(".apk") -> {
                    found++
                    packages += file
                    sections += ReportSection("APK ${file.name}", auditAnyApk(file.name, file, allow, nativeLibs, writtenDex))
                }
                lower.endsWith(".apks") -> {
                    packages += file
                    val extracted = try {
                        PackageAuditor.extractApks(file, File(work, "${found}-${file.nameWithoutExtension}"))
                    } catch (e: Exception) {
                        sections += ReportSection("APK set ${file.name}", unreadable(file.name, e))
                        continue
                    }
                    if (extracted.isEmpty()) sections += missing("${file.name} contains no APK")
                    for ((entry, apk) in extracted) {
                        found++
                        val label = "${file.name}!/$entry"
                        sections += ReportSection("APK $label", auditAnyApk(label, apk, allow, nativeLibs, writtenDex))
                    }
                }
            }
        }
        if (found == 0) sections += missing("$producer wrote no APK (${files.size} file(s))")
    }

    /** An APK made from the bundle: the base or universal APK is the app, a split (`split="…"`) is judged as a feature. */
    private fun auditAnyApk(label: String, apk: File, allow: Allowlist, nativeLibs: Set<String>, writtenDex: List<String>): AuditResult {
        val kind = try {
            if (PackageAuditor.splitName(PackageAuditor.apkManifest(apk)) == null) ModuleKind.APPLICATION else ModuleKind.FEATURE
        } catch (e: Exception) {
            return unreadable(label, e)
        }
        // The app's APK (universal, base-master) must hold exactly the DEX D8 / R8 wrote; a split that holds any
        // DEX too (this project has no dynamic features, so a split never should).
        val packaged = try {
            PackageContents.packagedDex(apk)
        } catch (e: Exception) {
            return unreadable(label, e)
        }
        val dex = if (kind == ModuleKind.APPLICATION || packaged.isNotEmpty()) PackageContents.compareDex(label, packaged, writtenDex) else AuditResult.EMPTY
        return auditApk(label, apk, kind, allow) + PackageContents.auditApk(label, apk, nativeLibs) + dex
    }

    /** [PackageContents.compareDex] for the root of an APK ([module] null) or one module of an AAB. */
    private fun compareDex(label: String, file: File, module: String?, writtenDex: List<String>): AuditResult = try {
        PackageContents.compareDex(label, PackageContents.packagedDex(file, module), writtenDex)
    } catch (e: Exception) {
        unreadable(label, e)
    }

    private fun policy(kind: ModuleKind, allow: Allowlist) = ManifestPolicy(kind, debuggable.get(), allow, targetSdk.get())

    private fun auditApk(label: String, apk: File, kind: ModuleKind, allow: Allowlist): AuditResult {
        val manifest = try {
            PackageAuditor.apkManifest(apk)
        } catch (e: Exception) {
            return unreadable(label, e)
        }
        val (model, result) = PackageAuditor.audit(label, manifest, policy(kind, allow))
        if (model == null) return result
        val badging = aapt2("dump", "badging", apk.absolutePath)
        return result +
            (badging?.let { PackageAuditor.crossCheck(label, model, it) } ?: unreadable(label, IllegalStateException("aapt2 dump badging failed"))) +
            PackageAuditor.auditBackupRules(label, apk, model)
    }

    private fun auditBundle(bundle: File, allow: Allowlist, nativeLibs: Set<String>): AuditResult {
        val modules = try {
            PackageAuditor.bundleManifests(bundle)
        } catch (e: Exception) {
            return unreadable(bundle.name, e)
        }
        var result = AuditResult.EMPTY
        val codeModules = HashSet<String>()
        val work = temporaryDir.apply { deleteRecursively(); mkdirs() }
        for ((module, protoManifest) in modules) {
            // aapt2 converts a proto-format package to the binary format, as bundletool does for every split. The
            // module's resource table and res/ files go with it, so its dataExtractionRules can be resolved (N5).
            val proto = File(work, "$module-proto.zip")
            ZipOutputStream(proto.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry(PackageAuditor.APK_MANIFEST))
                zip.write(protoManifest)
                zip.closeEntry()
                PackageAuditor.copyModuleResources(bundle, module, zip)
            }
            val binary = File(work, "$module-binary.apk")
            val label = "$module module of ${bundle.name}"
            if (aapt2("convert", "--output-format", "binary", "-o", binary.absolutePath, proto.absolutePath) == null || !binary.isFile) {
                result += unreadable(label, IllegalStateException("aapt2 convert failed"))
                continue
            }
            result += auditApk(label, binary, if (module == "base") ModuleKind.APPLICATION else ModuleKind.FEATURE, allow)
            // Base and dynamic features may hold code; asset packs, AI packs and any unknown type may not.
            val type = try {
                PackageAuditor.distributionType(PackageAuditor.apkManifest(binary))
            } catch (e: Exception) {
                "unreadable"
            }
            if (module == "base" || type == null || type == "feature") codeModules += module
        }
        return result + PackageContents.auditBundle(bundle.name, bundle, nativeLibs, codeModules) +
            compareDex("base module of ${bundle.name}", bundle, "base", PackageContents.writtenDex(dexOutputs.files))
    }

    private fun unreadable(label: String, e: Exception): AuditResult = AuditCollector().apply {
        violation(
            rule = "package.unreadable",
            what = "$label cannot be audited: ${e.message}",
            why = "What cannot be read cannot be shown to be safe to ship.",
            fix = "Rebuild from a clean checkout. If it persists, check that the aapt2 AGP uses works (${aapt2.get().asFile}).",
            spec = SPEC,
        )
    }.result()

    /** Runs aapt2; returns stdout, or null when it fails. */
    private fun aapt2(vararg arguments: String): String? {
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val result = execOperations.exec {
            executable = aapt2.get().asFile.absolutePath
            args(arguments.toList())
            standardOutput = stdout
            errorOutput = stderr
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0) {
            logger.warn("aapt2 ${arguments.first()} failed (${result.exitValue}): ${stderr.toString(Charsets.UTF_8).take(2000)}")
            return null
        }
        return stdout.toString(Charsets.UTF_8)
    }

    private fun parseAllowlist(raw: Map<String, String>): Allowlist {
        val entries = LinkedHashMap<AllowCategory, MutableMap<String, String>>()
        for ((key, reason) in raw) {
            val category = AllowCategory.entries.firstOrNull { key.startsWith(it.dslName + ":") }
                ?: throw GradleException("Unknown catdadSecurity allowlist entry \"$key\".")
            val name = key.removePrefix(category.dslName + ":")
            SecurityAllowList.validate(category.dslName, name, reason)?.let { problem ->
                throw GradleException("CatDad Jr security check refused the allowlist of ${projectPath.get()}: $problem")
            }
            entries.getOrPut(category) { LinkedHashMap() }[name] = reason
        }
        return Allowlist(entries)
    }

    private companion object {
        const val SPEC = "00-shared-platform §9.6(6)"
    }
}
