# WP-C01 fix 2: the R8 audit misses in-repo consumer rules (HIGH, found in the WP-C06 review)

Model: Opus 5.5 · max. This is build-logic (`catdad.security`) work. An Opus re-review follows.

## The bypass (confirmed by the independent WP-C06 reviewer)
`catdadSecurityCheck<Variant>`'s R8 audit reads two kinds of input:
- the app's own rule files and the base rules (`proguardFiles`, `SecurityConventionPlugin.kt` ~374-381);
- consumer rules inside runtime-classpath `jar`/`aar` archives (`ArchiveScanner` → `DependencyAuditor.auditContent`).

An **in-repo library module** publishes its consumer rules as a separate artifact of type
`android-filtered-proguard-rules`. For example, `exportReleaseConsumerProguardFiles` writes
`core/<m>/build/intermediates/consumer_proguard_dir/release/exportReleaseConsumerProguardFiles/lib0/proguard.txt`, and
`minifyReleaseWithR8` consumes it. Neither audit input includes that file, so it isn't even a task input of the check.

The reviewer proved it. They appended these rules to `core/diagnostics/consumer-rules.pro`:
- `-assumenosideeffects class android.view.Window { setFlags(int,int); addFlags(int); }`
- `-assumevalues class …DiagLog { boolean enabled return true; }`

`:sample:catdadSecurityCheckRelease` stayed UP-TO-DATE and green, and both rules appear in
`sample/build/outputs/mapping/release/configuration.txt`. A planted rule could:
- strip FLAG_SECURE or PIN-gate calls (`-assumenosideeffects`);
- pin `requirePin` → true (`-assumevalues`);
- defeat shrinking (`-keep class ** {*;}`);
- pull in an unaudited file (`-include /abs/path`).

There is a second gap: `R8RulesAuditor` is a 5-directive denylist, so `-assume*`/`-keep` rules aimed at our own security
classes pass even in the files it does audit.

## Fix (all fail-closed; tests that fail on the old code)
1. In `registerAndroidCheck`, add the variant runtime classpath's
   `artifactView { attributes { ARTIFACT_TYPE = "android-filtered-proguard-rules" } }.files` to the audited rule
   inputs. That is the exact set R8 consumes, external AARs included. Check the attribute string and the configuration
   name against the AGP 9.5.3 jar (javap); it is reported as present. Make these files real task inputs, so a change
   re-runs the check (configuration-cache compatible).
2. `auditR8` must walk directories **recursively**. Today `proguardFiles.files.filter { it.isFile }` silently skips the
   `lib0/` directories, which fails open. A missing or unreadable input is a failure, not a skip.
3. **Backstop:** in `catdadPackageCheck` (or a new post-R8 check wired into the graph guard and `UnskippableSecurityTask`),
   audit R8's effective configuration, `build/outputs/mapping/<variant>/configuration.txt`, with the same rules. It has
   every `-include` expanded and every source labelled. If the file is missing for a minified variant, fail.
4. **Policy.** In any rule file (in-repo consumer rules, app rules or dependency consumer rules), these are allowed
   only by an explicit allowlist:
   - `-assumenosideeffects`, `-assumevalues` and `-assumenoexternalsideeffects`: only `android.util.Log` (v/d/i
     methods) and `studio.catdad.jr.core.diagnostics.DiagLog`.
   - Never allowed: `-include`, `-applymapping`, `-injars`, `-libraryjars`, `-dontobfuscate`, `-dontshrink`,
     `-dontoptimize`, and `-keep` rules that are wildcard-everything (`class **`, `class * { *; }` with no
     annotation/extends constraint).
   - Never allowed: `-keep*`/`-assume*` that target `studio.catdad.jr.core.parental.**`,
     `…core.designsystem.internal.**` or the `Secure*` wrappers, other than what the modules legitimately need (list
     them explicitly).
   - Check what AndroidX's and Compose's own consumer rules contain today, so the allowlist passes them. An
     `-assumenosideeffects`/`-assumevalues` in an **external** AAR's rules that targets a non-AndroidX class must
     fail.
   - Report the full list of directives the current graph actually contains.
5. Functional tests (TestKit, the existing `functionalTest` source set) that plant each of these in a fixture
   library's `consumer-rules.pro`, and in a second fixture as an `-include` of an external file:
   - the Window `-assumenosideeffects`;
   - `-assumevalues` on a gate class;
   - `-keep class ** {*;}`;
   - `-include`;
   - `-dontobfuscate`.
   Each must fail the build with a clear message. The clean fixture must pass.
6. Update `docs/build/README.md` (the security section) and the build-logic KDoc. Keep `LoggingPolicyTest` in
   `:core:diagnostics` as is (WP-C06 tightened it); this fix is the build-wide guard.

## Rules
- No git writes. No downloads beyond Gradle repositories. Never weaken any existing check.
- Set `export JAVA_HOME="C:/Program Files/Eclipse Adoptium/jdk-25.0.3.9-hotspot"` per command.
- Done means both `bash scripts/ci.sh` and `powershell -NoProfile -File scripts/ci.ps1` print "ci: all checks passed",
  with build-logic unit and functional tests green.
- Report the new test counts.
