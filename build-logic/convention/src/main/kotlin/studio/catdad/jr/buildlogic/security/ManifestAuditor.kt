package studio.catdad.jr.buildlogic.security

internal class ManifestPolicy(
    val moduleKind: ModuleKind,
    /** True for debuggable variants (the `debug` build type). */
    val debuggable: Boolean,
    val allowlist: Allowlist,
    /** The level a manifest that ships must target: `android-targetSdk` of the version catalog (00 §2). */
    val targetSdk: Int,
)

/**
 * Audits one merged manifest against 00-shared-platform §9.1, §9.2 and §9.6 (checks 1, 2, 4, 6).
 * Pure function over [ManifestModel]; unit-tested without Gradle.
 */
internal object ManifestAuditor {

    private const val S_PERMISSIONS = "00-shared-platform §9.1, §9.6(1)"
    private const val S_COMPONENTS = "00-shared-platform §9.2, §9.6(2)"
    private const val S_QUERIES = "00-shared-platform §9.2 (known-safe merged entries)"
    private const val S_BACKUP = "00-shared-platform §8.8, §9.6(4)"
    private const val S_RELEASE = "00-shared-platform §9.6(6)"
    private const val S_TARGET = "00-shared-platform §2 (targetSdk), §9.2"
    private const val MERGER_HINT =
        "If a library injects it, build/outputs/logs/manifest-merger-<variant>-report.txt names the source"

    fun audit(model: ManifestModel, policy: ManifestPolicy): AuditResult {
        val out = AuditCollector()
        out.fact("package: ${model.packageName}" + if (model.compiled) " (compiled manifest)" else "")
        auditNamespaces(model, out)
        auditManifestElement(model, policy, out)
        auditTargetSdk(model, policy, out)
        auditPermissions(model, policy, out)
        auditDeclaredPermissions(model, policy, out)
        auditApplication(model, policy, out)
        auditComponents(model, policy, out)
        auditQueries(model, policy, out)
        return out.result()
    }

    // ---------------------------------------------------------------------------------------------
    // <queries>: package visibility, default deny (00 §9.2, amended 2026-12-09)
    // ---------------------------------------------------------------------------------------------

    private fun auditQueries(model: ManifestModel, policy: ManifestPolicy, out: AuditCollector) {
        if (model.queries.isEmpty()) {
            out.fact("queries: (none)")
            return
        }
        out.fact("queries:")
        for (query in model.queries.distinct()) {
            val knownSafe = SecurityPolicy.knownSafeQueries[query.entry]
            val allowedReason = policy.allowlist.reason(AllowCategory.QUERY, query.entry)
            when {
                query.problem != null -> out.violation(
                    rule = "manifest.malformed-query",
                    what = "A <queries> entry that the audit cannot judge: ${query.entry} (${query.problem}).",
                    why = "A <queries> entry makes other apps on the child's device visible to this app. The audit " +
                        "accepts only <package android:name>, <provider android:authorities> and <intent> with " +
                        "<action>, <category> and <data android:scheme|host|mimeType>, written so that it reads them " +
                        "exactly as the platform does.",
                    fix = "Remove the element, or write it in the plain form ($MERGER_HINT). This cannot be allowlisted.",
                    spec = S_QUERIES,
                )

                knownSafe != null -> out.fact("  - ${query.entry}  [known-safe §9.2: $knownSafe]")

                allowedReason != null -> {
                    out.used(AllowCategory.QUERY, query.entry)
                    out.fact("  - ${query.entry}  [allowlisted: $allowedReason]")
                }

                else -> out.violation(
                    rule = "manifest.unlisted-query",
                    what = "Package-visibility query not allowed for this module: ${query.entry}",
                    why = "A <queries> entry makes other apps on the child's device visible to this app, and which apps " +
                        "a family has installed is nobody's business. Every entry must be listed in the app's spec; " +
                        "only the text-to-speech engine query of :core:speech is known-safe (00 §9.2).",
                    fix = "Remove it ($MERGER_HINT; a library's entry is removed with tools:node=\"remove\"). Only if " +
                        "the app's spec lists this query, declare it in the module's build file, and in every app " +
                        "that merges the module: catdadSecurity { queries.allow(\"${query.entry}\", reason = \"<spec section>\") }",
                    spec = S_QUERIES,
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Namespaces, <manifest> attributes, <instrumentation>
    // ---------------------------------------------------------------------------------------------

    private fun auditNamespaces(model: ManifestModel, out: AuditCollector) {
        for (problem in model.namespaceProblems) {
            out.violation(
                rule = "manifest.foreign-namespace",
                what = "Namespace trick in the manifest: $problem.",
                why = "The platform reads manifest elements by their local name and attributes by resource id, so a " +
                    "prefixed element such as <x:uses-permission> still grants the permission, and aapt2 compiles the " +
                    "private namespace .../apk/prv/res/android to the real android attributes. Only elements without " +
                    "a namespace and attributes without one, in android: or in tools: are accepted.",
                fix = "Write the element without a prefix and use android: for its attributes ($MERGER_HINT). " +
                    "This cannot be allowlisted.",
                spec = S_RELEASE,
            )
        }
    }

    private fun auditManifestElement(model: ManifestModel, policy: ManifestPolicy, out: AuditCollector) {
        for (name in listOf("sharedUserId", "sharedUserMaxSdkVersion")) {
            val value = model.manifestAttributes[name] ?: continue
            out.violation(
                rule = "manifest.shared-user-id",
                what = "<manifest> has android:$name=\"$value\".",
                why = "A shared user id merges this app's sandbox (files, PIN store, permissions) with every other app " +
                    "signed with the same key and using the same id. It is deprecated and never needed.",
                fix = "Remove the attribute ($MERGER_HINT). This cannot be allowlisted.",
                spec = S_COMPONENTS,
            )
        }
        if (policy.debuggable) return
        for (instrumentation in model.instrumentation) {
            out.violation(
                rule = "manifest.instrumentation",
                what = "<instrumentation> $instrumentation in a non-debuggable (release) variant.",
                why = "Instrumentation runs code inside the target app's process with its permissions; it belongs " +
                    "to test APKs only.",
                fix = "Remove the <instrumentation> element from the main manifest ($MERGER_HINT).",
                spec = S_RELEASE,
            )
        }
        val testOnly = model.applicationAttributes?.get("testOnly")
        if (testOnly != null && testOnly != "false") {
            out.violation(
                rule = "manifest.test-only",
                what = "android:testOnly=\"$testOnly\" on <application> in a non-debuggable (release) variant.",
                why = "A test-only package can only be installed with adb install -t; it is a build that was meant for testing.",
                fix = "Remove android:testOnly from every manifest and do not pass android.injected.testOnly for release builds.",
                spec = S_RELEASE,
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // <uses-sdk>: the target level (00 §2; WP-C07 re-review)
    // ---------------------------------------------------------------------------------------------

    /**
     * An app's manifest must target exactly [ManifestPolicy.targetSdk]. The target level switches platform
     * protections on: package visibility is filtered only for apps that target 30 or later, so below that
     * the `<queries>` audit would mean nothing. A library's manifest carries no target (AGP writes only
     * `minSdkVersion` there, and the app's level wins when it is merged), and neither does a configuration
     * split that bundletool writes (measured: `minSdkVersion` only; the platform takes the level of the base
     * APK). So for those a missing target passes, and one that is there must be the same.
     *
     * The level to compare with comes from the version catalog. A catalog that pins a level below 30 would
     * make every manifest agree with it and switch the filter off all the same, so that fails here too.
     */
    private fun auditTargetSdk(model: ManifestModel, policy: ManifestPolicy, out: AuditCollector) {
        val expected = policy.targetSdk.toString()
        val isApp = policy.moduleKind == ModuleKind.APPLICATION
        val filteredFrom = SecurityPolicy.PACKAGE_VISIBILITY_TARGET_SDK
        fun wrong(
            what: String,
            fix: String = "Remove targetSdk from the module's build file and <uses-sdk> from its manifests: " +
                "catdad.android.application sets the level from the catalog ($MERGER_HINT). This cannot be allowlisted.",
        ) = out.violation(
            rule = "manifest.target-sdk",
            what = what,
            why = "The target level decides which platform protections apply to the app. Android filters which " +
                "other apps an app can see only for apps that target $filteredFrom or later: below that, <queries> means " +
                "nothing and every installed app is visible. Every manifest that ships must target the level " +
                "pinned in gradle/libs.versions.toml (android-targetSdk = $expected), nothing else.",
            fix = fix,
            spec = S_TARGET,
        )
        if (policy.targetSdk < filteredFrom) {
            wrong(
                "The level that every manifest must target, android-targetSdk = $expected in gradle/libs.versions.toml, is below $filteredFrom.",
                fix = "Set android-targetSdk in gradle/libs.versions.toml to the level of 00-shared-platform §2. This cannot be allowlisted.",
            )
        }
        if (model.usesSdk.isEmpty()) {
            if (isApp) wrong("The manifest has no <uses-sdk> element, so it names no target level; it must be \"$expected\".")
            else out.fact("targetSdkVersion: (no <uses-sdk>)")
            return
        }
        if (model.usesSdk.size > 1) {
            wrong("The manifest has ${model.usesSdk.size} <uses-sdk> elements; it must have one, so that the level does not depend on which one is read.")
        }
        for (usesSdk in model.usesSdk) {
            val target = usesSdk.targetSdkVersion
            when {
                usesSdk.problem != null -> wrong("A <uses-sdk> element that the audit cannot judge: ${usesSdk.problem}.")

                target == null && isApp -> wrong(
                    "<uses-sdk> has no android:targetSdkVersion; it must be \"$expected\". (The platform then takes " +
                        "android:minSdkVersion as the target.)",
                )

                target == null -> out.fact("targetSdkVersion: (none; a library or a split takes the level of its app)")

                target != expected -> wrong("<uses-sdk> has android:targetSdkVersion=\"$target\"; it must be exactly \"$expected\".")

                else -> out.fact("targetSdkVersion: $target")
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // <uses-permission>
    // ---------------------------------------------------------------------------------------------

    private fun dynamicReceiverPermission(model: ManifestModel): String =
        model.packageName + SecurityPolicy.DYNAMIC_RECEIVER_PERMISSION_SUFFIX

    private fun auditPermissions(model: ManifestModel, policy: ManifestPolicy, out: AuditCollector) {
        val dynamicReceiver = dynamicReceiverPermission(model)
        if (model.usesPermissions.isEmpty()) out.fact("uses-permission: (none)")
        for (permission in model.usesPermissions.distinct()) {
            val forbidden = SecurityPolicy.forbiddenPermissionReason(permission)
            val allowedReason = policy.allowlist.reason(AllowCategory.PERMISSION, permission)
            when {
                permission.isEmpty() -> out.violation(
                    rule = "manifest.malformed",
                    what = "A <uses-permission> element has no android:name.",
                    why = "The permission audit cannot classify it.",
                    fix = "Remove the element or give it a name.",
                    spec = S_PERMISSIONS,
                )

                forbidden != null -> out.violation(
                    rule = "manifest.forbidden-permission",
                    what = "Forbidden permission in the merged manifest: $permission",
                    why = forbidden,
                    fix = "Remove the <uses-permission>. $MERGER_HINT; then drop that dependency, or strip the " +
                        "permission with tools:node=\"remove\" in a manifest and report the library " +
                        "(SUBAGENT-BRIEFING §1.2). This permission cannot be allowlisted.",
                    spec = S_PERMISSIONS,
                )

                permission == dynamicReceiver -> {
                    val declaration = model.declaredPermissions.firstOrNull { it.tag == "permission" && it.name == permission }
                    if (declaration?.protectionLevel == "signature") {
                        out.fact("uses-permission $permission  [known-safe §9.2: signature-level, from androidx.core]")
                    } else {
                        out.violation(
                            rule = "manifest.known-safe-guard-missing",
                            what = "$permission is used but is not declared with android:protectionLevel=\"signature\" " +
                                "(found: ${declaration?.protectionLevel ?: "no <permission> declaration"}).",
                            why = "The known-safe entry in 00 §9.2 is the signature-level permission androidx.core declares. " +
                                "Without the signature guard another app could hold it.",
                            fix = "Do not redeclare or override this permission; keep the androidx.core version from the catalog.",
                            spec = S_COMPONENTS,
                        )
                    }
                }

                allowedReason != null -> {
                    out.used(AllowCategory.PERMISSION, permission)
                    out.fact("uses-permission $permission  [allowlisted: $allowedReason]")
                }

                else -> out.violation(
                    rule = "manifest.unlisted-permission",
                    what = "Permission not allowed for this module: $permission",
                    why = "Every permission must be listed in the app's spec; anything not listed is forbidden (00 §9.1).",
                    fix = "Remove it ($MERGER_HINT). Only if the app's spec lists this permission, declare it in the " +
                        "module's build file: catdadSecurity { permissions.allow(\"$permission\", reason = \"<spec section>\") }",
                    spec = S_PERMISSIONS,
                )
            }
        }
    }

    private fun auditDeclaredPermissions(model: ManifestModel, policy: ManifestPolicy, out: AuditCollector) {
        val dynamicReceiver = dynamicReceiverPermission(model)
        for (declared in model.declaredPermissions) {
            val allowedReason = policy.allowlist.reason(AllowCategory.DECLARED_PERMISSION, declared.name)
            when {
                declared.tag == "permission" && declared.name == dynamicReceiver -> {
                    if (declared.protectionLevel == "signature") {
                        out.fact("permission ${declared.name} protectionLevel=signature  [known-safe §9.2]")
                    } else if (dynamicReceiver !in model.usesPermissions) {
                        // The uses-permission branch reports this when the permission is also used.
                        out.violation(
                            rule = "manifest.known-safe-guard-missing",
                            what = "${declared.name} is declared with protectionLevel=${declared.protectionLevel ?: "(default: normal)"}.",
                            why = "It must be signature-level so that no other app can hold it (00 §9.2).",
                            fix = "Do not redeclare or override this permission; keep the androidx.core version from the catalog.",
                            spec = S_COMPONENTS,
                        )
                    }
                }

                declared.tag == "permission" && allowedReason != null -> {
                    out.used(AllowCategory.DECLARED_PERMISSION, declared.name)
                    out.fact("permission ${declared.name} protectionLevel=${declared.protectionLevel}  [allowlisted: $allowedReason]")
                }

                else -> out.violation(
                    rule = "manifest.declared-permission",
                    what = "The merged manifest declares <${declared.tag}> ${declared.name}.",
                    why = "Custom permissions are extra attack surface that no CatDad Jr app needs; only the " +
                        "androidx.core dynamic-receiver permission is known-safe (00 §9.2).",
                    fix = "Remove the declaration ($MERGER_HINT). If a spec requires it: " +
                        "catdadSecurity { declaredPermissions.allow(\"${declared.name}\", reason = \"<spec section>\") }",
                    spec = S_COMPONENTS,
                )
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // <application> attributes
    // ---------------------------------------------------------------------------------------------

    private fun auditApplication(model: ManifestModel, policy: ManifestPolicy, out: AuditCollector) {
        val attributes = model.applicationAttributes
        if (attributes == null) {
            if (policy.moduleKind == ModuleKind.APPLICATION) {
                out.violation(
                    rule = "manifest.malformed",
                    what = "The merged manifest has no <application> element.",
                    why = "The application-level security attributes cannot be checked.",
                    fix = "Start from templates/app/src/main/AndroidManifest.xml.",
                    spec = S_COMPONENTS,
                )
            }
            return
        }
        fun shown(name: String) = "$name=${attributes[name] ?: "(absent)"}"
        out.fact(
            "application: " + listOf(
                "allowBackup", "dataExtractionRules", "intentMatchingFlags", "debuggable", "usesCleartextTraffic",
                "networkSecurityConfig", "backupAgent",
            ).joinToString(" ", transform = ::shown),
        )

        // --- Rules for every module kind: a library must not smuggle these into the apps. ---
        val cleartext = attributes["usesCleartextTraffic"]
        if (cleartext != null && cleartext != "false") {
            out.violation(
                rule = "manifest.cleartext-traffic",
                what = "android:usesCleartextTraffic=\"$cleartext\" on <application>.",
                why = "The apps have no network access at all; nothing may enable cleartext traffic.",
                fix = "Remove the attribute ($MERGER_HINT).",
                spec = S_RELEASE,
            )
        }
        attributes["networkSecurityConfig"]?.let { value ->
            out.violation(
                rule = "manifest.network-security-config",
                what = "android:networkSecurityConfig=\"$value\" on <application>.",
                why = "An offline app needs no network security config; one could permit cleartext or user CAs.",
                fix = "Remove the attribute and the XML resource ($MERGER_HINT).",
                spec = S_RELEASE,
            )
        }
        attributes["backupAgent"]?.let { value ->
            out.violation(
                rule = "manifest.backup-agent",
                what = "android:backupAgent=\"$value\" on <application>.",
                why = "A custom BackupAgent can back up any file and bypass the dataExtractionRules that keep the " +
                    "parent PIN out of backups (00 §6.6, §8.8).",
                fix = "Remove the attribute; backups are controlled by res/xml/data_extraction_rules.xml only.",
                spec = S_BACKUP,
            )
        }
        val debuggable = attributes["debuggable"]
        if (!policy.debuggable && debuggable != null && debuggable != "false") {
            out.violation(
                rule = "manifest.release-debuggable",
                what = "android:debuggable=\"$debuggable\" in a non-debuggable (release) variant.",
                why = "A debuggable release lets anyone with adb read the app's private data, PIN hash included.",
                fix = "Remove android:debuggable from every manifest and keep isDebuggable = false for release.",
                spec = S_RELEASE,
            )
        }

        if (policy.moduleKind != ModuleKind.APPLICATION) return

        // --- Rules for app modules: the attributes that must be present. ---
        val flags = attributes["intentMatchingFlags"]
        if (flags != SecurityPolicy.INTENT_MATCHING_ENFORCE) {
            out.violation(
                rule = "manifest.intent-matching-flags",
                what = "<application> has android:intentMatchingFlags=${flags?.let { "\"$it\"" } ?: "(absent)"}; " +
                    "it must be exactly \"${SecurityPolicy.INTENT_MATCHING_ENFORCE}\".",
                why = "Android 16 Safer Intents: without it other apps can reach components with intents that " +
                    "do not match their filters. \"none\" and \"allowNullAction\" both weaken it.",
                fix = "Set android:intentMatchingFlags=\"enforceIntentFilter\" on <application> " +
                    "(see templates/app/src/main/AndroidManifest.xml).",
                spec = S_COMPONENTS,
            )
        }
        val allowBackup = attributes["allowBackup"]
        if (allowBackup != "true" && allowBackup != "false") {
            out.violation(
                rule = "manifest.allow-backup",
                what = "<application> has android:allowBackup=${allowBackup?.let { "\"$it\"" } ?: "(absent)"}; " +
                    "it must be the literal \"true\" or \"false\".",
                why = "Backup behaviour must be an explicit decision, never a platform default (00 §8.8).",
                fix = "Set android:allowBackup=\"true\" (the suite default) on <application>.",
                spec = S_BACKUP,
            )
        }
        val rules = attributes["dataExtractionRules"]
        val validRules = rules != null && if (model.compiled) {
            COMPILED_APP_RESOURCE.matches(rules)
        } else {
            BackupRulesAuditor.resourceName(rules) != null
        }
        if (!validRules) {
            out.violation(
                rule = "manifest.data-extraction-rules",
                what = "<application> has android:dataExtractionRules=${rules?.let { "\"$it\"" } ?: "(absent)"}; " +
                    "it must point at an @xml/ resource in this module.",
                why = "Without rules, cloud backup and device transfer copy everything, including the parent PIN " +
                    "store. This holds even with allowBackup=\"false\": device-to-device transfer can still run.",
                fix = "Copy templates/app/src/main/res/xml/data_extraction_rules.xml into the module and set " +
                    "android:dataExtractionRules=\"@xml/data_extraction_rules\".",
                spec = S_BACKUP,
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Components
    // ---------------------------------------------------------------------------------------------

    private fun auditComponents(model: ManifestModel, policy: ManifestPolicy, out: AuditCollector) {
        // The entry activity: exported, MAIN/LAUNCHER filters only. One per app, none in libraries.
        val launcherEntries = if (policy.moduleKind == ModuleKind.APPLICATION) {
            model.components.filter {
                it.exportedState == ExportedState.EXPORTED && it.isLauncherEntry &&
                    policy.allowlist.reason(AllowCategory.EXPORTED_COMPONENT, it.name) == null
            }
        } else {
            emptyList()
        }
        val entryActivity = launcherEntries.firstOrNull()
        launcherEntries.drop(1).forEach { extra ->
            out.violation(
                rule = "manifest.exported-component",
                what = "More than one exported MAIN/LAUNCHER activity: ${extra.name} (entry activity is ${entryActivity?.name}).",
                why = "An app has exactly one entry activity (00 §9.2). A second launcher entry is usually injected by a library.",
                fix = "Remove it ($MERGER_HINT), or mark it android:exported=\"false\".",
                spec = S_COMPONENTS,
            )
        }

        if (model.components.isEmpty()) out.fact("components: (none)") else out.fact("components:")
        for (component in model.components) {
            when {
                component.kind == ComponentKind.PROVIDER && component.name == SecurityPolicy.INITIALIZATION_PROVIDER ->
                    auditInitializationProvider(component, policy, out)

                component.kind == ComponentKind.PROVIDER && component.name == SecurityPolicy.FILE_PROVIDER ->
                    auditFileProvider(component, out)

                component.kind == ComponentKind.RECEIVER && component.name == SecurityPolicy.PROFILE_INSTALL_RECEIVER ->
                    auditProfileInstallReceiver(component, out)

                else -> {
                    // Providers write their own report line; everything else gets one from auditExported.
                    if (component.kind == ComponentKind.PROVIDER) auditOtherProvider(component, policy, out)
                    auditExported(
                        component,
                        isEntryActivity = component === entryActivity,
                        policy = policy,
                        out = out,
                        reportFact = component.kind != ComponentKind.PROVIDER,
                    )
                }
            }
            auditIntentMatchingOverride(component, out)
            auditPrivilegedComponent(component, out)
        }
    }

    private fun exportedLabel(component: ComponentInfo): String = when (component.exportedState) {
        ExportedState.EXPORTED -> "exported=true"
        ExportedState.NOT_EXPORTED -> "exported=false"
        ExportedState.IMPLICIT_NOT_EXPORTED -> "exported=(absent, no intent filter: not exported)"
        ExportedState.MISSING_WITH_INTENT_FILTER -> "exported=(absent, has intent filter)"
        ExportedState.NOT_LITERAL -> "exported=${component.exportedAttr}"
    }

    private fun auditExported(
        component: ComponentInfo,
        isEntryActivity: Boolean,
        policy: ManifestPolicy,
        out: AuditCollector,
        reportFact: Boolean,
    ) {
        val label = "  - ${component.describe()} ${exportedLabel(component)}"
        when (component.exportedState) {
            ExportedState.NOT_EXPORTED, ExportedState.IMPLICIT_NOT_EXPORTED -> if (reportFact) out.fact(label)

            ExportedState.NOT_LITERAL -> out.violation(
                rule = "manifest.exported-not-literal",
                what = "${component.describe()} has android:exported=\"${component.exportedAttr}\".",
                why = "The audit needs the literal true/false; a resource reference could differ per configuration.",
                fix = "Use android:exported=\"false\" (or \"true\" for the entry activity).",
                spec = S_COMPONENTS,
            )

            ExportedState.MISSING_WITH_INTENT_FILTER -> out.violation(
                rule = "manifest.exported-missing",
                what = "${component.describe()} has an intent filter but no android:exported.",
                why = "Components with intent filters must state exported explicitly (required since Android 12).",
                fix = "Add android:exported=\"false\" unless this is the entry activity.",
                spec = S_COMPONENTS,
            )

            ExportedState.EXPORTED -> {
                val allowedReason = policy.allowlist.reason(AllowCategory.EXPORTED_COMPONENT, component.name)
                when {
                    isEntryActivity -> out.fact("$label  [entry activity: MAIN/LAUNCHER only]")

                    allowedReason != null && isPrivileged(component) -> {
                        out.used(AllowCategory.EXPORTED_COMPONENT, component.name)
                        out.violation(
                            rule = "manifest.exported-privileged",
                            what = "${component.describe()} is allowlisted as exported, but it is a privileged component" +
                                (component.permission?.let { " (android:permission=$it)" } ?: "") + ".",
                            why = "VPN services, notification listeners, accessibility services, input methods, device " +
                                "admin receivers and components guarded by a BIND_* permission hand a whole capability to " +
                                "the app. No allowlist entry can make one exported (WP-C01 security review).",
                            fix = "Remove the component and its exportedComponents entry. The Launcher's HOME activity " +
                                "is not affected: it is an ordinary activity.",
                            spec = S_COMPONENTS,
                        )
                    }

                    allowedReason != null -> {
                        out.used(AllowCategory.EXPORTED_COMPONENT, component.name)
                        out.fact("$label  [allowlisted: $allowedReason]")
                    }

                    else -> out.violation(
                        rule = "manifest.exported-component",
                        what = "Exported component in the merged manifest: ${component.describe()}" +
                            (component.permission?.let { " (android:permission=$it)" } ?: ""),
                        why = "Every component must be android:exported=\"false\" except the entry activity " +
                            "(MAIN/LAUNCHER only) and the known-safe AndroidX entries. An exported component is " +
                            "reachable by every other app on the child's device.",
                        fix = "Set android:exported=\"false\" ($MERGER_HINT). If a spec makes this an entry point " +
                            "(e.g. the Launcher's HOME activity): catdadSecurity { exportedComponents.allow(" +
                            "\"${component.name}\", reason = \"<spec section>\") }; use " +
                            "exportedComponents.allowInDebuggableBuilds(...) for debug-only tooling.",
                        spec = S_COMPONENTS,
                    )
                }
            }
        }
    }

    /** Any provider that is not FileProvider or InitializationProvider. Its export state is audited separately. */
    private fun auditOtherProvider(component: ComponentInfo, policy: ManifestPolicy, out: AuditCollector) {
        val allowedReason = policy.allowlist.reason(AllowCategory.PROVIDER, component.name)
        if (allowedReason != null) {
            out.used(AllowCategory.PROVIDER, component.name)
            out.fact("  - ${component.describe()} ${exportedLabel(component)} authorities=${component.authorities}  [allowlisted: $allowedReason]")
            return
        }
        out.violation(
            rule = "manifest.unexpected-provider",
            what = "Unexpected ContentProvider in the merged manifest: ${component.name} (${exportedLabel(component)}).",
            why = "Only androidx.core.content.FileProvider (not exported) and androidx.startup.InitializationProvider " +
                "are allowed (00 §9.2). Library providers run code at app start before anything else.",
            fix = "Remove the provider or the library that adds it ($MERGER_HINT). If a spec requires it: " +
                "catdadSecurity { providers.allow(\"${component.name}\", reason = \"<spec section>\") }",
            spec = S_COMPONENTS,
        )
    }

    private fun auditInitializationProvider(component: ComponentInfo, policy: ManifestPolicy, out: AuditCollector) {
        if (component.isEffectivelyPrivate) {
            out.fact("  - ${component.describe()} ${exportedLabel(component)}  [known-safe §9.2]")
        } else {
            out.violation(
                rule = "manifest.known-safe-guard-missing",
                what = "${component.name} is not android:exported=\"false\" (${exportedLabel(component)}).",
                why = "The known-safe entry in 00 §9.2 is the non-exported App Startup provider.",
                fix = "Do not override the provider's android:exported; keep the androidx.startup version from the catalog.",
                spec = S_COMPONENTS,
            )
        }
        val initializers = component.metaData.filter { it.value == SecurityPolicy.STARTUP_META_DATA_VALUE }
        for (initializer in initializers) {
            val allowedReason = policy.allowlist.reason(AllowCategory.STARTUP_INITIALIZER, initializer.name)
            when {
                initializer.name == SecurityPolicy.EMOJI_COMPAT_INITIALIZER -> out.violation(
                    rule = "manifest.emoji-compat-initializer",
                    what = "androidx.emoji2's EmojiCompatInitializer survives in the merged manifest.",
                    why = "It loads a downloadable emoji font through Google Play Services at app start. " +
                        "System emoji on API 36+ is enough (00 §9.2).",
                    fix = "Add inside <application> (it is in templates/app/src/main/AndroidManifest.xml):\n" +
                        "  <provider android:name=\"androidx.startup.InitializationProvider\"\n" +
                        "      android:authorities=\"\${applicationId}.androidx-startup\" android:exported=\"false\" tools:node=\"merge\">\n" +
                        "    <meta-data android:name=\"androidx.emoji2.text.EmojiCompatInitializer\" tools:node=\"remove\" />\n" +
                        "  </provider>\n" +
                        "This cannot be allowlisted.",
                    spec = S_COMPONENTS,
                )

                initializer.name in SecurityPolicy.knownSafeStartupInitializers ->
                    out.fact("      initializer ${initializer.name}  [known-safe]")

                allowedReason != null -> {
                    out.used(AllowCategory.STARTUP_INITIALIZER, initializer.name)
                    out.fact("      initializer ${initializer.name}  [allowlisted: $allowedReason]")
                }

                else -> out.violation(
                    rule = "manifest.unknown-startup-initializer",
                    what = "Unknown App Startup initializer in the merged manifest: ${initializer.name}",
                    why = "Initializers run library code at every app start before any of ours. Only reviewed ones " +
                        "are allowed (00 §9.2: anything not known-safe fails the build).",
                    fix = "Review what it does (network? telemetry?). Remove it with tools:node=\"remove\" on its " +
                        "<meta-data>, or after review: catdadSecurity { startupInitializers.allow(" +
                        "\"${initializer.name}\", reason = \"<review result>\") }",
                    spec = S_COMPONENTS,
                )
            }
        }
    }

    private fun auditFileProvider(component: ComponentInfo, out: AuditCollector) {
        if (component.isEffectivelyPrivate) {
            val paths = component.metaData.firstOrNull { it.name == SecurityPolicy.FILE_PROVIDER_PATHS_META_DATA }
            out.fact(
                "  - ${component.describe()} ${exportedLabel(component)} authorities=${component.authorities} " +
                    "paths=${paths?.resource ?: paths?.value ?: "(none)"}  [FileProvider, 00 §8.6]",
            )
        } else {
            out.violation(
                rule = "manifest.fileprovider-exported",
                what = "androidx.core.content.FileProvider is not android:exported=\"false\" (${exportedLabel(component)}).",
                why = "An exported FileProvider hands the share cache to every app; access must go through " +
                    "per-URI grants only (00 §8.6).",
                fix = "Set android:exported=\"false\" and android:grantUriPermissions=\"true\" (see the manifest template).",
                spec = "00-shared-platform §8.6, §9.2",
            )
        }
    }

    private fun auditProfileInstallReceiver(component: ComponentInfo, out: AuditCollector) {
        when {
            component.isEffectivelyPrivate ->
                out.fact("  - ${component.describe()} ${exportedLabel(component)}  [known-safe §9.2]")

            component.exportedState == ExportedState.EXPORTED && component.permission == SecurityPolicy.DUMP_PERMISSION ->
                out.fact(
                    "  - ${component.describe()} exported=true permission=${component.permission}  " +
                        "[known-safe §9.2: DUMP guard present]",
                )

            else -> out.violation(
                rule = "manifest.known-safe-guard-missing",
                what = "${component.name} is exported without android:permission=\"${SecurityPolicy.DUMP_PERMISSION}\" " +
                    "(found: ${exportedLabel(component)}, permission=${component.permission ?: "none"}).",
                why = "00 §9.2 allows this exported receiver only because the DUMP permission restricts callers to " +
                    "adb/system. Without the guard any app could trigger profile installs.",
                fix = "Do not override the receiver (no tools:replace / tools:remove on android:permission); keep the " +
                    "androidx.profileinstaller version from the catalog.",
                spec = S_COMPONENTS,
            )
        }
    }

    private fun auditIntentMatchingOverride(component: ComponentInfo, out: AuditCollector) {
        val flags = component.intentMatchingFlags ?: return
        if (flags == SecurityPolicy.INTENT_MATCHING_ENFORCE) return
        out.violation(
            rule = "manifest.intent-matching-flags",
            what = "${component.describe()} overrides android:intentMatchingFlags=\"$flags\".",
            why = "A component-level value replaces the application-level \"enforceIntentFilter\" and switches " +
                "Safer Intents off (or weakens it) for that component.",
            fix = "Remove the attribute from the component ($MERGER_HINT).",
            spec = S_COMPONENTS,
        )
    }

    /** A component that hands a capability to the app (VPN, notification access, IME, device admin, BIND_*). */
    private fun isPrivileged(component: ComponentInfo): Boolean =
        component.permission?.startsWith(SecurityPolicy.BIND_PERMISSION_PREFIX) == true || privilegedKind(component) != null

    private fun privilegedKind(component: ComponentInfo): String? {
        component.intentFilters.flatMap { it.actions }.firstNotNullOfOrNull { SecurityPolicy.privilegedServiceActions[it] }?.let { return it }
        if (component.metaData.any { it.name == SecurityPolicy.DEVICE_ADMIN_META_DATA }) return "a device admin receiver"
        return when (component.permission) {
            SecurityPolicy.ACCESSIBILITY_SERVICE_PERMISSION -> "an accessibility service"
            "android.permission.BIND_VPN_SERVICE" -> "a VPN service"
            "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE" -> "a notification listener"
            "android.permission.BIND_INPUT_METHOD" -> "an input method"
            "android.permission.BIND_DEVICE_ADMIN" -> "a device admin receiver"
            else -> null
        }
    }

    private fun auditPrivilegedComponent(component: ComponentInfo, out: AuditCollector) {
        val kind = privilegedKind(component) ?: return
        val accessibility = kind == "an accessibility service"
        out.violation(
            rule = if (accessibility) "manifest.accessibility-service" else "manifest.privileged-component",
            what = "${component.describe()} declares $kind.",
            why = if (accessibility) {
                "Accessibility services can read and control the whole screen; no CatDad Jr app declares one " +
                    "(00 §9.1, 04 D2)."
            } else {
                "VPN services see all network traffic, notification listeners read every notification, input methods " +
                    "read everything typed, device admins can lock and wipe the device. No CatDad Jr app declares one " +
                    "(00 §9.1, §9.2, 04 §7.1)."
            },
            fix = "Remove the component ($MERGER_HINT). This cannot be allowlisted.",
            spec = S_PERMISSIONS,
        )
    }

    /** A resource reference of the app itself in a compiled manifest, e.g. `@0x7f0c0000`. */
    private val COMPILED_APP_RESOURCE = Regex("""@0x7f[0-9a-f]{6}""")
}
