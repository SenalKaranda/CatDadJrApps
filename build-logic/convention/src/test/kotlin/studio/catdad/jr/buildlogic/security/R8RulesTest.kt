package studio.catdad.jr.buildlogic.security

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import studio.catdad.jr.buildlogic.security.Fixtures.rules

/** WP-C01-fix2: the R8 rule policy ([R8Policy]) and the parser it relies on ([R8Parser]). */
class R8RulesTest {

    private fun rules(text: String): List<String> = R8RulesAuditor.audit("rules.pro", text).rules()

    private fun assertFails(text: String, vararg expected: String) {
        val result = R8RulesAuditor.audit("rules.pro", text)
        for (rule in expected) assertTrue(rule in result.rules(), "Expected $rule for:\n$text\nGot: ${result.violations.map { it.rule + " " + it.what }}")
    }

    private fun assertPasses(text: String) =
        assertEquals(emptyList<String>(), R8RulesAuditor.audit("rules.pro", text).violations.map { it.rule + " " + it.what }, text)

    @Test
    fun `every rule shape of the release graph passes`() {
        // The rules R8 used for :sample release (configuration.txt), one of each shape, the assume rules all verbatim.
        assertPasses(RELEASE_GRAPH)
    }

    @Test
    fun `the reviewer's Window rule and other assume rules off the allowlist fail`() {
        assertFails("-assumenosideeffects class android.view.Window { setFlags(int,int); addFlags(int); }", "r8.assume-not-allowed")
        assertFails("-assumenosideeffects class fixture.vendor.Tracker { public static void track(...); }", "r8.assume-not-allowed")
        assertFails("-assumenoexternalsideeffects class java.lang.StringBuilder { *; }", "r8.assume-not-allowed")
        // A member the entry does not list, or a different header, is not allowlisted.
        assertFails("-assumenosideeffects class android.util.Log { public static int w(...); }", "r8.assume-not-allowed")
        assertFails("-assumenosideeffects class android.util.Log { public static *** d(...); }", "r8.assume-not-allowed")
        assertFails("-assumevalues class android.util.Log { public static int v(...); }", "r8.assume-not-allowed")
        // A subset of an entry's members is fine.
        assertPasses("-assumenosideeffects class android.util.Log {\n    public static int d(...);\n}\n")
    }

    @Test
    fun `assume and keep rules on protected code fail`() {
        assertFails("-assumevalues class studio.catdad.jr.core.parental.gate.PinGate { boolean isOpen() return true; }", "r8.assume-not-allowed", "r8.protected-target")
        assertFails("-keep class studio.catdad.jr.core.parental.** { *; }", "r8.protected-target")
        assertFails("-keepnames class **.parental.**", "r8.protected-target")
        assertFails("-keep class studio.** { *; }", "r8.protected-target")
        assertFails("-keepclassmembers class studio.catdad.jr.core.designsystem.internal.Guard { *; }", "r8.protected-target")
        assertFails("-keep class studio.catdad.jr.core.parental.ui.SecureWindowsKt", "r8.protected-target")
        assertFails("-keep class studio.catdad.jr.feature.play.SecureCanvas { *; }", "r8.protected-target")
        assertFails("-keepnames class **.Secure*", "r8.protected-target")
        assertFails("-keepclassmembers class * { studio.catdad.jr.core.parental.Pin *; }", "r8.protected-target")
        assertFails("-keep class * extends studio.catdad.jr.core.parental.Gate", "r8.protected-target")
        assertFails("-if class studio.catdad.jr.core.parental.**\n-keep class <1> { *; }", "r8.protected-target")
        // Generic patterns that match the same way in every package, and our other code, are fine.
        assertPasses("-keepclassmembers class **.R\$* { public static <fields>; }")
        assertPasses("-keepclassmembers public class **\$\$serializer { private ** descriptor; }")
        assertPasses("-keep class studio.catdad.jr.feature.play.Api { public <methods>; }")
    }

    @Test
    fun `keep rules that keep everything fail, bound ones pass`() {
        for (text in listOf(
            "-keep class ** {*;}",
            "-keep class *",
            "-keep public class **",
            "-keepnames class **",
            "-keep,allowobfuscation class ** { *; }",
            "-keepclassmembers class * { *; }",
            "-keepclassmembers class ** { <fields>; }",
            "-keepclassmembernames class * { *** *(...); }",
            "-keepclasseswithmembers class * { <init>(...); }",
            "-keep class * extends java.lang.Object { *; }",
            "-keep class !foo.** { *; }",
            "-if class **\n-keep class <1> { *; }",
        )) assertFails(text, "r8.keep-everything")
        assertPasses("-keep @androidx.annotation.Keep class * {*;}")
        assertPasses("-keep class * implements android.os.Parcelable { *; }")
        assertPasses("-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }")
        assertPasses("-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }")
        assertPasses("-keepclassmembers enum * { public static **[] values(); }")
        assertPasses("-if @kotlinx.serialization.Serializable class **\n-keep,allowshrinking,allowobfuscation class <1>")
    }

    @Test
    fun `forbidden and unknown directives fail, in any spelling R8 reads`() {
        assertEquals(List(10) { "r8.forbidden-directive" }, rules(
            "-dontoptimize\n-dontshrink\n-dontobfuscate\n-include other.pro\n@more.pro\n-basedirectory x\n-applymapping m.txt\n" +
                "-injars a.jar\n-libraryjars b.jar\n-outjars c.jar\n",
        ))
        // Not on the allowlist: global options that change what R8 does.
        assertFails("-addconfigurationdebugging", "r8.forbidden-directive")
        assertFails("-ignorewarnings", "r8.forbidden-directive")
        assertFails("-maximumremovedandroidloglevel 7", "r8.forbidden-directive")
        assertFails("-keeppackagenames **", "r8.forbidden-directive")
        // Glued to a name, the directive still counts: R8 stops a class name at "-".
        assertFails("-dontwarn a.**-dontoptimize", "r8.forbidden-directive")
        assertFails("-dontwarn a.b@other.pro", "r8.forbidden-directive")
        assertFails("-keep class a.B { *; }-dontobfuscate", "r8.forbidden-directive")
        // A file name keeps its dashes: one include, nothing else.
        val include = R8RulesAuditor.inspect("rules.pro", "-include ../my-rules/extra-keep.pro\n")
        assertEquals(listOf("r8.forbidden-directive"), include.result.rules())
        assertEquals(listOf("../my-rules/extra-keep.pro"), include.includes)
    }

    @Test
    fun `text the parser cannot place fails`() {
        assertFails("-keep class a.B {\n    *;\n", "r8.unparseable")
        assertFails("-keep class a.B { *; } }", "r8.unparseable")
        assertFails("-renamesourcefileattribute \"a#\" -dontoptimize", "r8.unparseable")
        assertFails("-if class a.B\n-dontwarn c.D", "r8.unparseable")
        assertFails("keep class a.B", "r8.unparseable")
        assertFails("-keep class a.B { *; -dontoptimize }", "r8.unparseable")
        assertFails("-keep @a.B-x class *", "r8.unparseable")
        // The empty package of -repackageclasses is the one quoted form allowed.
        assertPasses("-repackageclasses ''\n-keepattributes SourceFile,LineNumberTable\n-renamesourcefileattribute SourceFile\n")
    }

    @Test
    fun `R8's printed configuration names the source of every rule and lists every verdict`() {
        val text = """
            # The proguard configuration file for the following section is S:\repo\sample\proguard-rules.pro
            -keep class a.B
            # End of content from S:\repo\sample\proguard-rules.pro
            # The proguard configuration file for the following section is Generated ProGuard rules (extracted file: x)
            -assumenosideeffects class android.view.Window {
                public void setFlags(int,int);
            }
            # End of content from Generated ProGuard rules (extracted file: x)
        """.trimIndent()
        val inspection = R8RulesAuditor.auditPrintedConfiguration("R8 configuration", text)
        val violation = inspection.result.violations.single()
        assertEquals("r8.assume-not-allowed", violation.rule)
        assertTrue("R8 configuration line 5 (Generated ProGuard rules):" in violation.what, violation.what)
        val facts = inspection.result.facts
        assertTrue(facts.any { "line 2 (S:\\repo\\sample\\proguard-rules.pro): -keep class a.B  [allowed]" in it }, facts.toString())
        assertTrue(facts.any { "-assumenosideeffects class android.view.Window { 1 member(s) }  [r8.assume-not-allowed]" in it }, facts.toString())
    }

    @Test
    fun `the template and the base rules pass`() {
        assertPasses(Fixtures.template("proguard-rules.pro").readText())
        val base = checkNotNull(javaClass.getResource("/studio/catdad/jr/buildlogic/catdad-base-rules.pro")).readText()
        assertPasses(base)
    }

    private companion object {
        val RELEASE_GRAPH = """
            -allowaccessmodification
            -keepattributes RuntimeVisibleAnnotations,
                            AnnotationDefault
            -keep public class com.google.vending.licensing.ILicensingService
            -dontnote com.google.vending.licensing.ILicensingService
            -keepclasseswithmembernames,includedescriptorclasses class * {
                native <methods>;
            }
            -keepclassmembers public class * extends android.view.View {
                void set*(***);
                *** get*();
            }
            -keepclassmembers class * extends android.app.Activity {
                public void *(android.view.View);
            }
            -keepclassmembers enum * {
                public static **[] values();
                public static ** valueOf(java.lang.String);
            }
            -keepclassmembers class * implements android.os.Parcelable {
                public static final ** CREATOR;
            }
            -keepclassmembers class * {
                @android.webkit.JavascriptInterface <methods>;
            }
            -dontwarn android.support.**
            -keep class android.support.annotation.Keep
            -keep @android.support.annotation.Keep class * {*;}
            -keepclasseswithmembers class * {
                @android.support.annotation.Keep <init>(...);
            }
            -assumenosideeffects class android.util.Log {
                public static int v(...);
                public static int d(...);
                public static int i(...);
            }
            -assumenosideeffects class studio.catdad.jr.core.diagnostics.DiagLog {
                public static void d(...);
                public static void i(...);
                public static void w(...);
                public static void e(...);
            }
            -keepclassmembers,allowshrinking,allowobfuscation class androidx.compose.**.* {
                static void throw*Exception(...);
                static void throw*ExceptionForNullCheck(...);
                static java.lang.Void throw*Exception(...);
            }
            -assumevalues class androidx.compose.animation.IsLookaheadAnimationVisualDebuggingEnabledKt {
                boolean isLookaheadAnimationVisualDebuggingEnabledDefault return false;
            }
            -assumenosideeffects class * {
                static androidx.compose.animation.LookaheadAnimationVisualDebugConfig *(...) return null;
            }
            -assumenosideeffects class androidx.compose.animation.LookaheadAnimationVisualDebugHelperKt {
                public static void LookaheadAnimationVisualDebugging(...);
            }
            -keepclassmembers class ** {
                @androidx.lifecycle.OnLifecycleEvent *;
            }
            -keepclassmembers,allowobfuscation class * extends androidx.lifecycle.ViewModel {
                <init>();
            }
            -keepclassmembers class androidx.lifecycle.ReportFragment${'$'}LifecycleCallbacks { *; }
            -keep class * implements androidx.lifecycle.GeneratedAdapter {
                <init>(...);
            }
            -assumenosideeffects public class androidx.compose.runtime.ComposerKt {
                void sourceInformation(androidx.compose.runtime.Composer,java.lang.String);
                void sourceInformationMarkerStart(androidx.compose.runtime.Composer,int,java.lang.String);
                void sourceInformationMarkerEnd(androidx.compose.runtime.Composer);
            }
            -assumenosideeffects public class androidx.compose.runtime.Composer {
                void <clinit>();
            }
            -assumenosideeffects public class androidx.compose.runtime.ComposerImpl {
                void <clinit>();
            }
            -assumevalues class androidx.compose.runtime.tooling.ComposeStackTraceMode {
                 private static boolean isMinified return true;
            }
            -assumevalues public class androidx.compose.runtime.ComposeRuntimeFlags {
                private static boolean isMinified return true;
            }
            -if public class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
                public static *** getLocalSavedStateRegistryOwner();
            }
            -keep public class androidx.compose.ui.platform.AndroidCompositionLocals_androidKt {
                public static *** getLocalLifecycleOwner();
            }
            -if class androidx.window.layout.adapter.sidecar.SidecarCompat {
              public *** setExtensionCallback(androidx.window.layout.adapter.sidecar.ExtensionInterfaceCompat${'$'}ExtensionCallbackInterface);
            }
            -keep class androidx.window.layout.adapter.sidecar.SidecarCompat${'$'}TranslatingCallback,
             androidx.window.layout.adapter.sidecar.DistinctElementSidecarCallback {
              public *** onDeviceStateChanged(androidx.window.sidecar.SidecarDeviceState);
            }
            -keep interface androidx.window.area.reflectionguard.* {*;}
            -keepclassmembernames,allowobfuscation,allowshrinking class androidx.core.app.NotificationCompat${'$'}*${'$'}Api*Impl {
                <methods>;
            }
            -keep,allowobfuscation,allowshrinking class * extends androidx.compose.ui.node.ModifierNodeElement
            -keepnames class androidx.compose.ui.input.pointer.PointerInputEventHandler {
                *;
            }
            -assumenosideeffects class androidx.datastore.core.SharedCounter${'$'}Factory {
                private boolean isDalvik() return true;
            }
            -keepclasseswithmembernames,includedescriptorclasses class androidx.datastore.core.NativeSharedCounter {
                native <methods>;
            }
            -assumenosideeffects class kotlinx.coroutines.internal.MainDispatcherLoader {
                boolean FAST_SERVICE_LOADER_ENABLED return false;
            }
            -assumenosideeffects class kotlinx.coroutines.internal.FastServiceLoaderKt {
                boolean ANDROID_DETECTED return true;
            }
            -assumenosideeffects class kotlinx.coroutines.internal.MainDispatchersKt {
                boolean SUPPORT_MISSING return false;
            }
            -assumenosideeffects class kotlinx.coroutines.DebugKt {
                boolean getASSERTIONS_ENABLED() return false;
                boolean getDEBUG() return false;
                boolean getRECOVER_STACK_TRACES() return false;
            }
            -keep class * extends androidx.startup.Initializer {
                <init>();
            }
            -assumenosideeffects class androidx.startup.StartupLogger { public static <methods>; }
            -assumenosideeffects class androidx.tracing.ThreadTrack {
                public void assertThreadIdWhenNotOptimized(...);
            }
            -keepclassmembers class kotlinx.coroutines.** {
                volatile <fields>;
            }
            -dontwarn java.lang.instrument.ClassFileTransformer
            -if @kotlinx.serialization.Serializable class **
            -keepclassmembers class <1> {
                static <1>${'$'}Companion Companion;
            }
            -if @kotlinx.serialization.Serializable class ** {
                static **${'$'}* *;
            }
            -keepclassmembers class <2>${'$'}<3> {
                kotlinx.serialization.KSerializer serializer(...);
            }
            -if @kotlinx.serialization.internal.NamedCompanion class *
            -keepclassmembers class * {
                static <1> *;
            }
            -if @kotlinx.serialization.Serializable class **
            -keep, allowshrinking, allowoptimization, allowobfuscation, allowaccessmodification class <1>
            -keepclassmembers public class **${'$'}${'$'}serializer {
                private ** descriptor;
            }
            -keep class * implements androidx.versionedparcelable.VersionedParcelable
            -keep public class androidx.**Parcelizer { *; }
            -keep,allowobfuscation @interface androidx.annotation.Keep
            -keep @androidx.annotation.Keep class * {*;}
            -keepclassmembers,allowobfuscation class * {
              @androidx.annotation.DoNotInline <methods>;
            }
        """.trimIndent()
    }
}
