package studio.catdad.jr.buildlogic.security

/**
 * The CatDad Jr security policy as data (00-shared-platform §9.1, §9.2, §9.6).
 *
 * This file is the single place where "what is forbidden" and "what is known-safe" live. Changing
 * it changes what ships on children's devices, so every edit needs a spec change first and the
 * Opus security review (SUBAGENT-BRIEFING §5). Never loosen it to make a build pass.
 */
internal object SecurityPolicy {

    const val SPEC = "docs/specs/00-shared-platform.md"
    const val BRIEFING = "docs/agents/SUBAGENT-BRIEFING.md"
    const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    /** aapt2 compiles attributes in this namespace to the real framework attribute ids (B1 of the WP-C01 review). */
    const val ANDROID_PRIVATE_NS = "http://schemas.android.com/apk/prv/res/android"
    const val TOOLS_NS = "http://schemas.android.com/tools"

    /** `<dist:module>` of a dynamic-feature manifest; read by bundletool, accepted only there. */
    const val DISTRIBUTION_NS = "http://schemas.android.com/apk/distribution"

    /** `android.R.attr.targetSdkVersion` (android-37.1 `android.jar`, `javap -constants`). */
    const val TARGET_SDK_VERSION_ID = 0x01010270

    /**
     * Android filters which other apps an app can see (package visibility, `<queries>`) only for apps that
     * target this level or later (Android 11). This is from the Android documentation: in the framework
     * classes it is the compatibility change `PackageManager.FILTER_APPLICATION_QUERY`, and the level from
     * which that change is on is not in the class file (UNCONFIRMED there). The level that the build pins
     * must not be below it (`manifest.target-sdk`).
     */
    const val PACKAGE_VISIBILITY_TARGET_SDK = 30

    /**
     * Framework attribute ids (android-37.1 `android.jar`, `aapt2 dump resources`) of every attribute the
     * manifest audit reads. In a compiled manifest the platform identifies an attribute by this id only, so
     * the audit does too. Public ids never change between platform versions.
     */
    val frameworkAttributeIds: Map<Int, String> = mapOf(
        0x01010003 to "name",
        0x01010006 to "permission",
        0x01010007 to "readPermission",
        0x01010008 to "writePermission",
        0x01010009 to "protectionLevel",
        0x0101000b to "sharedUserId",
        0x0101000e to "enabled",
        0x0101000f to "debuggable",
        0x01010010 to "exported",
        0x01010018 to "authorities",
        0x01010021 to "targetPackage",
        0x01010024 to "value",
        0x01010025 to "resource",
        0x01010026 to "mimeType",
        0x01010027 to "scheme",
        0x01010028 to "host",
        0x01010202 to "targetActivity",
        0x0101020c to "minSdkVersion",
        TARGET_SDK_VERSION_ID to "targetSdkVersion",
        0x01010271 to "maxSdkVersion",
        0x01010272 to "testOnly",
        0x0101027f to "backupAgent",
        0x01010280 to "allowBackup",
        0x010104eb to "fullBackupContent",
        0x010104ec to "usesCleartextTraffic",
        0x01010527 to "networkSecurityConfig",
        0x0101063e to "dataExtractionRules",
        0x0101064d to "sharedUserMaxSdkVersion",
        0x010106a9 to "intentMatchingFlags",
    )

    // ---------------------------------------------------------------------------------------------
    // Permissions — 00 §9.1
    // ---------------------------------------------------------------------------------------------

    private const val OFFLINE = "CatDad Jr apps are fully offline: no network access, ever (00 §1)."
    private const val STORAGE =
        "Shared-storage permissions are never needed: MediaStore inserts and the Photo Picker work without them (00 §8.5, §8.7)."
    private const val PERSONAL = "The apps collect no personal data and no identifiers (00 §9.3)."

    private const val RADIO = "Changing or scanning radios is network access in disguise; the apps are offline (00 §1)."

    /**
     * Forbidden in every merged manifest; these can NOT be allowlisted. The first block is 00 §9.1. The
     * second is the never-allowlist tier of the WP-C01 security review (M3): permissions that would only be
     * "unlisted" (and so allowlistable) otherwise, but that no app of the suite may ever hold. Spec 04
     * needs VIBRATE and LOCK_APPS, which stay allowable.
     */
    private val forbiddenPermissions: Map<String, String> = mapOf(
        // --- 00 §9.1 ---
        "android.permission.INTERNET" to OFFLINE,
        "android.permission.ACCESS_NETWORK_STATE" to OFFLINE,
        "android.permission.ACCESS_WIFI_STATE" to OFFLINE,
        "android.permission.ACCESS_LOCAL_NETWORK" to OFFLINE,
        "com.google.android.gms.permission.AD_ID" to "No ads and no advertising identifiers (00 §1, §9.3).",
        "android.permission.READ_EXTERNAL_STORAGE" to STORAGE,
        "android.permission.WRITE_EXTERNAL_STORAGE" to STORAGE,
        "android.permission.MANAGE_EXTERNAL_STORAGE" to STORAGE,
        "android.permission.READ_CONTACTS" to PERSONAL,
        "android.permission.READ_PHONE_STATE" to PERSONAL,
        "android.permission.CAMERA" to "No camera: photos come only through the Photo Picker (00 §8.7).",
        "android.permission.RECORD_AUDIO" to "No microphone in any app (00 §1, NotePad is text-first).",
        "android.permission.SYSTEM_ALERT_WINDOW" to "Drawing over other apps is never needed and is a known abuse vector.",
        "android.permission.QUERY_ALL_PACKAGES" to "Use narrow <queries> entries instead; Play does not permit this for our apps.",
        "android.permission.ACCESS_HIDDEN_PROFILES" to "A parent's Private Space must stay invisible to the kid launcher (04 D2).",
        "android.permission.BIND_ACCESSIBILITY_SERVICE" to "The apps never declare an accessibility service.",
        "android.permission.REQUEST_INSTALL_PACKAGES" to "The apps never install packages.",
        "android.permission.POST_NOTIFICATIONS" to "No notifications to children (00 §9.1, briefing §1.9).",
        // --- never-allowlist tier (WP-C01 review M3) ---
        "android.permission.CHANGE_NETWORK_STATE" to RADIO,
        "android.permission.CHANGE_WIFI_STATE" to RADIO,
        "android.permission.CHANGE_WIFI_MULTICAST_STATE" to RADIO,
        "android.permission.NEARBY_WIFI_DEVICES" to RADIO,
        "android.permission.UWB_RANGING" to RADIO,
        "com.google.android.c2dm.permission.RECEIVE" to "Push messaging (FCM) is network access and a notification channel (00 §1, §9.1).",
        "com.android.vending.BILLING" to "The apps are paid upfront: no in-app billing (00 §1).",
        "android.permission.GET_ACCOUNTS" to "$PERSONAL No accounts.",
        "android.permission.PACKAGE_USAGE_STATS" to "Usage statistics of other apps are personal data (00 §9.3, 04 §7.1).",
        "android.permission.READ_CALL_LOG" to PERSONAL,
        "android.permission.READ_SMS" to PERSONAL,
    )

    /** Prefix families of the never-allowlist tier (BLUETOOTH*, ACCESS_ADSERVICES_*). */
    private val forbiddenPermissionPrefixes: Map<String, String> = mapOf(
        "android.permission.BLUETOOTH" to RADIO,
        "android.permission.ACCESS_ADSERVICES_" to "No ads, attribution or ad measurement (00 §1, §9.3).",
    )

    private val locationPermission = Regex("""android\.permission\..*LOCATION.*""")
    private const val READ_MEDIA_PREFIX = "android.permission.READ_MEDIA_"

    /**
     * Returns why [permission] is forbidden by 00 §9.1 or by the never-allowlist tier, or null if it is on
     * neither list. A forbidden permission cannot be allowlisted.
     */
    fun forbiddenPermissionReason(permission: String): String? = when {
        permission in forbiddenPermissions -> forbiddenPermissions.getValue(permission)
        permission.startsWith(READ_MEDIA_PREFIX) ->
            "READ_MEDIA_* is forbidden: imports use the Photo Picker only (00 §8.7, Play photo/video policy)."
        locationPermission.matches(permission) -> "Location of any kind is forbidden (00 §9.1)."
        else -> forbiddenPermissionPrefixes.entries.firstOrNull { permission.startsWith(it.key) }?.value
    }

    // ---------------------------------------------------------------------------------------------
    // Known-safe merged entries — 00 §9.2
    // ---------------------------------------------------------------------------------------------

    /** `${applicationId}` + this suffix: signature-level permission that androidx.core declares. */
    const val DYNAMIC_RECEIVER_PERMISSION_SUFFIX = ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

    const val INITIALIZATION_PROVIDER = "androidx.startup.InitializationProvider"
    const val STARTUP_META_DATA_VALUE = "androidx.startup"
    const val PROFILE_INSTALL_RECEIVER = "androidx.profileinstaller.ProfileInstallReceiver"
    const val DUMP_PERMISSION = "android.permission.DUMP"
    const val FILE_PROVIDER = "androidx.core.content.FileProvider"
    const val FILE_PROVIDER_PATHS_META_DATA = "android.support.FILE_PROVIDER_PATHS"

    /** Must never survive the merge: it loads a downloadable emoji font through Play Services. */
    const val EMOJI_COMPAT_INITIALIZER = "androidx.emoji2.text.EmojiCompatInitializer"

    /** App Startup initializers that ship with the pre-approved AndroidX stack and do no IO off-device. */
    val knownSafeStartupInitializers: Set<String> = setOf(
        "androidx.lifecycle.ProcessLifecycleInitializer",
        "androidx.profileinstaller.ProfileInstallerInitializer",
    )

    /**
     * `<queries>` entries (package visibility) that every module may carry, in the text form of
     * [QueryInfo.entry]; entry -> why it is known-safe. Every other entry is denied unless the module
     * allowlists it (`catdadSecurity { queries }`).
     *
     * The one entry (00 §9.2, amended 2026-12-09 after the WP-C07 review) is the intent query that
     * `:core:speech` declares in its library manifest and every app merges: it makes the installed
     * text-to-speech engines visible, so that the speech engine can list them and use system engines only.
     */
    val knownSafeQueries: Map<String, String> = mapOf(
        "intent action=android.intent.action.TTS_SERVICE" to "text-to-speech engines, from :core:speech",
    )

    const val ACCESSIBILITY_SERVICE_ACTION = "android.accessibilityservice.AccessibilityService"
    const val ACCESSIBILITY_SERVICE_PERMISSION = "android.permission.BIND_ACCESSIBILITY_SERVICE"

    /**
     * Components that hand a whole capability to the app: VPN (network), notification access, accessibility,
     * input methods, device admin. Never allowed, exported or not, and never allowlistable (review M3).
     * action / meta-data name -> what it is.
     */
    val privilegedServiceActions: Map<String, String> = mapOf(
        "android.net.VpnService" to "a VPN service",
        "android.service.notification.NotificationListenerService" to "a notification listener",
        ACCESSIBILITY_SERVICE_ACTION to "an accessibility service",
        "android.view.InputMethod" to "an input method",
        "android.app.action.DEVICE_ADMIN_ENABLED" to "a device admin receiver",
    )
    const val DEVICE_ADMIN_META_DATA = "android.app.device_admin"
    const val BIND_PERMISSION_PREFIX = "android.permission.BIND_"

    const val ACTION_MAIN = "android.intent.action.MAIN"
    const val CATEGORY_LAUNCHER = "android.intent.category.LAUNCHER"

    const val INTENT_MATCHING_ENFORCE = "enforceIntentFilter"

    // ---------------------------------------------------------------------------------------------
    // Backup rules — 00 §6.6, §8.8
    // ---------------------------------------------------------------------------------------------

    /** The PIN store. Must be excluded from cloud backup and from device transfer. */
    const val PIN_FILE = "parental.pb"

    // ---------------------------------------------------------------------------------------------
    // FileProvider — 00 §8.6
    // ---------------------------------------------------------------------------------------------

    /** The only shareable location: `cacheDir/share/`. */
    const val SHARE_CACHE_PATH = "share"

    // ---------------------------------------------------------------------------------------------
    // Dependency deny-list — 00 §9.6 item 3, §9.3, §9.5
    // ---------------------------------------------------------------------------------------------

    /**
     * Tier 1, "hard": the families 00 §9.6(3) names, matched on their real Maven groups. There are no
     * false positives here, so these can NOT be allowlisted.
     */
    val hardDenyRules: List<DenyRule> = listOf(
        DenyRule("okhttp", "OkHttp (network client)") { g, _ -> g.inGroup("com.squareup.okhttp3", "com.squareup.okhttp") },
        DenyRule("retrofit", "Retrofit (network client)") { g, _ -> g.inGroup("com.squareup.retrofit2", "com.squareup.retrofit") },
        DenyRule("ktor-client", "Ktor client (network client)") { g, n -> g.inGroup("io.ktor") && n.startsWith("ktor-client") },
        DenyRule("firebase", "Firebase (network + telemetry)") { g, _ -> g.inGroup("com.google.firebase") },
        DenyRule("play-services", "Google Play Services (network + telemetry)") { g, _ -> g.inGroup("com.google.android.gms") },
        DenyRule("mlkit", "ML Kit (model downloads + telemetry)") { g, _ -> g.inGroup("com.google.mlkit") },
        DenyRule("crashlytics", "Crashlytics (crash reporting)") { g, n ->
            g.inGroup("com.crashlytics.sdk.android") || (g.inGroup("com.google.firebase") && n.contains("crashlytics"))
        },
        DenyRule("sentry", "Sentry (crash reporting)") { g, _ -> g.inGroup("io.sentry") },
        DenyRule("bugsnag", "Bugsnag (crash reporting)") { g, _ -> g.inGroup("com.bugsnag") },
        DenyRule("appsflyer", "AppsFlyer (attribution)") { g, _ -> g.inGroup("com.appsflyer") },
        DenyRule("adjust", "Adjust (attribution)") { g, _ -> g.inGroup("com.adjust") },
        DenyRule("facebook", "Facebook SDKs (ads / analytics)") { g, _ -> g.inGroup("com.facebook") },
        DenyRule("admob", "AdMob / Google Mobile Ads") { g, _ -> g.inGroup("com.google.android.ads", "com.google.ads") },
        DenyRule("security-crypto", "androidx.security:security-crypto (deprecated; 00 §9.3)") { g, n ->
            g == "androidx.security" && n.startsWith("security-crypto")
        },
    )

    /**
     * Tier 2, "pattern": the same names from 00 §9.6(3) as loose text matches, to catch forks, shaded
     * copies and vendored modules. Loose matches can be wrong, so a module may allowlist an exact
     * `group:name` with a written reason.
     */
    val patternDenyRules: List<DenyRule> = listOf(
        "okhttp", "retrofit", "ktor-client", "firebase", "play-services", "mlkit", "crashlytics",
        "sentry", "bugsnag", "appsflyer", "admob",
    ).map { text ->
        DenyRule("pattern:$text", "name contains \"$text\" (00 §9.6 item 3)") { g, n -> "$g:$n".lowercase().contains(text) }
    } + listOf("gms", "adjust", "facebook").map { word ->
        // Short words: match whole name segments only, so "adjustable" or "programs" do not trip it.
        DenyRule("pattern:$word", "name segment is \"$word\" (00 §9.6 item 3)") { g, n -> word in "$g:$n".lowercase().split('.', ':', '-', '_') }
    }

    /**
     * Tier 3, "extended": other well-known network clients, telemetry, ads and billing SDKs that the
     * "…" in 00 §9.6(3) stands for (00 §9.3, §9.5, briefing §1.1). Allowlistable with a reason.
     */
    val extendedDenyRules: List<DenyRule> = listOf(
        DenyRule("ktor", "Ktor (networking stack)") { g, _ -> g.inGroup("io.ktor") },
        DenyRule("volley", "Volley (network client)") { g, _ -> g.inGroup("com.android.volley") },
        DenyRule("apache-http", "Apache HttpComponents (network client)") { g, _ -> g.inGroup("org.apache.httpcomponents") },
        DenyRule("cronet", "Cronet (network client)") { g, _ -> g.inGroup("org.chromium.net") },
        DenyRule("grpc", "gRPC (network client)") { g, _ -> g.inGroup("io.grpc") },
        DenyRule("websocket", "Java-WebSocket (network client)") { g, _ -> g.inGroup("org.java-websocket") },
        DenyRule("apollo", "Apollo GraphQL (network client)") { g, _ -> g.inGroup("com.apollographql") },
        DenyRule("coil-network", "Coil network fetchers") { g, n -> g.startsWith("io.coil-kt") && n.contains("network") },
        DenyRule("picasso", "Picasso (network image loader)") { g, _ -> g.inGroup("com.squareup.picasso") },
        DenyRule("webkit", "androidx.webkit (WebView; 00 §4 forbids WebView)") { g, _ -> g.inGroup("androidx.webkit") },
        DenyRule("browser", "androidx.browser (Custom Tabs: an ungated exit to the web)") { g, _ -> g.inGroup("androidx.browser") },
        DenyRule("play-core", "Google Play Core / Integrity / Review libraries") { g, _ -> g.inGroup("com.google.android.play") },
        DenyRule("install-referrer", "Play Install Referrer") { g, _ -> g.inGroup("com.android.installreferrer") },
        DenyRule("billing", "Play Billing (00 §1: paid upfront, no billing)") { g, _ -> g.inGroup("com.android.billingclient") },
        DenyRule("datatransport", "Google DataTransport (telemetry upload)") { g, _ -> g.inGroup("com.google.android.datatransport") },
        DenyRule("ads-identifier", "AndroidX ads / Privacy Sandbox ads") { g, _ -> g.inGroup("androidx.ads", "androidx.privacysandbox.ads") },
        DenyRule("appcenter", "App Center (analytics / crash reporting)") { g, _ -> g.inGroup("com.microsoft.appcenter") },
        DenyRule("datadog", "Datadog (telemetry)") { g, _ -> g.inGroup("com.datadoghq") },
        DenyRule("newrelic", "New Relic (telemetry)") { g, _ -> g.startsWith("com.newrelic") },
        DenyRule("embrace", "Embrace (telemetry)") { g, _ -> g.inGroup("io.embrace") },
        DenyRule("instabug", "Instabug (telemetry)") { g, _ -> g.startsWith("com.instabug") },
        DenyRule("mixpanel", "Mixpanel (analytics)") { g, _ -> g.startsWith("com.mixpanel") },
        DenyRule("amplitude", "Amplitude (analytics)") { g, _ -> g.inGroup("com.amplitude") },
        DenyRule("segment", "Segment (analytics)") { g, _ -> g.startsWith("com.segment") },
        DenyRule("flurry", "Flurry (analytics / ads)") { g, _ -> g.startsWith("com.flurry") },
        DenyRule("posthog", "PostHog (analytics)") { g, _ -> g.inGroup("com.posthog") },
        DenyRule("onesignal", "OneSignal (push notifications)") { g, _ -> g.inGroup("com.onesignal") },
        DenyRule("branch", "Branch (attribution)") { g, _ -> g.startsWith("io.branch") },
        DenyRule("revenuecat", "RevenueCat (billing)") { g, _ -> g.startsWith("com.revenuecat") },
        DenyRule("applovin", "AppLovin (ads)") { g, _ -> g.inGroup("com.applovin") },
        DenyRule("unity-ads", "Unity Ads") { g, _ -> g.inGroup("com.unity3d.ads") },
        DenyRule("ironsource", "ironSource (ads)") { g, _ -> g.startsWith("com.ironsource") },
        DenyRule("vungle", "Vungle (ads)") { g, _ -> g.inGroup("com.vungle") },
        DenyRule("inmobi", "InMobi (ads)") { g, _ -> g.startsWith("com.inmobi") },
        DenyRule("chartboost", "Chartboost (ads)") { g, _ -> g.inGroup("com.chartboost") },
    )

    // ---------------------------------------------------------------------------------------------
    // Test code — never in an app (WP-C03 security review L3; docs/build/README.md §3.1, §4)
    // ---------------------------------------------------------------------------------------------

    /** The build's test-support module (fakes, flag-matrix helpers): test configurations only. */
    const val TEST_SUPPORT_PROJECT = ":core:testing"

    /**
     * Components of androidx.test (androidx.test:core merges three exported `InstrumentationActivityInvoker$*`
     * activities with a LAUNCHER filter). They fail `manifest.exported-component` in every variant, debuggable
     * ones too, and can never be allowlisted.
     */
    const val ANDROIDX_TEST_PACKAGE = "androidx.test."

    /**
     * Test frameworks that must never be on the runtime classpath of a shipping app or dynamic-feature variant
     * (not debuggable, or the release build type). In an APK they bring exported test activities that any app
     * can start (androidx.test's `InstrumentationActivityInvoker$*`, ui-test-manifest's `ComponentActivity`),
     * test permissions (`REORDER_TASKS`) and code that has no place on a kid's device. Never allowlistable.
     */
    val testFrameworkRules: List<DenyRule> = listOf(
        DenyRule("androidx-test", "AndroidX Test (androidx.test*)") { g, _ -> g.startsWith("androidx.test") },
        DenyRule("compose-ui-test", "Compose UI test (androidx.compose.ui:ui-test*)") { g, n ->
            g == "androidx.compose.ui" && n.startsWith("ui-test")
        },
        DenyRule("junit4", "JUnit 4 (junit:junit)") { g, _ -> g == "junit" },
        DenyRule("junit-platform", "JUnit 5 / JUnit Platform (org.junit*)") { g, _ -> g.startsWith("org.junit") },
        DenyRule("robolectric", "Robolectric (org.robolectric*)") { g, _ -> g.startsWith("org.robolectric") },
    )

    /**
     * Content scan (WP-C01 review M2): class-path segments of the denied families, looked for inside every
     * jar and AAR (`classes.jar`, `libs/` jars) on the runtime classpath, whatever coordinates the archive
     * claims. A match anywhere in an entry path counts, so shaded copies (`x/y/okhttp3/...`) match too.
     * Hard families can never be allowlisted; the others only through the exact `group:name` of a reviewed
     * module, never through a `file:` entry.
     */
    val contentDenyRules: List<ContentDenyRule> = listOf(
        ContentDenyRule("okhttp", "OkHttp (network client)", hard = true, "okhttp3", "com/squareup/okhttp"),
        ContentDenyRule("retrofit", "Retrofit (network client)", hard = true, "retrofit2", "retrofit"),
        ContentDenyRule("ktor-client", "Ktor client (network client)", hard = true, "io/ktor/client"),
        ContentDenyRule("firebase", "Firebase (network + telemetry)", hard = true, "com/google/firebase"),
        ContentDenyRule("play-services", "Google Play Services (network + telemetry)", hard = true, "com/google/android/gms"),
        ContentDenyRule("mlkit", "ML Kit (model downloads + telemetry)", hard = true, "com/google/mlkit"),
        ContentDenyRule("crashlytics", "Crashlytics (crash reporting)", hard = true, "com/crashlytics"),
        ContentDenyRule("sentry", "Sentry (crash reporting)", hard = true, "io/sentry"),
        ContentDenyRule("bugsnag", "Bugsnag (crash reporting)", hard = true, "com/bugsnag"),
        ContentDenyRule("appsflyer", "AppsFlyer (attribution)", hard = true, "com/appsflyer"),
        ContentDenyRule("adjust", "Adjust (attribution)", hard = true, "com/adjust"),
        ContentDenyRule("facebook", "Facebook SDKs (ads / analytics)", hard = true, "com/facebook"),
        ContentDenyRule("admob", "AdMob / Google Mobile Ads", hard = true, "com/google/ads", "com/google/android/ads"),
        ContentDenyRule("security-crypto", "androidx.security:security-crypto (deprecated; 00 §9.3)", hard = true, "androidx/security/crypto"),
        ContentDenyRule("apache-http", "Apache HttpClient (network client)", hard = false, "org/apache/http/impl/client", "org/apache/hc/client5"),
        ContentDenyRule("volley", "Volley (network client)", hard = false, "com/android/volley"),
        ContentDenyRule("cronet", "Cronet (network client)", hard = false, "org/chromium/net"),
        ContentDenyRule("grpc", "gRPC (network client)", hard = false, "io/grpc"),
        ContentDenyRule("websocket", "Java-WebSocket (network client)", hard = false, "org/java_websocket"),
        ContentDenyRule("apollo", "Apollo GraphQL (network client)", hard = false, "com/apollographql"),
        ContentDenyRule("picasso", "Picasso (network image loader)", hard = false, "com/squareup/picasso"),
        ContentDenyRule("webkit", "androidx.webkit (WebView)", hard = false, "androidx/webkit"),
        ContentDenyRule("browser", "androidx.browser (Custom Tabs)", hard = false, "androidx/browser"),
        ContentDenyRule("play-core", "Google Play Core / Integrity / Review", hard = false, "com/google/android/play"),
        ContentDenyRule("install-referrer", "Play Install Referrer", hard = false, "com/android/installreferrer"),
        ContentDenyRule("billing", "Play Billing", hard = false, "com/android/billingclient"),
        ContentDenyRule("datatransport", "Google DataTransport (telemetry upload)", hard = false, "com/google/android/datatransport"),
        ContentDenyRule("ads-identifier", "AndroidX ads / Privacy Sandbox ads", hard = false, "androidx/ads", "androidx/privacysandbox/ads"),
        ContentDenyRule("appcenter", "App Center (analytics / crash reporting)", hard = false, "com/microsoft/appcenter"),
        ContentDenyRule("datadog", "Datadog (telemetry)", hard = false, "com/datadog"),
        ContentDenyRule("newrelic", "New Relic (telemetry)", hard = false, "com/newrelic"),
        ContentDenyRule("embrace", "Embrace (telemetry)", hard = false, "io/embrace"),
        ContentDenyRule("instabug", "Instabug (telemetry)", hard = false, "com/instabug"),
        ContentDenyRule("mixpanel", "Mixpanel (analytics)", hard = false, "com/mixpanel"),
        ContentDenyRule("amplitude", "Amplitude (analytics)", hard = false, "com/amplitude"),
        ContentDenyRule("segment", "Segment (analytics)", hard = false, "com/segment"),
        ContentDenyRule("flurry", "Flurry (analytics / ads)", hard = false, "com/flurry"),
        ContentDenyRule("posthog", "PostHog (analytics)", hard = false, "com/posthog"),
        ContentDenyRule("onesignal", "OneSignal (push notifications)", hard = false, "com/onesignal"),
        ContentDenyRule("branch", "Branch (attribution)", hard = false, "io/branch"),
        ContentDenyRule("revenuecat", "RevenueCat (billing)", hard = false, "com/revenuecat"),
        ContentDenyRule("applovin", "AppLovin (ads)", hard = false, "com/applovin"),
        ContentDenyRule("unity-ads", "Unity Ads", hard = false, "com/unity3d/ads"),
        ContentDenyRule("ironsource", "ironSource (ads)", hard = false, "com/ironsource"),
        ContentDenyRule("vungle", "Vungle (ads)", hard = false, "com/vungle"),
        ContentDenyRule("inmobi", "InMobi (ads)", hard = false, "com/inmobi"),
        ContentDenyRule("chartboost", "Chartboost (ads)", hard = false, "com/chartboost"),
    )

    private fun String.inGroup(vararg groups: String): Boolean = groups.any { this == it || this.startsWith("$it.") }
}

/** One dependency deny rule. [matches] gets the Maven group and module name of a resolved component. */
internal class DenyRule(
    val id: String,
    val label: String,
    val matches: (group: String, name: String) -> Boolean,
)

/** One family of the content scan: [prefixes] are `/`-separated class-path segment sequences. */
internal class ContentDenyRule(val id: String, val label: String, val hard: Boolean, vararg prefixes: String) {
    private val segments: List<List<String>> = prefixes.map { it.split('/') }

    /** True when [entryPath] (a zip entry name, treated as plain data) contains one of the prefixes as whole segments. */
    fun matches(entryPath: List<String>): Boolean = segments.any { prefix ->
        if (prefix.size > entryPath.size) return@any false
        (0..entryPath.size - prefix.size).any { start -> (prefix.indices).all { entryPath[start + it] == prefix[it] } }
    }
}
