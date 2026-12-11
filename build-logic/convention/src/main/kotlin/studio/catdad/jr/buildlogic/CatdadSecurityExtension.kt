package studio.catdad.jr.buildlogic

import org.gradle.api.InvalidUserDataException
import org.gradle.api.model.ObjectFactory
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Provider
import org.gradle.api.provider.SetProperty
import studio.catdad.jr.buildlogic.security.AllowCategory
import studio.catdad.jr.buildlogic.security.DependencyAuditor
import studio.catdad.jr.buildlogic.security.PackageContents
import studio.catdad.jr.buildlogic.security.QueryInfo
import studio.catdad.jr.buildlogic.security.SecurityPolicy
import javax.inject.Inject

/**
 * `catdadSecurity { }` — the ONLY escape hatch of the `catdad.security` checks (00-shared-platform §9.6).
 *
 * Each entry names one exact item and the spec section (or review record) that permits it:
 *
 * ```
 * catdadSecurity {
 *     permissions.allow("android.permission.VIBRATE", reason = "01-catdad-sketchpad §7: Vibrator is used directly")
 *     exportedComponents.allowInDebuggableBuilds(
 *         "androidx.compose.ui.tooling.PreviewActivity", reason = "Compose previews, debug builds only")
 * }
 * ```
 *
 * What can never be allowlisted: the permissions forbidden by 00 §9.1 and the never-allowlist tier of
 * the WP-C01 review (radio changes, Bluetooth, push, billing, accounts, usage stats, call log, SMS, ad
 * services), privileged exported components (VpnService, NotificationListener, accessibility, IME,
 * device admin, anything behind a `BIND_*` permission), the dependency families named in 00 §9.6(3)
 * and their class paths inside any archive, `androidx.security:security-crypto`, the emoji2
 * `EmojiCompatInitializer`, and test code: the test frameworks of [SecurityPolicy.testFrameworkRules] as
 * dependencies and androidx.test's exported activities. A `file:` entry admits a local jar but never
 * exempts its content. A `<queries>` entry that the audit cannot read exactly as the platform does (rule
 * `manifest.malformed-query`) cannot be allowlisted either.
 * An entry that no variant needs fails the build (rule `allowlist.unused`).
 *
 * Entries only go in through [SecurityAllowList.allow] / [SecurityAllowList.allowInDebuggableBuilds],
 * which validate them; the check tasks validate every entry again when they run.
 */
abstract class CatdadSecurityExtension @Inject constructor(objects: ObjectFactory) {

    /** `<uses-permission>` names that the module's spec allows (00 §9.1: "anything not listed is forbidden"). */
    val permissions: SecurityAllowList = objects.allowList(AllowCategory.PERMISSION)

    /** Fully qualified names of components that may be `android:exported="true"` besides the entry activity (00 §9.2). */
    val exportedComponents: SecurityAllowList = objects.allowList(AllowCategory.EXPORTED_COMPONENT)

    /** ContentProviders other than FileProvider and the App Startup provider (00 §9.2). */
    val providers: SecurityAllowList = objects.allowList(AllowCategory.PROVIDER)

    /** App Startup initializers that were reviewed and are not on the built-in known-safe list. */
    val startupInitializers: SecurityAllowList = objects.allowList(AllowCategory.STARTUP_INITIALIZER)

    /** Custom `<permission>` declarations (the androidx.core dynamic-receiver permission is already known-safe). */
    val declaredPermissions: SecurityAllowList = objects.allowList(AllowCategory.DECLARED_PERMISSION)

    /**
     * `group:name` of a dependency that matches a pattern / extended deny rule but was approved by the
     * 00 §9.5 dependency review, or `file:<path>` for a local jar a spec requires.
     */
    val dependencies: SecurityAllowList = objects.allowList(AllowCategory.DEPENDENCY)

    /** Non-debuggable build types that are never shipped and may skip R8 (e.g. baseline-profile generation). */
    val unminifiedBuildTypes: SecurityAllowList = objects.allowList(AllowCategory.UNMINIFIED_BUILD_TYPE)

    /**
     * `<queries>` entries (package visibility: which other apps this app can see) that the module's spec allows.
     * Default deny (00 §9.2): every `<package>`, `<provider>` and `<intent>` query in the merged manifest fails the
     * build unless it is named here, except the known-safe text-to-speech engine query that `:core:speech`
     * declares. An entry is the text the failure message and the report print:
     *
     * ```
     * queries.allow("intent action=android.intent.action.MAIN category=android.intent.category.LAUNCHER", reason = "04 §7.2")
     * queries.allow("package com.example.other", reason = "<spec section>")
     * queries.allow("provider com.example.documents", reason = "<spec section>")
     * ```
     *
     * Like a permission, a query that a library module declares is allowlisted in that module and in every app
     * that merges it.
     */
    val queries: SecurityAllowList = objects.allowList(AllowCategory.QUERY)

    /**
     * File names of the native libraries the final package may hold under `lib/<abi>/` (00 §4: "no native code
     * unless a per-app spec justifies it"). Defaults to the libraries 00 §4 accepts: Compose's
     * `libandroidx.graphics.path.so`, Ink's `libink.so` and sqlite-bundled's `libsqliteJni.so`. A module that
     * needs another one adds it here, citing its spec in a comment: `nativeLibraries.add("libfoo.so")`.
     * Every library must still be ELF and 16 KB aligned; anything outside `lib/<abi>/` always fails.
     */
    val nativeLibraries: SetProperty<String> =
        objects.setProperty(String::class.java).value(PackageContents.DEFAULT_NATIVE_LIBRARIES)

    internal val all: List<SecurityAllowList>
        get() = listOf(
            permissions, exportedComponents, providers, startupInitializers, declaredPermissions, dependencies,
            unminifiedBuildTypes, queries,
        )

    private fun ObjectFactory.allowList(category: AllowCategory): SecurityAllowList =
        newInstance(SecurityAllowList::class.java, category.dslName, this)
}

/** One category of exceptions inside `catdadSecurity { }`. */
abstract class SecurityAllowList @Inject constructor(
    /** The DSL name of the category, e.g. `permissions`. */
    val name: String,
    objects: ObjectFactory,
) {

    // Not public: entries only go in through allow() / allowInDebuggableBuilds(), which validate them
    // (WP-C01 review M3). The check task validates them once more when it runs.
    private val everyVariant: MapProperty<String, String> = objects.mapProperty(String::class.java, String::class.java)
    private val debuggableOnly: MapProperty<String, String> = objects.mapProperty(String::class.java, String::class.java)

    /** name -> reason, in effect for every variant (read-only view). */
    internal val entries: Provider<Map<String, String>> get() = everyVariant

    /** name -> reason, in effect for debuggable variants only (read-only view). */
    internal val debuggableEntries: Provider<Map<String, String>> get() = debuggableOnly

    /** Allows [name] in every build of this module. [reason] must cite the spec section that permits it. */
    fun allow(name: String, reason: String) {
        validate(this.name, name, reason)?.let { throw InvalidUserDataException(it) }
        everyVariant.put(name, reason)
    }

    /** Allows [name] in debuggable builds only (debug tooling that never ships). */
    fun allowInDebuggableBuilds(name: String, reason: String) {
        validate(this.name, name, reason)?.let { throw InvalidUserDataException(it) }
        debuggableOnly.put(name, reason)
    }

    internal companion object {
        /** The error for an entry that must be refused, or null when it is acceptable. Used by the DSL and the task. */
        internal fun validate(category: String, item: String, reason: String): String? {
            val where = "catdadSecurity { $category.allow(\"$item\", …) }"
            if (item.isBlank()) return "$where: the name must not be blank."
            if (reason.isBlank()) {
                return "$where: a reason is required. Cite the spec section or review record that permits this exception."
            }
            return notAllowlistable(category, item)?.let { why ->
                "$where: this can never be allowlisted. $why Never weaken a security check to make a build pass " +
                    "(${SecurityPolicy.BRIEFING} §1.10)."
            }
        }

        /** Why [item] can never be allowlisted in [category], or null when an entry is acceptable. */
        internal fun notAllowlistable(category: String, item: String): String? = when (category) {
            AllowCategory.PERMISSION.dslName ->
                SecurityPolicy.forbiddenPermissionReason(item)?.let {
                    "$item is forbidden by 00-shared-platform §9.1 (and the never-allowlist tier of the WP-C01 review): $it"
                }

            AllowCategory.EXPORTED_COMPONENT.dslName ->
                if (item.startsWith(SecurityPolicy.ANDROIDX_TEST_PACKAGE)) {
                    "$item comes from androidx.test (e.g. InstrumentationActivityInvoker): test code that any app " +
                        "could start. It must never be exported from an app, also not from a debug build; keep " +
                        "androidx.test in testImplementation / androidTestImplementation (WP-C03 security review L3)."
                } else {
                    null
                }

            AllowCategory.STARTUP_INITIALIZER.dslName ->
                if (item == SecurityPolicy.EMOJI_COMPAT_INITIALIZER) {
                    "EmojiCompatInitializer must be removed from the manifest (00-shared-platform §9.2)."
                } else {
                    null
                }

            AllowCategory.DEPENDENCY.dslName -> when {
                item.startsWith(DependencyAuditor.FILE_PREFIX) -> null
                item.count { it == ':' } != 1 ->
                    "A dependency entry must be \"group:name\" (no version) or \"file:<path>\"; got \"$item\"."

                else -> {
                    val (group, module) = item.split(':')
                    SecurityPolicy.hardDenyRules.firstOrNull { it.matches(group, module) }
                        ?.let { "$item is ${it.label}, forbidden by 00-shared-platform §9.6(3)." }
                        ?: SecurityPolicy.testFrameworkRules.firstOrNull { it.matches(group, module) }?.let {
                            "$item is test code (${it.label}): it belongs in testImplementation / " +
                                "androidTestImplementation, never on an app's runtime classpath (docs/build/README.md §3.1)."
                        }
                }
            }

            AllowCategory.UNMINIFIED_BUILD_TYPE.dslName ->
                if (item == "release") {
                    "The release build type is what ships: it must run R8 with shrinking (00-shared-platform §3.1)."
                } else {
                    null
                }

            AllowCategory.QUERY.dslName ->
                if (QueryInfo.isEntryForm(item)) {
                    null
                } else {
                    "A queries entry must be written the way the failure message and the security report print it: " +
                        "\"package <name>\", \"provider <authority>\", or \"intent\" followed by its parts in this " +
                        "order: action=, category= (sorted), scheme=, host=, mimeType=; got \"$item\"."
                }

            else -> null
        }
    }
}
