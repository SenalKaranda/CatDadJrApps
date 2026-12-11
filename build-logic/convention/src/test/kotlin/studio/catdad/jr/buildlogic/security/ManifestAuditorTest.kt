package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import studio.catdad.jr.buildlogic.SecurityAllowList
import studio.catdad.jr.buildlogic.security.Fixtures.ENTRY_ACTIVITY
import studio.catdad.jr.buildlogic.security.Fixtures.FILE_PROVIDER
import studio.catdad.jr.buildlogic.security.Fixtures.KNOWN_SAFE_COMPONENTS
import studio.catdad.jr.buildlogic.security.Fixtures.KNOWN_SAFE_PERMISSIONS
import studio.catdad.jr.buildlogic.security.Fixtures.PACKAGE
import studio.catdad.jr.buildlogic.security.Fixtures.PROFILE_INSTALL_RECEIVER
import studio.catdad.jr.buildlogic.security.Fixtures.STARTUP_PROVIDER
import studio.catdad.jr.buildlogic.security.Fixtures.allowlist
import studio.catdad.jr.buildlogic.security.Fixtures.audit
import studio.catdad.jr.buildlogic.security.Fixtures.manifestXml
import studio.catdad.jr.buildlogic.security.Fixtures.rules

/** 00-shared-platform §9.1, §9.2, §9.6 checks 1, 2, 4 and 6 on a merged manifest. */
class ManifestAuditorTest {

    private fun usesPermission(name: String) = """<uses-permission android:name="$name" />"""

    // --- Known-safe entries (WP-C01 acceptance: "Known-safe AndroidX entries pass") -----------------

    @Test
    fun `template manifest with the known-safe AndroidX entries passes`() {
        val result = audit(manifestXml())
        assertEquals(emptyList<Violation>(), result.violations)
        assertTrue(result.facts.any { "DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" in it && "known-safe" in it })
        assertTrue(result.facts.any { "InitializationProvider" in it && "known-safe" in it })
        assertTrue(result.facts.any { "ProfileInstallReceiver" in it && "DUMP guard present" in it })
        assertTrue(result.usedAllowlistEntries.isEmpty())
    }

    @Test
    fun `dynamic receiver permission without the signature guard fails`() {
        val topLevel = """
            <permission android:name="$PACKAGE.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" android:protectionLevel="normal" />
            <uses-permission android:name="$PACKAGE.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" />"""
        assertEquals(listOf("manifest.known-safe-guard-missing"), audit(manifestXml(topLevel = topLevel)).rules())
        // Used but never declared: also not the known-safe entry.
        val undeclared = usesPermission("$PACKAGE.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        assertEquals(listOf("manifest.known-safe-guard-missing"), audit(manifestXml(topLevel = undeclared)).rules())
    }

    @Test
    fun `another app's dynamic receiver permission is not known-safe`() {
        val topLevel = usesPermission("com.other.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        assertEquals(listOf("manifest.unlisted-permission"), audit(manifestXml(topLevel = topLevel)).rules())
    }

    @Test
    fun `ProfileInstallReceiver without the DUMP guard fails`() {
        val unguarded = PROFILE_INSTALL_RECEIVER.replace(""" android:permission="android.permission.DUMP"""", "")
        val result = audit(manifestXml(components = ENTRY_ACTIVITY + unguarded))
        assertEquals(listOf("manifest.known-safe-guard-missing"), result.rules())
        assertTrue("android.permission.DUMP" in result.violations.single().what)

        val wrongGuard = PROFILE_INSTALL_RECEIVER.replace("android.permission.DUMP", "android.permission.VIBRATE")
        assertEquals(listOf("manifest.known-safe-guard-missing"), audit(manifestXml(components = ENTRY_ACTIVITY + wrongGuard)).rules())
    }

    @Test
    fun `exported InitializationProvider fails`() {
        val exported = STARTUP_PROVIDER.replace("""android:exported="false"""", """android:exported="true"""")
        assertEquals(listOf("manifest.known-safe-guard-missing"), audit(manifestXml(components = ENTRY_ACTIVITY + exported)).rules())
    }

    @Test
    fun `EmojiCompatInitializer must not survive the merge and cannot be allowlisted`() {
        val withEmoji = STARTUP_PROVIDER.replace(
            "</provider>",
            """<meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer" android:value="androidx.startup" /></provider>""",
        )
        val xml = manifestXml(components = ENTRY_ACTIVITY + withEmoji)
        assertEquals(listOf("manifest.emoji-compat-initializer"), audit(xml).rules())
        val allowed = allowlist(AllowCategory.STARTUP_INITIALIZER to "androidx.emoji2.text.EmojiCompatInitializer")
        assertEquals(listOf("manifest.emoji-compat-initializer"), audit(xml, allowlist = allowed).rules())
    }

    @Test
    fun `unknown startup initializer fails unless allowlisted`() {
        val withUnknown = STARTUP_PROVIDER.replace(
            "</provider>",
            """<meta-data android:name="com.example.TelemetryInitializer" android:value="androidx.startup" /></provider>""",
        )
        val xml = manifestXml(components = ENTRY_ACTIVITY + withUnknown)
        assertEquals(listOf("manifest.unknown-startup-initializer"), audit(xml).rules())
        val allowed = allowlist(AllowCategory.STARTUP_INITIALIZER to "com.example.TelemetryInitializer")
        val result = audit(xml, allowlist = allowed)
        assertEquals(emptyList<Violation>(), result.violations)
        assertEquals(setOf("startupInitializers:com.example.TelemetryInitializer"), result.usedAllowlistEntries)
    }

    // --- Permissions (00 §9.1) ----------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(
        strings = [
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.ACCESS_WIFI_STATE",
            "android.permission.ACCESS_LOCAL_NETWORK",
            "com.google.android.gms.permission.AD_ID",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_COARSE_LOCATION",
            "android.permission.ACCESS_BACKGROUND_LOCATION",
            "android.permission.ACCESS_MEDIA_LOCATION",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.READ_CONTACTS",
            "android.permission.READ_PHONE_STATE",
            "android.permission.CAMERA",
            "android.permission.RECORD_AUDIO",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "android.permission.QUERY_ALL_PACKAGES",
            "android.permission.ACCESS_HIDDEN_PROFILES",
            "android.permission.BIND_ACCESSIBILITY_SERVICE",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.POST_NOTIFICATIONS",
        ],
    )
    fun `every permission of 00 section 9_1 fails and cannot be allowlisted`(permission: String) {
        val xml = manifestXml(topLevel = KNOWN_SAFE_PERMISSIONS + usesPermission(permission))
        val plain = audit(xml)
        assertEquals(listOf("manifest.forbidden-permission"), plain.rules())
        assertTrue(permission in plain.violations.single().what)
        assertTrue("§9.1" in plain.violations.single().spec)

        val allowed = audit(xml, allowlist = allowlist(AllowCategory.PERMISSION to permission))
        assertEquals(listOf("manifest.forbidden-permission"), allowed.rules())
        assertTrue(allowed.usedAllowlistEntries.isEmpty())
    }

    @Test
    fun `sdk-23 flavoured uses-permission elements are audited too`() {
        val xml = manifestXml(topLevel = """<uses-permission-sdk-23 android:name="android.permission.INTERNET" />""")
        assertEquals(listOf("manifest.forbidden-permission"), audit(xml).rules())
    }

    @Test
    fun `a permission that is not listed fails until the module allowlists it`() {
        val xml = manifestXml(topLevel = usesPermission("android.permission.VIBRATE"))
        val plain = audit(xml)
        assertEquals(listOf("manifest.unlisted-permission"), plain.rules())
        assertTrue("catdadSecurity { permissions.allow(\"android.permission.VIBRATE\"" in plain.violations.single().fix)

        val allowed = audit(xml, allowlist = allowlist(AllowCategory.PERMISSION to "android.permission.VIBRATE"))
        assertEquals(emptyList<Violation>(), allowed.violations)
        assertEquals(setOf("permissions:android.permission.VIBRATE"), allowed.usedAllowlistEntries)
    }

    @Test
    fun `custom permission declarations fail unless allowlisted`() {
        val xml = manifestXml(topLevel = """<permission android:name="$PACKAGE.CUSTOM" android:protectionLevel="signature" />""")
        assertEquals(listOf("manifest.declared-permission"), audit(xml).rules())
        val allowed = allowlist(AllowCategory.DECLARED_PERMISSION to "$PACKAGE.CUSTOM")
        assertEquals(emptyList<Violation>(), audit(xml, allowlist = allowed).violations)
        val group = manifestXml(topLevel = """<permission-group android:name="$PACKAGE.GROUP" />""")
        assertEquals(listOf("manifest.declared-permission"), audit(group, allowlist = allowlist(AllowCategory.DECLARED_PERMISSION to "$PACKAGE.GROUP")).rules())
    }

    // --- Exported components (00 §9.2) --------------------------------------------------------------

    @Test
    fun `exported receiver fails`() {
        val receiver = """<receiver android:name="$PACKAGE.BootReceiver" android:exported="true" />"""
        val result = audit(manifestXml(components = KNOWN_SAFE_COMPONENTS + receiver))
        assertEquals(listOf("manifest.exported-component"), result.rules())
        val violation = result.violations.single()
        assertTrue("<receiver> $PACKAGE.BootReceiver" in violation.what)
        assertTrue("§9.2" in violation.spec)
        assertTrue("exportedComponents.allow(\"$PACKAGE.BootReceiver\"" in violation.fix)
    }

    @ParameterizedTest
    @ValueSource(strings = ["activity", "service", "receiver", "activity-alias"])
    fun `any exported component kind fails unless allowlisted`(tag: String) {
        val target = if (tag == "activity-alias") """ android:targetActivity="$PACKAGE.MainActivity"""" else ""
        val component = """<$tag android:name="$PACKAGE.Extra" android:exported="true"$target />"""
        val xml = manifestXml(components = KNOWN_SAFE_COMPONENTS + component)
        assertEquals(listOf("manifest.exported-component"), audit(xml).rules())
        val allowed = audit(xml, allowlist = allowlist(AllowCategory.EXPORTED_COMPONENT to "$PACKAGE.Extra"))
        assertEquals(emptyList<Violation>(), allowed.violations)
        assertEquals(setOf("exportedComponents:$PACKAGE.Extra"), allowed.usedAllowlistEntries)
    }

    @Test
    fun `relative component names are resolved against the package`() {
        val xml = manifestXml(components = ENTRY_ACTIVITY + """<service android:name=".Sync" android:exported="true" />""")
        assertTrue("$PACKAGE.Sync" in audit(xml).violations.single().what)
    }

    @Test
    fun `non-exported components pass`() {
        val components = KNOWN_SAFE_COMPONENTS +
            """<service android:name="$PACKAGE.Worker" android:exported="false" />""" +
            """<receiver android:name="$PACKAGE.Internal" />"""
        assertEquals(emptyList<Violation>(), audit(manifestXml(components = components)).violations)
    }

    @Test
    fun `intent filter without an explicit exported attribute fails`() {
        val component = """
            <receiver android:name="$PACKAGE.Implicit">
                <intent-filter><action android:name="$PACKAGE.ACTION" /></intent-filter>
            </receiver>"""
        assertEquals(listOf("manifest.exported-missing"), audit(manifestXml(components = ENTRY_ACTIVITY + component)).rules())
    }

    @Test
    fun `exported given as a resource reference fails`() {
        val component = """<service android:name="$PACKAGE.Res" android:exported="@bool/is_exported" />"""
        assertEquals(listOf("manifest.exported-not-literal"), audit(manifestXml(components = ENTRY_ACTIVITY + component)).rules())
    }

    @Test
    fun `entry activity with any filter beyond MAIN LAUNCHER needs the allowlist`() {
        val home = """
        <activity android:name="$PACKAGE.HomeActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.HOME" />
                <category android:name="android.intent.category.DEFAULT" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>"""
        val xml = manifestXml(components = home)
        assertEquals(listOf("manifest.exported-component"), audit(xml).rules())
        // 04-catdad-launcher: the HOME activity is the spec'd exception.
        val allowed = allowlist(AllowCategory.EXPORTED_COMPONENT to "$PACKAGE.HomeActivity")
        assertEquals(emptyList<Violation>(), audit(xml, allowlist = allowed).violations)
    }

    @Test
    fun `a view intent filter on the entry activity is not a launcher-only entry`() {
        val viewer = """
        <activity android:name="$PACKAGE.MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.VIEW" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:scheme="https" />
            </intent-filter>
        </activity>"""
        assertEquals(listOf("manifest.exported-component"), audit(manifestXml(components = viewer)).rules())
    }

    @Test
    fun `second launcher activity fails`() {
        val second = ENTRY_ACTIVITY.replace("MainActivity", "OtherActivity")
        val result = audit(manifestXml(components = ENTRY_ACTIVITY + second))
        assertEquals(listOf("manifest.exported-component", "manifest.exported-component"), result.rules())
        assertTrue(result.violations.all { "OtherActivity" in it.what })
    }

    @Test
    fun `library modules get no free entry activity`() {
        val result = audit(manifestXml(topLevel = "", applicationAttributes = "", components = ENTRY_ACTIVITY), kind = ModuleKind.LIBRARY)
        assertEquals(listOf("manifest.exported-component"), result.rules())
    }

    @Test
    fun `library module without application element passes`() {
        assertEquals(emptyList<Violation>(), audit(manifestXml(topLevel = "", application = false), kind = ModuleKind.LIBRARY).violations)
    }

    @Test
    fun `app module without application element fails`() {
        assertEquals(listOf("manifest.malformed"), audit(manifestXml(topLevel = "", application = false)).rules())
    }

    @Test
    fun `unexpected provider fails even when not exported`() {
        val provider = """<provider android:name="com.example.InitProvider" android:authorities="$PACKAGE.init" android:exported="false" />"""
        val xml = manifestXml(components = KNOWN_SAFE_COMPONENTS + provider)
        assertEquals(listOf("manifest.unexpected-provider"), audit(xml).rules())
        val allowed = audit(xml, allowlist = allowlist(AllowCategory.PROVIDER to "com.example.InitProvider"))
        assertEquals(emptyList<Violation>(), allowed.violations)
    }

    @Test
    fun `allowlisted provider must still not be exported`() {
        val provider = """<provider android:name="com.example.InitProvider" android:authorities="$PACKAGE.init" android:exported="true" />"""
        val xml = manifestXml(components = KNOWN_SAFE_COMPONENTS + provider)
        val result = audit(xml, allowlist = allowlist(AllowCategory.PROVIDER to "com.example.InitProvider"))
        assertEquals(listOf("manifest.exported-component"), result.rules())
    }

    @Test
    fun `exported FileProvider fails`() {
        val exported = FILE_PROVIDER.replace("""android:exported="false"""", """android:exported="true"""")
        assertEquals(listOf("manifest.fileprovider-exported"), audit(manifestXml(components = ENTRY_ACTIVITY + exported)).rules())
    }

    @Test
    fun `accessibility service fails even when not exported`() {
        val service = """
        <service android:name="$PACKAGE.A11y" android:exported="false"
            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
            <intent-filter><action android:name="android.accessibilityservice.AccessibilityService" /></intent-filter>
        </service>"""
        assertEquals(listOf("manifest.accessibility-service"), audit(manifestXml(components = ENTRY_ACTIVITY + service)).rules())
    }

    // --- Application attributes (00 §8.8, §9.2, §9.6 checks 4 and 6) --------------------------------

    private fun auditAttributes(attributes: String, debuggable: Boolean = false, kind: ModuleKind = ModuleKind.APPLICATION) =
        audit(
            // A library or feature manifest has no entry activity; everything else stays as in the app fixture.
            manifestXml(applicationAttributes = attributes, components = if (kind != ModuleKind.APPLICATION) "" else KNOWN_SAFE_COMPONENTS),
            kind = kind,
            debuggable = debuggable,
        ).rules()

    @Test
    fun `intentMatchingFlags must be exactly enforceIntentFilter`() {
        val base = """android:allowBackup="true" android:dataExtractionRules="@xml/r" """
        assertEquals(listOf("manifest.intent-matching-flags"), auditAttributes(base))
        for (weak in listOf("none", "allowNullAction", "enforceIntentFilter|allowNullAction")) {
            assertEquals(listOf("manifest.intent-matching-flags"), auditAttributes("""$base android:intentMatchingFlags="$weak""""))
        }
    }

    @Test
    fun `a component may not override intentMatchingFlags`() {
        val service = """<service android:name="$PACKAGE.S" android:exported="false" android:intentMatchingFlags="none" />"""
        assertEquals(listOf("manifest.intent-matching-flags"), audit(manifestXml(components = ENTRY_ACTIVITY + service)).rules())
    }

    @Test
    fun `allowBackup must be explicit and dataExtractionRules must be an xml resource`() {
        val flags = """android:intentMatchingFlags="enforceIntentFilter" """
        assertEquals(listOf("manifest.allow-backup"), auditAttributes("""$flags android:dataExtractionRules="@xml/r""""))
        assertEquals(listOf("manifest.data-extraction-rules"), auditAttributes("""$flags android:allowBackup="true""""))
        assertEquals(listOf("manifest.data-extraction-rules"), auditAttributes("""$flags android:allowBackup="false""""))
        assertEquals(
            listOf("manifest.data-extraction-rules"),
            auditAttributes("""$flags android:allowBackup="true" android:dataExtractionRules="@raw/rules""""),
        )
        assertEquals(emptyList<String>(), auditAttributes("""$flags android:allowBackup="false" android:dataExtractionRules="@xml/r""""))
    }

    @Test
    fun `cleartext network security config and backup agent fail in apps and libraries`() {
        val base = Fixtures.APPLICATION_ATTRIBUTES
        for (kind in ModuleKind.entries) {
            assertEquals(listOf("manifest.cleartext-traffic"), auditAttributes("""$base android:usesCleartextTraffic="true"""", kind = kind))
            assertEquals(
                listOf("manifest.network-security-config"),
                auditAttributes("""$base android:networkSecurityConfig="@xml/nsc"""", kind = kind),
            )
            assertEquals(listOf("manifest.backup-agent"), auditAttributes("""$base android:backupAgent=".Agent"""", kind = kind))
        }
        assertEquals(emptyList<String>(), auditAttributes("""$base android:usesCleartextTraffic="false""""))
    }

    @Test
    fun `debuggable is only tolerated in debuggable variants`() {
        val attributes = Fixtures.APPLICATION_ATTRIBUTES + """ android:debuggable="true""""
        assertEquals(listOf("manifest.release-debuggable"), auditAttributes(attributes, debuggable = false))
        assertEquals(emptyList<String>(), auditAttributes(attributes, debuggable = true))
        assertEquals(listOf("manifest.release-debuggable"), auditAttributes(attributes, kind = ModuleKind.LIBRARY))
    }

    // --- Parser hardening ---------------------------------------------------------------------------

    @Test
    fun `manifest with a doctype is refused`() {
        val xml = """<?xml version="1.0"?><!DOCTYPE manifest [<!ENTITY x SYSTEM "file:///etc/passwd">]>""" +
            """<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="p">&x;</manifest>"""
        assertThrows(Exception::class.java) { Fixtures.parse(xml) }
    }

    @Test
    fun `non-manifest xml is refused`() {
        assertThrows(IllegalArgumentException::class.java) { Fixtures.parse("<resources/>") }
    }

    @Test
    fun `queries are judged, not just listed`() {
        // Until the WP-C07 security review a <queries> entry was only a line in the report. QueriesAuditTest has the rules.
        val xml = manifestXml(topLevel = """<queries><package android:name="com.example.other" /></queries>""")
        val result = audit(xml)
        assertEquals(listOf("manifest.unlisted-query"), result.rules())
        assertTrue(result.facts.none { "not audited" in it })
    }

    // --- Test code in an app (WP-C03 security review L3) ------------------------------------------

    /** What androidx.test:core 1.7.0 merges into a manifest: its AAR's AndroidManifest.xml, reformatted. */
    private val androidxTestCore = """<uses-permission android:name="android.permission.REORDER_TASKS" />""" to
        listOf("BootstrapActivity" to "WhiteBackgroundTheme", "EmptyActivity" to "WhiteBackgroundTheme", "EmptyFloatingActivity" to "WhiteBackgroundDialogTheme")
            .joinToString("") { (name, theme) ->
                """
        <activity android:name="androidx.test.core.app.InstrumentationActivityInvoker${'$'}$name"
            android:exported="true" android:theme="@style/$theme">
            <intent-filter android:priority="-100"><category android:name="android.intent.category.LAUNCHER" /></intent-filter>
        </activity>"""
            }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `androidx test's InstrumentationActivityInvoker activities and REORDER_TASKS fail, debuggable or not`(debuggable: Boolean) {
        val (permission, activities) = androidxTestCore
        val xml = manifestXml(topLevel = KNOWN_SAFE_PERMISSIONS + permission, components = KNOWN_SAFE_COMPONENTS + activities)
        val result = audit(xml, debuggable = debuggable)
        assertEquals(
            listOf("manifest.exported-component", "manifest.exported-component", "manifest.exported-component", "manifest.unlisted-permission"),
            result.rules().sorted(),
        )
        for (name in listOf("BootstrapActivity", "EmptyActivity", "EmptyFloatingActivity")) {
            assertTrue(result.violations.any { "androidx.test.core.app.InstrumentationActivityInvoker\$$name" in it.what }, name)
        }
    }

    @Test
    fun `androidx test activities can never be allowlisted, also not for debuggable builds`() {
        for (name in listOf("BootstrapActivity", "EmptyActivity", "EmptyFloatingActivity")) {
            val component = "androidx.test.core.app.InstrumentationActivityInvoker\$$name"
            val refused = SecurityAllowList.validate("exportedComponents", component, "instrumented tests").orEmpty()
            assertTrue("can never be allowlisted" in refused && "also not from a debug build" in refused, refused)
        }
        // Debug tooling outside androidx.test stays allowlistable (docs/build/README.md §5).
        assertEquals(null, SecurityAllowList.validate("exportedComponents", "androidx.compose.ui.tooling.PreviewActivity", "previews"))
        assertEquals(null, SecurityAllowList.validate("exportedComponents", "androidx.activity.ComponentActivity", "ui-test-manifest"))
    }
}
