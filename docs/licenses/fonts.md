# Fonts

CatDad Jr bundles its fonts in the APK (00-shared-platform §7.2). No downloadable fonts, no font provider: both need
the network or Google Play services.

**Status: no font file is in the repository yet.** Until the files below are added, every text uses the system font
(`FontFamily.Default`). The code needs no change when they arrive: `KidFonts.load` looks for these exact file names
in the APK's assets at run time, and each family falls back on its own while its files are missing.

## What the owner adds

Put the files in `core/designsystem/src/main/assets/fonts/`, with exactly these names. Use the **static** TTF
instances (the `static/` folder of each download), not the variable fonts. Each family also needs its licence text,
copied from the `OFL.txt` of the same download and renamed as below: the licences screen shows it.

| Family | Use | File | Weight | Licence file to add |
|---|---|---|---|---|
| Nunito | UI text | `Nunito-Regular.ttf` | 400 | `OFL-Nunito.txt` |
| Nunito | UI text | `Nunito-SemiBold.ttf` | 600 | |
| Nunito | UI text | `Nunito-Bold.ttf` | 700 | |
| Nunito | UI text | `Nunito-ExtraBold.ttf` | 800 | |
| Fredoka | display text, titles | `Fredoka-Medium.ttf` | 500 | `OFL-Fredoka.txt` |
| Fredoka | display text, titles | `Fredoka-SemiBold.ttf` | 600 | |
| Andika | reading and early-literacy text (NotePad) | `Andika-Regular.ttf` | 400 | `OFL-Andika.txt` |
| Andika | reading and early-literacy text (NotePad) | `Andika-Bold.ttf` | 700 | |

## Sources and licences

| Family | Official source | Licence | Copyright (as stated by the project) |
|---|---|---|---|
| Nunito | https://fonts.google.com/specimen/Nunito (repository: https://github.com/googlefonts/nunito) | SIL Open Font License 1.1 | The Nunito Project Authors |
| Fredoka | https://fonts.google.com/specimen/Fredoka (repository: https://github.com/hafontia/Fredoka-One) | SIL Open Font License 1.1 | The Fredoka Project Authors |
| Andika | https://software.sil.org/andika/ (also https://fonts.google.com/specimen/Andika) | SIL Open Font License 1.1 | SIL International |

UNCONFIRMED: the copyright lines and repository URLs above were not re-checked against the downloads (this work
package downloads no files). Use the `OFL.txt` that comes with each download as the source of truth.

## When the files are added

1. Copy the eight `.ttf` files and the three `OFL-*.txt` files into `core/designsystem/src/main/assets/fonts/`.
2. Run `./gradlew :core:designsystem:testDebugUnitTest -Pcatdad.screenshots=record`: text changes shape, so the
   screenshot references change. Review and commit them.
3. Check the size budget of each app (00 §10.1): the eight files add roughly 1 MB.

`KidTypographyTest` checks that this file lists every font file the code looks for, that the fonts found in the
assets are the ones the theme uses, and that every bundled family has its licence file.
