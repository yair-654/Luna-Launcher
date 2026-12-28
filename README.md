# Luna Launcher

A customizable Android launcher in the spirit of the classic ones. No ads, no tracking and no internet permission.

**This is a beta.** Keep your current launcher until you're happy with this one.

Download it from [Releases](https://github.com/yair-654/luna-launcher/releases). It needs Android 9 or newer.

## What it does

- **Home screen:** 2 to 12 columns, 2 to 14 rows, half-cell placement, up to 30 pages, 12 page effects, resizable widgets
  that can lie over each other, round widget corners, an optional search bar.
- **Dock:** 1 to 12 icons across, up to 5 pages, its own icon size, spacing and background.
- **App drawer:** scrolling, pages or a list, tabs, folders, letters at the side, and search with recent and new apps.
- **Search:** finds apps by name (yours or theirs, in Hebrew or English), with typos or the wrong keyboard language, by the
  folder they are in, and by what they can do ("browser"). It also does math, converts units offline, and can open a web
  search in your browser with the search engine you choose.
- **Folders:** small, and they open above the dock. A folder can look like a single app (tap for the app, swipe up for the
  folder), and any folder can be locked.
- **Hidden apps:** gone from the drawer, search and every list, and still allowed on the home screen.
- **Gestures:** 13 on the home screen, over apps too, and a swipe up and down of its own for every icon.
- **Icons:** icon packs, installed or from a file, shapes, and your own icon and name for any app.
- **Languages:** English and Hebrew.
- **Private space:** Android 15's private space has its own tab in the drawer, once this is the home app.
- **Backups:** its own format, and Nova Launcher backups can be imported and undone. Including Luna in the phone's own
  backup is optional and off by default.

## Permissions

| Permission | Why |
|---|---|
| See all installed apps | A launcher shows your apps |
| Open the notification shade | The "Notifications" and "Quick settings" gestures |
| Ask to uninstall apps | "Uninstall" in an app's menu. Android always asks you |
| Fingerprint or phone lock | Hidden apps and locked folders |
| See the private space | Android 15 and newer: its apps, only while it is unlocked |
| Notification access (optional) | Dots. Notifications are only counted |
| Accessibility (optional) | The gestures that lock the screen, show recent apps or open the power menu. It can't read your screen |

## Reporting a problem

Settings, About, View the log. The log is a file on your phone with errors and crashes, your Android version, your phone
model and which settings you changed. It isn't sent anywhere, and it tries to leave out app names and anything you typed.
Read it before you share it, then add it to your issue along with what you did and what happened.

You can turn the log off on the same page.

## The code

About 16,500 lines of Kotlin in `app/src/main/java/io/github/yair654/launcher`. Two libraries: Android's RecyclerView, and
EvalEx, which works out sums.

| File | What is in it |
|---|---|
| `Grid.kt` | Where things can sit, and what moves out of the way |
| `Store.kt`, `Prefs.kt`, `Backup.kt`, `PhoneBackup.kt` | What is saved: the layout, the settings, backups |
| `Apps.kt`, `Icons.kt`, `IconPacks.kt`, `Dots.kt` | The apps, their icons, icon packs, notification dots |
| `Search.kt`, `Results.kt` | Finding apps, and how what was found is shown |
| `Abilities.kt` | What apps tell Android they can do, for the search |
| `HomeActivity.kt`, `HomeView.kt` | The home screen, and every touch on it |
| `Drag.kt`, `Page.kt`, `Pager.kt`, `Motion.kt` | Carrying things, pages, movement |
| `Answers.kt` | Sums and units in the search. `tools/units.py` makes its table, `assets/units.txt`, from Unicode's data |
| `Drawer.kt`, `FolderPanel.kt`, `ItemMenu.kt`, `Edits.kt`, `Widgets.kt` | What opens over the home screen |
| `SettingsActivity.kt`, `Preview.kt`, `Ui.kt`, `Pickers.kt` | Settings and how the launcher's own screens look |
| `NovaImport.kt`, `FirstRun.kt` | Bringing in a Nova backup |
| `Log.kt` | The log for bug reports |
| `Words.kt` | The language. All texts are in `res/values/strings.xml`, and in Hebrew in `res/values-iw/strings.xml` |

## Building

`gradle :app:assembleRelease` with JDK 17 or newer and the Android SDK (platform 36). Tests run on a phone or an
emulator and clear the launcher's data there: `gradle :app:connectedDebugAndroidTest`.

That gives an unsigned APK. Releases are built and signed on GitHub by `.github/workflows/release.yml` when a tag starting
with `v` is pushed. It needs two repository secrets: `KEYSTORE_BASE64`, a PKCS12 keystore with a key named `luna`, and
`KEYSTORE_PASSWORD`.

## License

Copyright (C) 2026 yair-654

Luna is free software under the [GNU General Public License, version 3](LICENSE). It comes with no warranty.

## Credits

The licenses are in `app/src/main/assets/licenses`, and in the app under Settings, About.

Rubik, by Hubert and Fischer, Meir Sadan and Cyreal, under the SIL Open Font License (`licenses/rubik.txt`).
Material Symbols, by Google, under the Apache License 2.0 (`licenses/apache.txt`).
EvalEx, by Udo Klimaschewski and contributors, AndroidX and Kotlin, all under the Apache License 2.0.
Units from the Unicode CLDR, under the Unicode License v3 (`licenses/unicode.txt`).
What is known of Nova's backup format comes partly from the notes of the open Vulcan Launcher (MIT).
Not affiliated with Nova Launcher.
