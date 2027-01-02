# CLAUDE.md — Location Ticker (heat-map)

Working notes for Claude. Read this first; it captures decisions and context from earlier sessions so work
can continue after the conversation history is compacted. README.md describes features for users;
CHANGELOG.md lists every release.

## The project

**Location Ticker**: an Android app that records the phone's location at a set or automatic interval and
draws it as a Strava-style heatmap on OpenStreetMap, with travel modes, trips, a Timeline, a profile with
travel stats, Insights (AI write-ups), backup and friends.

- Owner: **@stephenjoy98** (GitHub), based in Canada. Licence: **GPL-3.0-or-later** (LICENSE + NOTICE with a
  section 7 exception for linking Google Play services, Firebase, ML Kit and Google Identity).
- Repo: `stephenjoy98/heat-map`. **`main` is the default branch and where work goes now**: the user asked
  (2026-10-19) for everything to be on `main` and for future work to use it. PR #1 (from
  `claude/location-ticker-android-wk7rgy`, everything up to 2.16.1) was merged into `main`. If a session is
  assigned a different work branch, branch from the latest `main` and open a PR into `main`. Commit messages end with the Co-Authored-By / Claude-Session trailers given in
  the session's system reminder. Don't put model names in commits or code.
- Package: `io.github.stephenjoy98.heatmap`. Single `app` module.
- Toolchain: Kotlin 2.2.21, AGP 8.13.0, Gradle 8.14.3, compileSdk 36, targetSdk 35, minSdk 26, Compose BOM
  2025.09.01, Material 3. Kotlin 2.2 needs `kotlin { compilerOptions { jvmTarget } }` (not `kotlinOptions`).
- Main libraries: MapLibre android-sdk 11.13.5 (the only map engine), play-services-location 21.3.0
  (fused location + activity recognition), WorkManager 2.10.3, Health Connect 1.1.0, Firebase BoM 34.4.0
  (auth, firestore, firebase-ai), Credential Manager + googleid, ML Kit genai-prompt (Gemini Nano), Coil,
  ZXing + Play code scanner.
- **Google Maps was removed in 2.15.0** at the user's request (OSM only). `LatLng` in UI code is
  `org.maplibre.android.geometry.LatLng`. Don't reintroduce Google Maps.

## Workflow rules from the user (2026-10-28)

- **Mockup first for any UI change**: before coding a new or changed screen, widget or control, draw a mockup
  (Pillow, in the scratchpad; before/after side by side when something changes), send it with SendUserFile, and
  wait for the user to approve or fine-tune it. Code only the approved design.
- **Before-and-after pictures in every release** with a visible change: put side-by-side "Before | After" PNGs
  (labelled, from the ci-screenshots branch: the previous run vs the new one, or mockups when the emulator can't
  show it, e.g. widgets) in `docs/screenshots/<x.y.z>/<what-changed>.png`. CI's `tools/release_shots.py` adds them
  to the GitHub release notes under "Before and after" (after the `---`, so the in-app update sheet skips them).
  Keep each under ~400 KB (resize to ~1200 px wide).

## How we work: one leader chat (owner, 2026-12-29)

The chat named **"app-common"** leads: it looks after the app-common repo, every app's version and all messages between chats
(app-common's `docs/ROLLOUT.md`; versions: `python3 -I app-common/tools/app_versions.py`).
- Send messages (`send_message`) **only to the leader**; never to other apps' chats. A message from another chat: tell the leader.
- **Never push to app-common or open/merge its pull requests.** Need something shared added, changed or fixed: send the leader
  what and why, the file, and the code if tried here. Don't build a copy in this app meanwhile.
- Unfinished app-common work or an open PR there: stop and hand it over (branch, PR number, done, left).
- **When the leader says a shared change is ready**, that is the owner's request to update this app. Without asking: move the
  submodule to the named commit, make the listed changes, raise the version, update CHANGELOG, README, About and CLAUDE.md, run
  every test, open a PR; once all checks pass and the test pictures look right, merge and release a **beta**.
- **Still ask the owner first**: a stable release, a new design (mockup), anything that deletes data or changes who can see it,
  and anything the leader asks beyond the above.
- **Report to the leader** after each release and when starting or finishing something big: app, version, beta tag,
  app-common commit, what changed, what was left out and why, any problem in shared code.
- This chat still owns the app: the owner asks for its own features here.

## About page: the same look in every app (user's rule, 2026-12-09)

Every app built for the user (heat-map, Mycopi, the next one) gets this About page:
Layout, top to bottom (user's rules 2026-12-09/10; the same `FeaturesCard`, `FeaturesScreen`, `FeatureRow`, `LinkRow`,
`CreditsCard` composables, from app-common's `about` package since 2.73.0 (FeaturesScreen stays in each app); page `spacedBy(16.dp)`, cards padded 20 dp):
- Header: app icon, name, "Version x.y.z · beta N" (or "· development build", bodyMedium), then a **short description
  of the app** (one or two sentences, bodyMedium, onSurfaceVariant).
- **"What it does" card**: title, the **first 3 `FEATURES`** rows, a divider, then "See all N features ›" (titleSmall,
  primary). Tapping it opens **`FeaturesScreen`**, its own page (large top bar "What it does", "N features", every row in a
  LazyColumn) so About never shifts. (A bottom sheet was tried and glitched: its scroll fought the sheet's drag.) Order `FEATURES` so the first three say
  the most. Keep `FEATURES` in sync with every release.
- **Links card**, rows = Material icon (onSurfaceVariant) + title (bodyLarge) + grey line (bodyMedium), padding 20/12 dp:
  **GitHub** · @stephenjoy98 (ic_code), **Changelog** · Everything that changed, version by version (ic_history), the
  app's own source links (ic_code), **Licence** · GNU GPL 3.0 or later (ic_description, opens the repo's LICENSE).
- Text cards (title + body, no buttons): "Open source" / "Based on …" as the app needs.
- **"Open-source libraries"** `CreditsCard` listing everything the app uses with its licence (name bodyLarge, licence
  bodySmall grey, tap opens the project), plus other credit lists (e.g. "Maps and data").
- **Privacy line** (user's rule, 2026-12-09): one short sentence on where the data stays (e.g. "Your contacts never
  leave your phone."), bodySmall, onSurfaceVariant, centred, `padding(top = 8.dp)`, placed **after the apps list and
  right before "Made with"**, nowhere else; no other credits in it (they go in the links/credits cards).
- **At the very bottom**, centred, bodyLarge, tap opens the GitHub profile: "Made with ♥ by **@stephenjoy98** /
  with the help of ✳ **Claude** by Anthropic / in 🇨🇦 Canada" (three lines; heart = `ic_favorite` tinted #E53935,
  ✳ = `ClaudeMark` drawn on a Canvas in #D97757, flag = JoyPixels 🇨🇦; inline icons 1.3 em centred on the text).
  `MadeWith` and `ClaudeMark` come from app-common, which bundles the flag as `joy_flag_ca.png` (npm `emoji-assets`,
  png/64/1f1e8-1f1e6.png); credit JoyPixels in each app's THIRD_PARTY_NOTICES.

- **Header**: icon (64 dp) at the side with the name and version beside it (not centred). Feature rows: icon 20 dp in onSurfaceVariant, top-aligned, 14 dp gap,
  6 dp vertical padding.
- **Apps list** above the credit (user's request, 2026-12-09): app-common's `apps.AppCatalog` + `apps.AppsSection`
  (with the receiver, `<queries>` and REQUEST_INSTALL_PACKAGES in its manifest). "My apps" = installed (tap opens, hold for details), "More apps by
  @stephenjoy98" = not installed (tap → sheet with the description, GitHub releases, Install). The list is
  **app-common's `common/src/main/assets/apps/`** (`apps.json` + `icons/<id>.png`, 256 px full-bleed square from the
  adaptive icon's safe zone; bundled in the APK, refreshed from raw.githubusercontent.com, cached in filesDir/cacheDir;
  moved there from stephenjoy98/apps in 2.73.1, which stays frozen for older builds). Manifest: `<queries>`
  with the MAIN/LAUNCHER intent, `.apps.CatalogInstallReceiver` (not exported), REQUEST_INSTALL_PACKAGES. Install =
  `releases/latest` of the app's repo, asset matching the entry's `apk` regex, PackageInstaller session; "Update" only
  when that stable is numerically newer (`isNewer`), so betas never go backwards. **When a new app is made, add it to
  app-common's apps.json with its icon.**

## Docs in every app (user's rule, 2026-12-12)

Every app built for the user is open source and ships these docs from its first release (Toolkit 0.1.0 is the
model; copy its files and adapt them). Keep them true with every release, alongside CHANGELOG and `FEATURES`.
- **Code comments**: KDoc on every public class and function; say *why*, and explain Android quirks where they
  bite (e.g. why a step waits for window focus). A new developer should be able to change a feature from the
  comments and docs alone.
- **README.md** (for users): what the app does, feature by feature; privacy (what leaves the phone and when);
  install (release APK name, minimum Android); build (`./gradlew assembleDebug testDebugUnitTest`, any Gradle
  properties); links to the docs below; licence.
- **docs/ARCHITECTURE.md** (for developers): package layout tree, how pages/navigation work and how to add one,
  how to add a feature/tool (every file to touch, incl. FEATURES, CHANGELOG, README, smoke test), each subsystem's
  flow in order, storage (databases, prefs files), background jobs, tests and checks.
- **CONTRIBUTING.md**: house rules (design/mockup first, Material 3 + Material icons, wide dialogs, privacy by
  default, SemVer + CHANGELOG entry, comments), the checks to run before a PR, and the GPL contribution line.
- **NOTICE** (copyright + licence, bundled third-party data) and **THIRD_PARTY_NOTICES.md** (table: component,
  licence, use; test-only and server-only dependencies listed separately).
- **CLAUDE.md**: working notes for the next session (rules, toolchain, keystore SHA-1, architecture, open items).
- Any **server or extra component** gets its own README: endpoints, privacy rules it enforces, step-by-step
  setup/deploy, local development and test commands, and how to change its format safely.

## Shared code: app-common (user's request, 2026-12-13)

- **https://github.com/stephenjoy98/app-common** (public) holds everything the apps share, so one change reaches every
  app: `AppTheme` (neutral schemes, Colours from wallpaper, Material expressive, `LocalExpressive`, `spatialSpring`),
  Gmail-style settings tiles (`SettingsGroup(title) { tile(highlight) { SettingRow(..., new = true) } }`, `TiledCard` +
  `TileGap()`, `NewBadge`), About parts (`AboutCard`, `LinkRow`, `FeaturesCard`, `FeatureRow`, `CreditsCard`, `MadeWith`,
  `ClaudeMark`, `GITHUB_USER`), the apps list (`AppsSection`, `AppCatalog`, `CatalogInstallReceiver` + its manifest
  entries), `SwipeSnackbarHost`, the JoyPixels flag and **every `ic_*` icon** (Material **Round**: filled, rounded
  corners; new ones with app-common's `tools/make_icons.py`; Compose `Icons.Rounded` / `Icons.AutoMirrored.Rounded`).
- It is the `app-common/` git submodule, built from source as Gradle module `:common` (settings.gradle.kts), with
  `android.nonTransitiveRClass=false` so app code keeps writing `R.drawable.ic_*`. CI checks it out with
  `submodules: recursive`; Dependabot (`gitsubmodule`) opens a PR when it moves. Clone with `--recurse-submodules` or
  run `git submodule update --init`.
- Shared things live **in app-common** (never fork a copy into an app), but this chat doesn't change it: the leader
  chat does (see "How we work" below and app-common's `docs/ROLLOUT.md`). When the leader names a commit, `cd app-common
  && git fetch origin && git checkout <commit>`, build, commit (version + CHANGELOG if people will see it). The app keeps only its own bits: a thin `ui/Theme.kt` that feeds its prefs
  to `AppTheme`, its About text, `FEATURES` and `LIBRARIES`. Rules still apply: settings rows are tiles (outer corners
  24 dp expressive / 16 dp, inner 4 dp, 2 dp gaps), a new feature's tile is highlighted with a NEW badge until people
  have tried it, theme buttons Light · Dark · System.

- **Haptics by Google's guides (user, 2026-12-28)**: read app-common's `docs/HAPTICS.md` before adding a control: STEP/EDGE
  for drags (`slid`, `slidRange`, `rememberNotches`; every slider gets `slid`), GRAB/DROP, BURST, `Haptics.toward`; outcomes play
  when they happen. **Click handlers are lambdas** (`tapped { save() }`, never `tapped(onClick = ::save)`: Compose keeps the first
  of two equal references, with its old captured values).
- **Text boxes and search (user, 2026-12-28)**: every text box is app-common's `AppTextField` (heat-map since 2.84.1), every
  search bar its `SearchField`; never a bare `OutlinedTextField`.
- **Update notes (user, 2026-12-28)**: app-common's `UpdateNotes(markdown)` (lighter box, scrollbar) replaces
  `Text(notesText(release))` in `UpdatesSection` and `UpdateSheet` (heat-map since 2.85.0, `notesText` gone). 2.86.0:
  progress indicators for work have `ProgressHaptics`/`IndeterminateHaptics`
  (not page-loading spinners or count bars), and Permissions is app-common's `PermissionsGroup` (keys location,
  background_location, activity, notifications, battery, health_connect: never rename them, `PermissionMemory` keys on
  them). **Not moved to `PredictiveBackPages`** on purpose: `PageHost` keeps the tabs (the map) composed under every page and
  the page below the top ready; AnimatedContent would drop the map and fade its SurfaceView. Needs a keep-base option in
  app-common first. 2.86.1: a leaving `PageFrame` swallows touches (`PointerEventPass.Initial`) and isn't placed once
  faded; before, a tap just after Back reached the page that was sliding away (found in MedicRx). The settings smoke suite
  checks it with animations at 5× (fails if "Material expressive" changes). 2.86.2: app-common eb9a4e0; every wide AlertDialog is app-common's
  `WideAlertDialog` (write new ones with it); "Delete all points" uses `SettingRow(feel = Haptic.WARNING)`. Kept on purpose:
  the app's own `MaterialIcon` (`size` parameter, no contentDescription) and `BackButton` (auto-mirrored arrow; app-common's
  `ic_arrow_back` doesn't mirror). The app has no EmptyState/PageScaffold/SectionHeader/TipIconButton copies or SearchField. 2.87.0: app-common 4ec5a95 (owner approved in the leader's
  chat): every bottom sheet is app-common's `AppSheet` (RecordingSheet, MapLayersSheet, `SlideUpSheet`); `DownloadHaptics(progress,
  done, failed)` beside both update bars, outside the `when`; Localization: `Localization.init(getSharedPreferences("ticker"))` in
  TickerApp, `Page.LOCALIZATION` → `LocalizationScreen` (`LocalizationTiles("Location Ticker")`), `onLocalization` in SettingsTree,
  `SharedSettingsProvider` in the manifest, `SharedSettings.pull` in MainActivity.onStart. **Every full date (with a year) goes
  through `Dates.show(date)`** (default ISO); weekday/day-month labels, month names and clock times stay. `PageFrame` also
  swallows touches while the back gesture holds it. Progress bars (owner: "similar to the one in update sheet", i.e. M3
  `LinearProgressIndicator`): `RematchProgress` under Snap routes to roads, indeterminate under the layers sheet's Recalculate now.
- **Haptics** (user, 2026-12-15: "Add the haptics engine to app-common and build all apps with the haptics. Different
  type of actions must have different haptic feel to it."): app-common's `haptics` engine. Every new control gets
  `tapped { }` / `tapped(Haptic.X) { }` / `switched { }`, outcomes `Haptics.play(Haptic.X)`; never wrap app-common's
  `SettingRow`/About parts (they buzz already); no `LocalHapticFeedback` (it has none of the engine's patterns).

## Same theme in every app (user's rule, 2026-12-09)

- app-common's `AppTheme`: the dark and light colour schemes are identical across apps (heat-map alone passes its own
  orange `lightScheme`, as it had before) (neutral near-black, near-white accent; light =
  white cards on grey), with `baseTypography` (a size up, no letter spacing), expressive shapes/type/springs.
- Settings › Look and feel has the same three controls everywhere: Theme (Light/Dark/System), **Colours from
  wallpaper** (Monet, Android 12+, on by default) and **Material expressive** (shapes, type, motion; on by default).
  Heat-map split its single switch into these two in 2.72.0 (`Prefs.expressive`, seeded from dynamic_color).

## How to work in this environment

- **Android SDK at /opt/android-sdk** when the container has it (installed 2026-12-09; some containers since then came
  without it, so check `ls /opt/android-sdk` first): `./gradlew --no-daemon -q assembleDebug` builds locally
  (local.properties `sdk.dir=/opt/android-sdk`, ~5 min). Without it CI is the compiler. There's no emulator (no KVM), so
  CI's screenshots are the UI check.
- **Fast CI and progress in chat (user, 2026-12-24: "Apply the same CI setup to all other apps and all chats in the
  future")**: the workflow follows app-common's `docs/CI.md`: `build` (debug only on branches, release too on main) ‖
  `unit-tests` ‖ the emulator smoke test as a matrix of suites (map, timeline, settings, more; `tools/emulator-smoke.sh <apk> <version>
  <out> <suite>`, `all` runs every one) on a cached emulator snapshot → `screenshots` merges them onto ci-screenshots
  (steps.txt has a section per suite); `publish` on main after build + unit-tests. Docs-only pushes skip the emulator,
  a newer push cancels an older branch run, gradle.properties turns on the build and configuration caches. New taps go
  in the suite they belong to. Every progress update in chat starts with a **20-block** bar in backticks (they give it a
  background), the percentage, the time left and the finish time in the owner's time zone (America/Vancouver, never
  UTC), then one line per job (✓ done, … running, ✗ failed), e.g. `▰▰▰▰▰▰▰▰▰▰▰▱▱▱▱▱▱▱▱▱` 57% · about 4 min left (done ~8:31 AM)
  (user, 2026-12-28; replaces the 16-block bar). CI: `TZ=America/Vancouver python3 -I app-common/tools/ci_progress.py
  <owner/repo> <commit or branch>`; other work: estimate it yourself.
- CI (`.github/workflows/android.yml`, builds assembleDebug + assembleRelease
  and uploads `location-ticker-<version>-apk`; on main it publishes a release with `location-ticker-X.Y.Z.apk` +
  `-debug.apk`. **Since 2.33.0 every push is a beta** (pre-release `vX.Y.Z-beta.<run>`, newest 3 kept, notes = changes
  since the last stable); a **stable** release (`vX.Y.Z`, latest, notes from `tools/release_notes.py` = every entry since
  the previous stable) happens only via workflow_dispatch with `stable: true` (`gh api` REST: `repos/{owner}/{repo}/actions/workflows/android.yml/dispatches`) or a commit
  message containing `[stable]`. The user asked (2026-10-21) for most changes to go out as betas and stable releases
  only once things work: don't put `[stable]` on routine pushes; release stable when the user says so or a batch is verified.
  BuildConfig.CHANNEL/BUILD_NUMBER come from the env)
  is the only compiler. Pushes are the test. A second job (`emulator`, API 34 google_apis via
  reactivecircus/android-emulator-runner) runs `tools/emulator-smoke.sh`: installs the debug APK, presets
  shared_prefs/ticker.xml with run-as (onboarded, last_seen_version, auto_update off), feeds `adb emu geo fix` points,
  taps through screens by text/content-desc from `uiautomator dump`, saves PNGs + run.mp4 + logcat/crash + steps.txt;
  fails only on a crash. Results are force-pushed to the **`ci-screenshots`** branch: `git fetch origin ci-screenshots`
  and look at the PNGs/frames before telling the user a change works. Keep tap labels in the script in sync with UI text. Watch the PR's check
  events; use `gh api` REST (`actions/runs?head_sha=…`, `actions/runs/{id}/jobs`, `actions/jobs/{id}/logs`, pulls,
  `pulls/{n}/ccr/ready_for_review`, `PUT pulls/{n}/merge`): the GitHub MCP tools and GraphQL (`gh pr`, `gh run`) are gone.
- Network: the Main environment is unrestricted now (2026-12-28). Older containers blocked dl.google.com /
  maven.google.com, gnu.org, OSM tiles, jsdelivr and Valhalla; if a host is refused, that's why.
- To check APIs: download jars from Maven Central into the scratchpad and `javap` them. Already fetched in
  earlier sessions (scratchpad may be gone): MapLibre `classes.jar` (from the AAR), maplibre geojson jar,
  maps-compose (no longer used).
- Pure-Kotlin logic can be unit-tested locally: download `kotlin-compiler-embeddable` 2.2.21 + deps
  (kotlin-stdlib, kotlin-script-runtime, kotlin-reflect, kotlin-daemon-embeddable, trove4j, annotations,
  kotlinx-coroutines-core-jvm) and run `java -cp "$K/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler`.
  Used for `Changelog`, `ExploredDistance`, `Route3d`. Stub Android classes if needed.
- Before pushing: bracket-balance check of changed .kt files (strip strings first, then comments), grep for
  leftover references, re-read the diff. Python + Pillow + numpy are available (used for image assets).
- ffmpeg is available for reading user screen recordings (extract a contact sheet of frames).

## Versioning and releases (SemVer)

- Version lives only in `gradle.properties` → `appVersion=MAJOR.MINOR.PATCH` (currently **2.88.0**).
  versionCode = MAJOR*10000 + MINOR*100 + PATCH (minor/patch < 100). Build fails if CHANGELOG.md has no
  `## [x.y.z]` entry for it.
- Rules agreed with the user: MAJOR = breaks existing data/backups/sharing; MINOR = new features (also
  removals that don't break data); PATCH = fixes/tweaks.
- Every user-visible change: bump `appVersion` and add a CHANGELOG entry (Keep a Changelog format, written
  for users; it's bundled into the app and shown as "What's new" after updates and under About →
  Changelog). If the previous version hasn't been built/installed yet, folding small follow-ups into its
  entry is OK; once the user has it, make a new patch version.
- Keep README.md and THIRD_PARTY_NOTICES.md in sync with features/dependencies.
- **Bump `Attention.NEW_IN` (ui/Attention.kt) with each release** for the sections that gained or changed something
  (keys: profile, friends, backup, insights, timeline, about, `settings/<page>`); their "New" marker shows until opened.
  Red dots (`AttentionDot`) mark notification subjects: update waiting (Prefs `update_seen`), changelog unread
  (Prefs `changelog_read`); baseline Prefs `attention_base` = version seen when the feature first ran.
- **Keep the About page's `FEATURES` list (ui/AboutScreen.kt) in sync with every release**: the user asked
  (2026-10-20) for it to always show everything the app currently supports. Add, reword or drop lines as
  features change.

## Architecture (app/src/main/java/io/github/stephenjoy98/heatmap)

- Saved places (2.21.0): `data/SavedPlaces.kt` (`SavedPlace`, `PlaceKind`, `PlaceZones.find` with a 30 m leave
  margin; Prefs "saved_places", `Prefs.atPlace` runtime), `tracking/PlaceFences` (Play geofences, EXIT only,
  needs background location; `PlaceFenceReceiver` in manifest), service `placeSec` override: settled →
  max(base, place interval) + balanced accuracy; moving (activity or >0.7 m/s) → auto: max(base, 20 s), fixed:
  base. UI `PlacesSection` (Settings) with full-screen `PlaceEditor` (pin at map centre via `MapCamera.center`),
  suggestions from `PointStore.frequentSpots`. 2.62.0 (design approved from a mockup): `SavedPlace.icon` key (JSON "icon", null = kind's default) from `ui/PlaceIcons` (20 Material **filled** drawables `ic_place_<key>` since 2.62.1 — the outlined set mixes line and solid glyphs, the user disliked it; `res(place)`, `placeFor(places, lat, lon, name)` for Timeline stays); icon grid in `PlaceEditor` (map fixed at 40% of screen height, settings scroll below: 2.62.1); 2.66.0 `SavedPlace.followOnLeave` (JSON "follow", editor Switch "Follow me when I leave"): service `followOnLeaving` on leaving (fix leaves the circle or geofence `leavePlace`) → `FollowMode.set(true)` (2.68.2 fix, user saw it trigger at home: leaving only sets `leaving`; follow starts when a fix is `PlaceZones.clearlyOutside` (distance − accuracy > radius + 30 m); geofence EXIT alone never starts it; `followFromLeaving` makes any return to a saved place count as arrival and end it); Profile `PlaceTimeCard` = `PointStore.timeAtPlaces(places, from, to)` (gaps ≤ `MAX_PLACE_GAP_MS` 1 h between consecutive dots in the same place, plus total recorded time), period = year chips, tap cycles this week / this month.
- Battery profiles (2.32.0): `data/PowerProfile` (USER/PERFORMANCE/DEFAULT/SAVER: per-activity seconds + highAccuracy),
  `Prefs.powerProfile`, `applyPowerProfile` (saves the user's interval/auto/accuracy as JSON "user_profile" when leaving
  USER, restores it on return; built-ins force auto + their accuracy); manual `setIntervalSec`/`setAutoInterval`/
  `setHighAccuracy` switch back to USER; `AutoInterval.choose(..., profile)`. UI `PowerProfilesSection` on the Battery page.
- `tracking/`: `LocationTickerService` (foreground service, fused location, records altitude via
  `altitudeOf` — MSL: fix's own mslAltitude, else ellipsoid + `data/Geoid` offset (2.65.0: AltitudeConverter on API 34+, per 0.1° cell, `offset` blocking on the recording thread / `cachedOffset` async for the UI; older Android: `Prefs.altitudeOffset`/`altitudeOffsetAt` from the "Match the ground height" card in AltitudeCheckSheet (2.66.0, only when !Geoid.supported: offset = ground − raw GPS altitude, Reset → 0)); `Geoid.correctHistory` once (Prefs `altitude_msl_v1`, dots before `altitude_msl_cutoff` set on first run; also after restoring a backup without that key) shifts stored altitudes per cell and resets backup_complete_v2 so every day re-uploads), `AutoInterval` (vehicle 1 s, cycle 2 s, walk 3 s, unknown 5 s, still 15 s,
  long still 60 s; stillness judged over the last minute of fixes), `ActivityTracker`, `TripDetector`,
  `BootReceiver`. Manual interval slider is 15 s … 1 day. Fixes worse than `accuracyLimitM` (100 m high
  accuracy / 500 m) are skipped, and (2.33.2) GPS jumps (>150 m at >55 m/s within 60 s of the last saved fix, max 5 in a
  row) too; (2.41.1) `TripDetector.removeSpikes` soft-deletes out-and-back blips (`PointStore.findSpikes`: 1–3 dots >300 m
  from both neighbours that are close to each other, within 30 min, coarse >20 m or >70 m/s) over the last day, and the whole
  history once (Prefs `spikes_cleaned_v1`). `TrackRules.isBreak`: jumps <1 km never break; gaps ≤10 min at 3–45 m/s (tunnels) don't break.
- `data/`: `PointStore` (SQLite, **schema v10**: v10 = satellite_use (day, constellation, svid, fixes) + satellite_fixes
  (day, fixes), filled by `LocationTickerService` from a GnssStatus callback (satellites usedInFix within 15 s of a saved
  fix, `logSatellites`), read by `satelliteUse(from, to)` → Insights `SatellitesCard`; names in `data/Satellites.kt`;
  backed up as `sats_yyyy-MM-dd` (c, s, n lists + f fixes; restore keeps the max per satellite/day); points incl. altitude, trips, places, friend_routes,
  trip_paths, road_questions, deleted_points (soft delete), explored_cells/explored_days/explored_state
  (km-explored cache), battery_log (v8: sample/min while recording via `LocationTickerService.sampleBattery`;
  `batteryByInterval` → `BatterySection` in Settings)), `Prefs` (StateFlows), `Units` (metric/imperial, Compose state), `Changelog` + `SemVer`,
  `TravelMode` — **a class, not an enum** since 2.18.0: built-ins as companion vals (ids 0–5), user-added
  modes from id 100 (`TravelMode.added`, Prefs "custom_modes"/"next_mode_id"; never reuse ids), deleted
  built-ins in "deleted_modes" (Walking/Cycling/Driving/Other can't be deleted); equality by id; `entries`,
  `choosable`, `vehicles` are computed from Compose state; `kind` (FOOT/BIKE/CAR/PUBLIC) drives Valhalla
  costing and vehicle checks. `color` = `ModeColors` override (built-ins, Prefs "mode_colors") or
  `defaultColor`. Deleting a mode runs `PointStore.replaceMode` (trips → Other, needs_review). Backups
  write a `backup/modes` doc; restore merges it first. UI: `TravelModesSection` + `ColorPickerDialog`.
  When checking "all modes shown" use `containsAll(TravelMode.entries)`, not sizes.
  Since 2.19.0: sub-modes via `parentId` (one level; `topLevel`, `ordered`, `children`, `withChildren`,
  `fullLabel`); built-ins renamable (Prefs "mode_labels"); defaults seeded once ("modes_seeded_v1":
  CarPool, RideShare › Bike/Car, PublicTransit › SkyTrain/Bus/SeaBus); Kind.TRACK = no road matching
  (`Valhalla.costing` returns null); Kind.IDLE (2.61.0, user's request: sitting somewhere, not travelling) = no road or track matching, 0 CO₂, choosable; `TravelMode.seedIdle()` once (Prefs `idle_mode_v1`: an existing "Idle" mode gets the kind, else a custom Idle in Other's grey; 2.61.1 `greyIdle()` once (Prefs `idle_grey_v1`) at the user's request) and RoadSnapper clears SNAPPED/WAITING paths of IDLE trips once (`Prefs.idleUnsnapped`, `idle_unsnapped_v1`). Pickers: `ModeChips` / `ModeMenuItems` (ModePicker.kt). Map filter chips
  are top-level and toggle `withChildren`. Deleting a sub-mode moves its trips to the parent.
  `Prefs.currentMode` (set from `RecordingSheet`, opened by tapping the record chip) tags new dots' `mode`;
  cleared when tracking stops; TripDetector follows a majority of tagged dots.
  `ExploredDistance` (new-ground km on a ~60 m grid, per-square credit capped at the diagonal),
  `Route3d` (3D route geometry: continuous mitred ribbon, median + 200 m distance smoothing, sloping hops cut into
  pieces ≤0.15 m apart in height (2.30.3, cap 18k pieces) so slopes don't show as stairs, heights above a
  fixed `PointStore.altitudeBaseline()` (5th percentile, cached 10 min), exaggerated 1.5×; 2.59.1: dots <8 m apart merged (`spaced`) and pieces whose outline self-crosses (`crossed`, also checked per slope slice) drawn as a plain `strip` — MapLibre drops bow-tie polygons, which showed as gaps; 2.28.0 tried heights above
  the ground (Terrarium DEM) at true scale plus overlap removal; the user found it "barely looks 3D" and it was
  reverted in 2.29.1 — don't redo that without asking;
  `drape` lays dot heights along a display line; loader `map/Route3dTracks` uses snapped polys / smoothed
  lines like the 2D map; 2.65.2 performance (phone heating): AppMap reuses the built box (rebuild only when the view leaves it, zoom changes ≥1, style reloads, or new dots after `REBUILD_FOR_DOTS_MS` 30 s — refreshKey is no longer an effect key), `VectorMaps.route3dFeatures` built on IO, caps 4k/8k pieces at z≥15 and 2k/4k below; pulse throttled to ~30 fps (undone in 2.66.1: the user wanted the earlier speed back, every frame); 2.66.0 `map/Route3dStatus` (Compose state: builtAt, dots, busy, `recalculate` = clear `altitudeBaseline` cache + bump `requested`, which forces AppMap's rebuild) shown as "3D route heights · Recalculate now" in MapLayersSheet; 2.65.3 `freeze3d` (MapScreen: following && not `settled` — speed ≤1 m/s for `STILL_FOR_3D_MS` 60 s) keeps the built 3D route untouched while following on the move; curtain stops 0.4 m under the ribbon to avoid z-fighting; 2.66.2: `elevationRunsIn` keeps dots without altitude (NaN, filled from neighbours in `Route3dTracks.fillGaps`; dropping them drew chords the 2D map doesn't have), stay runs (pass < 0) get one median height (no fins), road polys only when `Prefs.snapToRoads`; 2.66.3: `Route3d.build` thins with Douglas–Peucker (`simplify`, tolerance doubling from 2 m to `MAX_TOLERANCE_M` 64 m until hops ≤ maxSegments) instead of every n-th dot, which cut corners off roads; every-n-th only as a last resort; 2.67.0 (user's request: one route per street from all dots averaged, no n-th thinning): `data/RouteBundle.bundle` at the end of `Route3dTracks.load` (lines clipped to the box +25% each way): routes walked in 4 m steps pooled into 10 m squares split by 12 m height bands, 3 rounds of Gaussian (σ 9 m, 3-cell radius) count-weighted pull among squares within `LEVEL_M` 5 m height, greedy merge within 8 m (busiest first, no chaining), edges from each route's order, triangle long-side and <25 m stub pruning, chains junction-to-junction, light 1-2-1 smoothing; unit-tested locally (parallel passes → 1 chain, crossing → 4, bridge kept apart, curve kept)); 2.69.0 (mockup approved, "Build everything"): only trips with a `trip_paths.poly` (matched) are raised — stays, unmatched and strayed (RECORDED) stay flat; RouteBundle tightened to lanes (step 2 m, cell 4 m, σ 2 m, radius 1, 2 rounds, merge 3 m, stub 12 m: two carriageways 14 m apart stay 2 chains); AppMap multiplies heat layer alpha by `HEAT_UNDER_3D` 0.35 while tilted + routes3d + route3d; Settings › Map `Recalculate3dRow` (clearAltitudeBaseline + RoadSnapWorker.runNow, polls `PointStore.matchCounts()` every 2 s until none waiting or 10 min, then `Route3dStatus.recalculate`). Since 2.24.0 heights come
  from `data/HeightGrid` (~55×36 m patches; per-pass medians, pass = trip or day for stays; patch height =
  median of passes). Patches whose passes split by >15 m become `height_levels` rows (schema v9; decision
  ASK/SAME/DIFFERENT) asked in the Timeline's Questions tab; DIFFERENT keeps per-pass heights, `TrackRules`, `Cells`, `GpxExporter` (writes `<ele>`).
- `map/`: `VectorMapSupport.kt` (`VectorMaps`: OpenFreeMap Positron style, dark recolour, terrain hillshade
  from AWS Terrarium DEM declared at tileSize 128 for sharpness, 3D buildings fill-extrusion, 3D route
  layers, `applyColours(style, dark, vivid)` (2.35.0: blends muted→vivid `Palette`s per theme; light is left
  untouched at 0; Prefs `mapColourDark/Light` (since 2.74.0 per map type: keys `map_colour_dark_<TYPE>`/`map_colour_light_<TYPE>`, loaded by `setMapLayer`/init via `loadMapColours`; defaults: dark DEFAULT/TERRAIN `DEFAULT_DARK_MAP_COLOUR` 0.25 (user's request), light = the old shared "map_colour_light", COAST 0; Reset → `defaultMapColour`); roads only with Prefs `map_colour_roads`, else muted; 2.46.2 darker dark-map roads at the user's request: muted minor #1F1F1F / major #2B2B2B, vivid #30363E / #5C6570), VC🌴 theme (shown as "VC🌴" at the user's request — the palm emoji is a second user-asked exception to Material icons; was "Neon Coast" in early alphas) (2.74.0, branch `neon-coast`, user asked for a GTA 6-like map; built as an original theme, no Rockstar names/art — mood only: sea teal #549CB4, sunset pinks): `MapLayerType.COAST` → `MapLook.coast` → `VectorMaps.applyCoast(style, dark)` (`CoastPalette` coastLight/coastDark; palettes resampled in 2.78.0 from the user's second reference set (colours only, no icons/fonts/menus): light land #A0A7AF, roads #CFD2D6/#D5D5D2, highways #DFDAC6, water #4991A9, parks #719788, beach #C8C3AF, buildings #677F9C; dark land #1E223B, water #222455, buildings #3C547A, roads #60677D/#6C728A/#878D9C, parks #0E494B, beach #42403C (2.74.0 had brighter day colours and #171633 night water); no glow (an earlier glow version was dropped); applyCoast reruns after addBuildings to colour extrusions; applyColours skips `coast-glow` ids (unused now); `MapBrightness` passes Map colours to `applyCoast(style, dark, vivid, roads)` when coast: `CoastPalette.vivid` boosts saturation up to +35% (+8% brightness at night; +70% made the navy royal blue), roads only with "Colour roads too"; muted end = the reference colours); tile drawn by `drawCoastArt` in MapLayersSheet;  world-polygon tint for Prefs `mapBrightnessDark/Light`; the slider was removed in 2.40.0 at the
  user's request (sheet too cluttered) and AppMap now clears the tint; Map colours is a collapsible row in `MapLayersSheet`); `TileLayerRenderer`/`TileOverlayView`: heat tiles drawn over MapLibre with a 4-point matrix (2.70.1, user saw lag/reloads on zoom: missing tiles drawn from a cached coarser tile ≤4 levels up (cropped `drawPart`) or the 4 finer ones, else `TileBitmapSource.placeholderColor` (FogTiles = fog); LIFO ThreadPoolExecutor (3 threads, `LinkedBlockingDeque` offerFirst) that skips tiles no longer in `wanted`; cache = maxMemory/5 within 48–192 MB; AppMap refreshes tiles for new dots at most every `MIN_TILE_REFRESH_MS` 15 s),
  blue location dot that glides linearly between positions over the time between them (2.37.1; MapScreen feeds
  the newer of the last recorded dot and the live fix ≤50 m; `heading` arrow from the live fix's bearing when >1 m/s)),
  heat rendering (`HeatRenderer.PASS_ALPHA` 0.085 = where one pass sits on the ramp; since 2.69.0 the buffer is drawn with `DRAW_PASS` 3/255 per pass (8-bit blending stalls ≈ `DRAW_FULL` 0.80 ≈ 140 passes) and `colorize` maps through `toRamp` (linear to one pass, then log) — grid uses `fromRamp`; stays add heat by time: `TrackSource.forEachStay` (OwnTracks → `PointStore.forEachStayDot`: trip_id ≤ 0 dots, hours = interval_ms capped 1 h) → `drawStays` pools hours per ~3-stroke cell, radial glow at ramp position ln(1+h)/ln(1+`FULL_HOURS` 400), skipped under 15 min; `HeatRamps.own/friend(palette, dark)`,
  Prefs `heat_palette` FIRE/ICE/FOG (2.70.0, on branch `fog`, the user's request + approved mockup: **Fog** replaced Snow/WHITE — stored "WHITE" reads as FOG; MapScreen swaps the heat layer for `FogTiles` (map/TileProviders.kt: tile filled with `FOG_DARK` 0xEB767980 / `FOG_LIGHT` 0xE0808389, cleared with DST_OUT radial gradients `REVEAL_M` 45 m (≥3 px) around `gridIn` cells, no lines); StatsBar adds "x% explored" from `PointStore.exploredShare(box, modes)` (60 m squares with a dot / squares in view, view box from `MapCamera.toLatLng` of the screen corners, after the camera settles); `HeatRamps.own(FOG)` = Fire for Compare/friend screens, friends get their usual other palette; plainWhite/plainDark ramps now unused) chosen in the layers sheet; friends get the other palette), smoothing, tile sources.
- `ui/`: `MainActivity` (AppScaffold: tabs **Map** and **Timeline**; `PageHost` page stack for Profile,
  Friends, Backup, Settings, About, Changelog, **Insights** (file still `ReviewScreen.kt`, enum `Page.REVIEW`),
  Compare; back = pop page → Map tab → exit confirm), `Navigation.kt` (PageStack, predictive back,
  `GrowFromSource` popups, `trackBounds`), `AppMap.kt` (MapLibre only; `MapCamera` with commands/actions,
  bearing, cameraTick, metersPerPixel, moving, projector; per-activity `VectorMapCache` keeps each tab's map
  alive via `cacheKey`; 2.47.0: `Prefs.mapTilted` ("map_tilted", seeded from buildings_3d) is the tilt/3D view (compass, gestures: tilt >8° by hand turns it on, <2° off; gates 3D routes, follow tilt) and `Prefs.buildings3d` only adds the extrusions, flat or tilted (user's request); 3D route loader), `MapScreen`
  (filter button + chips, stats, profile button, scale bar + compass under the top row, accuracy button
  bottom-left, location/zoom/layers bottom-right, `RecordChip` centred between them (2.78.0, ui/RecordButton.kt; the record/stop button is `RecordDockButton` in AppDock's actions on every tab, like Waypoint's search; it was a full-width ControlPanel card before); long-press location = follow me (`following`:
  `MapCamera.glideTo` per dot update with `easeCamera` linear, same duration as the dot's glide; 2.45.0: panning
  (`MapCamera.panTick`) no longer stops it, it pauses `FOLLOW_PAUSE_MS` 5 s then glides back; tap = come back now;
  long-press again stops it (user's request); 2.46.0: following with the app STARTED sets runtime `Prefs.followBoost` → service records every `FOLLOW_SEC` 1 s with high accuracy (overrides auto/place), restored on stop/background/dispose via `LocationTickerService.start`; 2.44.0: `TileOverlayView.navMarker` draws an Uber-style red marker squashed
  by the tilt; 2.45.4: "trace cursor" from the user's mockup (after red/3D puck and Uber
  black-and-white tries in 2.45.0–2.45.3): dark disc, white arrow, ring + glow (4 translucent circles, no blur/gradient)
  in `navGlow` = the heat palette's colour (FIRE red-pink / ICE blue, set in AppMap; 2.45.6 at the user's request matches the route line: dark map FIRE rgb(128,10,44), ICE rgb(18,55,165); r 16 dp; glow = 16 circles 0.8 dp apart, alpha 16; arrow light grey rgb(200,200,205)); (2.45.3: no outline; tilted >2° = thin disc with a
  dark edge from stacked ovals; `navHeadingUp` (follow + 3D) draws the arrow straight up; follow starts with
  `MapCamera.snapTo` (350 ms, zoom 17 + bearing); bearing glides keep the target tilt so they don't stop the 3D tilt); the glide also sets bearing = last heading, heading-up (since 2.46.1 flat too, at the user's request; `navHeadingUp` = following; stopping calls `northUp()`))), `TimelineScreen` (also hosts **Edit dots**
  with range slider, soft delete/restore, move/add dots (2.45.0: `DotEditState.placing` MOVE/ADD, next map tap →
  `PointStore.movePoint` / `addPointAfter` (halfway in time to the next dot, or +1 s after the last, same trip, accuracy 5 m, activity `ACTIVITY_BY_HAND` −2 so `findSpikes` never soft-deletes them — 2.65.1: they used to vanish as "blips") then `refreshTrip`; `dotEdit` label is read after the change (null → failure message, no Undo);
  undo = move back / `removeAddedPoint` + `restore(snapshot)`; 2.68.0 move a range (mockup approved, "Build all" incl. options): `DotEditState.moving`/`moveLat`/`moveLon`/`attachEnds` (`ATTACHED_DOTS` 3 either side, weights fading)/`snapped` (positions per range dot), `movedPosition(i)`, `movedIndices()`; `MoveHandle` (MapEditor.kt, 52 dp disc at the moved centroid, only it takes drags: `detectDragGestures` + `MapCamera.toLatLng` (new `unprojector`), desc "Drag to move these dots"); DotsOverlay draws moved positions + grey rings; Timeline `snapMove` (trip mode of the range → TrackSnapper.snap or Valhalla.match, each dot → `nearestOnLine`) and `saveMove` (`PointStore.movePoints(List<DotMove>)` one transaction, refreshTrip per trip clears trip_paths so RoadSnapper re-matches; Undo = movePoints(back) + restore(snapshot)); map taps ignored while moving; Move button sits in the Show/Delete row; 2.68.1 (user picked option 4 of a mockup) single-dot panel "Start here"/"End here" set `range` ends to the picked dot and return to the range; for ferry routes, which are TRACK so never road-snapped), undo snackbar over the map, layers button; long-press a trip row
  for a mode menu (`setTripMode`) and **Change times** (`RetimePanel` → `PointStore.retimeTrip`, which moves
  dots between the trip, adjacent trips (<5 min apart) and stays (trip_id -1), then `refreshTrip`s them);
  the map is framed only when the period changes, not on every reload; `DayEntry.Group` joins back-to-back
  same-mode trips (long-press expands; `flattened()` for lookups); multi-select (`picked` set,
  `SelectionBar`, `setTripModes`; 2.59.0: stays selectable too, keyed by `stayKey` = -start in the same set, "Select…" in StayRow's menu, `joinPicked` (addTrip over first..last incl. stays, longest trip's mode or Other) and `changePicked` (setTripModes + addTrip per stay, one undo)); add a trip (`adding` window → `RetimePanel` with trip=null (2.49.1: a window with no dots inside starts on the dots either side, never the middle of the day) →
  `PointStore.addTrip`, which splits a trip it lands inside); Fix route (`fixing` window → `RouteFixPanel`; 2.51.0: `fixCurrent` = drawn paths of trips in the range (or the dots) shown with `TripHighlight` under `RouteLinesOverlay`; save only after a preview: "Show snapped route" (`previewSnap`: Valhalla.match or TrackSnapper.snap on the stretch, RoadPath streetName `AUTO_MATCH`) or a road from Find roads, then "Save this route"; range change clears roads; 2.52.0: `runSnap` logs steps via `roads/SnapLog` (TrackSnapper/Valhalla steps, failure reason incl. exception class) into `SnapProgressDialog`; editing panels capped at `panelMax` (46% of screen height, scroll inside) and use `ModeDropdown` (ModePicker.kt) instead of ModeChips (chips stay in the Questions card and RecordingSheet);
  vias by tapping the map, `Valhalla.routes`/`routeThrough`, `RouteLinesOverlay`; save = `addTrip` to join,
  then `saveTripPath(createdTripId, STATUS_SNAPPED, poly, poly)` if a road was picked; on part of a trip addTrip splits it,
  which is how "Snap to a road (all or part)" isolates a stretch); Map long-press (2.49.0: `sectionNear` also measures trips' drawn `trip_paths.poly`; MapPick sheet adds "Draw the recorded route instead of the road" (`saveTripPath(id, STATUS_RECORDED, null, null)`, undoable) and "Edit its dots" (opens Edit dots on that day)); Split (2.42.0: `splitting` → `SplitPanel`, `retime.range.last` =
  last dot of the first part → `PointStore.splitTrip(tripId, atTime)`, undoable); Routes/Dots segmented toggle on the map
  (Dots = Edit dots mode); trip, road and
  level questions live in the Timeline's **Questions** tab since 2.28.0 (`QuestionsPane` in TripQuestions.kt; 2.46.3: trip question = pick chip (starts on the best guess) then Save; 2.59.0: road question the same (FilterChips, starts on best match, `TripPreviewLinesMap(emphasis)` bolds the pick and fades others in place without refitting); tab badge beside the "Questions" text (Row, not BadgedBox); Timeline undo snackbar at TopCenter + statusBarsPadding so it never covers Skip/Save; one queue,
  answer → next, Skip → back of queue; "Show on Timeline" sets `focusTrip` → `LaunchedEffect(data, focusTrip)` calls `showTrips` (frame + `TripHighlight`) and scrolls `listState` to the row (2.65.4); `TimelineTabs.questions` selects the tab, set by the Account page);
  Timeline nav item has the question badge), `MapEditor`,
  `MapControls` (CompassButton (2.39.1: dial with N/E/S/W + NE/SE/SW/NW ticks fixed, needle turns by -bearing;
  the user tried a fixed needle + turning dial and asked for this way round): north up, then toggles 3D via Prefs.buildings3d; 2.64.0 orbit (mockup from the user's video): when tilted, long-press (combinedClickable; the Tip tooltip is dropped then since it also uses long-press) → MapScreen `orbiting` loop of 1 s `camera.glideTo(dotAt, bearing += 18°)` (`ORBIT_TURN_MS` 20 s), stops on map tap (onMapClick), panTick, compass tap, the "Orbiting · tap to stop" chip, or flattening; follow-me glides pause while orbiting; `Altimeter` (live fix, `LocationTickerService.altitudeOf`; 2.63.0 tap → `AltitudeCheckSheet` (ui/AltitudeCheck.kt, mockup approved): GPS ± verticalAccuracy, ground = `AltitudeSources.groundHeight` (Terrarium tile z15 pixel, 8-tile LRU), barometer = SensorManager.getAltitude with sea-level pressure calibrated against ground (else GPS, replaced by ground when it loads: 2.63.1) once per 3 h; agree ≤25 m green else amber tip) above
  `Speedometer` (live fix speed; shrinks to a 10 dp dot below 1 km/h|mph, in a fixed 48 dp slot) on the left of MapScreen; ZoomButtons, LayersButton, ScaleBar), `MapLayersSheet` (Default/Terrain
  pictures + 3D buildings, My location, 3D routes (Prefs `routes_3d`, gates the route-3d loader in AppMap), 3D location (2.60.0, Prefs `location_3d`: `TileOverlayView.altitude` (set only when tilted) raises the dot/nav marker by (alt − `altitudeBaseline`)×1.5 m / metersPerPixel × sin(tilt), stalk + shadow oval + `altitudeLabel` pill); Routes/Dots/None segmented (`DisplayMode.NONE`: MapScreen passes no layers and no route3d)); 2.60.0 pulse: `TileOverlayView.pulse` ValueAnimator 2 s, ring 7→33 dp fading, only while the blue dot shows (not with navMarker), stopped when detached/hidden, `GpsAccuracy` (Fog of World-style card, satellites), `ProfileScreen`,
  `ProfileMenu` (`ProfileButton` with badge outside its clip — pass `background` instead of wrapping it in a
  clipping Surface; `AccountScreen` = `Page.ACCOUNT`, a page since 2.29.0 so back from nested pages returns to it), `SettingsScreen` (+ `PermissionsSection`),
  `AboutScreen`, `WhatsNew`, `Tooltips` (`Tip`, `BackButton`), `Theme` (Light/Dark/System + Material
  expressive = Monet dynamic colour + shapes/type/springs; light schemes get white cards on grey page).
- `cloud/`: Firebase optional (only if `app/google-services.json` exists; CI writes it from the
  `GOOGLE_SERVICES_JSON` secret). `Backup` (per-day docs incl. `al` altitude list with NaN for none),
  `SyncWorker` (periodic at Prefs.backupEveryHours 6/12/24/168, UPDATE policy; backup when due, and on every app open via `runNow(appOpen = true)` unless one ran <5 min ago),
  `Friends` (list cached in Prefs "friends_cache" → `Friends.saved()`), `Account`, `StorageUsage` (phone: file
  sizes + StatFs; cloud: estimated from Firestore's document size rules, since the client can't query usage;
  shown in `StorageCard` on the Backup page). Backup docs: `yyyy-MM-dd[_n]` dots (t, la, lo, ac, iv, at, md, al
  arrays, ≤4000 per doc: Firestore's 40k index entries per doc, one per list item); `trips_yyyy-MM-dd` (since 2.26.0: trips starting that day as maps s, e, m, im, c, r, ps,
  bp, p, q (road questions JSON), id (remote route id); null fields omitted); `deleted_yyyy-MM-dd` (soft-deleted dots); `sats_yyyy-MM-dd` (satellite counts); `levels` (height
  answers); `modes`; `settings` (JSON of the user's prefs, whitelist `Prefs.BACKED_UP_KEYS`; add new user-facing
  pref keys there). Restore: `Backup.preview` downloads once and summarises (dialog `RestorePreviewDialog`), then
  `restore(context, preview)` reuses that download; order: settings (`Prefs.importSettings` → re-`init`), modes, levels, then deleted dots, dots
  and `restoreTrips` inside `synchronized(TripDetector)`, then the detector for leftovers. `createTrip`/
  `saveTripPath` mark the trip's day dirty; Prefs "backup_complete_v2" makes the first 2.26 backup re-upload every
  day (bump the key when per-day backup content grows). 3D ribbons and heatmaps are always drawn on the phone. Shared routes (`users/{uid}/routes`) hold mode + polyline + distance, no times or heights. Friend profile page
  `FriendProfileScreen` (`Page.FRIEND`): stats + heatmap of `friend_routes` framed by `PointStore.friendBounds`.
- Profile (2.53.0): `data/Carbon` (kg CO₂/km by mode kind + name words: car 0.17, pool /2, taxi/ride 0.15, bus 0.10, rail 0.035, sky/metro/light 0.03, ferry 0.02; DESNZ 2024) used by `ProfileStats.co2Kg/savedKg`; carbon card tap → breakdown `ListDialog`. Areas tap → `AreasMapDialog` (ui/AreasMap.kt: full-screen Dialog, map 75% height, `PointStore.cellKeys` squares filled red #E53935 at 55%, city list below).
- `ui/Breakdowns.kt` (2.54.0): `BreakdownHeader` (title + bars/pie toggle, Prefs `breakdown_pie`, shared and backed up), `BarsOrPie(slices) { bars }`, `PieChart` (ring of `ChartSlice`s + legend with %), `modeSlices`/`ModeBreakdown`; used by Profile and Insights mode cards, friend's mode card, Satellites. `ModeBreakdownRows` (top-level modes with children summed, tap to expand; used on Insights
  and Profile), `ListDialog`, `AREA_EXPLANATION`. `PointStore.kmByArea` / `cellsByArea` + `ReviewRepository.byCity`
  give km and areas per city. Settings: see 2.80.0 below. `PageHost` keeps the page under the top one
  composed so popping never flashes the tabs.
- Follow me (2.58.0): app-wide `tracking/FollowMode` (`on` = runtime `Prefs.followBoost`; `set(context, on, startRecording)` restarts the service and redraws the widget). On = service records every `FOLLOW_SEC` 1 s with GPS, app open or not, until turned off; off → `FollowMode.autoRecording()` (Prefs.setAutoInterval(true) if not auto; user's request 2.58.1); arriving at a saved place from outside (`fixOutsidePlaces`, so not the first fix after starting there) also ends follow me and switches to auto; stopping recording ends it; MapScreen's `following` mirrors it both ways. Widget (2.58.0; 2.55.0's mini heatmap and 2.56.0's trip distance dropped at the user's request, design picked from mockups): `widget/FollowWidget` (classic AppWidgetProvider + RemoteViews, no Glance; `widget_follow.xml`, `xml/widget_follow_info.xml`, 2×1, min 110×40 dp). Left (11/17 sp): `status()` ("Following you" / "Recording · Auto" / "Recording at <place>" / "Recording" over "every <liveIntervalSec>", or "Paused"), tap → `openIntent(PAGE_MAP)`. `watchStatus` (TickerApp) combines the prefs and forces a redraw when the text changes. Right: 68 dp toggle bitmap (glow in palette colour when on) → broadcast `TOGGLE_FOLLOW` to `onReceive` → `FollowMode.set(!on, startRecording = true)` + Toast (widget taps may start a foreground service from the background). Smoke test toggles it with `adb root` + am broadcast.
- `update/` (2.30.0): `Updater` (GitHub releases/latest → `Release`; newer = higher SemVer, or same version with a
  different `<!-- build: sha -->` marker in the notes vs `BuildConfig.BUILD_COMMIT` from CI's GITHUB_SHA; downloads to
  cacheDir/updates (re-fetches release details first; 404/size change → retry 4× 30 s apart, because CI's --clobber
  re-upload briefly removes the asset), installs via PackageInstaller session with USER_ACTION_NOT_REQUIRED on 31+; `inForeground` set by
  MainActivity so auto installs wait until onStop), `InstallReceiver` (pending user action → start confirm intent or
  notify; 2.63.2: `State.Installing(release, file, since)` and `MainActivity.onResume` → `Updater.resumeMissedInstall()` (≥10 s old → `Ready`, re-offers the sheet) because a missed/ignored confirmation never calls back; UpdatesSection shows "Install again" while Installing), `UpdateWorker` (6 h periodic + on app open; Prefs `auto_update` (off by default since 2.37.0, forced off once via
  `auto_update_off_v1`: the user doesn't want auto downloads; the sheet offers Later / Download and install now), `update_wifi_only`), UI `UpdatesSection`
  (Settings › Updates; STABLE_FEATURES ignores patch bumps and rebuilds unless `check(manual = true)`), channel by
  `UpdateFrequency` BETA (newest of /releases incl. pre-releases) / STABLE / STABLE_FEATURES;
  `UpdateSheet` (ui/UpdateSheet.kt, 2.35.0: `SlideUpSheet` ModalBottomSheet with notes, Update now / Later, only when
  on the Map tab with no page open, once per session via `UpdatePrompt.offeredThisSession`, reset after 30 min away);
  `WhatsNewDialog` uses the same `SlideUpSheet` and also waits for the map screen. BootReceiver notifies "updated to X" on MY_PACKAGE_REPLACED. **Every notification's tap
  intent comes from `MainActivity.openIntent(context, page)`** (own request code + action per page: updates, changelog,
  questions, none) — PendingIntents that differ only in extras are the same one, which once made every notification
  open the changelog.
- Undo (2.36.0): `PointStore.snapshot(start, end)` / `restore(snap)` (points' trip/mode, trips, trip_paths, road_questions
  around an edit, widened to whole trips ±1 h); Timeline's `undoable(label, from, to) { change }` shows an Undo snackbar
  (`undoSnackbar`); road/level answers undo via `RoadSnapper.answer(q, -1)` / `answerLevel(area, ASK)`; `questionsReset`
  brings answered questions back. Map full screen: `MapChrome.fullscreen` (MapScreen.kt) also hides the nav bar;
  Prefs `show_location_dot`. Snackbars use `SwipeSnackbarHost` (ui/SwipeSnackbar.kt, swipe to dismiss).
- Track snapping (2.50.0): `roads/TrackSnapper` (Overpass `way[railway~rail|subway|light_rail|…]` or `way[route=ferry]` for the trip bbox ±0.01°, `out body;>;out skel qt;`; network by mode name: sea/ferry/boat/ship/water → FERRY (350 m), else RAIL (120 m); only for Kind.TRACK) + pure `roads/TrackNetwork` (graph of OSM ways densified to 40 m, grid index, samples every 150 m, bounded Dijkstra picking the candidate with least path + 3×offset so it keeps to one of parallel tracks; ≤30% samples may miss; unit-tested locally with kc). RoadSnapper uses it when `Valhalla.costing` is null (then `strays` check); Prefs `tracks_snapped_v1` cleared RECORDED paths of TRACK trips once (`PointStore.clearPaths`); Fix route uses it for TRACK modes. Timeline highlight (2.50.0): `highlight` paths drawn by `TripHighlight` (white on dark halo, green/red ends) for tapped rows/groups/sections and long-press picks; map tap or period change clears it.
- Learning from answers (2.71.0, user's request): pure `data/RouteSimilarity` (`nearShare(line, ref, radius)` = share of the line sampled every ~20 m (≤200) within radius; `learnedRoad(candidates, earlierChoices)`: newest earlier choice where one candidate has ≥0.85 within 20 m and no other ≥0.6; `learnedMode(trip, (mode, path))`: trips followed ≥0.9 within 50 m, one mode only, ≥2 of them; unit-tested locally). TripDetector vehicle branch `learnedMode`: `PointStore.tripsBetweenSamePlaces` (ends within ~300 m) filtered by `nearShare(trip, tripDisplayPath, 150 m) ≥ 0.7`, vote; else `labelledTripsNear` (needs_review = 0 AND (confidence < 0.5 OR mode != inferred_mode) = user-set, with a trip_paths poly crossing the bbox, ≤60) → learnedMode. RoadSnapper `learnedChoice` per stretch from `answeredRoadChoices` (≤400 newest answered, chosen poly touching the options' bbox) → `NewRoadQuestion.chosen` stored as answered, `rebuild` if any; returned count = unanswered only.
- RoadSnapper (2.41.1): `strays()` rejects matched shapes >250 m from the recorded line anywhere or >1.5× its length
  (+300 m) → STATUS_RECORDED; `recheckSnapped` ran once over existing paths with stricter limits (Prefs `snaps_rechecked_v1`). 2.86.3 (owner asked for 10 m, chose 50 m for walks only after hearing GPS is 5–20 m off): `strayLimit(mode)` = `WALK_STRAY_METERS` 50 m for Kind.FOOT, else 250 m; `recheckWalks` once (Prefs `walk_snaps_rechecked_v1`) over snapped FOOT trips whose poly == basePoly (answered questions skipped; Fix-route roads can't be told apart).
- `review/` (Insights data, Places, Health Connect steps), `profile/`, `timeline/`, `roads/` (Valhalla map
  matching + "which road?" questions).
- Flight and Ship (2.82.0, owner's request "Add them as default modes"): `TravelMode.Kind.AIR` ("Plane", choosable; Valhalla.costing null, TrackSnapper skips it, not `isVehicle`, `Carbon.FLIGHT_KG_PER_KM` 0.25); `TravelMode.seedAirAndSea()` once (Prefs `air_sea_modes_v1`, backed up): top-level Flight (AIR, #F06292) and Ship (TRACK, #00897B; "ship" → ferry network, 0.02 kg/km). `topLevel` (so `ordered`, pickers, map filter) sorts Kind.IDLE last. Older builds read an unknown kind as CAR. Recording them: see 2.83.0.
- Fast travel (2.83.0, owner: "fix the flight gap so flights record as a line also some trains go faster that 200"): `record()` keeps a leap >55 m/s when `TrackRules.isRealSpeed` (GPS's own speed is at least half of it, or the pace from the fix skipped just before, or of the last saved hop, is similar: the emulator's GPS always says 0), up to `MAX_TRAVEL_MPS` 350. `TrackRules.isBreakAt` (use it wherever the neighbours are known) breaks a lone fast hop with slow ones both sides; `isFastGap` joins silences of ≥50 km at 45–350 m/s up to 18 h (a flight without GPS); the date line always breaks. `isBreakOnGround` (explored km, km per city) leaves flights out. TripDetector: starts at the last filed dot before such a silence (`pointBefore`, `recomputeTrip`), waits up to 18 h for the landing, `decideFast` always asks, guessing Flight or a mode called Train. Heat tiles read long hops passing over them (`PointIndex.longHopOver`, `TrackData.index`, `forEachLongHop` over grids); `Smoothing` keeps a long hop's ends. `AutoInterval` 1 s above 55 m/s in every battery profile (owner: "dots get recorded every second automatically"; a fixed interval is left alone). Unit tests in `app/src/test`.
- Fast trip pop-up (2.83.0, mockup `docs/design/fast-trip-mockup.png` approved): pure `tracking/FastTripWatch` (5 km above 55 m/s = ASK; OVER after 3 min below 40 m/s for a flight, 6 min below 3 m/s otherwise, as trains slow down between stations) → `tracking/FastTrip` (question, `pick` = `Prefs.setCurrentMode(untilSlow = true)` + `PointStore.retagPending`, `undo`, notification on channel "fast_trip") → `ui/FastTripSheet`. `TravelMode.seedTrain()` once (Prefs `train_mode_v1`, backed up); railways are only matched for trips whose box is ≤150 km across (`TrackSnapper.MAX_RAIL_BOX_M`).
- Google Drive backup (2.88.0, leader's task on app-common 4ed2442, draft PR, owner decides the merge): app-common's `drive/`
  (`DriveBackup` says where: OLD = Firestore, DRIVE, NOWHERE = new and Drive not allowed, UNKNOWN). `cloud/DriveAccess` (copied from
  Waypoint: AuthorizationClient, scope drive.appdata, play-services-auth 21.4.0). `cloud/DriveHistory`: gzipped JSON per month
  `history-yyyy-MM[.N].json.gz` (parts ≤4.5 MB gz and ≤24 MB raw) + `extra.json.gz` (modes, settings, levels), holding the same
  documents as Firestore (`BackupDoc` id → map; NaN heights as null, `decode` is positional); a day's docs never split between parts; reading is per day (the
  newest file holding the day wins); writes put new files first, then delete the month's old ones; unknown names (e.g. `moved`) left
  alone. `DriveHistory.write(source: BackupSource, base, careful, ownsSettings, clear)` (leader's review, several phones per account):
  reads each changed month, keeps other days, replaces changed ones (empty ones leave); dirty marks unmarked before reading, put back on
  failure; `careful` (phone not yet `Prefs.driveMerged(uid)`) keeps Drive's day when it has dots this phone never had
  (`PointStore.countUnknownTimes`); `mergeExtra`: levels united, settings/modes only if `Prefs.driveSettingsOwned(uid)` (decided at first
  write: lastBackup > 0 or none in the backup; true after Restore…). Nothing is merged onto the phone except by Restore…. A careful
  phone offers `allDays()` (lastBackup isn't per account: after "Delete the backup", "Allow again" or another account every day must go);
  only days in `changed` are unmarked. `move` = `DriveHistory.moveBase` (Firestore SERVER docs win; Drive's only for days Firestore lacks:
  Drive without "moved" is a failed earlier move) written with changed days on top, `clear = false`, careful = !driveMerged (never set by the move);
  `check` reads back and compares dots per doc. `deleteOld` deletes users/{uid}/backup only. SyncWorker never retries a `DriveProblem`. Friends/routes/profile stay
  in Firestore (DrivePart `shared`). Debug `DrivePreviewActivity` + settings-suite shots `11-drive-*`; `DriveHistoryTest` (in-memory folder).
  MainActivity calls plain `enableEdgeToEdge()` once (AppTheme sets the status icons now). Automatic switch (app-common b14ff1d, owner
  in Waypoint's chat): `Account.signIn` → `drive.signedIn(uid)`; `AskDriveAtStart` (BackupScreen.kt, at MainActivity's root) =
  `AskDriveAfterSignIn` whose yes runs `drive.afterAllowed { Backup.move() }`; a backup to Firestore ends with `mayMoveQuietly()` → `move`;
  SyncWorker then `awaitMove()`.
- Heat at every zoom (2.87.1, owner's video "Low res zoom out and inconsistent"): `HeatRenderer.ROUTE_POINT_LIMIT` 300k → 20M, so
  routes are drawn at every zoom (the grid, which counts dots not trips, made zoomed-out roads glow thick and bright); `OwnTracks`
  thins each route to ~⅓ tile pixel before smoothing when the query box is > `THIN_ABOVE_DEG` 0.1°; the overlay picks tile zoom
  `floor(camera + 1.5)` (rounded) instead of `floor(camera + 1)`, so tiles are drawn at 0.7–1.4× instead of 1–2×.
- Heat tile speed (2.81.3, user's videos: "Taking too long to load"): `data/PointIndex` keeps every dot in memory (time, lat, lon, interval, trip, mode arrays + snapped trip ids), read once in 20k time-keyed pages (`PointStore.readIndexPage`; one big cursor re-runs and re-sorts its query on every 2 MB window refill); `PointStore.insert` bumps only `changes` (append: read dots after the last held, verified by `pointCount`), every other change bumps `edits` too (full reload). `OwnTracks` and `FogTiles` scan it instead of per-tile SQL (snapped polys still from SQL). `TileLayerRenderer.refresh` no longer clears `pending` or drops results from an older generation (a tile slower than the 15 s refresh never appeared zoomed out); one render per tile in flight, stale results shown until the fresh one lands.
- Shipping lanes (2.84.0, owner: "trace shipping routes too if possible when selected a trip as Ship"): boat trips (`TravelMode.isBoat`) that don't fit a ferry route keep their dots, and hops ≥20 km follow the lanes in `assets/sea_lanes.bin` (`roads/SeaLanes`, pure, `SeaLanesTest`; Eurostat searoute 20 km network, EUPL-1.2, packed by `tools/make_sea_lanes.js`; OSM has too few shipping lanes to route on). Within 60 km of the lanes, detour ≤2.5×. Hours without signal still split a voyage into trips: join them on the Timeline. Ferry routes are only fetched for boxes ≤600 km.
- App icon (2.81.2, the owner's picture: the old icon's three routes + white dot over a dark street map; "whole picture" crop picked from a mockup): `mipmap-anydpi-v26/ic_launcher.xml` = background `drawable-nodpi/ic_launcher_art.webp` (432 px, the whole picture; launchers show its middle 2/3), transparent foreground; app-common `assets/apps/icons/location-ticker.png` = that middle 2/3 at 256 px. History: vector routes-on-grey until 2.79.0, a glowing-routes picture in 2.79.0 (reverted in 2.81.1). Keep this one unless asked.
- Assets: `res/drawable-nodpi/layer_{default,terrain}[_dark].webp` generated by
  `tools/make_layer_previews.py` (run `python3 -I tools/make_layer_previews.py app/src/main/res/drawable-nodpi`).
- Signing: dev keystore `app/signing/dev.keystore` (pkcs12, alias dev, password locationticker), used for
  debug and release; SHA-1 C0:4A:B5:37:63:46:61:4D:C9:2B:79:37:0B:0A:7F:E2:90:52:38:A2.

## Gotchas learned the hard way

- `TileSet.encoding` is a Kotlin property (`encoding = "terrarium"`), not `setEncoding(...)`.
- `AnimatedVisibility` inside a `Box` that sits inside a `Column` resolves to the ColumnScope overload and
  fails to compile; keep it a direct child of the Column/Row or outside such scopes.
- `Tip` (tooltip wrapper) must put layout modifiers (align/padding) on an outer `Box`; otherwise Box
  alignment is lost (this sent the compass to the left once).
- Map views (SurfaceView) can't be faded: no Crossfade between tabs with maps.
- Material3 Expressive APIs weren't verifiable offline; the "Material expressive" toggle is built from
  stable APIs.
- Early `return@Column` in composable lambdas: avoid; use if/else.
- Firestore lists can't contain null (use NaN sentinels).

## User preferences and style

- The user tests on Pixel 9 Pro XL, S22 Ultra, Pixel 7, sends screenshots/videos, and iterates quickly on
  UI polish. Follow Google/Material guidance (Material 3, predictive back, source-origin popups, collapsing
  large titles). Prefers OSM, low friction, no API keys.
- Keep: blue location marker, compass always visible (under the profile button, below open chips), filter
  chips hidden behind the filter button, Review named **Insights**, **Google Material icons, not emoji** (since 2.29.0; the one exception the user asked for: JoyPixels
  flags/globes in the profile's country/city/continent lists and the 🇨🇦 on About, plus the 🌴 in the VC🌴 map theme's name, `JoyEmoji` in ui/JoyEmoji.kt;
  `MaterialIcon(R.drawable.ic_*)` in ui/MaterialIcon.kt; add icons as vector drawables generated from the npm package
  `@material-design-icons/svg` **Round** SVGs (filled, rounded corners: every app since 2.73.0, the user's pick from 6 styles, 2026-12-13) with app-common's `tools/make_icons.py` (every `ic_*` lives in app-common now); place icons regenerate from the source name in each file's header; Compose `Icons.Rounded`/`Icons.AutoMirrored.Rounded` only — material-icons-extended isn't used, it would bloat the unminified APK),
  neutral near-white accent in the default dark theme (no orange in the UI) but **map elements are never
  Material-themed**: 3D ribbon `#FF7A1A`, preview lines/rings/edit dots use `MapAccent` (Theme.kt), graphs use `ChartColors` (Theme.kt, bright like the mode bars), text a size up
  from Material defaults with no letter spacing (`baseTypography` in Theme.kt, user compares with Gmail/Claude apps), units setting respected everywhere (`Units`), long-press tooltips on icon buttons.
- **Every AlertDialog is wide**: `properties = DialogProperties(usePlatformDefaultWidth = false)` +
  `modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)` (the user asked for all pop-ups wider, 2026-10-22);
  bigger choices use `SlideUpSheet` instead.
- When something can't be done exactly (e.g. no system dialog for revoking permissions), do the closest
  sensible thing and say so plainly in the reply.

## M3 Expressive (user, 2026-12-15: "All UI, UX and animations follow M3 Expressive", in every app)

- Motion: app-common's `spatialSpring()` (moves, sizes), `fastSpatialSpring()` (small parts, corners) and
  `effectsSpring()` (colour, fades); no `tween`. Single choices: app-common's `ConnectedButtonGroup`, never
  segmented buttons. material3 1.4.0 has no public expressive components, so build missing ones in app-common on the
  M3 Expressive specs. Waypoint did it first (1.11.0); haptic strengths were raised a step in app-common the same day.
- **2.77.0 (owner, 2026-12-22, mockup approved in Waypoint `docs/design/dock-everywhere-mockup.png`)**: app-common's
  `AppDock` (Map · Timeline · Settings; home always left, Settings always right, the rest is this app's), in MainActivity's bottomBar in
  place of the Material NavigationBar (Settings pushes Page.SETTINGS; the profile menu keeps its Settings row). What's new is app-common's short `WhatsNewSheet` (`changelog/`, this app's
  own `data/Changelog.kt` removed). Winter theme: `ProvideSnow` in the theme, `Snowfall()` over the app,
  `winterTile()` in Settings → Look and feel (app-common's `lookTiles`).
- **2.80.0, the settings tree (user, 2026-12-23: "Build the settings tree as you suggested, have the same sequence, settings
  names and icons")**: app-common's `SettingsTree`, mockups there in `docs/design/settings-tree-1.png` and `-2.png`. The
  "One list" choice, `SettingsPage`, `SettingsNav` and `Page.SETTINGS` are gone; Settings is a dock tab
  (`TAB_SETTINGS`), its sections are `Page`s, and the Account page lost its Settings and About rows. New settings go
  inside a section's page, never on the first one. NEW_IN keys follow the tree ("settings/recording/places").
- **2.81.0 (user, 2026-12-23)**: no Vibration switch in Look and feel any more ("Remove the vibration buttons"); the buzzing stays and
  follows the phone's touch feedback. The account's page and Backup are app-common's `AccountPage` and `BackupPage`
  (`settings/BackupParts.kt`), mockup there in `docs/design/account-and-backup.png`: change their look there, for every app.
  `ui/BackupScreen.kt` has the page and the restore preview; `cloud/StorageUsage` measures.
- **2.85.0 (user, 2026-12-28)**: app-common's snow that piles up, slides, falls and turns with the phone; `UpdateNotes` for an update's
  notes (`notesText` is gone); its haptics by Google's guides (its docs/HAPTICS.md: read it before adding a control). Gaps
  filled here: every slider (`slid`/`slidRange`), the colour picker (`rememberNotches`), the handle that moves dots (GRAB/DROP), `RangeSteppers` (STEP), battery profiles, update frequency and a few outcomes.
