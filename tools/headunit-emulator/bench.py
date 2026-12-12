#!/usr/bin/env python3
"""Bridge test bench in one command: the phone on USB + a CarLife head unit window on the PC.

    python bench.py                          # debug build of Bridge, head unit over adb (TCP 7240)
    python bench.py --install Bridge-debug.apk
    python bench.py --usb                    # any build (release too) over real USB, like a car
    python bench.py --size 1920x720 --hu mazda --duration 600

TCP mode (default) needs a debug build: only it accepts a head unit over adb (`debug_tcp`). The debug APK comes
from the CI run of any commit (artifact "Bridge-debug.apk") or from `gradlew :app:assembleDebug`. It is signed with
a different key than the release, so Android will not install it over the release: --replace uninstalls the
installed Bridge first (its settings and activation are lost).

USB mode works with whatever Bridge is installed: the PC becomes the USB head unit (usb_headunit.py, needs pyusb).

Steps: check adb, install (--install), activate desktop access (ManualAccessLauncher, as on the setup screen),
start carlife_hu.py with a live window (mouse = touches, right click/Esc = BACK, middle click/Home = HOME),
connect Bridge, and when the window closes copy the phone log next to the emulator log in out/bench-<time>/.
"""
from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
import time
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
PKG = "com.headswap.desk"
PORT = 7240


def step(msg: str) -> None:
    print(f"== {msg}", flush=True)


def adb(*args: str, check: bool = True, timeout: float = 60) -> str:
    r = subprocess.run(["adb", *args], capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout)
    out = (r.stdout or "") + (r.stderr or "")
    if check and r.returncode != 0:
        sys.exit(f"adb {' '.join(args)} failed:\n{out.strip()}")
    return out


def installed() -> bool:
    return "package:" in adb("shell", "pm", "path", PKG, check=False)


def debuggable() -> bool:
    flags = adb("shell", "dumpsys", "package", PKG, check=False)
    return "DEBUGGABLE" in flags


def install(apk: Path, replace: bool) -> None:
    if not apk.is_file():
        sys.exit(f"no APK at {apk}")
    step(f"install {apk.name}")
    out = adb("install", "-r", str(apk), check=False, timeout=300)
    if "Success" in out:
        return
    if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in out or "signatures do not match" in out:
        if not replace:
            sys.exit("The installed Bridge is signed with another key (release vs debug).\n"
                     "Run again with --replace to uninstall it first (settings and activation are lost),\n"
                     "or use --usb to test the installed build as it is.")
        step("signature differs: uninstalling the installed Bridge")
        adb("uninstall", PKG, check=False)
        out = adb("install", str(apk), check=False, timeout=300)
        if "Success" in out:
            return
    sys.exit(f"install failed:\n{out.strip()}")


def activate(audio: bool) -> None:
    step("activation (desktop access, as on the setup screen)")
    path = adb("shell", "pm", "path", PKG).strip().splitlines()[0].replace("package:", "").strip()
    cmd = f"CLASSPATH={path} app_process / com.headswap.desk.dex.ManualAccessLauncher" + (" --audio" if audio else "")
    out = adb("shell", cmd, check=False, timeout=120)
    if "HEADSWAP_READY" in out:
        print("   ready")
    else:
        print("   activation did not finish; the head unit still connects, the desktop may not start:")
        for line in out.strip().splitlines()[-6:]:
            print("   " + line)


def pull_log(out_dir: Path) -> None:
    base = f"/sdcard/Android/data/{PKG}/files"
    names = [n.strip() for n in adb("shell", "ls", "-t", base, check=False).splitlines()
             if n.strip().startswith("HeadSwapDesk-")]
    if not names:
        print("   no phone log found")
        return
    adb("pull", f"{base}/{names[0]}", str(out_dir / names[0]), check=False)
    step(f"phone log: {out_dir / names[0]}")


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--usb", action="store_true", help="real USB instead of adb TCP (any build, needs pyusb)")
    p.add_argument("--install", type=Path, metavar="APK", help="install this APK first")
    p.add_argument("--replace", action="store_true", help="uninstall a Bridge signed with another key before --install")
    p.add_argument("--no-activate", action="store_true", help="skip the desktop access activation")
    p.add_argument("--audio", action="store_true", help="activate with USB sound (desktop audio to the head unit)")
    p.add_argument("--size", default=None, metavar="WxH", help="head unit screen (default per --hu: honda 1920x720, mazda 1728x648)")
    p.add_argument("--hu", choices=("honda", "mazda"), default="honda", help="head unit profile (default honda)")
    p.add_argument("--duration", type=float, default=3600, help="seconds before the session ends (default 3600)")
    p.add_argument("--no-view", action="store_true", help="no window: log only (for long unattended runs)")
    p.add_argument("--out", type=Path, default=None, help="output folder (default out/bench-<time>)")
    p.add_argument("hu_args", nargs=argparse.REMAINDER, help="after --: extra carlife_hu.py flags")
    a = p.parse_args()

    if shutil.which("adb") is None:
        sys.exit("adb is not in PATH: install Android platform-tools")
    if adb("get-state", check=False).strip() != "device":
        sys.exit("no phone over adb: connect USB, unlock the phone, allow USB debugging")
    out_dir = a.out or HERE / "out" / f"bench-{datetime.now():%Y%m%d-%H%M%S}"
    out_dir.mkdir(parents=True, exist_ok=True)

    if a.install:
        install(a.install, a.replace)
    if not installed():
        sys.exit("Bridge is not installed: pass --install <APK>")
    if not a.usb and not debuggable():
        sys.exit("The installed Bridge is a release build: it accepts a head unit only over USB.\n"
                 "Use --usb, or install the debug APK (--install Bridge-debug.apk --replace).")

    adb("shell", "am", "force-stop", PKG, check=False)
    if not a.no_activate:
        activate(a.audio)

    hu = [sys.executable, str(HERE / "carlife_hu.py"), "--port", str(PORT), "--duration", str(a.duration),
          "--out", str(out_dir), "--hu", a.hu]
    if a.size:
        hu += ["--size", a.size]
    if not a.no_view:
        hu.append("--view")
    hu += [x for x in a.hu_args if x != "--"]
    step(f"head unit emulator, output: {out_dir}")
    hu_proc = subprocess.Popen(hu, cwd=HERE)
    time.sleep(2)
    link = None
    try:
        if a.usb:
            step("USB: switching the phone to CarLife accessory mode")
            link = subprocess.Popen([sys.executable, str(HERE / "usb_headunit.py"), "--hu", f"127.0.0.1:{PORT}"], cwd=HERE)
        else:
            adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
            step("starting Bridge on the head unit (debug TCP)")
            adb("shell", "am", "start-foreground-service", "-n", f"{PKG}/.BridgeService", "--ei", "debug_tcp", str(PORT))
        step("running: close the window or press Ctrl+C to finish")
        hu_proc.wait()
    except KeyboardInterrupt:
        hu_proc.terminate()
        hu_proc.wait(10)
    finally:
        if link is not None:
            link.terminate()
    time.sleep(1)
    pull_log(out_dir)
    step(f"emulator log: {out_dir / 'carlife_hu.log'}")


if __name__ == "__main__":
    main()
