<div align="center">

<img src="docs/icon.svg" width="112" alt="Luna's icon">

# Luna Launcher

**Your home screen, arranged exactly the way you want it.**

A customizable Android launcher in the spirit of the classic ones.<br>
No ads. No tracking. No internet permission.

[![Release](https://img.shields.io/github/v/release/yair-654/Luna-Launcher?label=release&color=4C5BA8)](https://github.com/yair-654/Luna-Launcher/releases/latest)
[![Android 9+](https://img.shields.io/badge/Android-9%2B-4C5BA8)](https://github.com/yair-654/Luna-Launcher/releases/latest)
[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-4C5BA8)](LICENSE)

### [Download Luna](https://github.com/yair-654/Luna-Launcher/releases/latest)

</div>

> [!NOTE]
> Luna is in beta. Keep your current launcher until you're happy with it.

## Coming from Nova?

Bring your Nova backup with you. Luna imports your pages, folders, widgets, hidden apps and many of your settings, right on
your phone.

## What you can do

**Put things where you want them.** Choose your own grid, and place icons and widgets halfway between its squares. Resize
widgets, let them overlap, and pick from 12 page effects.

**Keep folders tidy.** Folders open above the dock. A folder can look like a single app: tap it to open the app, swipe up to
see the rest. Any folder can be locked.

**Find anything.** The search forgives typos and the wrong keyboard language, and finds apps by their folder or by what they
do, like "browser". It also does math and converts units, all offline.

**Hide apps.** Hidden apps are gone from the drawer and the search. Open them with a gesture or a secret word, with your
fingerprint or PIN if you like.

**Make it yours.** Icon packs, icon shapes, your own name and icon for any app, 13 gestures on the home screen, and swipes on
every icon. The app drawer has tabs, folders and fast letters.

**Use it in English or Hebrew.**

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
