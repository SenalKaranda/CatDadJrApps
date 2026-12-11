# CatDad Jr base R8 rules — shipped inside build-logic and added to every application variant by the
# catdad.security plugin (do not copy this into modules; do not edit the generated copy under build/).
#
# 00-shared-platform §9.3: release builds strip Log.v / Log.d / Log.i. R8 removes these calls (and the
# argument computation when it has no other side effects) while optimisation is on; the plugin fails
# the build if a module rule file contains -dontoptimize (rule r8.forbidden-directive).
# Log.w / Log.e / Log.wtf are kept on purpose; diagnostics go through :core:diagnostics anyway.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
