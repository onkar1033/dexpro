#!/usr/bin/env python3
"""
DexPro USB Turbo Connector (Windows / macOS / Linux — zero external dependencies)

Automatically:
1. Detects your connected Android phone via `adb devices`
2. Sets up a low-latency USB tunnel: `adb forward tcp:8080 tcp:8080`
3. Verifies DexPro is live via http://127.0.0.1:8080/health
4. Launches Chrome/Edge in standalone `--app=` desktop window mode (with full GPU WebCodecs!)
5. Watches for USB reconnects so your 1080p60 session stays rock-solid
"""
import argparse
import json
import os
import shutil
import subprocess
import sys
import time
import urllib.request
import webbrowser


def find_adb():
    return shutil.which("adb")


def find_app_browser():
    candidates = [
        "google-chrome",
        "chromium",
        "chromium-browser",
        "microsoft-edge",
        "msedge",
        r"C:\Program Files\Google\Chrome\Application\chrome.exe",
        r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
        "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
        "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
    ]
    for c in candidates:
        if os.path.isfile(c):
            return c
        found = shutil.which(c)
        if found:
            return found
    return None


def wait_for_device(adb):
    print("[DexPro] Waiting for Android device over USB (enable USB Debugging)...")
    while True:
        res = subprocess.run([adb, "devices"], capture_output=True, text=True)
        lines = [ln.strip() for ln in res.stdout.splitlines()[1:] if ln.strip()]
        ready = [ln.split()[0] for ln in lines if ln.endswith("\tdevice")]
        if ready:
            return ready[0]
        time.sleep(1.5)


def forward_port(adb, serial, port):
    subprocess.run([adb, "-s", serial, "forward", f"tcp:{port}", f"tcp:{port}"], check=True)
    print(f"[DexPro] USB tunnel ready → http://127.0.0.1:{port}")


def check_health(port):
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/health", timeout=1.5) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except Exception:
        return None


def launch_window(url):
    browser = find_app_browser()
    if browser:
        print(f"[DexPro] Opening standalone desktop window via {os.path.basename(browser)}...")
        subprocess.Popen(
            [browser, f"--app={url}", "--window-size=1600,940"],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
    else:
        print(f"[DexPro] Opening {url} in default browser...")
        webbrowser.open(url)


def main():
    parser = argparse.ArgumentParser(description="DexPro 1080p60 USB Desktop Connector")
    parser.add_argument("--port", type=int, default=8080, help="DexPro server port (default: 8080)")
    args = parser.parse_args()

    adb = find_adb()
    if not adb:
        print("[DexPro] Error: `adb` not found on PATH. Install Android Platform Tools first.")
        sys.exit(1)

    url = f"http://127.0.0.1:{args.port}"
    opened = False
    current_serial = None

    while True:
        serial = wait_for_device(adb)
        if serial != current_serial:
            current_serial = serial
            print(f"[DexPro] Connected device: {serial}")
            forward_port(adb, serial, args.port)

        health = check_health(args.port)
        if health and health.get("ok"):
            if not opened:
                print(
                    f"[DexPro] Ready! {health.get('model')} streaming "
                    f"{health.get('width')}x{health.get('height')}"
                )
                launch_window(url)
                opened = True
        else:
            print("[DexPro] Waiting for 'Start 1080p60 Stream' inside the DexPro phone app...")
        try:
            time.sleep(2.5)
            # Re-verify port forward after wake/reconnect
            forward_port(adb, serial, args.port)
        except KeyboardInterrupt:
            print("\n[DexPro] Exiting.")
            break
        except subprocess.CalledProcessError:
            current_serial = None
            time.sleep(1.5)


if __name__ == "__main__":
    main()
