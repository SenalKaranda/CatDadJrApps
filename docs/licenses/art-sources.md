# Open-source art sources for SketchPad coloring pages and stamps

Researched 2026-12-07. Each licence was checked on the source's own page or LICENSE file unless marked
**UNCONFIRMED**. This is a licence-compliance checklist, not legal advice. Every asset we ship gets a
row in [art.md](art.md) (provenance log).

Context: CatDad SketchPad is a **paid**, offline app, and every asset is bundled in the APK.
- **Acceptable:** CC0 / public domain, MIT, Apache-2.0, OFL-1.1, and CC BY 4.0 (with credit).
- **Not acceptable:** NC, ND, "personal use", and custom licences that forbid standalone redistribution.
- **CC BY-SA:** only if we're willing to publish our modified files (see OpenMoji).

---

## A. Coloring pages (target ~30 pages: animals, cats, vehicles, space, dinosaurs)

| # | Source | Licence | Themes | Attribution | Verdict |
|---|---|---|---|---|---|
| 1 | [Openclipart](https://openclipart.org) ([licence](https://openclipart.org/share)) | CC0 1.0 | All 5; has a "coloring book" tag | None (courtesy credit optional) | **Recommended**, after screening and cleanup |
| 2 | [FreeSVG.org](https://freesvg.org) ([terms](https://freesvg.org/pages/terms-and-conditions)) | CC0 | All 5; many dinosaurs; many items are Openclipart re-uploads | None | **Recommended**, with care |
| 3 | [SuperColoring](https://www.supercoloring.com) ([copyrights](https://www.supercoloring.com/page/copyrights)) | Set per page: CC0, CC BY 4.0, CC BY-SA, personal-use, all rights reserved | All 5, made for kids | CC BY items need a credit | **With care**: use only items marked **CC0 or CC BY 4.0** |
| 4 | [Public Domain Vectors](https://publicdomainvectors.org) | CC0 (UNCONFIRMED: terms page returned 403) | Like FreeSVG | None | With care |
| 5 | Wikimedia Commons (PD/CC0 files) | Set per file | Weak; mostly engravings | Varies | With care; better as reference |
| 6 | Smithsonian Open Access / NYPL Public Domain | CC0 / "no known restrictions" | Animals, dinosaurs (hatched engravings) | Optional | **Reference only**; needs a redraw |
| 7 | PhyloPic | Set per image (CC0 / CC BY / some NC) | Dinosaur and animal silhouettes | Varies | Reference for accurate shapes |
| — | Biodiversity Heritage Library | CC BY-NC-SA 4.0 | — | — | **Avoid** (NC) |
| — | OpenGameArt | Set per submission | Very little kid line art | Varies | Avoid as a primary source |
| — | SVG Repo | Mixed and custom | Icons, not pages | Varies | **Avoid**; trace to the upstream repo instead |
| — | Pixabay | Custom; forbids "standalone" redistribution | — | — | **Avoid** |

**Caveats for coloring pages**
- **Screen every Openclipart item by hand.** The library includes political, violent and adult-adjacent clipart.
- On Openclipart, reject items tagged `pd_issue` or `need-review`.
- Avoid likely AI-generated uploads. Prefer items uploaded before 2022, by authors with a body of hand-made work.
- Watch for traced commercial characters.
- Openclipart has gone offline before (2019–2020). Keep our own copy of every original SVG, and record the item URL plus a Wayback snapshot.
- On FreeSVG and Public Domain Vectors, use only items whose page shows "Public Domain (CC0)". The sponsored Adobe Stock results are **not** CC0.
- Outlines are often not closed, which breaks the bucket fill. Every page must pass a cleanup step: one stroke weight, a fixed canvas, hatching removed, gaps closed. A programmatic check must confirm every region is closed. CC0 allows these modifications.
- **Space:** NASA's insignia and logotype are not public domain. Don't use them.

## B. Stamps and stickers (target ~40)

| # | Source | Licence | Fit | Attribution | Verdict |
|---|---|---|---|---|---|
| 1 | [Microsoft Fluent Emoji](https://github.com/microsoft/fluentui-emoji) | MIT, © Microsoft Corporation | Every category we need, in one friendly style (use **Flat** or **Color** SVG) | Full MIT text in the licences screen | **Recommended (primary)** |
| 2 | [Kenney](https://kenney.nl): [Animal Pack](https://kenney.nl/assets/animal-pack-redux), [Emotes Pack](https://kenney.nl/assets/emotes-pack) | CC0 | Cute animals, emotes, hearts | None (optional) | **Recommended** as a supplement |
| 3 | [Noto Emoji](https://github.com/googlefonts/noto-emoji) | README: images Apache-2.0, fonts OFL-1.1; the root LICENSE now holds OFL text (discrepancy) | Everything, consistent style | Ship **both** Apache-2.0 and OFL-1.1 texts, "Copyright 2013 Google LLC" | **Recommended** backup |
| 4 | [Twemoji (jdecked fork)](https://github.com/jdecked/twemoji) | Graphics CC BY 4.0, code MIT | Everything, flat style | Credit line + licence URL | Usable with care |
| 5 | [Tabler Icons](https://github.com/tabler/tabler-icons) (MIT) / [Lucide](https://lucide.dev/license) (ISC) | MIT / ISC | Single-colour silhouettes only | Notice | Usable for silhouettes |
| — | [OpenMoji](https://openmoji.org/faq/) | CC BY-SA 4.0 | Everything | Credit, and **modified files must be published as CC BY-SA** | **Caution / avoid** |
| — | SVG Repo, Pixabay | Mixed / custom | — | — | **Avoid** |

**Caveats for stamps**
- MIT grants no trademark rights. Don't say "Microsoft" or "Fluent" in store marketing.
- Emoji need an **allow-list**, not a block-list. Exclude:
  - weapons and bombs, knives
  - cigarettes, alcohol, syringes and pills
  - skulls and coffins, devils
  - rude gestures, eggplant and peach
  - flags, religious and political symbols
- No studio-cat mascot in any stamp (00 §1). Generic cats are fine.

## C. Recommended plan
1. **Coloring pages:** Openclipart plus FreeSVG CC0 items, optionally a few SuperColoring CC BY 4.0 pages (credited). Run every page through the cleanup and closed-region check.
2. **Stamps:** about 30 from Fluent Emoji (Flat SVG) and about 10 from Kenney's Animal Pack. Noto is the fallback.
3. **Draw in-house (or commission):**
   - **Cats.** Free cat coloring pages are thin and inconsistent.
   - **Cute dinosaurs.** Use PhyloPic and Smithsonian images as references.
   - **Space** pages that avoid agency logos.
   - Any page where cleanup costs more than redrawing.

   This also gives the set one consistent style.
4. **Licences screen (offline):** bundle the full texts of MIT, Apache-2.0, OFL-1.1 and CC BY 4.0. Add one credit line per set, with author and source URL. Courtesy credits for CC0 sources are optional.

Sources: openclipart.org/share · freesvg.org/pages/terms-and-conditions · supercoloring.com/page/copyrights ·
pixabay.com/service/license-summary · svgrepo.com/page/licensing · kenney.nl/support ·
github.com/microsoft/fluentui-emoji · github.com/googlefonts/noto-emoji · github.com/jdecked/twemoji ·
openmoji.org/faq · lucide.dev/license · commons.wikimedia.org/wiki/Commons:Reusing_content_outside_Wikimedia ·
digitalcollections.nypl.org/about · nasa.gov/nasa-brand-center/images-and-media
