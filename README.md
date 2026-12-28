# Canopy

A custom status bar, notification shade and quick settings panel for Android 12 and newer. It replaces the system ones without root, using [Shizuku](https://shizuku.rikka.app/).

## Features

**Shade**
- Opens as a floating popup with your app visible around it, or full screen
- Follows your finger as you pull
- Hands back to the phone's own status bar on the lock screen and whenever Shizuku stops

**Quick settings**
- 12 tiles you can reorder, resize or hide
- Press and hold Wi-Fi or Mobile data for nearby networks, Bluetooth for paired devices, Sound for volumes, and Flashlight for brightness on phones that support it

**Notifications**
- Groups, a silent section and optional category tabs
- Inline replies, snooze, live timers and progress
- Hide whole categories, or choose a category for each app

**Looks**
- Six styles: Pixel, Material You, One UI, Minimal, Nothing and Cyberpunk
- Accent colors, tile shapes, backgrounds, borders and card sizes, with a live preview

**Privacy**
- The app has no internet permission, so it can't send your notifications anywhere itself

## Install

1. Install [Shizuku](https://shizuku.rikka.app/) and start it.
2. Download `canopy.apk` from the [latest release](https://github.com/Aitzaz-Ali/Canopy/releases/latest) to your phone and open it.
3. Open Canopy and follow the setup.

Shizuku has to be started again after every restart. Until then you see the phone's own status bar.

## Access it needs

Most of these are turned on through Shizuku during setup:

| Access | Used for |
| --- | --- |
| Accessibility service | Drawing over the status bar, opening the power menu, and taking screenshots on the phone to blur the background and match icon colors |
| Notification access | Showing and managing notifications |
| Sensitive notifications | Showing the text of notifications Android would otherwise hide, on versions that do this |
| Installed apps list | App names and icons, and choosing a category for each app |
| Do Not Disturb | The Do Not Disturb tile |
| Modify system settings | Brightness and rotation |
| Phone state | Mobile signal and network type |

## Status

Tested on one phone: a Galaxy Note20 Ultra with Android 13 (One UI 5.1). Other phones may behave differently. The released APK is a debug build.

## Build

You need JDK 17 or newer and Android SDK 36. Open the folder in Android Studio and press Run, or set `ANDROID_HOME` to your SDK folder and run:

    ./gradlew :app:assembleDebug

On Windows use `.\gradlew.bat`. If it complains about long paths, add `-PbuildRoot=C:/tb` (any short folder). The APK ends up in `app/build/outputs/apk/debug/`, or under the `buildRoot` folder if you set one.

A build signed with a different key can't update an installed copy, so uninstall Canopy first.
