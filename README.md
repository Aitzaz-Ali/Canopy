<p align="center">
  <img src="docs/banner.svg" alt="Canopy: your status bar, notification shade and quick settings, your way" width="100%">
</p>

<p align="center">
  <a href="https://github.com/Aitzaz-Ali/Canopy/releases/latest"><img src="https://img.shields.io/github/v/release/Aitzaz-Ali/Canopy?label=release&color=1F4E5F" alt="Latest release"></a>
  <img src="https://img.shields.io/badge/Android-12%2B-1F4E5F" alt="Android 12 or newer">
  <img src="https://img.shields.io/badge/root-not%20needed-1F4E5F" alt="No root needed">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-1F4E5F" alt="GPL-3.0 license"></a>
</p>

<h3 align="center">You pull down your notification shade all day.<br>It should look and work the way you want.</h3>

<p align="center">
Canopy replaces your phone's status bar, notification shade and quick settings with ones you control.<br>
No root, no new launcher and no custom ROM. Turn it off and your phone's own bar comes back.
</p>

<p align="center">
  <a href="https://github.com/Aitzaz-Ali/Canopy/releases/latest/download/canopy.apk"><b>⬇ Download Canopy</b></a>
  &nbsp;·&nbsp; <a href="#get-started">Get started</a>
  &nbsp;·&nbsp; <a href="#questions">Questions</a>
</p>

---

## Why Canopy

| You want | Canopy gives you |
| --- | --- |
| **A different look without changing phones** | Six styles: Pixel, Material You, One UI, Minimal, Nothing and Cyberpunk |
| **The tiles you use, where you want them** | 12 tiles you can reorder, resize or hide |
| **Fewer trips to Settings** | Press and hold a tile to pick a Wi-Fi network, switch Bluetooth device or set volumes |
| **Quieter notifications** | Groups, snooze, a separate silent section and whole categories you can hide |
| **Your notifications kept private** | No internet permission, so Canopy can't send them anywhere itself |

## What you can do

**Make it yours.** Choose a style, then change the accent color, tile shapes, background, borders and card size. A live preview shows each change before you leave the page.

**Pull it your way.** The shade follows your finger and opens as a floating popup with your app still visible around it. Prefer it full screen? That's one setting.

**Deal with notifications on the spot.** Reply inline, snooze for 15 minutes to 8 hours, or swipe away a whole group. Timers and progress update live.

**Skip the settings maze.** Hold Wi-Fi or Mobile data for nearby networks, Bluetooth for paired devices, Sound for volumes, and Flashlight for brightness on phones that support it.

## Get started

You need Android 12 or newer and the free [Shizuku](https://shizuku.rikka.app/) app, which lets Canopy do this without root.

1. **Start Shizuku.** Install it and follow its steps. On most phones you can do this without a computer.
2. **Install Canopy.** [Download `canopy.apk`](https://github.com/Aitzaz-Ali/Canopy/releases/latest/download/canopy.apk) on your phone and open it.
3. **Follow the setup.** Canopy walks you through access and picking a style.

> [!NOTE]
> Shizuku has to be started again after every restart. Until then you see your phone's own status bar.

## Questions

<details>
<summary><b>Will it work on my phone?</b></summary>
<br>

Canopy is new. So far it has only been tested on a Galaxy Note20 Ultra with Android 13 (One UI 5.1), so other phones may behave differently. If yours refuses to hide its own status bar, Canopy stays off. Please [open an issue](https://github.com/Aitzaz-Ali/Canopy/issues) with your phone model and Android version, whether it works or not.
</details>

<details>
<summary><b>How do I go back?</b></summary>
<br>

Open Canopy and turn off **Use Canopy**. Your phone's own status bar and shade return. You can then uninstall the app.
</details>

<details>
<summary><b>Why does it need so much access?</b></summary>
<br>

Replacing the status bar means doing the jobs it does. Most of this is turned on through Shizuku during setup:

| Access | Used for |
| --- | --- |
| Accessibility service | Drawing over the status bar, opening the power menu, and taking screenshots on the phone to blur the background and match icon colors |
| Notification access | Showing and managing notifications |
| Sensitive notifications | Showing the text of notifications Android would otherwise hide, on versions that do this |
| Installed apps list | App names and icons, and choosing a category for each app |
| Do Not Disturb | The Do Not Disturb tile |
| Modify system settings | Brightness and rotation |
| Phone state | Mobile signal and network type |

Canopy has no internet permission, and all of its code is here for you to check.
</details>

<details>
<summary><b>What happens on the lock screen, or if Shizuku stops?</b></summary>
<br>

Your phone's own status bar takes over in both cases, so you're never left without one.
</details>

<details>
<summary><b>Is it on Google Play?</b></summary>
<br>

No. You can download it from the [releases page](https://github.com/Aitzaz-Ali/Canopy/releases) or build it yourself. The released APK is a debug build.
</details>

## Help Canopy grow

- **Tried it?** [Tell us how it runs on your phone](https://github.com/Aitzaz-Ali/Canopy/issues). Reports from other models help most right now.
- **Like it?** Star the repo so other people can find it.
- **Write Kotlin?** Pull requests are welcome.

<details>
<summary><b>Build it yourself</b></summary>
<br>

You need JDK 17 or newer and Android SDK 36. Open the folder in Android Studio and press Run, or set `ANDROID_HOME` to your SDK folder and run:

    ./gradlew :app:assembleDebug

On Windows use `.\gradlew.bat`. If it complains about long paths, add `-PbuildRoot=C:/tb` (any short folder). The APK ends up in `app/build/outputs/apk/debug/`, or under the `buildRoot` folder if you set one.

A build signed with a different key can't update an installed copy, so uninstall Canopy first.
</details>

## License

Canopy is free software under the [GNU General Public License v3.0](LICENSE). You can use, change and share it. If you share a changed version, you have to share its source under the same license.
