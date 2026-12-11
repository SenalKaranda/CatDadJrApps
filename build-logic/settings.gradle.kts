// CatDad Jr — build-logic settings. Hosts the `catdad.*` convention plugins (00-shared-platform §3.1).
//
// Same supply-chain rules as the root settings file; keep the repository blocks in sync with
// ../settings.gradle.kts.

pluginManagement {
    // build-logic is only ever built as part of the root build: the dependency verification metadata
    // (../gradle/verification-metadata.xml) and the guard that keeps it strict live there. Built on
    // its own, nothing this build downloads would be verified.
    if (gradle.parent == null) {
        throw GradleException(
            "CatDad Jr build stopped: build-logic must be built through the root build, where dependency " +
                "verification applies (00-shared-platform §9.5).\n" +
                "Fix: run Gradle from the repository root, e.g. ./gradlew :build-logic:convention:check " +
                "(docs/build/README.md).",
        )
    }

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
        // Only the Gradle-owned `kotlin-dsl` plugin lives here.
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
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
include(":convention")
