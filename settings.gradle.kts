// CatDad Jr — root settings (00-shared-platform §3, §9.5).
//
// Supply-chain rules enforced here:
//   * Repositories are declared ONLY in settings files. A module that declares its own repository
//     fails the build (FAIL_ON_PROJECT_REPOS).
//   * Allowed repositories: google(), mavenCentral(), and gradlePluginPortal() for plugins only.
//     The Google groups are exclusiveContent of google(); content filters stop a group that belongs to
//     one repository being served by another.
//   * Keep the repository blocks in sync with build-logic/settings.gradle.kts.
//   * Dependency verification (gradle/verification-metadata.xml) is strict and cannot be switched off:
//     see the guard at the top of pluginManagement.

pluginManagement {
    // Dependency verification must be in force before anything is resolved (00 §9.5). Gradle verifies
    // nothing, without a word, when gradle/verification-metadata.xml is missing, and
    // `--dependency-verification lenient|off` turns failures into warnings. Either would let an unknown
    // or changed artifact into the build, so both stop it here. The one exception is the documented
    // update command, which writes the file (docs/build/README.md, "Updating dependency verification").
    run {
        val start = gradle.startParameter
        val problem = when {
            start.writeDependencyVerifications.isNotEmpty() -> null
            !settingsDir.resolve("gradle/verification-metadata.xml").isFile ->
                "gradle/verification-metadata.xml is missing, so Gradle would verify no artifact at all.\n" +
                    "Fix: restore the file from version control."
            start.dependencyVerificationMode != org.gradle.api.artifacts.verification.DependencyVerificationMode.STRICT ->
                "the dependency verification mode is ${start.dependencyVerificationMode}; it must be STRICT.\n" +
                    "Fix: remove --dependency-verification (-F) from the command line and any " +
                    "org.gradle.dependency.verification override."
            else -> null
        }
        if (problem != null) {
            throw GradleException(
                "CatDad Jr build stopped: dependency verification is not in force (00-shared-platform §9.5): $problem\n" +
                    "To add or update a dependency, follow docs/build/README.md (\"Updating dependency verification\").\n" +
                    "Never weaken a security check to make a build pass (docs/agents/SUBAGENT-BRIEFING.md §1.10).",
            )
        }
    }

    includeBuild("build-logic")
    repositories {
        // Exclusive (WP-C01 review L2): these groups come from google() and from no other repository, so a
        // look-alike artifact published to mavenCentral under one of them can never be resolved.
        exclusiveContent {
            forRepository {
                google { mavenContent { releasesOnly() } }
            }
            filter {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google.android")
                includeGroupAndSubgroups("com.google.testing.platform")
            }
        }
        mavenCentral {
            mavenContent { releasesOnly() }
            content {
                excludeGroupAndSubgroups("androidx")
                excludeGroupAndSubgroups("com.android")
                excludeGroupAndSubgroups("com.google.android")
                excludeGroupAndSubgroups("com.google.testing.platform")
            }
        }
        // Only the Gradle-owned `kotlin-dsl` plugin (used by build-logic) lives here.
        gradlePluginPortal {
            content { includeGroupAndSubgroups("org.gradle.kotlin") }
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        // Exclusive (WP-C01 review L2): these groups come from google() and from no other repository, so a
        // look-alike artifact published to mavenCentral under one of them can never be resolved.
        exclusiveContent {
            forRepository {
                google { mavenContent { releasesOnly() } }
            }
            filter {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google.android")
                includeGroupAndSubgroups("com.google.testing.platform")
            }
        }
        mavenCentral {
            mavenContent { releasesOnly() }
            content {
                excludeGroupAndSubgroups("androidx")
                excludeGroupAndSubgroups("com.android")
                excludeGroupAndSubgroups("com.google.android")
                excludeGroupAndSubgroups("com.google.testing.platform")
            }
        }
    }
}

rootProject.name = "CatDadJr"

// Proof app for the scaffold and the security checks (WP-C01). core/* and the four app modules are
// added by their own work packages (00 §3, §13).
include(":sample")

// Core modules (00 §3). Each applies the catdad.* convention plugins, so catdad.security audits it.
include(":core:features")   // WP-C03: parent feature toggles
include(":core:testing")    // WP-C03: test support (fakes, flag-matrix helpers); test configurations only
include(":core:storage")    // WP-C04: atomic files, ZIP/document containers, untrusted input, save, share, import
include(":core:designsystem") // WP-C05: Playful Expressive theme, kid component kit, sounds, About and licences screens
include(":core:parental")   // WP-C02: parent PIN, lockout, recovery code, parent session, per-action gates, FLAG_SECURE windows
include(":core:diagnostics") // WP-C06: local crash/exit log, parent viewer with the quarantine, crash-loop detector
include(":core:speech")     // WP-C07: offline-only system text-to-speech (spoken labels, letter echo, read-aloud)
include(":core:parentarea") // WP-C08: the parent area's scaffold (00 §6.7) and the first-run flow (00 §6.2)
include(":core:app")        // WP-C08: the app shell: composition root, activity base, first run before any kid UI
include(":core:canvas")     // WP-S01: SketchPad's raster canvas: document, tiled layers, view transform, Compositor, memory budget
