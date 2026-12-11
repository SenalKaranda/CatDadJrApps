# :core:diagnostics consumer rules (00-shared-platform §9.3; WP-C06), merged into the R8 configuration of every app
# that depends on this module. Only -assumenosideeffects rules: no keep rule, no -include and no global option. These
# rules need R8 optimisation on: AGP refuses -dontoptimize in consumer rules (checked: mergeReleaseConsumerProguardFiles
# fails), and catdad.security refuses it in an app's own rule files.
#
# Release builds do not log. R8 removes every call to android.util.Log v / d / i (catdad.security adds the same rule
# to every app variant; this copy keeps the guarantee wherever the module is used) and every call to DiagLog, this
# module's debug-only log facade, with its constant arguments. catdad.security's R8 audit (WP-C01-fix2) reads this
# file and every consumer rule R8 consumes, and allows -assumenosideeffects only from its allowlist; LoggingPolicyTest
# additionally pins this file to exactly these two blocks and nothing else.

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
