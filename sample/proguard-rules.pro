# CatDad Jr app R8 rules — TEMPLATE. Copy to <app>/proguard-rules.pro.
#
# Spec: docs/specs/00-shared-platform.md §3.1 (release builds use R8 with code and resource shrinking),
#       §9.3 (release builds strip Log.v / Log.d / Log.i); docs/agents/SUBAGENT-BRIEFING.md §1.10.
#
# What is already set up, so do NOT repeat it here:
#   * catdad.android.application enables isMinifyEnabled and isShrinkResources for release and adds
#     AGP's proguard-android-optimize.txt.
#   * catdad.security adds the Log-stripping rule (-assumenosideeffects for Log.v/d/i) to every
#     variant from build-logic, so that no app can forget it.
#
# Rules for this file:
#   * Never add -dontoptimize or -dontshrink: they switch the Log stripping or the shrinking off, and
#     the build fails (rule r8.forbidden-directive).
#   * Keep rules must be as narrow as possible and say why they are needed. AndroidX, Compose, Hilt,
#     Room and kotlinx.serialization ship their own consumer rules; most apps need nothing here.

# (no app-specific rules yet)
