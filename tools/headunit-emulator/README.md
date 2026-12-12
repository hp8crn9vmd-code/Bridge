# CarLife head unit emulator

A Baidu CarLife head unit on a PC, for testing Bridge without a car. It plays the head unit: it greets the phone,
authenticates it, asks for video at a screen size, shows the picture in a live window and sends touches and hard
keys back. Everything is logged to `out/`.

| File | What it is |
|---|---|
| `bench.py` | The whole bench in one command: install, activate, start the head unit window, connect Bridge, collect logs |
| `carlife_hu.py` | The head unit (CarLife protocol, standard library only) |
| `carlife_view.py` | The live window: video through `ffmpeg`, mouse = touch |
| `usb_headunit.py` | The PC as the USB host of a head unit: tests any build, release included, over real USB |
| `faultproxy.py` | A proxy that breaks the link on purpose (chop, stall, corrupt, cut) |
| `tests/` | Offline tests: a fake phone talks to the emulator over loopback |

The same emulator also runs in CI against Bridge's real protocol code
(`android/app/src/test/java/com/headswap/desk/HuEmulatorE2eTest.kt`): handshake, authentication, video, touch,
and 100 connect/drop cycles on every push.

## Requirements

- Python 3.10 or later, `adb` (Android platform-tools) in PATH.
- `ffmpeg` in PATH for the live window. Without it use `--no-view` (log only).
- Optional: `pip install -r requirements.txt` (USB mode, sound on the PC speakers, tests).
- The phone: USB debugging on, Android 13 or later.

## Quick start: debug build over adb

Only a debug build accepts a head unit over adb. Take `Bridge-debug.apk` from the artifacts of any CI run
(Actions → CI → a run → Artifacts) or build it with `gradlew :app:assembleDebug`.

```
python bench.py --install Bridge-debug.apk --replace
python bench.py                              # next times: the APK is already installed
```

`--replace` is needed the first time if the release build is installed: the two are signed with different keys,
so Android uninstalls the release first (its settings and activation are lost). Reinstall the release afterwards
from the Releases page.

## Testing the release build: real USB

The PC becomes the USB head unit: it switches the phone to the CarLife accessory mode exactly as a car does, so
the installed release build connects by itself, through the same code path as in a car.

```
pip install pyusb libusb-package
python bench.py --usb
```

- Windows: after the first switch, open [Zadig](https://zadig.akeo.ie), choose "Android Accessory Interface"
  (USB ID 18D1 2D01, interface 0) and install WinUSB. Leave the adb interface alone. Run `bench.py --usb` again.
- Linux: run as root or add a udev rule for the phone and for 18D1:2D00/2D01.
- macOS: `brew install libusb`.

## In the window

| Input | Sent to Bridge |
|---|---|
| Left button: press, drag, release | Touch DOWN, MOVE, UP |
| Right button, Esc, Backspace | BACK key |
| Middle button, Home | HOME key |
| Close the window, Ctrl+C | End of the session |

When the session ends, the phone log is copied next to the emulator log: `out/bench-<time>/`.

## Useful options

```
python bench.py --size 1280x720              # head unit screen size (default 1920x720)
python bench.py --hu mazda                   # Mazda profile: 1728x648 and the Commander knob buttons
python bench.py --audio                      # activate with desktop sound to the head unit
python bench.py --no-view --duration 1800    # 30 minutes unattended, log only
python bench.py -- --pause-cycles 20         # extra flags for carlife_hu.py after --
```

Scenarios of `carlife_hu.py` worth knowing (pass after `--`):

- `--pause-cycles N --pause-every S --pause-for S`: the head unit pauses and restarts the video; the summary
  shows the time from START to the first key frame.
- `--touch-test`: one tap in the centre after the first frame.
- `--video-kbps N`, `--dip-kbps N --dip-at S --dip-for S`: a slow or congested link.
- `--transport tcp6`: the wireless format (six sockets); see `python carlife_hu.py --help`.

Breaking the link on purpose:

```
python carlife_hu.py --port 7240 --view
python faultproxy.py --listen 7241 --target 127.0.0.1:7240 --chop up=3 --stall down@10+3
adb reverse tcp:7241 tcp:7241
adb shell am start-foreground-service -n com.headswap.desk/.BridgeService --ei debug_tcp 7241
```

## Tests

```
python -m pytest tests -q
```
