# Contributing

Thanks for helping. A few house rules keep Location Ticker consistent with the owner's other apps.

- **Design first.** For a new or changed screen, open an issue with a sketch or mockup before writing code.
- **Shared look lives in app-common.** The theme, settings tiles, About page parts, apps list and every icon come
  from the [app-common](https://github.com/stephenjoy98/app-common) submodule. Change them there, never by copying
  them into this app.
- **Material 3, Material icons.** No emoji in the interface. Icons are the Round set (filled, rounded corners) of
  `@material-design-icons/svg`, added to app-common with its `tools/make_icons.py`. Settings rows are tiles
  (`SettingsGroup { tile { SettingRow(...) } }`); a new feature's tile is highlighted with a NEW badge until people
  have tried it. Icon buttons get a tooltip (`TipIconButton`), every dialog is wide (`WideAlertDialog`).
- **Private by default.** Your location history stays on the phone unless you sign in for Backup or share routes
  with friends, and the app says exactly what goes where.
- **Map colours are the map's own.** Heat ramps, route lines and charts never follow the Material theme
  (`MapAccent`, `ChartColors` in `ui/Theme.kt`); the light theme keeps its orange accent.
- **Versions.** The version lives only in `gradle.properties` (`appVersion`, SemVer). Every user-visible change
  bumps it and adds a `## [x.y.z]` entry to CHANGELOG.md, written for users; the build fails without one. Major =
  breaks existing data, backups or sharing, minor = features, patch = fixes. Keep README.md, the About page's `FEATURES`
  list and THIRD_PARTY_NOTICES.md in step.
- **Comments.** Explain why, and anything Android makes surprising. Public classes and functions get a KDoc line.
- **Checks.** `./gradlew assembleDebug` before a pull request. CI also runs an emulator smoke
  test; update `tools/emulator-smoke.sh` when you rename something it taps.

How the code is laid out: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

By contributing you agree that your work is licensed under GPL-3.0-or-later.
