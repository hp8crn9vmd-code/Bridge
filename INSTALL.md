# Installing and activating Bridge

Download `Bridge-X.Y.Z.apk` from the [latest release](https://github.com/hp8crn9vmd-code/Bridge/releases/latest). You can check the file against `SHA256SUMS.txt` in the same release. Installing a new version over the old one keeps your settings.

You need Android 13 or later. **Wi-Fi** activation needs a Wi-Fi network for a moment; **From a computer** uses USB debugging. To connect to the head unit, use USB CarLife, or wireless CarLife if the head unit supports it.

> Bridge is signed with its own key, so it cannot be installed over HeadSwap Desktop from the original project. If HeadSwap Desktop is installed, end its access, uninstall it, then install Bridge.

## 1. Install the app

1. Install `Bridge-X.Y.Z.apk` on the phone. If Android asks, allow installs from the browser or file manager you opened the file with.
2. On a new installation, Bridge opens the setup wizard: **Components → Permissions → Activation**.
   - New installations start on **Android Desktop**. It is built in and needs nothing else. To change the profile, use **Choose desktop** here or **Profile** on the home screen.
   - **DriveDeck** needs an adapted DriveDeck APK signed with the same key as Bridge. The adapted DriveDeck published for HeadSwap Desktop is signed with a different key, so Bridge rejects it. If you have a compatible build, install it with **Install from file…** on the DriveDeck card.
   - When you update, the profile you chose before is kept.
3. On the second step, the permissions of each app are shown on separate rows.
   - **Bridge notifications** let you enter the pairing code right from the phone's notification shade.
   - For the track title and album art in DriveDeck, tap **DriveDeck access to music data** and grant notification access to DriveDeck.
   - Location, contacts and Bluetooth are needed only for the features that use them. USB and Wi-Fi debugging are shown here too, with explanations.
4. On the third step, choose **Wi-Fi**, **Shizuku** or **From a computer** and follow the instructions for that method (see below). When the desktop is ready, tap **Finish setup**.

To run the wizard again, use **Settings → Maintenance → Run initial setup again**. For a normal reactivation, use **Settings → Activation**.

Under **Settings → Sound** and **Settings → Phone screen control**, choose whether to send sound to the car and whether Bridge controls the phone screen. On a new installation sound is on and screen control is off.

**If Google Play Protect blocks the install.** In some regions Google blocks installs from a browser or file manager when an APK declares a notification listener service. Bridge uses it for navigation hints on the instrument cluster. Keep Play Protect on, and report the Bridge version and the exact warning text in an [issue](https://github.com/hp8crn9vmd-code/Bridge/issues). [Google's explanation](https://developers.google.com/android/play-protect/warning-dev-guidance#app-blocked-to-protect-your-device)

## 2. Activate the app

Bridge needs elevated access, granted through Android's debugging tools, to create the head-unit display and send input to it. No root is required. Activation is available on the third page of the setup wizard and later under **Settings → Activation**. While access is missing, **Activate** also appears on the home screen.

### Wi-Fi (no computer)

1. Connect the phone to Wi-Fi. In Android settings, turn on **Developer options → Wireless debugging**.
2. In Bridge, choose **Wi-Fi** and tap **Activate** (or **Reactivate** if access was granted before). On Android 17, allow local network access if Android asks for it.
3. On Android 17, the first time you turn on automatic recovery, Bridge explains network debugging. Tap **Allow and activate** to prepare recovery together with activation. **Cancel** does not turn this mode on and does not start activation.
4. For the first pairing, open **Pair device with pairing code** under Wireless debugging. Keep that window open and enter the six digits in the **Bridge notification** or in the app in split screen. One entry is enough.
5. Wait for confirmation. During first-time setup, go back to the wizard and tap **Finish setup**; otherwise tap **Back to home**. You can stop an attempt with **Cancel activation** until the launch has been handed to Android.

With a saved pairing a new code is usually not needed. If Android no longer accepts the key, Bridge asks for a new code in the same attempt. The debugging entry is named `headswap-desk`.

If the main debugging port does not respond, the pairing is not necessarily lost. Keep Wi-Fi and **Wireless debugging** on: Bridge keeps looking for the current address and port with the saved key. Do not remove the saved pairing because of a single connection error.

If the desktop service stops while access is still valid, Bridge restores it automatically through the available debugging transport. If Android has turned that transport off, debugging must be available again for recovery.

**Android 17 recovery without Wi-Fi.** Preparing recovery uses regular network ADB debugging. Access is limited to trusted keys, but the connection is not protected by TLS, and the port may be reachable on the connected network. Once prepared, USB CarLife can restore the screen without an external Wi-Fi network for as long as app access and this debugging mode last. The mode stays on until regular debugging is restored or the phone restarts.

**Ending access.** Stop CarLife and tap **End access and close Bridge** on the activation screen. Bridge automatically restores regular debugging only for its own confirmed network mode from the same boot. After a forced stop, automatic cleanup is not guaranteed.

If setup was left unfinished, **Activation setup is not finished → Fix activation setup** appears. Stop CarLife, open it, and confirm **Restore regular ADB mode?** with **Restore regular mode**. This closes the extra network mode and can interrupt debugging from a computer or other apps; Android's standard **Wireless debugging** with TLS stays on. If debugging is unavailable, run `adb -d usb` from an authorized computer, or restart the phone.

Activate Bridge again after restarting the phone, updating Bridge or force-stopping it. Reconnecting USB does not end access.

### Shizuku

Choose **Shizuku**, open Shizuku with the button in the instructions and start its service. Allow Bridge to use Shizuku. Access lasts while the service runs; after a restart, start the service again.

### From a computer

Choose **From a computer**. The app shows commands that match your sound and screen options. Wi-Fi and computer activation grant the same kind of access, so switching between these instructions does not end access.

1. Turn on **USB debugging** on the phone, connect it to the computer and confirm that you trust it.
2. Download and unpack [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools), then open a terminal in the `platform-tools` folder.
3. Run the commands. The first one must list the phone with the status `device`.

Windows (**PowerShell**):

```powershell
.\adb.exe devices -l
.\adb.exe -d shell 'CLASSPATH=$(pm path com.headswap.desk | cut -d: -f2 | head -n 1) app_process / com.headswap.desk.dex.ManualAccessLauncher --audio --screen'
```

macOS or Linux (keep the single quotes):

```sh
./adb devices -l
./adb -d shell 'CLASSPATH=$(pm path com.headswap.desk | cut -d: -f2 | head -n 1) app_process / com.headswap.desk.dex.ManualAccessLauncher --audio --screen'
```

`--audio` allows sending played sound to CarLife. `--screen` allows phone screen control and reading screen activity for the timeout. Remove the option for a feature you turned off in the app. Without either option you get basic desktop access and player control.

On success the terminal prints `HEADSWAP_READY`. If the phone screen cannot be controlled, `HEADSWAP_PANEL_UNAVAILABLE` is printed first; the desktop still works, without the timeout.

`HEADSWAP_READY` confirms the permissions and the current desktop service. It does not guarantee recovery of that service without a computer on Android 17. For that, pair Bridge itself over **Wi-Fi** and confirm automatic recovery.

## 3. Connect the car

The Bridge version and the versions of installed components are shown under the title on the home screen.

1. Unlock the phone, open **Baidu CarLife** on the head unit and connect the cable.
2. The first time, allow Bridge to use the USB accessory.
3. If the session is stopped, tap **Connect** (green). **Disconnect** and **Stop waiting** are red.
4. When the desktop appears, open apps by touching the head unit screen.

The home screen also lets you choose the **Profile** and the **Connection type**: **USB**, **Wi-Fi** or **Automatic**. Automatic prefers a connected USB cable and otherwise uses the configured wireless head unit. To set up wireless CarLife, choose Wi-Fi, open the wireless head unit setup, pick the car from your paired Bluetooth devices and allow the permissions Android asks for. A USB-only head unit does not become wireless by changing this setting. Wireless debugging (for activation) and wireless CarLife are separate connections.

In **Android Desktop**, your app sidebar is on the left. To pin an app, press and hold it in the app list, drag it to the sidebar and release, or release it in place and choose **Pin to sidebar**. To remove a shortcut, press and hold it in the sidebar and tap the trash icon. **Back** returns to the previous screen of the open app; **Home** opens the app list.

### Head unit buttons

- One press of **Back** closes the keyboard or goes back inside the app. Two quick presses return to the selected desktop.
- In the Android Desktop app list, the dial moves focus between apps and buttons; OK opens the selection. Other apps must support D-pad navigation.
- The voice button opens the standard voice input of an installed Yandex Navigator, Yandex Maps or Yandex with Alice. The car's microphone is not passed to the app this way.

## Settings

Settings are grouped on one scrolling screen. **Activation** and **App permissions** open as separate pages. On the permissions page, a green check means access is granted and a red cross means it is missing.

| Section | Settings |
|---|---|
| **Picture settings** | Resolution and **Custom resolution**, interface size (DPI), video bitrate and **Custom bitrate…**, **Fix app DPI** |
| **Phone screen control** | Whether Bridge controls the phone screen, the screen-off method and the timeout |
| **Sound** | **Send sound over USB (CarLife)**, resuming music automatically and **Audio sync** |
| **Notifications on the head unit screen** | The notification shade on the head unit is temporarily disabled while it is reworked |
| **Instrument cluster and HUD** | Navigation hints, street names and music data |
| **App permissions** | Android permissions, USB and Wi-Fi debugging, background work and component installs |
| **Bridge components** | Bridge updates and the DriveDeck and CarBridge cards |
| **Maintenance** | Running the initial setup again and sending the log |

Saved settings are not reset by updates. Options that are unavailable for the current connection stay visible with an explanation.

### Picture and scaling

New installations start at **1280 × 720, 128 DPI and a top bitrate of 8 Mbps**. The frame rate adapts automatically to the head unit, the send queue and the phone's temperature. This applies to Android Desktop, components and DeX through Shizuku; the DeX fallback through built-in ADB keeps its older video mode.

The DPI applies to the head-unit desktop only; the phone's own display keeps its system scaling. To change it, stop the session and open **Settings → Picture settings → Interface size on the head unit**. Choose a value or **Auto**, which follows the picture height. The change applies at the next connection.

**Fix app DPI** lists apps whose rendering is rescaled in Android Desktop and DriveDeck. Yandex Maps and Yandex Navigator are listed by default. Tap **Add app** to add another by name or package, or remove one with the button next to it. The switch on that screen pauses the correction and keeps the list.

### Phone screen

Turn on **Phone screen control**, then choose the **Screen-off method**:

- **Turn off the screen** switches the panel off while CarLife is active.
- **Dim the screen** shows a black Bridge window at minimum brightness. Keep Bridge open on the phone; a double tap brings the picture back.

**Turn off after** offers 10 seconds, the system timeout or **No timeout**. The manual button still applies the chosen method without a timeout. On the HONOR ABR-LX1, turning the panel off can also blank the head unit, so **Dim the screen** is the default there.

### Sound

Turn on **Send sound over USB (CarLife)** before activating, and select the CarLife source on the head unit. Bridge sends music and navigation prompts; calls can stay on Bluetooth.

If sound runs ahead of the picture, open **Settings → Sound → Audio sync** and enter the measured difference, for example 1000 ms for one second. The value is saved for the head unit model and connection type shown in the dialog; 0 returns to automatic. Bluetooth sound is not affected.

When an activated Bridge loses the connection, it pauses the local player if that is the only playing media session. Automatic resume after the connection is ready has its own switch under **Sound**; it is not available with Shizuku activation.

### Instrument cluster and HUD

- **Track.** Players that publish the title and artist through Android are shown on the cluster, with album art where available. With Shizuku activation, Bridge may need notification access to read the media session.
- **Next turn.** Before activating, turn on **Settings → Instrument cluster and HUD → Navigation hints on the instrument cluster and HUD** and grant notification access. Then activate Bridge, connect the car and start guidance in Yandex Navigator or Yandex Maps. On Android 16 and later, Bridge can read the turn from the visible navigation window in Android Desktop or DriveDeck; otherwise it uses navigation notifications.
- **Street name.** Turn on **Show street hints** to send the street of the next turn when the source provides it.

### Keyboard

Tap a search field on the head unit: the phone's keyboard opens in that window, even when the phone screen is off. Press **Back** once to hide it. After updating Bridge, activate it again.

### DriveDeck

These options apply only when a compatible DriveDeck is installed.

- Single dock shortcuts can open full screen: **DriveDeck → Settings → Home screen → Advanced → Single dock apps full screen**. A pair of apps still opens as two windows with the dock.
- Round **Back** and **Home** buttons over full-screen apps are turned on separately under **DriveDeck → Settings → Dock → Dock behavior**. Both are off by default.

## Updates

Bridge checks this repository for new releases. To check now, open **Settings → Bridge components → Install and update components → Check for Bridge updates**. Only published stable releases are offered; test builds are not. After updating, open **Settings → Activation** and tap **Activate**. With a saved pairing, no new code is needed.

Versions 0.7.2 and earlier look for updates in the original HeadSwap Desktop repository. Install 0.7.3 or later once by hand; after that, updates arrive in the app.

## Troubleshooting

- **Send a log.** Open **Settings → Maintenance → Send log** and attach the ZIP report to an [issue](https://github.com/hp8crn9vmd-code/Bridge/issues). Logs are named `HeadSwapDesk-YYYYMMDD-HHMMSS.log` and include the activation result.
- **Activation fails with `[VALIDATE/INTERNAL]`.** Update to Bridge 0.7.4 or later. Earlier Bridge builds could not complete activation.
- **The session ends early with an emulator.** The **HeadSwap Private HU** test receiver ends each session after 180 seconds by default. Start it with `--session-seconds 600` for a longer test, or use **CarLife HeadUnit Emulator**. If the session ends earlier and the log shows a USB read or write error, check that the cable carries data and try another port.
