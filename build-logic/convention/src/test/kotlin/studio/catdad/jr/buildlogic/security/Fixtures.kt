package studio.catdad.jr.buildlogic.security

import java.io.File

/** Shared fixtures for the auditor unit tests. */
internal object Fixtures {

    const val PACKAGE = "studio.catdad.jr.test"

    /** The level the tests give the policy as the catalog's `android-targetSdk` (`manifest.target-sdk`). */
    const val TARGET_SDK = 37

    /** The `<uses-sdk>` that AGP's manifest merger writes into an app's merged manifest. */
    const val USES_SDK = """
    <uses-sdk android:minSdkVersion="36" android:targetSdkVersion="$TARGET_SDK" />"""

    /** `<application>` attributes of templates/app/src/main/AndroidManifest.xml that the audit looks at. */
    const val APPLICATION_ATTRIBUTES =
        """android:allowBackup="true" android:dataExtractionRules="@xml/data_extraction_rules" """ +
            """android:intentMatchingFlags="enforceIntentFilter" """

    const val ENTRY_ACTIVITY = """
        <activity android:name="$PACKAGE.MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>"""

    const val FILE_PROVIDER = """
        <provider android:name="androidx.core.content.FileProvider" android:authorities="$PACKAGE.fileprovider"
            android:exported="false" android:grantUriPermissions="true">
            <meta-data android:name="android.support.FILE_PROVIDER_PATHS" android:resource="@xml/file_paths" />
        </provider>"""

    /** The three known-safe AndroidX entries of 00 §9.2, exactly as AGP merges them (see the :sample report). */
    const val KNOWN_SAFE_PERMISSIONS = """
    <permission android:name="$PACKAGE.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" android:protectionLevel="signature" />
    <uses-permission android:name="$PACKAGE.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" />"""

    const val STARTUP_PROVIDER = """
        <provider android:name="androidx.startup.InitializationProvider" android:authorities="$PACKAGE.androidx-startup"
            android:exported="false">
            <meta-data android:name="androidx.lifecycle.ProcessLifecycleInitializer" android:value="androidx.startup" />
            <meta-data android:name="androidx.profileinstaller.ProfileInstallerInitializer" android:value="androidx.startup" />
        </provider>"""

    const val PROFILE_INSTALL_RECEIVER = """
        <receiver android:name="androidx.profileinstaller.ProfileInstallReceiver" android:directBootAware="false"
            android:enabled="true" android:exported="true" android:permission="android.permission.DUMP">
            <intent-filter><action android:name="androidx.profileinstaller.action.INSTALL_PROFILE" /></intent-filter>
            <intent-filter><action android:name="androidx.profileinstaller.action.SKIP_FILE" /></intent-filter>
        </receiver>"""

    const val KNOWN_SAFE_COMPONENTS = ENTRY_ACTIVITY + FILE_PROVIDER + STARTUP_PROVIDER + PROFILE_INSTALL_RECEIVER

    fun manifestXml(
        topLevel: String = KNOWN_SAFE_PERMISSIONS,
        applicationAttributes: String = APPLICATION_ATTRIBUTES,
        components: String = KNOWN_SAFE_COMPONENTS,
        application: Boolean = true,
        usesSdk: String = USES_SDK,
    ): String = buildString {
        append("""<?xml version="1.0" encoding="utf-8"?>""").append('\n')
        append("""<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$PACKAGE">""")
        append(usesSdk)
        append(topLevel)
        if (application) append("\n    <application $applicationAttributes>$components\n    </application>")
        append("\n</manifest>\n")
    }

    fun parse(xml: String): ManifestModel = ManifestParser.parse(xml.byteInputStream())

    fun allowlist(vararg entries: Pair<AllowCategory, String>): Allowlist =
        Allowlist(entries.groupBy({ it.first }, { it.second }).mapValues { (_, names) -> names.associateWith { "test reason" } })

    fun audit(
        xml: String,
        kind: ModuleKind = ModuleKind.APPLICATION,
        debuggable: Boolean = false,
        allowlist: Allowlist = Allowlist.NONE,
        targetSdk: Int = TARGET_SDK,
    ): AuditResult = ManifestAuditor.audit(parse(xml), ManifestPolicy(kind, debuggable, allowlist, targetSdk))

    fun AuditResult.rules(): List<String> = violations.map { it.rule }

    /** A minimal, well-formed class file that declares [internalName] (`a/b/C`); it has no members. */
    fun classFile(internalName: String): ByteArray = java.io.ByteArrayOutputStream().also { bytes ->
        java.io.DataOutputStream(bytes).use { out ->
            out.writeInt(0xCAFEBABE.toInt())
            out.writeShort(0)
            out.writeShort(52)
            out.writeShort(3) // constant pool count: #1 Utf8, #2 Class
            out.writeByte(1)
            out.writeUTF(internalName)
            out.writeByte(7)
            out.writeShort(1)
            out.writeShort(0x21) // public super
            out.writeShort(2) // this_class
            repeat(5) { out.writeShort(0) } // super_class, interfaces, fields, methods, attributes
        }
    }.toByteArray()

    /** The repository root, passed in by build-logic/convention/build.gradle.kts. */
    val repoRoot: File
        get() = File(checkNotNull(System.getProperty("catdad.repoRoot")) { "catdad.repoRoot is not set" })

    fun template(path: String): File = File(repoRoot, "templates/app/$path").also { check(it.isFile) { "Missing template: $it" } }
}
