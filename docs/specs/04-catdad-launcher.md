# CatDadLauncher ("CatDad Home") — App Spec

**Module:** `:launcher` (folder `CatDadLauncher/`) · **applicationId:** `studio.catdad.jr.launcher`
**Launcher label:** CatDad Home · **Store title:** CatDad Launcher · **Spec date:** 2026-12-07 · **Status:** Draft v1
**Builds on:** `00-shared-platform.md` (referred to as **00**). This spec only states what is different or additional.
Where it overrides 00, it says so explicitly ("overrides §x of 00").

---

## 1. Summary & About tagline

CatDad Home is a **kid launcher**: a home screen that shows a child only the apps a parent has approved,
with big, bouncy icons, bright themes and short, punchy animations that cost nothing while the screen sits idle.
Parents can change almost everything: which apps appear, layout, icon shape and style, backgrounds, clock style and grid density.
Parents also get **time windows** (bedtime, school time) and **per-app timers**, which are enforced whenever the child launches something from CatDad Home.

What it is honest about: a home app can **hide** apps but cannot fully **block** them without device-owner
provisioning (see §8). CatDad Home is the friendly UI layer. For hard enforcement, the parent setup guide hands off to
**Google Family Link / Android Parental Controls**. On Android 17 builds that support it, the guide also covers **App Lock**.

- **About tagline** (for `StudioAboutScreen`, §7.7 of 00): **"A home screen made just for kids."**
- `moreApps`: follows 00 §7.7 (empty in v1 until the Play Families "ads" question is confirmed; then CatDad SketchPad, CatDad PixelPad, CatDad NotePad, PIN-gated).

---

## 2. App-specific decisions & assumptions

### 2.1 Decisions (made in this spec, consistent with the owner's locked decisions)

| # | Decision | Why |
|---|---|---|
| D1 | Lockdown level: **allowlist + time windows + per-app timers + daily budget (all enforced at launch) + App Lock integration (Android 17, where supported) + screen-pinning guide + Family Link / Parental Controls guide.** | Owner decision. |
| D2 | **No** Accessibility guard, device-owner kiosk, `PACKAGE_USAGE_STATS`, `QUERY_ALL_PACKAGES`, `ACCESS_HIDDEN_PROFILES`, notification listener, location, or weather. | Owner decision plus Play policy (see research notes). Leaving out `ACCESS_HIDDEN_PROFILES` keeps a parent's **Private Space** invisible to the launcher. |
| D3 | **Kid mode shows main-profile apps only.** Work-profile apps appear only in Parent mode. | Simpler and safer. Kids' devices rarely have a work profile. |
| D4 | **The layout model is an ordered list, not x/y cells.** The grid reflows by width (§3.6). | Works across phone, tablet, foldable, rotation and split-screen with no per-size layouts (Android 17 ignores orientation locks on ≥600dp). |
| D5 | **Fail closed.** If the policy store, the snapshot or a feature fails to load, kid mode shows *only* apps that are verifiably allowlisted, or else the "Ask a grown-up" screen. It never shows the full app list. | The child is the adversary (§8). Crashing must never unlock anything. |
| D6 | **No pinned-shortcut or pinned-widget *requests* from other apps in v1.** `ACTION_CONFIRM_PIN_SHORTCUT` / `ACTION_CONFIRM_PIN_APPWIDGET` activities are not declared. `isRequestPinShortcutSupported()` returns false for other apps. | Fewer exported components, and no third-party app can push items onto the kid's home. Parents add shortcuts and widgets from inside the parent layout editor. |
| D7 | **Not direct-boot aware.** Before first unlock, the system's FallbackHome shows. All data lives in credential-encrypted storage. | Simplicity. There is no kid UI to show before unlock anyway. |
| D8 | **No icon packs in v1.** Customisation comes from our own shapes and styles instead. | Icon packs need extra `<queries>` and a parsing attack surface; they are on the future list. |
| D9 | **Timers are measured by the launcher**, from the moment it launches an app until the home screen is visible again (or the screen turns off). Without usage stats, this is the only signal available. The limits of this approach are documented to parents (§6.6). | D2 rules out usage stats. |
| D10 | Kid launcher entry: the Grown-ups button (§6.1 of 00) sits at the top-end of the home screen in every layout. | Consistent with 00. |

### 2.2 Assumptions
- The device is either a **shared family phone or tablet**, or a **child-dedicated tablet**. Both must work well.
- The parent installs CatDad Home from Play and sets it as the default home app while the child is not present.
- The device has a screen lock set by the parent. App Lock needs it, and the guide strongly recommends it.
- Android 16+ (minSdk 36, per 00). App Lock (`LOCK_APPS`) needs an SDK/feature check. Its availability level is **UNCONFIRMED** (reported in Android 17 / 17-QPR code). The feature must degrade to "not available on this device" and the parent should not be able to tell it is missing beyond that message.

### 2.3 Open questions for the owner — **all decided (2026-12-07): recommended defaults accepted**

| # | Question | Options | **Decided: recommended default** |
|---|---|---|---|
| Q1 | Home layout shape | (a) **single scrolling page of big icons** + optional "rooms" (folders) and pages for older kids; (b) always multi-page like a phone; (c) "rooms" only (Play / Learn / Create spaces) | **(a)**. Little = one page, no folders; Growing adds rooms; Big Kid adds pages. |
| Q2 | How does the parent use a shared phone? | (a) **Parent mode inside CatDad Home** (PIN → all apps grid, auto-relocks); (b) "Exit to my launcher" (PIN → opens the Default-home settings so the parent switches launcher and back); (c) both | **(c)**: Parent mode as the everyday path, plus a PIN-gated "Switch home app" button for parents who prefer their own launcher. |
| Q3 | "Time's up" while the child is *inside* an app | (a) **Enforce on return to home only** (no notifications; the timed app's tile is locked once time is up); (b) override 00 §9.1 to allow `POST_NOTIFICATIONS` for a "5 minutes left" heads-up | **(a)**. Notifications aimed at children conflict with the 00 compliance stance (UK Code / DSA "no notifications"). Parents who need a hard stop use Family Link app limits; the guide says so. |
| Q4 | Backgrounds | (a) **CatDad backgrounds drawn in-app** (gradients, AGSL ambient scenes); no `SET_WALLPAPER`; (b) also let the parent *set* the system wallpaper from bundled art (needs `SET_WALLPAPER`); (c) device wallpaper only | **(a)**, plus a "Use device wallpaper" option (via `FLAG_SHOW_WALLPAPER`, no permission needed). |
| Q5 | Default icon style | (a) **"Sticker"**: original icon on our shape + thick white outline + soft shadow; (b) themed monochrome tinted to the kid theme; (c) original icons as-is | **(a)**. Most "punchy", and it still reads as each app's real icon. (b) and (c) stay available. |
| Q6 | Widgets in v1? | (a) **Yes, but off in every preset** and parent-approved per widget; (b) defer to v1.1 | **(a)**, scheduled late (WP-L16), so it can slip to v1.1 without blocking release. |
| Q7 | Can kids rearrange icons? | (a) never; (b) **Big Kid preset only** (jiggle mode, no add/remove); (c) all presets | **(b)** |
| Q8 | During bedtime / school windows | (a) **Sleep screen + parent-chosen "always allowed" apps** (e.g., an audiobook or alarm clock); (b) sleep screen only | **(a)**, with the always-allowed list empty by default. |
| Q9 | Clock tile for pre-readers | (a) **"Day ring"**: a sun/moon arc that fills toward bedtime, plus a small digital time for readers; (b) analog clock; (c) digital only | **(a)**, with (b) and (c) as parent options. |

---

## 3. Core loops & screen map

### 3.1 Screen map

```
HomeActivity (single activity, HOME role)
├─ KidHome                       — the child's home: background, top bar, grid (rooms/pages if enabled)
│  ├─ RoomOverlay                — folder ("room") expanded with shared-element transform + backdrop blur
│  ├─ SearchOverlay              — [launcher.search] allowlisted-only search
│  ├─ ShortcutPopup              — [launcher.app_shortcuts] long-press menu (allowlisted app's shortcuts)
│  ├─ JiggleEditMode             — [launcher.kid_rearrange] reorder only
│  ├─ BlockedSheet               — "not now" sheet when the policy denies a launch (reason-specific art)
│  └─ ThemeAndBackgroundPicker   — [common.kid_theme_picker] / [launcher.kid_background_picker]
├─ TimesUpScreen                 — whole-home takeover when the daily budget is gone or a schedule is active
├─ ParentGate (from :core:parental)
├─ ParentMode                    — all apps (main + work profile), plain M3 grid, "Lock" FAB, relock on return home (default)
├─ ParentArea (00 §6.7 scaffold) + launcher sections:
│  ├─ Allowed apps               — allowlist editor with risk badges
│  ├─ Home layout editor         — rooms, pages, order, pinned shortcuts, widgets, clock tile
│  ├─ Time rules                 — schedules (bedtime/school), per-app timers, daily budget, always-allowed
│  ├─ Today                      — launcher-measured usage today + event log (local only)
│  ├─ Appearance                 — icon shape/style/size/density, labels, background, clock style, motion
│  ├─ Protection                 — App Lock (if supported), screen-pinning guide, Family Link / Parental Controls guide,
│  │                               "Switch home app", default-home status check
│  └─ (00 sections: Child profile, Features, Look & sound, Security, Help, About, Diagnostics)
├─ FirstRun                      — §3.5
└─ SafeModeHome                  — crash-loop fallback (§6.11)
```

### 3.2 Kid home loop
1. Home becomes visible. Its first frame comes from the **layout snapshot** (§6.7), with no wait for LauncherApps.
2. The child taps an icon (or an approved shortcut, which is checked against its owning app). `PolicyEngine.check(app, now)` runs (in memory, < 1 ms):
   - **ALLOW** → pre-launch "juice" (§5.2), then `LaunchService.launch()`.
   - **BLOCK(reason)** → `BlockedSheet` with an icon-first reason (moon = bedtime, backpack = school time, hourglass = timer used up, padlock = not allowed, which should not normally happen since non-allowed apps aren't shown). A "Grown-up" hold button there opens the PIN override (+15 min / +30 min / allow until the end of today / allow once).
3. The child is in the app. A session is open (§6.6).
4. The child presses Home, swipes home, or backs out. `onResume` / `onNewIntent` closes the session and runs the "welcome back" pop on the launched icon. If a limit was crossed during the session, that tile changes to its locked look with a short "sleepy" animation, and if the daily budget is gone the `TimesUpScreen` takes over.

### 3.3 App launch path (pre-launch juice + best-effort system animation)
- System cross-task remote/shell transitions (what Launcher3/QuickStep uses) need signature permissions and are **not available** to us. The "punch" therefore happens **inside our UI before** `startActivity`:
  1. t=0: press. Icon squish (scale 0.88, spring stiffness *High*, damping 0.6) plus a haptic `Confirm`.
  2. t≈90 ms: release. Icon springs to 1.15, and a 10–14 particle radial burst plays in the theme's accent colours (`CelebrationBurst`, drawn in one Canvas pass).
  3. t≈140 ms: call `LauncherApps.startMainActivity(component, user, sourceBounds, opts)` with `opts = ActivityOptions.makeScaleUpAnimation(iconView, 0, 0, w, h)` (or `makeClipRevealAnimation`, chosen by appearance setting). These system animations are **best-effort**: some OEM/AOSP builds ignore them across tasks.
  - **Budget:** pre-launch delay ≤ 150 ms total. With `common.calm_motion` or system "Remove animations", delay = 0 ms (launch immediately, no burst).
- Errors: `ActivityNotFoundException`, `SecurityException` (for example, a suspended or disabled package) and `IllegalStateException` are caught. A friendly "That app can't open right now" sheet shows, and the event is logged locally. A package that was removed triggers a repository refresh (§6.3).

### 3.4 Home press, `onNewIntent`, predictive back
- `launchMode="singleTask"`, so pressing Home while CatDad Home is in front delivers `onNewIntent(intent)`.
  - `alreadyOnHome = hasWindowFocus() && (intent.flags and FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0` (Launcher3 pattern).
  - If `alreadyOnHome`: close the topmost overlay (room → search → popup → edit mode), else scroll to page 1 / top, then play a small "home bounce" on the grid (skipped in calm motion).
  - If not: reset silently (close overlays, no animation). This is also the **session-end signal** for timers (§6.6).
  - Parent mode: by default (**"Lock when I return home" = on**), returning to home from an app launched in Parent mode — or a Home press from any app — shows the **kid home**, and Parent mode needs the PIN again. Only if the parent opted in to "Stay unlocked for 2 minutes" does a Home press within that window return to the Parent-mode grid (§4.7).
- Predictive back: an `OnBackInvokedCallback` (Compose `BackHandler` / `PredictiveBackHandler`) is registered **only while an overlay is open**, and drives the overlay's collapse animation with the back progress. At the root there is a no-op consumer callback, so Back on the home screen does nothing (no system back-to-home animation, which is reported to be broken for third-party launchers).
- Parent area screens use Nav3 `NavigationBackHandler` normally.

### 3.5 First run (parent present)
1. Welcome (adult text): what CatDad Home does, and the **"hides, doesn't block"** disclosure (§8.3), with a "Learn more" link to the guide.
2. Set parent PIN, then recovery code (00 §6.2).
3. Child's age band → preset (00 §5.3).
4. **Choose allowed apps** (§4.4): the list of installed main-profile apps from `LauncherApps.getActivityList(null, myUserHandle)`, minus CatDad Home itself.
   - **Pre-checked:** installed CatDad Jr apps **verified by signing certificate** (§6.3 "Studio trust"). The `studio.catdad.jr.*` package prefix alone grants nothing; a prefixed app with an unknown signer is treated like any other app (not pre-checked).
   - Nothing else is pre-checked; we have no network and no way to judge which apps are kid-safe.
   - Risk badges and warnings as described in §4.4.
5. Appearance quick pick: theme, icon style (sticker/themed/original), background. Everything else can wait for the parent area.
6. **Make CatDad Home the home app**:
   - If `RoleManager.isRoleAvailable(ROLE_HOME)` and the role isn't held: `startActivityForResult(roleManager.createRequestRoleIntent(ROLE_HOME))`.
   - On `RESULT_CANCELED`, or if no dialog appears within ~1.5 s (some OEMs suppress repeat role prompts — UNCONFIRMED), fall back to `Intent(Settings.ACTION_HOME_SETTINGS)` with an illustrated "pick CatDad Home, then tap Always" helper.
   - Confirm with `roleManager.isRoleHeld(ROLE_HOME)` on return. If it still isn't held, show "Not set yet" with a retry. Kid mode can still be previewed.
7. **Protection checklist** (optional, skippable, revisited from the parent area):
   - App Lock (if supported, §4.6).
   - Family Link / Parental Controls guide.
   - Turn on screen lock if none is set (`KeyguardManager.isDeviceSecure()`).
   - "Screen pinning" explainer.
8. Done, and the app enters kid mode.

Until a PIN exists, kid mode is never entered (00 §6.2). After a restore or device transfer (PIN excluded from backup), first run restarts at step 2 with the restored allowlist and layout pre-filled (§7.4).

### 3.6 Phone vs tablet/foldable, portrait vs landscape
- **Grid reflow:**
  - `cell = iconSize(UI size, density setting) + labelHeight(if labels) + spacing`.
  - `columns = clamp(floor(availableWidth / cell), min = 3, max = 8)`.
  - Rows are unbounded, with vertical scroll inside a page.
- Items keep their list order, so rotation, unfolding, split-screen and desktop windows only change wrapping.
- **Large screens (≥600dp):**
  - Content width is capped at 840 dp and centred, so icons don't stretch to the edges.
  - The clock tile becomes a side "day panel" in landscape (`WindowSizeClass` expanded width).
- **Foldables:** respect hinge/fold via `WindowInfoTracker` (avoid placing icons across a vertical hinge; split the grid into two panes in book posture).
- **Insets:** edge-to-edge; the grid pads for system bars and display cutouts; no icons in gesture inset areas.
- **Multi-window/desktop:** the activity stays fully resizable. `SECONDARY_HOME` (connected displays) is **not supported in v1** (§12).

---

## 4. Features

### 4.1 Base (always on — not toggleable)
- HOME role, kid home grid of allowlisted apps, Grown-ups button, PIN gate, Parent mode, parent area.
- PolicyEngine with allowlist enforcement. Schedules and timers are *configurable* and inactive until a parent creates one.
- Launch animation (subject to calm motion), "welcome back" pop.
- `TimesUpScreen`, `BlockedSheet` with PIN override.
- Layout snapshot, fail-closed behaviour, safe-mode home.
- Package add/remove handling: newly installed apps are **never auto-added**. The parent area shows a "New apps installed" badge for review.
- Appearance settings (parent): theme lock, icon shape/style/size, grid density, background, clock style, launch-animation style.
- Common flags from 00 §5.4 (labels, spoken labels, kid theme picker, sounds, haptics, calm motion).
  - The **save/share/import/delete common flags don't apply** to the launcher and aren't shown in its parent panel. The `:core:features` registry supports per-app exclusion of common keys (this spec requires that capability).

### 4.2 Advanced FeatureKeys (`launcher.*`) — kid-facing features a parent can turn on/off

Defaults are listed as **Little / Growing / Big Kid**. Every off-behaviour follows 00 §5.2 rule 4: data is kept, and the UI and its entry points are removed.

| id | L / G / B | What it adds | Off-behaviour | requires |
|---|---|---|---|---|
| `launcher.rooms` | off / on / on | Folders ("rooms"): a big bubble tile that opens with a shared-element expand and a blurred backdrop. Parent names a room, picks its colour and emoji-style glyph, and fills it. | Rooms are flattened **for display only**: their apps appear inline in the grid in room order, right after the room's position. The room definitions are kept and reappear when turned back on. | — |
| `launcher.pages` | off / off / on | Multiple horizontal pages with big page dots and swipe paging. | All pages are concatenated into one scrolling page (page 1 first). The page structure is kept. | — |
| `launcher.search` | off / off / on | A search button (magnifier) in the top bar. It opens an overlay keyboard field (core `KidTextField`: restricted text toolbar with Cut/Copy/Paste/Select all only — no Share, Web search, Translate or `PROCESS_TEXT`; no IME personalised learning; autofill excluded) with instant fuzzy results. **Searches allowlisted apps and rooms only.** | Button and overlay removed. No keyboard gesture triggers it. | — |
| `launcher.app_shortcuts` | off / off / on | Long-press an allowlisted app's icon to see its dynamic/manifest shortcuts (`LauncherApps.getShortcuts`). Each shortcut must be parent-approved once in the layout editor before it appears. Every shortcut launch goes through `LaunchService` (policy check of the owning package + session, §6.4). Long-press precedence on an icon: app shortcuts (if on) > spoken label. | Long-press shows nothing (or the spoken label if `common.spoken_labels`). Parent-pinned shortcut tiles on the home stay visible: they were placed by the parent. | — |
| `launcher.widgets` | off / off / off | Parent-approved widgets as full-width cards in the grid flow (§6.9). | Widget cards are not composed. `AppWidgetHost.stopListening()` is called and the widget IDs stay allocated, so turning the feature back on restores them without re-binding. | — |
| `launcher.clock_tile` | on / on / on | The clock tile at the top-start: day ring / analog / digital (Q9). | Tile removed and the top bar reflows. | — |
| `launcher.time_left_badges` | on / on / on | A ring around timed apps' icons showing remaining time (drawn as a static arc, updated once a minute while home is visible). | No rings. Timers still apply. | — (active only when a timer exists) |
| `launcher.ambient_background` | on / on / off | AGSL animated scenes (bubbles, starry sky, gentle waves) behind the grid (§5.4). | A static version of the same background (its first frame, or a gradient). | — |
| `launcher.kid_background_picker` | on / on / on | The child can pick a background from the parent-approved set (in the theme picker sheet). | Picker section removed. The background is the parent's choice. | `common.kid_theme_picker` |
| `launcher.kid_rearrange` | off / off / on | Jiggle mode, entered **only** by long-pressing an empty spot on the grid (icon long-press stays reserved for shortcuts / spoken label). Reorder by dragging **or** with big ←/→ buttons on the selected icon (tap an icon to select it) — never drag-only (00 §7.3). A big ✓ ends the mode. **No adding or removing.** | Jiggle mode unreachable, and order is parent-controlled. | — |
| `launcher.celebrations` | on / on / on | Extra delight: launch burst particles, "welcome back" pop, occasional confetti when a new room is added. | Launch keeps squish + system animation only, with no particles. | — |
| `launcher.gesture_nav_contract` | off / off / off (parent: *Experimental*) | Best-effort AOSP **GestureNavContract**, so swipe-home animates the closing app into its icon. **UNCONFIRMED** undocumented contract (§6.12). | The extra in the HOME intent is never read. | — |

Widgets placed by the parent obey the policy too: a widget whose provider package is currently **Blocked** by `PolicyEngine` (schedule, timer, budget, not allowed) is replaced by a locked tile and its `AppWidgetHostView` is **not composed** until the provider is allowed again (§6.9).

### 4.3 Parent controls (settings, not FeatureKeys)
These are parent tools inside the parent area, not kid-UI features. They are "off" simply by not being configured.

| Control | Detail |
|---|---|
| **Allowlist** | Per (component, user). Main profile only in kid mode (D3). Risk badges (§4.4). |
| **Schedules ("time windows")** | Named windows (presets: *Bedtime*, *School time*, *Quiet time*; or custom). Days-of-week mask and start/end in local time; may cross midnight. Mode: **Sleep** (TimesUpScreen + always-allowed apps only) or **Limited** (only the apps the parent ticks for that window). Up to 8 windows. |
| **Per-app timers** | Minutes per day (5–240, step 5) and an optional per-app window ("only after 3 pm"). |
| **Daily budget** | Total minutes per day across all *timed* apps (untimed allowlisted apps don't count). Weekday and weekend values. |
| **Always allowed** | Apps exempt from schedules and budgets (for example, an audiobook or alarm app). Empty by default. |
| **Overrides** | From the BlockedSheet or Today screen: +15 min, +30 min, allow until the end of today, allow once. Every override is logged. |
| **Parent mode relock** | **"Lock when I return home" = on (default):** returning to home from any app ends Parent mode (kid home shows; PIN needed again). Opt-in alternative: "Stay unlocked for 2 minutes" after the last return to home. Idle relock **2 min** (default; parent may pick 5 min). Always relocks on screen-off. |
| **App Lock** | §4.6. |
| **Switch home app** | PIN-gated button → `Settings.ACTION_HOME_SETTINGS`. |

### 4.4 Allowlist editor details
- The list shows installed main-profile launchable activities, sorted by label, with a search field (adult UI) and filter chips: *All / Allowed / New since last visit*.
- **Risk badges** (heuristics, on-device only), each with an explanation line:
  - **"Opens the internet"**: the package resolves `Intent(ACTION_VIEW, "https://example.com")` as a browser (`<queries>` entry for VIEW https; check `queryIntentActivities(..., MATCH_ALL)` for packages that declare the browsable category).
  - **"Can change settings"**: the package resolves `Settings.ACTION_SETTINGS` (the system Settings app).
  - **"Can install apps"**: `com.android.vending` and other packages that resolve `ACTION_VIEW market://details` (`<queries>` entry).
  - **"Can message people"**: resolves `ACTION_SENDTO smsto:` / `mailto:` (`<queries>` entries).
  - **"Assistant"**: resolves `ACTION_ASSIST` / `ACTION_VOICE_COMMAND`.
  - **"Shows all apps (another home screen)"**: resolves `MAIN` + `CATEGORY_HOME` (excluding CatDad Home itself).
  - **"Can call people"**: resolves `ACTION_DIAL tel:` (`<queries>` entry).
  - **"Opens files"**: resolves `ACTION_OPEN_DOCUMENT` or `ACTION_VIEW` with `content:` data (file managers; `<queries>` entries).
  - Allowing any of these needs a second confirmation that explains what the child could reach.
- Multiple launcher activities in one package are separate entries (for example, "Camera" vs "Video").
- Removing an app from the device removes it from the grid automatically. The allowlist entry is kept for **30 days**, with the signer digest recorded at approval time (§6.6 `AllowEntry`). A reinstall within 30 days **with the same signing certificate** re-enters the grid; a reinstall with a **different certificate**, or after the 30 days, goes to the "New apps" review instead (never auto-allowed).

### 4.5 Screen pinning helper
- A third-party app **cannot pin another app** (`startLockTask()` only applies to the calling activity's own task; without device-owner `setLockTaskPackages` it falls back to user-exitable screen pinning of *our* task, which is useless here).
- So this is an **illustrated parent guide**:
  1. Settings → Security → App pinning: on, and "Ask for PIN before unpinning".
  2. How to pin from Overview (open the app → Recents → app icon menu → Pin).
  3. A "Open Settings" button (PIN-gated) → `Settings.ACTION_SECURITY_SETTINGS`. The exact pinning screen location varies by OEM.

### 4.6 App Lock integration (Android 17, SDK- and capability-gated)
- **API:** the `Manifest.permission.LOCK_APPS` permission is granted to the `ROLE_HOME` holder.
  - `PackageManager.getEnableAppLockIntentForPackage(pkg, enabled)` returns a system intent that asks the user to confirm locking.
  - `ApplicationInfo.isAppLockSupported` / `isAppLockEnabled` are read via the `GET_APP_LOCK_INFO` flag.
  - **API level UNCONFIRMED** (reported in Android 17 / 17-QPR code). Implement behind `if (SDK_INT_FULL >= <verified level> && runCatching { … }.isSuccess)`, and verify against the reference docs before coding.
- **Parent UI:** "Protect apps with your screen lock" lists **non-allowlisted** apps with risk badges first (Play Store, browsers, Settings if supported), with one toggle each. Each toggle launches the system intent and the state re-reads on return.
- **What it adds:** these apps then demand the *device* credential no matter how they're reached (notification, recents, deep link, assistant), which closes much of the "hides, doesn't block" gap.
- **Caveat shown to the parent:** it uses the **device** screen lock, not the CatDad PIN, so it only helps if the child doesn't know the device PIN or pattern. Face unlock enrolment on a shared tablet weakens it.
- If unsupported: the section says "Not available on this Android version" and points to Family Link.

### 4.7 Parent mode
- After PIN entry, Parent mode shows **all** launchable apps: main profile, then a "Work" section if a work profile exists. Private Space is never visible (D2). It uses a plain M3 grid and the system wallpaper.
- A persistent "🔒 Back to kid mode" FAB. Relock rules per §4.3: by default **any return to home ends Parent mode** (so a phone handed to a child after the parent opened an app lands on the kid home); opt-in "Stay unlocked for 2 minutes"; idle relock 2 min; always on screen-off.
- **Overrides §6.5 of 00 for Parent mode only, narrowly:** the Parent-mode session survives the `onStop` caused by an app launched *from* Parent mode, only until home becomes visible again (default) or the 2-minute opt-in window ends. The *parent area settings screens* still follow §6.5 exactly (they end on `onStop`).
- Tests: (a) default: launch an app from Parent mode → press Home → kid home + PIN required; (b) opt-in: Home within 2 min → Parent grid, after 2 min → kid home; (c) screen-off always relocks.
- Apps launched from Parent mode don't open timer sessions and aren't logged as child usage.

---

## 5. UX detail & motion design ("punchy but efficient")

### 5.1 Visual language
- Playful Expressive per 00 §7. Signature colour **Grape `#7A4DFF`**. Kid themes per 00 §7.1.
- Icons follow the Q5 default ("sticker"): the icon is rendered on the chosen shape with a 3 dp white (or theme-surface) outline and a soft 6 dp shadow, baked into the cached bitmap (§6.5), so drawing a home screen costs only bitmap draws.
- **Icon shapes** (parent choice): circle, squircle, rounded square, "cookie" (a 7–9-lobed scalloped shape, inspired by the M3 Expressive `MaterialShapes`, re-implemented as our own `Path` to avoid the experimental API in app code), "blob". The system mask (`AdaptiveIconDrawable.getIconMask()`) is an option too: "Match device".
- **Icon size / density:** the UI size from 00 §7.3 (Large 96 / Medium 80 / Standard 64 dp icons) × a grid density parameter (Roomy / Normal / Cosy) that changes spacing and column count only, never shrinking icons below the 00 minimums.
- **Labels:** `common.labels`. Labels are max 1 line, ellipsized, **≥ 20 sp** (00 §7.2), on a pill background for contrast over busy backgrounds. At UI size Standard on narrow phones, long labels ellipsize rather than shrink below 20 sp.
- **Mascot:** no in-app art (backgrounds, ambient scenes, times-up/blocked art, placeholders) depicts the studio cat mascot (00 §1, §7.7); generic cats are fine.

### 5.2 Motion catalogue (all springs from the expressive `MotionScheme`)
| Moment | Effect | Cost rule |
|---|---|---|
| Press | squish 0.88, spring back | `graphicsLayer { scaleX/Y }` lambda; no recomposition |
| Launch | §3.3 burst + scale-up | one Canvas particle pass ≤ 400 ms, then idle |
| Welcome back | launched icon pops 1.0→1.12→1.0 | single icon only |
| Room open/close | shared-element container transform + backdrop blur | blur only while animating/open |
| Page swipe | pager with slight icon parallax | `graphicsLayer` translation |
| Jiggle edit | ±2° rotation wobble, phase-offset per icon | runs only in edit mode; capped at 30 fps |
| Locked tile | desaturate + gentle "sleepy" tilt once | one-shot |
| Home bounce | grid offset 12 dp spring on Home press | one-shot |
| Times-up takeover | moon/hourglass scene fades in, stars twinkle 10 s then freeze | stops after 10 s |

### 5.3 Efficiency rules (enforced in code review)
1. **Idle = zero work:** no running animations, no recompositions, no timers on an idle home, apart from the ambient background (§5.4), which has its own idle freeze, and the once-per-minute clock/badge tick (a single `LaunchedEffect` aligned to the minute boundary that updates only the clock and badge state).
2. All animated values are read in the draw/layer phase (`graphicsLayer {}`, `drawWithCache`, `Modifier.offset { }`). Lists use stable keys; `computedStateOf` for cheap thresholds.
3. **Frame rate hints:**
   - `Modifier.preferredFrameRate(FrameRateCategory.High)` only during press/launch/paging. (**UNCONFIRMED — verify at scaffold:** the Compose modifier name may be `requestedFrameRate`; use whichever the current Compose UI API exposes.)
   - `FrameRateCategory.Normal` (or 30 f) for ambient and jiggle.
   - No hint when idle.
   - Check `Display.hasArrSupport()` and let ARR lower the panel rate when idle.
4. Everything pauses in `onStop` (lifecycle-aware `repeatOnLifecycle(STARTED)`) and when `PowerManager.isPowerSaveMode` is true (ambient becomes static).
5. **Blur** (feature-checked, graceful fallback to a translucent scrim):
   - In-window: `Modifier.blur` / `RenderEffect.createBlurEffect` on the home layer behind open overlays.
   - On 37.2+, `RenderNode.setBackdropRenderEffect()` can provide a frosted top bar (check `SDK_INT_FULL`). (**UNCONFIRMED — verify at scaffold** against the 37.2 API reference.)
   - Window-level `FLAG_BLUR_BEHIND` is used only for dialogs, and only when `WindowManager.isCrossWindowBlurEnabled()`.
6. **Calm motion** (`common.calm_motion`): no particles, no jiggle wobble (edit mode uses a dashed outline instead), no ambient animation, crossfades ≤ 150 ms. System "Remove animations" → no motion at all.

### 5.4 Ambient backgrounds (`launcher.ambient_background`)
- 4–6 scenes written as small AGSL `RuntimeShader`s (uniforms: time, resolution, theme colours, a seed). Drawn with `drawWithCache { ShaderBrush }` behind the grid.
- Run at ≤ 30 fps, only while resumed and visible. **Freeze after 20 s without touch** (last frame kept); resume on the next touch.
- GPU budget: ≤ 2 ms/frame on the reference device. Each shader has a static fallback (a gradient) used when frozen, in calm motion, in power save, and before the shader compiles (no first-frame stall).
- When "Use device wallpaper" is chosen: `window.addFlags(FLAG_SHOW_WALLPAPER)` with a transparent background. With in-app backgrounds: `clearFlags(FLAG_SHOW_WALLPAPER)` and an opaque draw (saves compositing the wallpaper layer). Wallpaper colours: `WallpaperManager.getWallpaperColors(FLAG_SYSTEM)` can tint the label pills. **We never read the wallpaper bitmap** (`getDrawable()` throws `SecurityException` on 14+).
- With `wallpaperOffsets`, page swipes call `WallpaperManager.setWallpaperOffsets()` for parallax (device-wallpaper mode + `launcher.pages` only).

### 5.5 Sound & haptics
00 §7.6. Launcher sound set: tap, launch "whoosh-pop", room open, room close, blocked "boop", times-up chime (soft). The kid mute button sits in the top bar next to the Grown-ups button.
- `common.sounds` (master) and the kid mute button govern **sound effects and automatic speech** (spoken labels on long-press). Muted → no SFX and no spoken labels.
- Spoken labels use the core `SpeechEngine` (`:core:speech`, M0 WP-C07): lazy init, offline voices only, system TTS engine only. The TTS `<queries>` entry (`android.intent.action.TTS_SERVICE`) is declared in that library's manifest, not here.

---

## 6. Technical architecture

### 6.1 Module internals (`:launcher`)
```
launcher/
├─ home/            KidHome UI, grid/reflow, overlays, edit mode, snapshot renderer
├─ launch/          LaunchService (startMainActivity, options, errors, juice orchestration)
├─ apps/            AppRepository (LauncherApps), PackageEvents, ComponentKey, label/sort
├─ icons/           IconPipeline (render, shapes, styles, themed), IconDiskCache, IconMemoryCache
├─ policy/          PolicyEngine, TrustedClock, SessionTracker, rules models, OverrideService
├─ layout/          LayoutRepository (ordered items, rooms, pages), LayoutSnapshotStore
├─ widgets/         WidgetHostController (AppWidgetHost lifecycle, bind/config flows)
├─ shortcuts/       ShortcutRepository (LauncherApps.getShortcuts, approval)
├─ parent/          Parent mode, allowlist editor, time rules, Today, Protection, Appearance
├─ protection/      AppLockController (SDK-gated), HomeRoleController, RiskClassifier
├─ ambient/         AGSL scenes + frame-rate controller
├─ safemode/        CrashLoopBreaker, SafeModeHome
└─ di/              Hilt modules
```
Dependencies: `:core:designsystem` (incl. `KidTextField`), `:core:features`, `:core:parental`, `:core:speech`, `:core:diagnostics`, `:core:testing` (test). **Not** `:core:canvas`, `:core:ink` or `:core:storage` (the launcher uses only the backup-rules and atomic-file utilities; if `:core:storage` grows heavy, split `:core:storage-io` out).

### 6.2 HOME activity manifest (overrides §9.2 of 00: this activity is exported with HOME filters)
```xml
<activity
    android:name=".HomeActivity"
    android:exported="true"
    android:launchMode="singleTask"
    android:clearTaskOnLaunch="true"
    android:stateNotNeeded="true"
    android:resumeWhilePausing="true"
    android:taskAffinity=""
    android:excludeFromRecents="true"
    android:resizeableActivity="true"
    android:screenOrientation="unspecified"
    android:windowSoftInputMode="adjustPan"
    android:configChanges="keyboard|keyboardHidden|navigation|orientation|screenSize|screenLayout|smallestScreenSize|uiMode|density|fontScale|layoutDirection|locale|colorMode"
    android:theme="@style/Theme.CatDadHome">   <!-- windowShowWallpaper=true, transparent windowBackground, no action bar -->
    <intent-filter>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.HOME" />
        <category android:name="android.intent.category.DEFAULT" />
    </intent-filter>
    <intent-filter>   <!-- so the parent can open it from their current launcher during setup -->
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
    </intent-filter>
</activity>
```
- Handling `configChanges` in-activity keeps the home alive across rotation and folding, so there is no flash. Compose reacts via `LocalConfiguration` / window size class. Process-death resilience still comes from the snapshot.
- `HomeActivity` filters itself (our own package) out of every app list.
- `<application android:intentMatchingFlags="enforceIntentFilter">` per 00. The HOME intents the system sends match the filter.

### 6.3 AppRepository (LauncherApps)
- **Source of truth:** `LauncherApps.getActivityList(null, user)` for `user = Process.myUserHandle()` (kid mode) and for every profile in `getProfiles()` (Parent mode only). Private Space is not returned without `ACCESS_HIDDEN_PROFILES` (by design, D2).
- **Identity:** `ComponentKey(componentName, userSerial)`, where `userSerial = UserManager.getSerialNumberForUser(user)` (stable across reboots).
- **Events:** `LauncherApps.registerCallback(callback, handler)`:
  - `onPackageAdded/Removed/Changed`, `onPackagesAvailable/Unavailable` (SD/archival), `onPackagesSuspended/Unsuspended`, `onShortcutsChanged`. Each updates a `StateFlow<AppCatalog>`.
  - Profile availability: `ACTION_PROFILE_AVAILABLE/UNAVAILABLE` (Parent mode work section).
  - Suspended packages (for example, Digital Wellbeing / Family Link pauses) render as greyed tiles with a "paused" badge. A tap shows `getSuspendedPackageLauncherExtras()` info if present and never attempts a launch.
  - `shouldHideFromSuggestions()` is respected in search ranking.
- **Archived apps** (`setArchiveCompatibility`): shown in Parent mode only, with a "not installed" badge. Kid mode hides them.
- **Labels:** `LauncherActivityInfo.label`, normalised for search (case-fold, accent strip).
- **Threading:** catalog building on `Dispatchers.Default`. LauncherApps calls are wrapped (`runCatching`) because OEM builds throw `SecurityException` / `IllegalStateException` while a user is locked or a profile is quiet.
- **Package visibility:** declare `<queries>` (§7.2). LauncherApps results are filtered by visibility (UNCONFIRMED in docs, so verify on device that all launchable apps appear with only the MAIN/LAUNCHER query).
- **Studio trust (CatDad Jr detection):** an app counts as a CatDad Jr app **only** if `PackageManager.hasSigningCertificate(pkg, digest, PackageManager.CERT_INPUT_SHA256)` is true for one of the digests in a build-config set `STUDIO_SIGNER_SHA256`. Under Play App Signing each app has its **own** Play-managed app-signing key, so the set holds **one SHA-256 digest per CatDad Jr app** (copied from Play Console → App integrity for each app; debug builds use the debug-keystore digest). Package-name prefix alone grants nothing. Studio trust is used for first-run pre-checking (§3.5) and the fail-closed exemption (§6.6).

### 6.4 Launch service
- `launch(key: ComponentKey, sourceBounds: Rect, style)`:
  - `policy.check()` (again, for race safety) → `sessionTracker.open()` (**persisted before** the launch).
  - Then `launcherApps.startMainActivity(component, user, sourceBounds, options.toBundle())`.
  - On failure, `sessionTracker.cancel()`.
- Only components present in the current `AppCatalog` **and** allowed by policy can be launched. **No intents from extras, deep links or external input are ever launched** (00 §9.2).
- Shortcuts: `LaunchService.launchShortcut(shortcutKey, …)` — the **same path as apps**: `policy.check(owner package's ComponentKey)` → `sessionTracker.open(owner)` (persisted) → `launcherApps.startShortcut(pkg, id, sourceBounds, opts, user)`, only for parent-approved shortcuts of allowlisted packages; on failure `sessionTracker.cancel()`. A Blocked owner shows the `BlockedSheet`, exactly like its app icon. Calls require `hasShortcutHostPermission()`, true only while we hold the HOME role. If false, the shortcut UI is hidden. Parent-pinned shortcut tiles render in the locked style while their owner is Blocked.

### 6.5 Icon pipeline
1. **Fetch:** `LauncherActivityInfo.getIcon(densityDpi)` (the badged variant for work-profile apps in Parent mode: `getBadgedIcon`).
2. **Render** to a bitmap at the exact target px size for the current UI size × density:
   - **`AdaptiveIconDrawable`:** draw `background` + `foreground` scaled per adaptive-icon safe zone (72/108), clipped to the selected shape `Path`.
   - **Themed style:** use `getMonochrome()` (API 33), tinted `onPrimaryContainer` on a `primaryContainer` shape. **Fallback when there is no monochrome layer** (the system's Android 16 QPR2 auto-themed icons are not exposed to us — UNCONFIRMED API): rasterise the foreground, compute a luminance/alpha mask (threshold ~0.5 after a 1 px blur), and tint it. If the result covers < 8 % or > 85 % of the safe zone (unreadable), use the original icon on a tinted shape instead.
   - **Legacy (non-adaptive):** draw at 70 % scale centred on a theme-surface shape.
   - **Sticker style:** after the shape render, add an outline (dilate alpha by 3 dp, fill white/surface) and a soft shadow (pre-blurred alpha). It is baked in once.
3. **Disk cache:**
   - Location: `cacheDir/icons/`.
   - Key: SHA-256 of `component|userSerial|lastUpdateTime|versionCode|style|shapeId|sizePx|themeId`.
   - Format: PNG (lossless). Writes are atomic (temp + rename).
   - Eviction: LRU by access time when > 32 MB.
   - Invalidated by package events, theme/shape/size change (lazy, via the key), and `onConfigurationChanged` density change.
4. **Memory cache:** `LruCache<Key, ImageBitmap>` sized at 8 MB. Displayed bitmaps are converted to `Bitmap.Config.HARDWARE` (GPU memory, smaller Java heap).
5. **Placeholder:** while an icon loads, show a shape filled with a colour derived from the label hash. The first frame after process start uses snapshot icons (§6.7), so placeholders are rare.

### 6.6 PolicyEngine, sessions and trusted time

**Rule model (Room)**
- `AllowEntry`: key, addedAt, **signerSha256** (SHA-256 of the package's current signing certificate at approval time, via `PackageManager.getPackageInfo(pkg, GET_SIGNING_CERTIFICATES).signingInfo`), timerMinutes?, perAppWindow?. On every catalog refresh, an allowlisted package whose current signer no longer matches `signerSha256` is moved to the "New apps" review and is not shown in kid mode until re-approved.
- `Schedule`: id, name, daysMask, start, end, mode (SLEEP | LIMITED), limitedAllowSet.
- `Budget`: weekdayMin, weekendMin.
- `AlwaysAllowed`: key.
- `Override`: key? (null = global), type, grantedAtTrusted, expiresAtTrusted / onceToken.

**Decision**
```kotlin
sealed interface Decision { data object Allow : Decision; data class Block(val reason: Reason, val until: TrustedInstant?) : Decision }
enum class Reason { NOT_ALLOWED, SCHEDULE_SLEEP, SCHEDULE_LIMITED, APP_TIMER_USED, DAILY_BUDGET_USED, SUSPENDED, POLICY_UNAVAILABLE }
fun check(key: ComponentKey, now: TrustedInstant): Decision   // pure, in-memory, <1 ms
```
- **Order of evaluation:**
  1. not allowlisted / not in catalog → NOT_ALLOWED;
  2. suspended → SUSPENDED;
  3. always-allowed → Allow;
  4. active override → Allow;
  5. schedule (SLEEP/LIMITED) → Block;
  6. per-app window → Block;
  7. app timer used → Block;
  8. daily budget used → Block;
  9. otherwise Allow.
- `PolicyEngine` is a pure-Kotlin class with an injected `TrustedClock`. It is 100 % unit-testable on the JVM.
- If the rule store fails to load, kid mode treats every app as `POLICY_UNAVAILABLE` except **CatDad Jr apps found in the last good snapshot that currently pass the Studio-trust signer check (§6.3)** (fail closed, D5). A prefixed package with an unknown signer gets no exemption.

**Sessions (timer measurement, D9)**
- **Open:** `SessionTracker.open(key)` writes `{key, startElapsed, bootCount, trustedDate}` to Room before launch.
- **Close** on the first of:
  - `HomeActivity.onResume`;
  - `ACTION_SCREEN_OFF` (dynamic receiver registered by the `Application` while the process lives; the time is paused there, and resumes on `ACTION_USER_PRESENT` *if* home is not resumed);
  - boot-count change (closed at the last persisted heartbeat + 60 s — the only case where the heartbeat cap applies).
- **Recovery after our process died (same boot count) — fail closed:** if a session is still open when the process restarts (typically `HomeActivity.onResume` after the child returns from a heavy game that got our process killed or frozen), close it at the **current `elapsedRealtime()`**. Elapsed time is continuous within a boot and the child was away from home the whole time, so this counts all of it. Screen-off pauses that weren't observed (process dead) are therefore counted as usage — the documented, conservative trade-off.
- **Heartbeat:** while a session is open and the process lives, a lightweight coroutine persists `lastHeartbeatElapsed` every 60 s (no alarms, no wakeups). It is used **only** when the boot count changed (no elapsed continuity), to cap that session at last heartbeat + 60 s.
- Tests: "process killed mid-session, same boot → session closed at current elapsed (full time counted)"; "reboot mid-session → capped at last heartbeat + 60 s".
- **Documented limitations (shown in the parent "Today" screen help):**
  - Time spent in apps reached *without* the launcher (recents, notifications, links from another app) is attributed to the last launched app, or not counted if the launch happened before the session opened.
  - Timers can't stop an app mid-use (Q3); they block the **next** launch and lock the tile when the child returns home.
  - For hard limits, use Family Link app limits (guide).

**TrustedClock (time-tamper resistance)**
- **Primary measures:**
  - Durations use `SystemClock.elapsedRealtime()` with `Settings.Global.BOOT_COUNT`.
  - Dates and schedules use a **trusted wall time** = the last trusted anchor `(wall, elapsed, bootCount)` + elapsed delta.
- **Anchor refresh:** each time home resumes, compare `System.currentTimeMillis()` against `anchor.wall + (elapsed - anchor.elapsed)`:
  - |drift| ≤ 2 min → accept the wall time as the new anchor (normal NTP/NITZ corrections).
  - drift > 2 min **forward or backward** → **tamper suspicion**: keep the trusted projection, log a `CLOCK_CHANGED` event, show a small parent-visible warning in Today, and *never* let a backward jump re-grant budget or a forward jump end a bedtime window early.
  - `ACTION_TIME_CHANGED` / `ACTION_TIMEZONE_CHANGED` (dynamic receivers while alive) trigger an immediate check. A timezone change is legitimate: re-anchor with the new zone and log it as an info event.
- **Pending tamper offset (persisted):** whenever a drift > 2 min is detected and not yet resolved, persist `pendingOffset = wall − trustedWall` (plus the boot count and elapsed when seen) in `trusted_clock.pb`. It survives reboot. It is cleared only when the wall clock comes back within tolerance of the trusted projection, when a network-time confirmation succeeds, or when a parent taps "Trust device time now".
- **After reboot** (boot count changed, so there is no elapsed continuity):
  - Estimate the trusted bounds: `lower = lastTrustedWall` (monotonic floor); `upper = lastTrustedWall + maxOffline`, where `maxOffline` is bounded by what the new boot's `elapsedRealtime()` and the last shutdown heartbeat allow (cap 30 days).
  - If a `pendingOffset` exists, a wall clock that still carries that offset (|`wall − (lastTrustedWall + offlineEstimate) − pendingOffset`| ≤ tolerance) is **not** accepted — a forward jump followed by a reboot stays untrusted.
  - Otherwise accept the wall clock only if it is within `[lower, upper]` **and** either (a) there is no pending offset and the jump from `lastTrustedWall` is plausible for the observed offline time, or (b) it is confirmed by `SystemClock.currentNetworkTimeClock().millis()` (API 33; throws `DateTimeException` when no network time is available — catch it). Network time is provided by the system's time detector, so **no `INTERNET` permission is needed** (UNCONFIRMED — verify on API 36/37 that a no-network-permission app may read it).
  - Otherwise use the floor (`lastTrustedWall` + whatever elapsed-consistent offline time can be justified) as "now": budgets don't reset and bedtime doesn't end early.
  - Parents can explicitly "Trust device time now" in Today (PIN), which also clears `pendingOffset`.
- Test: "forward jump of 1 day → reboot → still untrusted (bedtime still active, budget not reset)"; "forward jump → reboot → network time confirms the jump was real → accepted".
- **Daily reset:** budget and timer counters roll over only when **trusted** local date changes.
- The guide recommends the parent restrict Date & time settings (Family Link / Parental Controls) and keep "Set time automatically" on.

### 6.7 Persistence & first-frame snapshot
- **Room 3** `launcher.db` (`BundledSQLiteDriver`):
  - `allow_entry`, `layout_item(id, page, ordinal, type[APP|ROOM|SHORTCUT|WIDGET|CLOCK], refKey, span)`, `room(id, name, colorIdx, glyphId)`, `room_member`, `schedule`, `app_timer`, `budget`, `always_allowed`, `override`, `session`, `event_log`, `approved_shortcut`, `approved_widget(appWidgetId, providerComponent, userSerial, heightStep)`.
- **DataStore:**
  - `appearance.pb`: shape, style, size, density, background, clock style, launch-animation style, wallpaper mode.
  - `trusted_clock.pb` (**noBackup**, see §7.4).
  - Flags via `:core:features`.
- **Layout snapshot** `home_snapshot.pb`, written atomically whenever the rendered kid home changes:
  - Ordered items with labels, icon cache keys, room info, theme id, and a CRC.
  - On cold start, `HomeActivity` renders from the snapshot plus disk-cached icons **before** LauncherApps/Room are ready, then reconciles.
  - Snapshot items still run `PolicyEngine.check` before launch (the engine loads in parallel; a tap before it's ready waits ≤ 300 ms, then shows a spinner on the icon).
  - The snapshot never contains non-allowlisted apps.
- **Event log** (local only):
  - Entries: launches, blocks, overrides, clock-change events, allowlist edits, "New app installed".
  - Retention 14 days or 2,000 rows. Shown in Today; parent can clear it.
  - **Excluded from backup** (child usage history; data minimisation).
  - Never logged to logcat.

### 6.8 Rooms & pages
- Rooms: `layout_item.type = ROOM` + `room_member` ordered list. Max 24 apps per room and 16 rooms.
- The open animation uses `SharedTransitionLayout` from the room tile to the overlay.
- Pages: `layout_item.page` index, max 5 pages. With `launcher.pages` off, pages concatenate (§4.2).

### 6.9 Widget host (`launcher.widgets`)
- **Lifecycle:** `AppWidgetHost(context, HOST_ID = 0x0CA7)`. `startListening()` in `onStart` (only if the flag is on and ≥1 widget is approved); `stopListening()` in `onStop`.
- **Add flow (Parent area only):**
  1. The picker lists `AppWidgetManager.getInstalledProvidersForProfile(myUser)`, **filtered to providers whose package is allowlisted**.
     - Previews: `getWidgetPreview(provider, user, WIDGET_CATEGORY_HOME_SCREEN)` (Android 15+ generated previews), then `previewLayout`, then `previewImage`.
  2. `allocateAppWidgetId()`, then `bindAppWidgetIdIfAllowed(id, user, provider, options)`. If false, launch `ACTION_APPWIDGET_BIND` (`EXTRA_APPWIDGET_ID`, `EXTRA_APPWIDGET_PROVIDER`, `EXTRA_APPWIDGET_OPTIONS`) via the Activity Result API.
  3. If the provider has a configure activity and is not `configuration_optional`: `appWidgetHost.startAppWidgetConfigureActivityForResult(...)`. On cancel or timeout → `deleteAppWidgetId`.
  4. Persist `approved_widget`. A per-widget parent warning: "Tapping this widget can open parts of *App*."
- **Display:**
  - `AndroidView { appWidgetHost.createView(ctx, id, info) }` inside a full-width card in the grid flow. Height steps S/M/L map to `updateAppWidgetSize(options, sizes)` with ≤ 16 `SizeF` entries.
  - **Policy gate:** before composing a widget card, `PolicyEngine.check(provider package)` runs (re-evaluated on the minute tick and on every rule change). If it returns `Block`, the card renders as the **locked tile** (reason art, same as a locked app icon) and the `AppWidgetHostView` is **not composed**, so the provider's click `PendingIntent`s are unreachable while time is up. Tests: provider blocked by schedule/timer/budget → no host view in the tree; allowed again → view restored without re-binding.
  - Colours: `setColorResources()` from our theme.
- **Robustness:**
  - Any exception or empty view (Android 17 RemoteViews bitmap cap of ~6 × screen pixels in bytes → `IllegalArgumentException` on the provider side; cross-profile FileProvider grants) → a friendly **error tile** ("This widget isn't working") with a parent-only remove option.
  - A provider package removed → the widget is auto-removed and `deleteAppWidgetId` is called.
- **Security:**
  - Widget clicks are PendingIntents owned by the provider. We can't filter them, hence parent approval per widget plus the allowlisted-package filter.
  - No `BIND_APPWIDGET` permission (not available to third parties).

### 6.10 Direct boot, process death, robustness
- Not `directBootAware` (D7).
- `stateNotNeeded="true"` and an idempotent `onCreate`. All state comes from the snapshot, Room and DataStore.
- **Every** platform/OEM call (LauncherApps, RoleManager, AppWidget*, ShortcutManager, WallpaperManager, PackageManager App Lock APIs) is wrapped. Failures degrade the specific feature, are logged to `:core:diagnostics`, and never crash home.
- **Memory:**
  - Declare `<memory-budget>` (37.2+; verify the element syntax) at ~120 MB.
  - Implement `onTrimMemory`: `TRIM_MEMORY_UI_HIDDEN` → drop the icon memory LRU to 2 MB, stop ambient; on background levels → clear widget view caches.
  - Record `ApplicationExitInfo` reasons (`REASON_MEMORY_LIMITER` on 37.2+, `REASON_OTHER` + "MemoryLimiter:AnonSwap" on 37.0/37.1).

### 6.11 Crash-loop breaker & safe-mode home
- `CrashLoopBreaker` counts process starts that end in a crash: an uncaught-exception handler increments a counter in `noBackupFilesDir/crashloop` (atomic), and a 30 s healthy uptime resets it.
- **≥ 3 crashes within 120 s → SafeModeHome:**
  - Allowlisted apps only (from Room, or else the snapshot, or else the "Ask a grown-up" screen).
  - Static background, original icons, no widgets, rooms, ambient, shortcuts or animations.
  - Grown-ups button present.
  - A parent can "Try normal mode" after PIN.
- **Safe mode must enforce the allowlist and schedules exactly as normal mode does** (crashing is not an escape hatch).

### 6.12 GestureNavContract (optional, experimental — `launcher.gesture_nav_contract`)
- AOSP passes an extra (`gesture_nav_contract_v1`, an UNCONFIRMED and undocumented AOSP contract used by Lawnchair) in the HOME intent on swipe-up-to-home. The launcher replies with the target icon bounds/surface so the closing window animates into the icon.
- Implement **only** after studying the **Apache-2.0 AOSP Launcher3** source (never Lawnchair's GPL additions).
- Wrap the whole thing in `runCatching`. If the extra is absent or the reply fails, behave as a normal Home press.
- **Hostile-input rules** (`HomeActivity` is exported, so any app can send it a HOME intent): read the extra **only when the flag is on**; use typed `getParcelableExtra(key, Class)` / `getParcelable(key, Class)` inside `runCatching`; only ever *reply* with our icon bounds — **never launch, start or forward anything** derived from the extra. Test: a third-party test app sends a HOME intent with malformed/oversized/wrong-type extras → no crash, no launch, normal Home behaviour.
- Ship off by default and listed as "Experimental".

### 6.13 Baseline profiles & startup
- `:launcher:baselineprofile` generates Baseline + Startup profiles for:
  - cold start via the HOME intent to first frame;
  - scroll grid;
  - open room;
  - launch app;
  - open parent gate.
- Startup work order: show the snapshot (main thread does only Compose setup); Hilt graph is lazy; Room/LauncherApps/icon disk reads on background dispatchers; `ProfilingManager` `TRIGGER_TYPE_COLD_START` stored locally in debug builds.

---

## 7. Manifest & permissions

### 7.1 Allowed permissions (anything else is forbidden per 00 §9.1)
| Permission | Why | Notes |
|---|---|---|
| `android.permission.VIBRATE` | `VibrationEffect` haptics (00 §7.6) | Normal permission; permitted (not required) by 00 §9.1. Declared because the launcher uses `Vibrator` directly for launch/press haptics. |
| `android.permission.LOCK_APPS` | App Lock integration (§4.6) | Role-granted to the `ROLE_HOME` holder. Declared so the role grant applies. **UNCONFIRMED:** exact API level and Play policy treatment; verify before WP-L17 and remove if it isn't public in the target SDK. |

**Not requested** (explicit, because launchers often do):
- `QUERY_ALL_PACKAGES`, `ACCESS_HIDDEN_PROFILES`, `PACKAGE_USAGE_STATS`, `BIND_NOTIFICATION_LISTENER_SERVICE`, `BIND_ACCESSIBILITY_SERVICE`, `SYSTEM_ALERT_WINDOW`, `EXPAND_STATUS_BAR`, `REQUEST_DELETE_PACKAGES`, `SET_WALLPAPER` (Q4 default), `POST_NOTIFICATIONS` (Q3 default), `RECEIVE_BOOT_COMPLETED` (the HOME role relaunches us at boot), any alarm permission, any location.

### 7.2 `<queries>`
```xml
<queries>
    <intent> <action android:name="android.intent.action.MAIN" />
             <category android:name="android.intent.category.LAUNCHER" /> </intent>
    <intent> <action android:name="android.intent.action.MAIN" />
             <category android:name="android.intent.category.HOME" /> </intent>        <!-- "other launchers" status/help -->
    <intent> <action android:name="android.intent.action.VIEW" />
             <category android:name="android.intent.category.BROWSABLE" />
             <data android:scheme="https" /> </intent>                                  <!-- risk badge: browsers -->
    <intent> <action android:name="android.intent.action.VIEW" />
             <data android:scheme="market" /> </intent>                                 <!-- risk badge: app stores -->
    <intent> <action android:name="android.intent.action.SENDTO" />
             <data android:scheme="smsto" /> </intent>                                  <!-- risk badge: messaging -->
    <intent> <action android:name="android.intent.action.SENDTO" />
             <data android:scheme="mailto" /> </intent>
    <intent> <action android:name="android.intent.action.ASSIST" /> </intent>          <!-- risk badge: assistant -->
    <intent> <action android:name="android.settings.SETTINGS" /> </intent>              <!-- risk badge: settings -->
    <intent> <action android:name="android.intent.action.DIAL" />
             <data android:scheme="tel" /> </intent>                                    <!-- risk badge: can call people -->
    <intent> <action android:name="android.intent.action.OPEN_DOCUMENT" />
             <data android:mimeType="*/*" /> </intent>                                  <!-- risk badge: opens files -->
    <intent> <action android:name="android.intent.action.VIEW" />
             <data android:scheme="content" /> </intent>                                <!-- risk badge: opens files -->
</queries>
```
The MAIN/HOME query above also feeds the "Shows all apps (another home screen)" risk badge. The TTS-engine query for spoken labels is **not** declared here: it lives in `:core:speech`'s library manifest (`android.intent.action.TTS_SERVICE`) and merges in.
The appwidget provider list comes from `AppWidgetManager`, which handles visibility for hosts (verify on device in WP-L16).

### 7.3 Components
| Component | Exported | Notes |
|---|---|---|
| `HomeActivity` | **yes** (HOME + LAUNCHER filters) | Overrides §9.2 of 00. Reads nothing from incoming intents beyond `onNewIntent` flags and — only when `launcher.gesture_nav_contract` is on — the typed GestureNavContract extra (§6.12); never launches anything derived from an intent. |
| `FileProvider` | no | Only if diagnostics "copy" ever needs a file (default: clipboard text, so no provider is needed in v1). |
| Pin-request activities | **not declared** | D6. |
| Services / receivers | none in the manifest | Screen/time receivers (`SCREEN_OFF`, `USER_PRESENT`, `TIME_SET`, `TIMEZONE_CHANGED`) are registered dynamically with **`RECEIVER_NOT_EXPORTED`** — protected system broadcasts are still delivered to not-exported receivers (verify on API 36/37 in WP-L07). **Never `RECEIVER_EXPORTED`.** |

### 7.4 Backup rules (`dataExtractionRules`, 00 §8.8)
| Data | Cloud backup | Device transfer | Why |
|---|---|---|---|
| `launcher.db` minus `event_log` and `session` | **include** | include | Restoring a kid's device keeps the parent's allowlist, rooms, layout and rules. |
| `event_log`, `session` | exclude | exclude | Child usage history; minimisation. |
| `appearance.pb`, feature flags | include | include | Harmless preferences. |
| `parental.pb` (PIN), `trusted_clock.pb`, `crashloop` | exclude (`noBackupFilesDir`) | exclude | 00 §6.6. The clock anchor is device-specific. |
| icon cache, snapshot | exclude (cacheDir / rebuilt) | exclude | Rebuilt. |

Because `event_log`/`session` live in the same DB file, split them into a second DB file **`launcher_activity.db`** so they can be excluded at file granularity (backup rules work on files, not tables). *Implementation requirement.*

After a restore, the PIN is unset, so first run (§3.5) resumes at "Set parent PIN" with the restored configuration shown for confirmation. Kid mode stays off until a PIN exists.

---

## 8. Security & privacy

### 8.1 Threat model — the child is the main adversary
| # | Child's attempt | Can we prevent it? | Mitigation in CatDad Home | Parent guidance |
|---|---|---|---|---|
| T1 | Open a non-allowed (or currently blocked) app from the home | **Yes** | Not displayed; PolicyEngine checks every launch; search filtered; **shortcut launches go through `LaunchService` (policy + session)**; **widgets of blocked providers render as locked tiles with no host view composed** (§6.4, §6.9). | — |
| T2 | Pull down the notification shade → Quick Settings → Settings | **No** (`ACTION_CLOSE_SYSTEM_DIALOGS` blocked since API 31; overlays/accessibility excluded by D2) | App Lock on Settings where supported (UNCONFIRMED whether system Settings can be locked). | Android Parental Controls PIN on Settings (Android 16+ on supported devices), Family Link. |
| T3 | Tap a notification from a non-allowed app | **No** | App Lock on risky apps. | Silence notifications with a Mode/DND schedule; remove accounts from the kid's tablet. |
| T4 | Recents / Overview → apps the parent used | **No** (Overview belongs to the system launcher's QuickStep) | `excludeFromRecents` for us; Parent mode lock reminds "clear recent apps before handing over". | Clear recents; App Lock. |
| T5 | Assistant (long-press power/home) opens apps or the browser | **No** | Risk badge on the assistant app. | Turn off the assistant gesture; Family Link. |
| T6 | Allowed app opens a non-allowed app (links, share sheet, "open in browser"), or the parent allowlists a "full escape" app (another home app, dialer, file manager) | **No** | Risk badges + second confirmation at allowlist time, incl. "Shows all apps (another home screen)", "Can call people", "Opens files" (§4.4); App Lock on browsers/stores. | Choose kid-safe apps. |
| T7 | Change default home app / clear our data / uninstall | **No** | First-run "Protection checklist"; Today shows "CatDad Home is not your default home" if the role was lost (checked on every parent-area open). Clearing data → no PIN → setup screen (the child could set a PIN). | Parental Controls PIN on Settings; Family Link "approve apps / prevent uninstall". |
| T8 | Change the clock / time zone to skip bedtime or reset budgets — including "change clock, then reboot" | **Partly** | TrustedClock (§6.6): backward jumps never re-grant time; forward jumps never end bedtime; the pending tamper offset is persisted across reboot, so a reboot doesn't launder a changed clock (accepted only with network-time confirmation or a parent "Trust device time now"); tamper events logged and shown. | Keep "Set time automatically"; restrict Date & time via Parental Controls. |
| T9 | Reboot, or get the launcher process killed (heavy game), to reset or undercount timers | **Yes** | Budgets keyed by trusted date; same-boot session recovery closes at current `elapsedRealtime()` (fail closed, counts all time away); heartbeat cap only across reboots; boot-count-aware lockouts (00 §6.4). | — |
| T10 | Boot into Android safe mode (third-party apps disabled → default launcher) | **No** | — | Family Link / Parental Controls; device lock. |
| T11 | Crash the launcher to fall into an unrestricted state | **Yes** | Fail closed (D5); safe-mode home still enforces policy (§6.11). | — |
| T12 | Guess the parent PIN | **Mitigated** | 00 §6.3–6.4 (PBKDF2 + Keystore pepper, persisted lockouts). | Don't reuse the device PIN. |
| T13 | Watch the parent enter the PIN | **Partly** | PIN pad digits shuffle optional (parent setting "Scramble keypad", default off for usability); no PIN echo; `FLAG_SECURE`. | Enter the PIN privately; change it if seen. |
| T14 | Add items to the home via another app's pin request | **Yes** | D6: no pin-request activities. | — |
| T15 | Accessibility/screen-reader tricks to reach hidden UI | **Yes** | Hidden features aren't composed (00 §5.2), so there are no semantics nodes to reach. | — |
| T16 | Get the phone right after the parent opened an app from Parent mode, then press Home to land in the all-apps grid | **Yes** (default) | "Lock when I return home" is on by default: returning home ends Parent mode; idle relock 2 min; screen-off relocks (§4.3, §4.7). | Leave the default on. |
| T17 | Install (or have a sibling install) an app named `studio.catdad.jr.*` to get it auto-allowed or fail-closed-exempt | **Yes** | Studio trust is by signing-certificate digest only (§6.3); allowlist entries pin the signer, so a re-signed reinstall goes to "New apps" review (§4.4). | — |
| T18 | Use the text-selection toolbar in the search field to Share / Web-search / Translate out of the launcher | **Yes** | Search uses core `KidTextField` (Cut/Copy/Paste/Select all only, no `PROCESS_TEXT`, no IME learning, autofill excluded). | — |
| T19 | A malicious app sends crafted HOME intents/extras to our exported `HomeActivity` | **Yes** | Nothing is launched from intents; the GestureNavContract extra is read only when the experimental flag is on, typed and wrapped (§6.12). | — |

### 8.2 Privacy
- The **installed-app list, allowlist and usage log never leave the device**:
  - not logged to logcat (release R8 strips logs anyway);
  - not in diagnostics text (diagnostics show counts, never package names);
  - the event log is excluded from backup (§7.4).
- No identifiers, no network (00 §9).
- **Data safety:** "No data collected / shared" stays true, because on-device processing isn't collection.
- **Store listing must state the core purpose plainly:** "A home screen for children that shows only apps a parent allows." This matches the Play package-visibility guidance ("launch apps" is the core purpose). We **avoid `QUERY_ALL_PACKAGES`**, so no Permissions Declaration Form is needed.
- **Families policy:** no location, no weather, no ads, no links out except PIN-gated parent actions (About/store links, Settings intents).

### 8.3 Honest disclosure (first run + Help + store listing)
> "CatDad Home shows your child only the apps you choose and keeps time rules when apps are opened from it.
> It can't stop a determined child from reaching Settings, notifications, or recent apps — Android only allows that
> for device-management apps. For full protection, also turn on Google Family Link or Android's Parental Controls.
> We'll walk you through it."

### 8.4 Parent setup guide content (WP-L18)
Illustrated, offline, adult-facing pages:
1. **Family Link:** app approvals, app limits, downtime, "prevent uninstall".
2. **Android Parental Controls** (Settings → Digital Wellbeing / Parental controls PIN on supported Android 16+ devices).
3. App Lock (if supported).
4. Screen pinning (§4.5).
5. Notifications and Modes/DND schedule.
6. Turning off the assistant gesture.
7. Keep "Set time automatically" on.
8. Remove personal accounts from a kid's tablet.
9. Clear recents before handing over the phone.

Settings deep links (`ACTION_HOME_SETTINGS`, `ACTION_SECURITY_SETTINGS`, `ACTION_DATE_SETTINGS`, Digital Wellbeing if resolvable) are **PIN-gated** buttons.

---

## 9. Testing plan (launcher specifics, in addition to 00 §10)

| Area | Tests |
|---|---|
| PolicyEngine | JVM unit tests with `FakeTrustedClock(wall, elapsed, bootCount)`: every Reason; precedence order; overrides (once / +N / today); schedules crossing midnight; weekday/weekend budgets; DST transitions (spring-forward gap, fall-back repeat hour) in 3 time zones; timezone change while a session is open. |
| TrustedClock | Forward/backward jumps of 3 min, 1 h, 1 day, 1 year; reboot with a wall clock behind the floor; reboot after 31 days offline; NTP-style ±30 s corrections accepted silently; tamper events logged once (no spam). |
| SessionTracker | Open → home resume; open → screen off → on; **process death mid-session with same boot → closed at current `elapsedRealtime()`**; reboot mid-session → capped at last heartbeat + 60 s; launch failure cancels the session; Parent-mode launches never open sessions; shortcut launches open/cancel sessions like apps. |
| TrustedClock (reboot) | Forward jump → reboot → still untrusted (bedtime still active, budget not reset); forward jump → reboot → network time confirms → accepted; `currentNetworkTimeClock()` throwing → floor used. |
| Parent mode | Default: launch from Parent mode → Home → kid home + PIN required; opt-in 2-min window; screen-off relock. |
| Studio trust | Prefixed test package signed with an unknown key → not pre-checked, not fail-closed-exempt; allowlisted app reinstalled with a different signer → "New apps" review. |
| Policy on shortcuts/widgets | Blocked owner → shortcut shows BlockedSheet and opens no session; blocked widget provider → locked tile, no `AppWidgetHostView` in the tree. |
| Hostile intents | Third-party test app sends HOME intents with malformed/oversized/wrong-type GestureNavContract extras (flag on and off) → no crash, no launch. |
| Fail-closed | Corrupt `launcher.db`, corrupt snapshot (CRC), missing flags file, Room migration failure → kid mode shows only verifiable allowlisted apps or the "Ask a grown-up" screen. Crash-loop → safe mode still blocks a non-allowed app and enforces bedtime. |
| Role flow | Instrumented: role request accepted/denied; dialog suppressed → `ACTION_HOME_SETTINGS` fallback; role lost while running (another launcher chosen) → detection in the parent area. |
| Home press / back | `onNewIntent` with overlays open (closes top), on page 3 (returns to 1), in Parent mode (stays); predictive back progress drives the room-close animation; Back at root does nothing. |
| Flag matrix | 00 §5.2 rule 7 for every `launcher.*` key, plus off-behaviour assertions (rooms flattened inline in order; pages concatenated; widgets not composed and the host not listening). |
| Icons | Golden tests for each shape × style × legacy/adaptive/monochrome-missing; cache-key invalidation on app update and theme change; hardware bitmap conversion. |
| Widgets | Fake provider app in `:launcher:testapps` (debug-only module): bind allowed/denied, config cancel, provider crash → error tile, provider uninstall → cleanup. |
| Screenshots | Kid home × UI sizes × themes × {phone portrait, phone landscape, tablet landscape, foldable book} × {labels on/off}; TimesUp, BlockedSheet, parent screens. |
| Macrobenchmark | Cold start via HOME intent ≤ **350 ms** to first frame (snapshot path) and ≤ 600 ms to fully reconciled; grid scroll jank < 1 %; launch tap-to-`startMainActivity` ≤ 160 ms (with juice) / ≤ 20 ms (calm). |
| OEM matrix (manual + scripted) | **Pixel** (Android 16 + 17; gesture & 3-button); **Samsung One UI** tablet (role dialog, Recents behaviour, App Lock availability, Samsung's own "Kids" features not interfering); **Xiaomi HyperOS** (gesture nav is blocked with third-party launchers, so test 3-button fallback and document it); **OnePlus/Oppo** (reported home-press delay on 14+). Record findings in `docs/research/launcher-oem-notes.md`. |
| Security | Merged-manifest check (only VIBRATE + LOCK_APPS, plus 00's known-safe merged entries); exported components = HomeActivity only; dynamic receivers all `RECEIVER_NOT_EXPORTED`; backup rules exclude PIN/activity DB; no package names in logcat (test: run a full flow with a logcat capture and grep for the test-app package name). |

---

## 10. Work packages

Model policy (owner): coding subagents use **Opus 5.5 at max effort** for complex/risky work, or **Fable 5.2** with effort chosen per need for simpler UI work. Every brief links `docs/agents/SUBAGENT-BRIEFING.md`. Prerequisite for all: **M0** from 00 §11 (core modules exist).

| WP | Scope | Depends on | Acceptance criteria | Model / effort |
|---|---|---|---|---|
| **WP-L01** HOME shell | `:launcher` module, `HomeActivity` manifest (§6.2), theme, edge-to-edge, `onNewIntent`/alreadyOnHome logic, predictive-back policy (§3.4), Hilt wiring, `HomeRoleController` (RoleManager request + `ACTION_HOME_SETTINGS` fallback + held check) | M0 | Selectable as the default home on an emulator; Home press semantics per §3.4 covered by instrumented tests; security check passes (only allowed permissions/exports) | **Opus 5.5 · max** |
| **WP-L02** AppRepository | LauncherApps catalog, `ComponentKey`/user serials, callbacks, suspended/archived handling, label normalisation, **Studio trust by signing-certificate digest** (`hasSigningCertificate`, `STUDIO_SIGNER_SHA256` build config), signer digest capture for `AllowEntry`, `<queries>` | L01 | Flow emits on install/uninstall/update/suspend in instrumented tests with test APKs; prefixed package with unknown signer is not trusted; no `QUERY_ALL_PACKAGES`; all calls wrapped | **Opus 5.5 · max** |
| **WP-L03** Icon pipeline | Rendering (adaptive/legacy/monochrome + fallback), shapes, sticker style, disk + memory caches, hardware bitmaps, invalidation | L02 | Golden tests pass; cold-cache render of 60 icons ≤ 400 ms off-main; memory LRU ≤ 8 MB | **Opus 5.5 · max** |
| **WP-L04** Kid home grid | Ordered-list layout model, reflow by width/UI size/density, top bar (clock slot, mute, Grown-ups), labels, placeholders, snapshot store + first-frame render | L02, L03 | Snapshot-first cold start in macrobench ≤ 350 ms; rotation/fold/split keep order; flag-matrix scaffold | Fable 5.2 · high |
| **WP-L05** Launch service + juice | `LaunchService` (policy check, session open, `startMainActivity`, options, errors), `launchShortcut` entry point (same policy + session path, §6.4), §3.3 animation, welcome-back pop, calm-motion path | L04, L06 (interface), **L07** | Launch path ≤ 160 ms with juice; error cases show sheet and never crash; sessions cancelled on failure; blocked owner never launches | **Opus 5.5 · max** |
| **WP-L06** PolicyEngine core | Rule models (Room), `Decision` API, evaluation order, fail-closed loading, BlockedSheet UI hook, override service (PIN) | M0, L02 | 100 % branch coverage on `check()`; fail-closed tests (§9) pass | **Opus 5.5 · max** |
| **WP-L07** TrustedClock + SessionTracker | §6.6 trusted time, tamper detection, **persisted pending tamper offset + post-reboot acceptance rules incl. `currentNetworkTimeClock()`**, boot-count logic, dynamic receivers (`RECEIVER_NOT_EXPORTED`, verify delivery on 36/37), heartbeat, session persistence and **fail-closed same-boot recovery** | L06 | All TrustedClock/Session tests in §9 pass, incl. DST, "forward jump → reboot → still untrusted", and "process killed mid-session, same boot" | **Opus 5.5 · max** |
| **WP-L08a** Time rules engine glue | Schedules, per-app timers, daily budget, always-allowed wired into `PolicyEngine`/`SessionTracker`; daily reset on trusted date; minute-tick re-evaluation (badges, locked tiles, widget policy gate hook); override service persistence | L06, L07 | Rules enforced end-to-end in JVM + instrumented tests; daily reset only on trusted-date change; no work when home not visible | **Opus 5.5 · max** |
| **WP-L08b** Time rules screens + Times-up + Today | Parent "Time rules" editor; `TimesUpScreen`; time-left badges UI; **"Today" screen** (launcher-measured usage, event log viewer with clear, tamper warning, PIN-gated "Trust device time now", "not your default home" warning, "how timing works" help) | L08a, L09 | Screens render in screenshot tests; TimesUp shows the correct art per reason; "Trust device time now" re-anchors and clears the pending offset (test) | Fable 5.2 · high |
| **WP-L09** Parent mode + allowlist editor | Parent mode grid (all profiles, **relock rules §4.3/§4.7: lock-on-return-home default, 2-min opt-in, 2-min idle, screen-off**), allowlist editor with risk badges (§4.4 incl. other-home / dialer / file-manager) and second confirmations, signer-pinned entries, "New apps" review, Switch home app | L02, L03, M0 parental | Risk badges correct for test apps (browser/store/settings/messaging/assistant/home/dialer/files); Parent-mode relock tests (§4.7) pass | **Opus 5.5 · max** |
| **WP-L10** First run | §3.5 flow incl. role step, protection checklist, restore-resume path | L01, L09 | Fresh install → kid mode in ≤ 8 parent screens; restore path keeps config and requires a new PIN | Fable 5.2 · high |
| **WP-L11** Appearance & customisation | Icon shape/style/size/density pickers with live preview, backgrounds (static set), device-wallpaper mode (`FLAG_SHOW_WALLPAPER` toggle), clock tile (day ring/analog/digital), kid theme + background picker | L03, L04 | All appearance combos render in screenshot tests; changing a setting invalidates only affected icons | Fable 5.2 · medium–high |
| **WP-L12** Ambient backgrounds + frame-rate control | 4–6 AGSL scenes, static fallbacks, idle freeze, power-save/calm/onStop pausing, `preferredFrameRate` policy, ARR check | L04 | GPU ≤ 2 ms/frame on reference device; zero frames rendered after 20 s idle (verified with frame metrics) | Opus 5.5 · max |
| **WP-L13** Rooms & pages | Room model + editor, shared-element open/close + backdrop blur (with fallbacks), pages + dots, flatten/concatenate off-behaviours | L04, L11 | Off-behaviour tests pass; predictive back drives room close | Fable 5.2 · high |
| **WP-L13b** Home layout editor + kid rearrange | Parent "Home layout editor" (ordering, rooms/pages placement, clock tile placement, parent-pinned shortcut/widget slots); `launcher.kid_rearrange` jiggle mode (entered only by long-press on empty space; drag **and** ←/→ buttons; ✓ to exit; reorder only); long-press precedence (shortcuts > spoken label) | L13, L11 | Flag-matrix tests incl. "jiggle unreachable when off"; reorder possible without dragging (button test); order persists and survives rotation | Fable 5.2 · high |
| **WP-L14** Search | Allowlisted-only fuzzy search (labels + rooms), keyboard overlay using core `KidTextField`, spoken-label integration via `:core:speech` | L04 | Never returns non-allowlisted apps (property test over random catalogs); text toolbar offers no Share/Web search/`PROCESS_TEXT` | Fable 5.2 · medium |
| **WP-L15** App shortcuts | `ShortcutRepository`, parent approval UI, kid long-press popup, parent-pinned shortcut tiles (locked style when owner blocked), launches via `LaunchService.launchShortcut`, `hasShortcutHostPermission` handling | L02, L05, L09 | Only approved shortcuts of allowlisted apps visible/launchable; blocked owner → BlockedSheet, no session; UI hidden when not the home role holder | **Opus 5.5 · max** |
| **WP-L16** Widget host | §6.9 complete: picker (allowlisted providers), bind/config flows, cards, size steps, **policy gate (blocked provider → locked tile, host view not composed)**, error tiles, cleanup | L04, L08a, L09 | Fake-provider tests (§9) pass; host not listening when flag off; blocked-provider test passes; no crash on provider failure | **Opus 5.5 · max** |
| **WP-L17** App Lock integration | Verify API surface/level first (write findings into this spec), `AppLockController`, Protection UI, capability detection, unsupported state | L09 | Works on a supported Android 17 image or is cleanly hidden; no reflection; permission removed if API not public | **Opus 5.5 · max** |
| **WP-L18** Parent guide & Protection screen | §8.3 disclosure, §8.4 guide pages (offline illustrations), PIN-gated Settings deep links, default-home status check | L09 | All deep links resolve or degrade gracefully per OEM; copy reviewed against §8.3 | Fable 5.2 · medium |
| **WP-L19** Robustness | CrashLoopBreaker + SafeModeHome, `onTrimMemory`, memory budget declaration, exit-reason logging, OEM-call wrapping audit | L04–L08b | Forced-crash test enters safe mode in ≤ 3 crashes and still enforces policy | **Opus 5.5 · max** |
| **WP-L20** GestureNavContract (optional) | §6.12 from AOSP Apache-2.0 sources only; experimental flag; hostile-input rules (read only when flag on, typed extras, never launch) | L05 | Off by default; on Pixel the closing app animates into its icon or falls back cleanly; hostile-intent test passes | Opus 5.5 · max |
| **WP-L21** Perf & profiles | `:launcher:baselineprofile`, macrobenchmarks (§9), startup ordering audit | L04, L05, L13 | Budgets in §11 met on reference device; profiles committed | Fable 5.2 · high |
| **WP-L22** Test & compliance sweep | Flag-matrix completion, screenshot suite, security tests, OEM matrix notes, store-listing purpose text, Data safety answers | all | All §9 tests green; `docs/research/launcher-oem-notes.md` written | Fable 5.2 · high (review pass by Opus 5.5 · high) |

Prerequisites from M0 (00 §13) used here: `:core:speech` (WP-C07, spoken labels) and `KidTextField` in `:core:designsystem`.

**Suggested order:** L01 → L02 → (L03 ∥ L06) → L04 → L07 → L05 → L08a → L09 → L08b → L10 → **MVP** (kid home + allowlist + time rules + parent mode + first run). Then L11, L13, L13b, L14, L12, L15, L18, L19, L21, L17, L16, L20, L22.

---

## 11. Performance budgets (reference: mid-range 2024 device, release build; tightens 00 §10.2 where stated)

| Metric | Budget |
|---|---|
| Cold start → first frame (snapshot) | ≤ 350 ms |
| Cold start → reconciled with LauncherApps | ≤ 600 ms |
| Warm Home press → home visible | ≤ 100 ms |
| Tap → `startMainActivity` | ≤ 160 ms with juice; ≤ 20 ms calm |
| Grid scroll / page swipe jank | < 1 % slow frames |
| Idle home (ambient off) | 0 frames/s, 0 recompositions, 0 wakeups |
| Idle home (ambient on) | ≤ 30 fps until 20 s idle, then 0 |
| Ambient GPU time | ≤ 2 ms/frame |
| Memory (steady, PSS) | ≤ 120 MB; icon memory LRU ≤ 8 MB; disk icon cache ≤ 32 MB |
| Battery (screen on, home idle 10 min, ambient on) | not distinguishable from AOSP Launcher3 baseline ± 5 % (measure with Battery Historian locally) |

---

## 12. Risks & mitigations; out of scope / future

### 12.1 Risks
| Risk | Impact | Mitigation |
|---|---|---|
| Parents expect real blocking | Bad reviews, safety complaints | Honest disclosure (§8.3) in first run, Help and the store listing; Family Link handoff; App Lock where possible. |
| `LOCK_APPS` API not public or not at our target SDK (UNCONFIRMED) | Feature missing | WP-L17 verifies first; the feature cleanly hides; permission removed. |
| OEM launcher restrictions (Xiaomi gestures, Oppo/OnePlus home delay, role dialog suppression) | Poor experience on those devices | Fallbacks (§3.5), OEM notes, help-page entries per OEM. |
| GestureNavContract changes or breaks | Janky swipe-home | Experimental, off by default, wrapped. |
| Launcher-measured timers are inaccurate (D9) | Parents confused | Clear "how timing works" help; Family Link for hard limits. |
| Widget providers misbehave (Android 17 RemoteViews cap) | Crashes, blank tiles | Error tiles, parent remove, never crash home. |
| A kid clears data or switches the home app | Protection lost | Detection in the parent area, guide to Parental Controls PIN. |
| Play review questions why a "kids" app is a launcher | Rejection | Clear core-purpose listing, no `QUERY_ALL_PACKAGES`, no sensitive permissions; screenshots of the parent flow. |
| Memory limiter kills home (Android 17) | Visible reload | Snapshot-first start, low memory budget, `onTrimMemory` discipline. |

### 12.2 Out of scope for v1 (future ideas)
- Accessibility-based guard (bounce out of non-allowed apps): needs a Play Accessibility declaration (parental-control exception) and prominent disclosure.
- Device-owner "locked kiosk" mode (lock task + `setLockTaskPackages`, provisioned via adb/QR).
- Screen-time dashboard from `PACKAGE_USAGE_STATS`.
- Notification dots (notification listener).
- Icon packs (ADW/Nova `appfilter.xml`).
- Pinned shortcut/widget requests from other apps (D6).
- `SECONDARY_HOME` / connected-display and desktop-windowing home.
- Multiple child profiles on one device (per-child allowlists switched by PIN).
- A CatDad Home widget (Glance) showing "time left today".
- Suite-wide shared parent PIN across the four CatDad Jr apps (signature-permission provider). This needs a cross-app security design first.
