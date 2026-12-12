<img src="docs/icon.png" alt="Bridge icon" width="88" align="right">

# Bridge

Bridge is based on HeadSwap Desktop. The original project continued as **HSD**, which brings DriveDeck and phone apps to the car's head unit through Android Auto, Baidu CarLife, and wireless CarPlay. [HSD project](https://github.com/SadykovIV/HSD) · [Download HSD](https://github.com/SadykovIV/HSD/releases/latest)

**HeadSwap Desktop 0.6.13** adds CarLife audio and video synchronization, setup without nested menus, and street names on compatible instrument clusters. [What's new](docs/CHANGES-0.6.13.md) · [Test results](docs/TESTING-0.6.13.md)

HeadSwap Desktop brings apps from your Android phone to a factory head unit with **Baidu CarLife**. It opens a separate desktop on the head unit and sends touch input back to the phone. Your phone keeps its existing home screen. USB and wireless connections are supported on compatible head units.

**Android 13 or later · Package `com.headswap.desk`** · [HeadSwap Desktop 0.6.13 release](https://github.com/SadykovIV/headswap_desk/releases/tag/v0.6.13)

In Android Desktop, you can customize the sidebar. To pin an app, press and hold it in the app list and drag it to the left. To remove it, press and hold its icon in the sidebar and tap the trash icon. **Back** and **Home** are at the bottom of the sidebar. Go to **Settings → HeadSwap Desktop Components → Install and Update Components** to see the main app, DriveDeck, and CarBridge, in that order. From there, you can check for updates and install a compatible version of DriveDeck.

[Download HeadSwap Desktop 0.6.13](https://github.com/SadykovIV/headswap_desk/releases/download/v0.6.13/HeadSwap-Desktop-0.6.13.apk) · [Download DriveDeck 0.6.9, build 334](https://github.com/SadykovIV/headswap_desk/releases/download/v0.6.13/DriveDeck-HeadSwap-0.6.9-code334.apk) · [Installation and setup](INSTALL.md)

In Android Desktop and DriveDeck, the system keyboard opens in the app window on the head unit, even when the phone screen is off. Press **Back** on the head unit to dismiss it. When USB disconnects, HeadSwap Access mode immediately sends a pause command to the active media player. The same track can resume once picture and sound return. On compatible instrument clusters and head-up displays (HUDs), HeadSwap shows the current track from the Android media session and the next turn from a Yandex navigation notification. On Android 16 or later, it can also read the turn arrow and distance from a visible Yandex Navigator or Yandex Maps card on the projected display. [Keyboard and navigation setup](INSTALL.md#клавиатура-и-приборная-панель)

| Profile | What appears on the head unit | What to install on the phone |
| --- | --- | --- |
| Android Desktop | A desktop with a persistent app sidebar and navigation on the left | HeadSwap Desktop |
| DriveDeck | A car launcher with a map and music player. Compatible apps can run side by side. | HeadSwap Desktop and the adapted DriveDeck APK (0.6.9, build 334 in this release) |
| CarBridge and other v1 profiles | A standalone automotive interface on the HeadSwap display | HeadSwap Desktop and a compatible APK from the profile developer |
| Samsung DeX | The DeX desktop on a compatible Samsung device | HeadSwap Desktop with Shizuku or built-in ADB |

New installations default to **DriveDeck**, **1280 × 720**, and **128 DPI**. Updates preserve your selected profile and settings. For Android Desktop, components, and DeX through Shizuku, the video settings let you set a maximum bitrate of 8 Mbps by default. The frame rate adjusts automatically to the head unit's capabilities and the quality of the connection. The DeX fallback through built-in ADB uses the previous video stream.

On first launch, the setup wizard takes you through **Components → Permissions → Activation**. Install the adapted DriveDeck launcher or choose the built-in Android Desktop. In the wizard, you can grant permissions to HeadSwap and separately give DriveDeck notification access so its music widget can show the track title and album art. You can resume setup after returning from Android settings. Setup finishes when the selected desktop is ready and access has been activated.

The home screen shows the connection controls, profile, and connection mode (USB, Wi-Fi, or automatic). App and installed component versions appear below the title. The green button connects. The red button ends the current session or stops waiting for a connection. Go to **Settings → Activation** for separate instructions for Wi-Fi, Shizuku, or computer-assisted activation. If you still need to grant access, **Activate** also appears on the home screen. Enter the Wi-Fi pairing code in the app or its notification. The ADB entry is named `headswap-desk`. Reactivation reuses the saved pairing while it remains valid.

Settings are grouped on a single scrolling screen. Phone screen control has its own setting and defaults to off. Any previously selected value is retained. A dedicated button opens the permissions screen and shows their status. The notification shade on the head unit is temporarily disabled while it is being reworked. Pairing notifications and HUD prompts are still available. Press **Back** twice to return home. The head unit's physical dial moves focus using standard Android navigation. [Features and limitations](INSTALL.md#возможности-0613)

The selected DPI determines the scale of the head-unit desktop. Use **Fix App DPI** to select apps whose scaling should be adjusted in Android Desktop or DriveDeck. Yandex Maps and Yandex Navigator are selected by default. The phone's primary display keeps its system scaling. In DriveDeck, **Home Screen** lets you open a single dock shortcut in full screen. In **Dock**, you can enable round **Back** and **Home** buttons individually. They appear over the app in the bottom-left corner, with **Back** above **Home** when both are enabled. The standard dock stays visible when two embedded windows are open. [Scaling and button settings](INSTALL.md#масштаб-карт-и-кнопки-drivedeck)

## On the head unit

The screenshots show the Android Desktop app list and two apps running side by side in DriveDeck.

| Android Desktop home screen | Two apps in DriveDeck |
| --- | --- |
| [![App list on the head unit](docs/screenshots/08-hu-sidebar.png)](docs/screenshots/08-hu-sidebar.png) | [![HeadSwap audio test alongside Yandex Music on the head unit](docs/screenshots/06-hu-drivedeck-two-apps.png)](docs/screenshots/06-hu-drivedeck-two-apps.png) |

[Pinning an app to the sidebar](docs/screenshots/09-hu-pin.png) · [All phone and head-unit screenshots](docs/screenshots)

| Full-screen Yandex Maps in DriveDeck | DriveDeck button settings |
| --- | --- |
| [![Round Back and Home buttons over the map](docs/screenshots/10-hu-drivedeck-fullscreen.png)](docs/screenshots/10-hu-drivedeck-fullscreen.png) | [![Separate toggles for Back and Home](docs/screenshots/11-hu-drivedeck-controls.png)](docs/screenshots/11-hu-drivedeck-controls.png) |

## Credits and project history

- **YegorkaPomidorka** created HeadSwap, which provides the USB transport and Baidu CarLife protocol support. The adaptation is based on revision `77dc69c`. [HeadSwap](https://github.com/YegorkaPomidorka/headswap) · [Developer profile](https://github.com/YegorkaPomidorka)
- **RotkivKiv** created the DriveDeck car launcher. DriveDeck 0.6.8 (build 300) and 0.6.9 (build 331) were patched to run on HeadSwap's separate display. [DriveDeck updates](https://github.com/RotkivKiv/DriveDeck-Updates) · [Developer profile](https://github.com/RotkivKiv)
- **SadykovIV** publishes the independent HeadSwap Desktop adaptation. It adds an Android desktop, the DriveDeck profile, and CarLife projection without starting Android Auto. [HeadSwap Desktop repository](https://github.com/SadykovIV/headswap_desk)

## Component development

Starting with HeadSwap Desktop 0.5.1, independent launchers appear in the **Profile** list on the home screen. CarBridge has its own entry. Like other independent v1 profiles, it runs on the Android Desktop engine. HeadSwap handles the host display, system navigation, input, and CarLife. The profile developer maintains and signs their APK separately. [Developer guide and quick start](sdk/desktop-panel-v1/DEVELOPER-GUIDE.md) · [SDK reference](sdk/desktop-panel-v1/README.md) · [Compatible v1 SDK bundle (0.5.1)](https://github.com/SadykovIV/headswap_desk/releases/download/v0.5.1/HeadSwap-Profile-SDK-v1-dev.zip) · [API scope](docs/DESKTOP-COMPONENT-API.md) · [CarBridge pilot](docs/CARBRIDGE-PILOT.md)

## Contact and support

Contact the HeadSwap Desktop developer on Telegram. [@sadykovildar](https://t.me/sadykovildar)

[Support the original project through CloudTips](https://pay.cloudtips.ru/p/41f6ecdd)

## Build and licensing

HeadSwap Desktop's source code is licensed under GPL-3.0. The DriveDeck changes are also available as source patches. Rights to the original DriveDeck app and its assets remain with their respective owners. [Build instructions and third-party components](BUILDING.md) · [License](LICENSE)
