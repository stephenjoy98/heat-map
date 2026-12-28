# How Location Ticker fits together

A single Android module (`app`), package `io.github.stephenjoy98.heatmap`, in Kotlin with Jetpack Compose and
Material 3. No dependency injection, no navigation library: two tabs, a page stack, singletons (`object`s) holding
state as `StateFlow`s, one SQLite database and one SharedPreferences file. Maps are MapLibre on OpenStreetMap data
(Google Maps was removed in 2.15.0). Firebase (backup, friends, AI write-ups) is optional and only compiled in when
`app/google-services.json` exists.

```
app/src/main/java/io/github/stephenjoy98/heatmap/
├── TickerApp.kt         Application: prefs, stores, background jobs, widget status
├── tracking/            Recording: LocationTickerService (foreground), AutoInterval, ActivityTracker,
│                        TripDetector, PlaceFences (geofences), FollowMode, BootReceiver
├── data/                PointStore (SQLite), Prefs, TravelMode, SavedPlaces, PowerProfile, Geoid, HeightGrid,
│                        Route3d, RouteBundle, RouteSimilarity, ExploredDistance, Carbon, Units, GpxExporter, …
├── map/                 Heat tiles (HeatRenderer, TileProviders, TrackSources, Smoothing), MapLibre styles
│                        (VectorMapSupport), 3D route loading (Route3dTracks)
├── roads/               Road matching (Valhalla, RoadSnapper + "which road?" questions), rail and ferry
│                        matching (TrackSnapper, TrackNetwork on OSM data from Overpass)
├── timeline/            Timeline data and tiles
├── profile/, review/    Profile stats; Insights (AI write-ups, places, Health Connect steps)
├── cloud/               Firebase: Account, Backup, SyncWorker, Friends, StorageUsage, FirebaseGate
├── widget/              FollowWidget (home-screen toggle, RemoteViews)
├── update/              Self-update from GitHub releases
└── ui/                  Screens and map UI; Theme.kt keeps heat-map's own colours and feeds AppTheme

app-common/              Git submodule (https://github.com/stephenjoy98/app-common), Gradle module :common:
                         theme, settings tiles, About parts, apps list, every ic_* icon, shared by all the apps
```

## Tabs and pages

`ui/MainActivity.kt` draws three tabs, **Map** (`MapScreen`), **Timeline** (`TimelineScreen`) and
**Settings** (`SettingsScreen`). Everything else is a
page on top: `enum class Page` in `ui/Navigation.kt` (Account, Profile, Friends, Backup, About, Changelog,
Review = Insights, Compare, Friend, Features, and the pages inside Settings), shown by `PageHost` with predictive back and popups that grow from
the button that opened them. Back pops a page, then returns to the Map tab, then asks before leaving. To add a page:
add an enum value, draw it in `PageHost`'s `when`, and open it from a button. Notifications open the app through
`MainActivity.openIntent(context, page)`, which gives each target its own action and request code (PendingIntents
that differ only in extras are the same one).

Settings is app-common's `SettingsTree` (2.80.0): one short list, whose order is the same in every app. Each section is a
`Page` of its own, drawn in `ui/SettingsScreen.kt` with `SettingsFrame`: `LookScreen`, `RecordingScreen` (then
`PlacesScreen`, `BatteryScreen`), `MapSettingsScreen` (then `ModesScreen`), `InsightSettingsScreen`, `PermissionsScreen`,
`UpdatesScreen`. Rows are app-common's `SettingRow`; the longer parts are a `Section` is a `Section` → app-common's `TiledCard`, with `ItemDivider()` = `TileGap()`.

## Shared code (app-common) and heat-map's own colours

The theme (`AppTheme`, `LocalExpressive`, `spatialSpring`), settings tiles, About parts, the apps list,
`SwipeSnackbarHost` and every `ic_*` icon come from app-common (`android.nonTransitiveRClass=false` merges its icons
into this app's `R`). heat-map passes its own **orange light scheme** to `AppTheme`, and keeps `HeatOrange`,
`MapAccent`, `ChartColors`, `RecordRed` and `FriendBlue` in `ui/Theme.kt`: map elements and charts never follow the
Material theme.

Haptics come from app-common's `haptics` package: buttons use `onClick = tapped { … }` (TAP, or `tapped(Haptic.SELECT)`
for chips, segmented buttons and radio rows, `tapped(Haptic.WARNING)` for what opens a destructive question,
`tapped(Haptic.REJECT)` for its Delete), long-presses `tapped(Haptic.LONG_PRESS)`, switches `switched { … }`, and
outcomes call `Haptics.play(Haptic.CONFIRM | REJECT | ON | OFF | DONE)` (backup, restore, export, friend added,
follow me on/off, Recalculate everything done). There's no switch: it follows the phone's touch feedback setting. Every slider's `onValueChange` is `slid(…)` or
`slidRange(…)` (notches, at most 20), and progress indicators for work (update download, Recalculate 3D routes, route
snapping, Insights questions) sit beside `ProgressHaptics(fraction)` or `IndeterminateHaptics()`; app-common's
docs/HAPTICS.md says which kind when. Update notes are app-common's `UpdateNotes`, the Permissions page its
`PermissionsGroup` (each `PermissionItem` key is stored by `PermissionMemory`, so keep the keys).

## Recording a dot

1. `LocationTickerService` (foreground, fused location) asks for fixes at an interval: fixed (15 s … 1 day) or
   automatic (`AutoInterval`: vehicle 1 s, cycle 2 s, walk 3 s, unknown 5 s, still 15 s, long still 60 s), shaped by
   the battery profile (`PowerProfile`), saved places (`SavedPlaces`, `PlaceFences`) and Follow me (`FollowMode`,
   every second with GPS).
2. Fixes worse than the accuracy limit and GPS jumps are dropped (a leap is kept when GPS's own speed or the next fix
   confirms it: `TrackRules.isRealSpeed`, for flights and fast trains); altitude is stored above sea level (`Geoid`).
3. `PointStore` saves the dot (with the current travel mode, if one was picked); `TripDetector` groups dots into
   trips and stays and guesses the mode (learning from earlier answers, `RouteSimilarity`). `TrackRules` decides which
   dots are one route, including across a flight without GPS; its tests are in `app/src/test`.
   Going faster than any drive, `FastTripWatch` notices and `FastTrip` asks what kind of trip it is: `ui/FastTripSheet`
   over the map, or a notification while the app is closed.
4. `RoadSnapper` (work `snap-roads`) matches trips to roads with Valhalla, or to rails/ferries with `TrackSnapper`
   (boats off the ferry routes: gaps along the bundled shipping lanes, `SeaLanes`),
   storing the drawn path in `trip_paths` and asking "which road?" in the Timeline's Questions tab when unsure.

## Drawing the map

`ui/AppMap.kt` hosts MapLibre (OpenFreeMap style, recoloured for dark, Terrarium hillshade, 3D buildings).
Heat is drawn on the phone in tiles (`TileOverlayView` + `HeatRenderer`: Fire, Ice or Fog), over the map with a
4-point matrix so it follows tilt. 3D routes (`Route3d`, `RouteBundle`, `Route3dTracks`) raise matched trips by
their height. `MapCamera` carries camera commands and state between Compose and the map.

Tiles read your dots from `data/PointIndex`, an in-memory copy of every dot (read once in time-keyed pages, then
only new dots; any edit reloads it), never from SQLite per tile: zoomed out, a tile covers most of the history.
`TileLayerRenderer` keeps one render per tile in flight and keeps showing older tiles until fresh ones land.

## Adding a feature

1. Code it (mockup approved first for UI).
2. Add a line to `FEATURES` in `ui/AboutScreen.kt`, a CHANGELOG entry with a version bump, README, and bump
   `Attention.NEW_IN` for the section that changed (its "New" marker).
3. A new setting goes on the page of its section, never on the first page; user-facing pref keys also go in `Prefs.BACKED_UP_KEYS`.
4. Add smoke-test taps in `tools/emulator-smoke.sh`.

## Storage

- SQLite `points.db` (`data/PointStore`, schema v10): points (with altitude, mode, trip), trips, trip_paths,
  road_questions, height_levels, deleted_points (soft delete), places, friend_routes, explored cells, battery log,
  satellite use.
- SharedPreferences `ticker`: settings, travel modes, saved places, runtime flags.
- Firestore (only when signed in, Backup on): per-day docs of dots, trips, deleted dots and satellite counts, plus
  `modes`, `levels` and `settings`; shared routes for friends (mode, line and distance only). See `cloud/Backup.kt`.

## Background jobs

- Foreground service `LocationTickerService` while recording; `BootReceiver` restarts it after a reboot.
- WorkManager: `sync` (backup every 6/12/24/168 h) and `sync-now` on app open; `snap-roads`; `update-check` (every
  6 h) and `update-check-now`.

## Tests and checks

- Pure logic (`Changelog`, `ExploredDistance`, `Route3d`, `RouteBundle`, `TrackNetwork`, `RouteSimilarity`) was
  tested with the Kotlin compiler outside Gradle (see CLAUDE.md); there is no Gradle unit-test source set yet.
- `./gradlew assembleDebug` locally; CI builds debug + release and runs an emulator smoke test
  (`tools/emulator-smoke.sh`: fake GPS points, taps through the tabs, pages, settings and the widget) whose
  screenshots and video go to the `ci-screenshots` branch.

## Dock, What's new and winter (2.77.0)

The first page and Settings share app-common's `AppDock` (home tab on the left, Settings on the right, as in every
app), drawn by `MainActivity` as the tabs' bottom bar. What's new after
an update is app-common's short `WhatsNewSheet`, reading the bundled CHANGELOG.md with app-common's `Changelog`.
The winter theme is app-common's `winter` package: `ProvideSnow` in the theme, `Snowfall()` over the app and
`winterTile()` in Settings → Look and feel.
