package studio.catdad.jr.buildlogic.security

import java.io.File

/**
 * Lint policy of the `catdad.security` plugin (00-shared-platform §9.6 check 5): which lint checks
 * are build-failing, which are switched off, and the guard that stops a module from undoing either.
 */
internal object LintPolicy {

    /** Reported when a configured issue id does not exist; fatal, so the lists below cannot rot. */
    const val UNKNOWN_ISSUE_ID = "UnknownIssueId"

    /**
     * Security lints that are `fatal` in every Android module. All ids exist in lint 32.5.3 (AGP 9.5.3);
     * docs/build/README.md explains how to re-verify the list after an AGP update.
     */
    val SECURITY_LINT_IDS: Set<String> = linkedSetOf(
        // Named in 00 §9.6(5).
        "MissingExplicitUriGrant",
        "ExportedReceiver",
        "UnsafeIntentLaunch",
        "UnspecifiedImmutableFlag",
        // Exported components and intents.
        "ExportedService",
        "ExportedContentProvider",
        "ExportedPreferenceActivity",
        "IntentFilterExportedReceiver",
        "UnsafeImplicitIntentLaunch",
        "MutableImplicitPendingIntent",
        "UnspecifiedRegisterReceiverFlag",
        "UnprotectedSMSBroadcastReceiver",
        "UnsafeProtectedBroadcastReceiver",
        // URI grants and file exposure.
        "GrantAllUris",
        "SetWorldReadable",
        "SetWorldWritable",
        "WorldReadableFiles",
        "WorldWriteableFiles",
        "UnsanitizedFilenameFromContentProvider",
        // Debuggable / backup configuration.
        "HardcodedDebugMode",
        "DataExtractionRules",
        "FullBackupContent",
        // Permissions.
        "QueryAllPackagesPermission",
        "ReservedSystemPermission",
        "SystemPermissionTypo",
        "KnownPermissionError",
        "SignatureOrSystemPermissions",
        // Dynamic code, WebView (both forbidden by 00 §4).
        "UnsafeDynamicallyLoadedCode",
        "UnsafeNativeCodeLocation",
        "SetJavaScriptEnabled",
        "JavascriptInterface",
        "AddJavascriptInterface",
        // Network and TLS misuse: there must be no network code at all, so any hit is a finding.
        "UsingHttp",
        "InsecureBaseConfiguration",
        "AcceptsUserCertificates",
        "TrustAllX509TrustManager",
        "CustomX509TrustManager",
        "BadHostnameVerifier",
        "AllowAllHostnameVerifier",
        "SSLCertificateSocketFactoryCreateSocket",
        "SSLCertificateSocketFactoryGetInsecure",
        // Crypto, identifiers, secrets (00 §6.3, §9.3).
        "TrulyRandom",
        "SecureRandom",
        "GetInstance",
        "HardwareIds",
        "PackagedPrivateKey",
        // Platform internals (00 §4: no reflection on platform internals).
        "PrivateApi",
        "DiscouragedPrivateApi",
        "BlockedPrivateApi",
        "SoonBlockedPrivateApi",
        // Removed or deprecated security providers.
        "DeletedProvider",
        "DeprecatedProvider",
    )

    /**
     * Lint checks that look things up on the network while the build runs (newer-version lookups on
     * Google Maven / Maven Central, and the Google Play SDK Index). Builds must not talk to anything
     * except the Gradle repositories, and versions are pinned on purpose (00-shared-platform §9.5), so
     * these are off. Version and vulnerability reviews are a deliberate step: docs/build/README.md.
     */
    val NETWORK_LINT_IDS: Set<String> = linkedSetOf(
        "NewerVersionAvailable",
        "GradleDependency",
        "AndroidGradlePluginVersion",
        "OutdatedLibrary",
        "RiskyLibrary",
        "PlaySdkIndexNonCompliant",
        "PlaySdkIndexGenericIssues",
        "PlaySdkIndexVulnerability",
        "PlaySdkIndexDeprecated",
    )

    /** Every id that must stay `fatal` in every Android module. */
    val requiredFatal: Set<String> = SECURITY_LINT_IDS + UNKNOWN_ISSUE_ID

    /** The final lint DSL state of one module, as plain data. */
    class Settings(
        val abortOnError: Boolean,
        val checkReleaseBuilds: Boolean,
        val checkOnly: Set<String>,
        val fatal: Set<String>,
        /** DSL set name (`disable`, `ignore`, `informational`, `warning`, `error`) -> ids. */
        val weakerSets: Map<String, Set<String>>,
        val baseline: File?,
        /** `lint.xml` files that apply to the module (lintConfig, module directory and its parents). */
        val lintXmlFiles: List<File>,
    )

    /**
     * Returns what a module's lint configuration does to weaken the security lints; empty when it is
     * intact. Inline suppressions (`tools:ignore`, `@SuppressLint`) are not covered here: they are
     * visible in the code and belong to code review.
     */
    fun weakenings(settings: Settings): List<String> {
        val problems = ArrayList<String>()
        if (!settings.abortOnError) problems += "lint.abortOnError = false (lint errors would no longer fail the build)"
        if (!settings.checkReleaseBuilds) problems += "lint.checkReleaseBuilds = false (release builds would skip the fatal lint checks)"
        if (settings.checkOnly.isNotEmpty()) {
            problems += "lint.checkOnly = ${settings.checkOnly.sorted()} (every other check, the security ones included, would be skipped)"
        }
        settings.baseline?.let {
            problems += "lint.baseline = ${it.name} (a baseline hides existing findings, security findings included)"
        }
        for ((name, ids) in settings.weakerSets) {
            val hit = ids.intersect(requiredFatal).sorted()
            if (hit.isNotEmpty()) problems += "lint.$name contains security checks that must stay fatal: $hit"
        }
        val missing = (requiredFatal - settings.fatal).sorted()
        if (missing.isNotEmpty()) problems += "lint.fatal no longer contains: $missing"
        for (file in settings.lintXmlFiles) {
            val ids = try {
                lintXmlIssueIds(file)
            } catch (e: Exception) {
                problems += "${file.path} cannot be read (${e.message}), so it cannot be shown to leave the security checks alone"
                continue
            }
            val hit = if ("all" in ids) listOf("all") else ids.intersect(requiredFatal).sorted()
            if (hit.isNotEmpty()) problems += "${file.path} reconfigures security checks: $hit"
        }
        return problems
    }

    /** Ids named by `<issue id="A,B">` elements of a lint.xml file. */
    internal fun lintXmlIssueIds(file: File): Set<String> {
        val root = file.inputStream().use { SecureXml.parse(it).documentElement }
        return root.childElements("issue")
            .flatMap { it.plainAttr("id").orEmpty().split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }
}
