# Dependencies and embedded third-party material

The dependency policy is 00-shared-platform §9.5: AndroidX, Kotlin / JetBrains, Google Dagger / Hilt and test-only
libraries are pre-approved. Any other **runtime** library needs a licence check (Apache-2.0, MIT, BSD or OFL; never
GPL, LGPL or AGPL), a maintenance check and a scan showing it has no network client or telemetry, and is recorded
here before it is added. Versions live in `gradle/libs.versions.toml`; checksums in
`gradle/verification-metadata.xml` (docs/build/README.md section 7).

## Runtime libraries outside the pre-approved groups

None.

## What ships in every app (shown on the licences screen)

| Component | Licence | Notes |
|---|---|---|
| Android Jetpack (AndroidX): Compose, Material 3, Activity, Lifecycle, DataStore (core), Graphics Shapes and their AndroidX dependencies | Apache-2.0 | pre-approved |
| Kotlin standard library | Apache-2.0 | pre-approved |
| kotlinx.coroutines, kotlinx.serialization | Apache-2.0 | pre-approved |
| Material Design icons (path data only, see below) | Apache-2.0 | embedded, not a dependency |
| Fonts | SIL OFL 1.1 | none bundled yet: `docs/licenses/fonts.md` |
| Sound effects | original work | generated in this repository: `docs/licenses/sounds.md` |

`Licences.shared()` in `:core:designsystem` is the list the apps show. An app that adds a library, a word list or
art adds its notice there (or appends its own) and a row here.

## Embedded third-party material

| What | Where | Source | Licence |
|---|---|---|---|
| Path data of 14 Material icons (check, close, add, undo, redo, volume up, volume off, delete, star, mail, tag, palette, lock, and "grown-ups", which combines person and lock) | `core/designsystem/src/main/kotlin/studio/catdad/jr/core/designsystem/components/KidIcons.kt` | Material Design icons by Google (the `material-icons-core` artifact is not in the Compose BOM the catalog pins, and the kit needs only these few) | Apache-2.0 |
| Path data of the Material "backspace" icon (the PIN pad's Delete key) | `core/parental/src/main/kotlin/studio/catdad/jr/core/parental/ui/ParentalIcons.kt` | Material Design icons by Google, as above | Apache-2.0 |
| The text of the Apache License 2.0 | `core/designsystem/src/main/res/raw/ds_licence_apache_2_0.txt` | copied from the `LICENSE` file of the Gradle distribution the wrapper pins (terms and conditions only, without Gradle's own notices) | the licence text itself |

UNCONFIRMED: the icon paths (the backspace path of `:core:parental` too) were written from memory of the Material
icon set, not copied from a file (these work packages download nothing). They render as the intended icons (see the
screenshot references); compare them with the official set before release if exact fidelity matters.

## Test-only libraries (pre-approved; never in an APK)

| Library | Version | Licence | Used for |
|---|---|---|---|
| `io.github.takahirom.roborazzi:roborazzi` | 1.81.0 | Apache-2.0 | screenshot tests on Robolectric (`:core:designsystem`, `:core:parental`). The library only: its Gradle plugin is not an approved plugin. |
| its transitive dependencies: `roborazzi-core`, `roborazzi-painter`, `com.dropbox.differ:differ`, `org.jetbrains.kotlinx:kotlinx-io-*`, `androidx.test.espresso:espresso-core` (+ `espresso-idling-resource`, `com.squareup:javawriter`, `org.hamcrest:hamcrest-integration`) | as resolved | Apache-2.0 (Hamcrest: BSD-3-Clause) | image comparison, PNG encoding, view capture |
| Robolectric, JUnit, kotlinx-coroutines-test, Compose UI test | catalog | MIT (Robolectric), EPL-1.0 / EPL-2.0 (JUnit), Apache-2.0 | recorded by WP-C01 / WP-C03 in the catalog comments |
