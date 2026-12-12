<img src="docs/icon.png" alt="Bridge icon" width="88" align="right">

# Bridge

Bridge brings the apps on your Android phone to a car's factory head unit that supports **Baidu CarLife**. It opens a separate desktop on the head unit and sends touch input back to the phone. Your phone keeps its own home screen. USB and wireless connections are supported on compatible head units.

**Android 13 or later · Package `com.headswap.desk`**

[**Download the latest Bridge APK**](https://github.com/hp8crn9vmd-code/Bridge/releases/latest) · [Installation and activation](INSTALL.md) · [Release notes](docs/release-notes)

Each release contains `Bridge-X.Y.Z.apk` and `SHA256SUMS.txt`. Once Bridge is installed, it checks this repository for new releases and offers the update itself: **Settings → Bridge components → Install and update components → Check for Bridge updates**.

> Bridge is signed with its own key. It cannot be installed over HeadSwap Desktop from the original project, and APKs signed for HeadSwap Desktop (including the adapted DriveDeck) are not accepted as Bridge components. Remove HeadSwap Desktop first if it is installed.

## Features

- **Desktops on the head unit.** Choose a profile on the home screen:

  | Profile | What appears on the head unit | What to install on the phone |
  | --- | --- | --- |
  | Android Desktop | A desktop with an app sidebar and navigation on the left | Bridge (built in) |
  | DriveDeck | A car launcher with a map and music player; two apps can run side by side | Bridge and an adapted DriveDeck APK signed with the same key as Bridge |
  | CarBridge and other v1 profiles | A standalone car interface on the Bridge display | Bridge and a compatible APK from the profile developer |
  | Samsung DeX | The DeX desktop on a compatible Samsung phone | Bridge with Shizuku or built-in ADB |

- **Guided setup.** On first launch a wizard walks you through **Components → Permissions → Activation**. You can leave it for Android settings and come back.
- **Activation without root.** Grant access over **Wi-Fi** (wireless debugging, no computer needed), with **Shizuku**, or **From a computer** over USB. The saved pairing is reused, so a new code is needed only if Android removes it.
- **Sidebar you can customize.** In Android Desktop, press and hold an app in the list and drag it to the sidebar to pin it. Press and hold a pinned icon and tap the trash icon to remove it. **Back** and **Home** sit at the bottom of the sidebar.
- **Keyboard on the head unit.** The phone's keyboard opens in the app window on the head unit, even when the phone screen is off. Press **Back** on the head unit to hide it.
- **Sound over CarLife.** Music and navigation prompts play through the car. When USB disconnects, the active player is paused, and it can resume when picture and sound return.
- **Instrument cluster and HUD.** On compatible cars, Bridge shows the current track and the next turn from Yandex Navigator or Yandex Maps. On Android 16 and later it can read the turn directly from the navigation card on the projected display.
- **Picture settings.** New installations start at **1280 × 720**, **128 DPI** and a top bitrate of **8 Mbps**. The frame rate adapts to the head unit and the connection. **Fix app DPI** rescales selected apps (Yandex Maps and Yandex Navigator by default).
- **Phone screen control.** Optionally turn off or dim the phone screen while CarLife is running, with a timeout of your choice.
- **Languages.** The interface is in English. Russian is available where translations exist.

See [INSTALL.md](INSTALL.md) for step-by-step setup and every setting.

## On the head unit

| Android Desktop home screen | Two apps in DriveDeck |
| --- | --- |
| [![App list on the head unit](docs/screenshots/08-hu-sidebar.png)](docs/screenshots/08-hu-sidebar.png) | [![Two apps side by side in DriveDeck on the head unit](docs/screenshots/06-hu-drivedeck-two-apps.png)](docs/screenshots/06-hu-drivedeck-two-apps.png) |

| Full-screen Yandex Maps in DriveDeck | DriveDeck button settings |
| --- | --- |
| [![Round Back and Home buttons over the map](docs/screenshots/10-hu-drivedeck-fullscreen.png)](docs/screenshots/10-hu-drivedeck-fullscreen.png) | [![Separate toggles for Back and Home](docs/screenshots/11-hu-drivedeck-controls.png)](docs/screenshots/11-hu-drivedeck-controls.png) |

[Pinning an app to the sidebar](docs/screenshots/09-hu-pin.png) · [All screenshots](docs/screenshots)

## Support

If something does not work, open **Settings → Maintenance → Send log** in Bridge and attach the log to an [issue](https://github.com/hp8crn9vmd-code/Bridge/issues). Say which phone, Android version and head unit you use.

## Roadmap

The five-phase development plan and its progress are tracked in [docs/ROADMAP.md](docs/ROADMAP.md).

## Building and releases

- Build instructions and third-party components: [BUILDING.md](BUILDING.md).
- Every push and pull request runs the build, unit tests and lint (`.github/workflows/ci.yml`).
- Testing without a car: a CarLife head unit emulator for the PC, with a live window, in [tools/headunit-emulator](tools/headunit-emulator/README.md). CI also runs the app's protocol code against it.
- Raising `versionName` in `android/app/build.gradle.kts` on `main` publishes a signed release automatically (`.github/workflows/release.yml`). The release description comes from `docs/release-notes/X.Y.Z.md`.

## Credits and project history

Bridge is a fork of **HeadSwap Desktop**.

- **YegorkaPomidorka** created [HeadSwap](https://github.com/YegorkaPomidorka/headswap), which provides the USB transport and Baidu CarLife protocol support.
- **SadykovIV** created [HeadSwap Desktop](https://github.com/SadykovIV/headswap_desk), which adds the Android desktop, the DriveDeck profile and CarLife projection without Android Auto. That project continues as [HSD](https://github.com/SadykovIV/HSD).
- **RotkivKiv** created the [DriveDeck](https://github.com/RotkivKiv/DriveDeck-Updates) car launcher.

Developers of independent desktop profiles can start from the [developer guide](sdk/desktop-panel-v1/DEVELOPER-GUIDE.md), the [SDK reference](sdk/desktop-panel-v1/README.md) and the [component API](docs/DESKTOP-COMPONENT-API.md).

## License

Bridge is licensed under [GPL-3.0](LICENSE), like HeadSwap Desktop. Rights to the original DriveDeck app and its assets remain with their owners.
