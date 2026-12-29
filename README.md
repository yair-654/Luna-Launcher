<div align="center">

<img src="docs/banner.svg" width="100%" alt="Luna: your home screen, arranged exactly the way you want it">

<br><br>

<img src="docs/icon.svg" width="72" alt="Luna's icon">

# Luna Launcher

**A free, open-source Nova Launcher alternative for Android.**<br>
Highly customizable: set up the grid, dock, app drawer, folders, icons and gestures your way.<br>
Bring your Nova backup, and keep it all private.

[![Release](https://img.shields.io/github/v/release/yair-654/Luna-Launcher?style=for-the-badge&label=release&color=4C5BA8)](https://github.com/yair-654/Luna-Launcher/releases/latest)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-4C5BA8?style=for-the-badge)](https://github.com/yair-654/Luna-Launcher/releases/latest)
[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-4C5BA8?style=for-the-badge)](LICENSE)

### [Download Luna](https://github.com/yair-654/Luna-Launcher/releases/latest)

For Android 9 and newer, in English and Hebrew.

</div>

<br>

<table>
<tr>
<td width="33%"><img src="docs/half.svg" alt="An icon placed halfway between two squares of the grid"></td>
<td width="33%"><img src="docs/cover.svg" alt="A folder that looks like a single app, and what is inside it"></td>
<td width="33%"><img src="docs/stack.svg" alt="Several widgets stacked in one place"></td>
</tr>
<tr>
<td valign="top"><b>Exactly where you want it</b><br>Your own grid, with icons and widgets halfway between its squares if you like.</td>
<td valign="top"><b>A folder in disguise</b><br>It looks like one app. Tap to open that app, swipe up for the rest.</td>
<td valign="top"><b>Widgets in a stack</b><br>Keep several in one place and swipe between them.</td>
</tr>
</table>

## Coming from Nova?

Bring your backup. Luna imports your pages, folders, widgets, hidden apps and many of your settings, right on your phone.

## Features

| Feature | What you get |
|---|---|
| **Search** | Forgives typos and the wrong keyboard language. Finds apps by their folder or by what they do, like "browser". Does math and converts units, all offline |
| **Hidden apps** | Gone from the drawer and the search. Open them with a gesture or a secret word, with your fingerprint or PIN if you like |
| **Gestures** | 13 on the home screen, and swipes on every icon. One can open a widget over the home screen |
| **Icons** | Icon packs, shapes, your own name and icon for any app, or one color for all of them that fits your wallpaper |
| **App drawer** | Folders, fast letters and tabs. Luna can suggest the tabs |
| **Pages** | 12 page effects, moving several icons at once, and pages that show only at the hours you choose |
| **Folders** | They open above the dock, and any of them can be locked |
| **Backups** | Save your setup to a file, or let Luna save one every week to a folder you choose |

And much more: Luna's settings have dozens of small options, and a search to find the one you want.

## How to install and update

1. On your phone, open the [latest release](https://github.com/yair-654/Luna-Launcher/releases/latest) and tap
   **Luna-Launcher.apk** under "Assets".
2. Open the downloaded file. If Android asks, allow your browser or files app to install apps.
3. Open Luna. It helps you set things up and make it your home screen.

**To update,** install the new version over the one you have. Your home screen and settings stay. Luna has no internet
access, so it can't tell you when there is a new version.

## Privacy

Luna has no internet permission, so Android itself keeps it offline. This is what it does ask for:

| Permission | Why |
|---|---|
| See all installed apps | A launcher shows your apps |
| Open the notification shade | The "Notifications" and "Quick settings" gestures |
| Ask to uninstall apps | "Uninstall" in an app's menu. Android always asks you first |
| Fingerprint or phone lock | Hidden apps and locked folders |
| See the private space | On Android 15 and newer, its apps get their own tab while it's unlocked |
| Notification access (optional) | Notification dots. Luna only counts notifications |
| Accessibility (optional) | Gestures that lock the screen, show recent apps or open the power menu. It can't read your screen |

## Found a problem?

[Open an issue](https://github.com/yair-654/Luna-Launcher/issues/new) and tell me what you did and what happened. Adding the
log helps a lot: in Luna, go to **Settings, About, View the log**.

The log stays on your phone unless you share it. It's meant to leave out app names and anything you type, but read it before
you post it.

## Building

You need JDK 17 or newer, Gradle 8.14 and the Android SDK (platform 36):

```
gradle :app:assembleRelease
```

This makes an unsigned APK. The tests run on a phone or an emulator, and **they clear Luna's data there**:

```
gradle :app:connectedDebugAndroidTest
```

## License and credits

Copyright (C) 2026 yair-654. Luna is free software under the [GNU General Public License, version 3](LICENSE), and comes
with no warranty.

It uses [Rubik](https://github.com/googlefonts/rubik) (SIL Open Font License),
[Material Symbols](https://github.com/google/material-design-icons), [EvalEx](https://github.com/ezylang/EvalEx), AndroidX and
Kotlin (Apache License 2.0), and unit data from [Unicode CLDR](https://github.com/unicode-org/cldr) (Unicode License v3). The
license texts are in the app, under Settings, About. What is known of Nova's backup format comes partly from the notes of the
open source Vulcan Launcher (MIT).
