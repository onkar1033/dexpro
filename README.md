# DexPro — Reliable 1080p60 Desktop Mode for Android

A native **Kotlin + Jetpack Compose** replacement for Samsung DeX engineered around **rock-solid reliability**, **locked 1080p60 hardware streaming**, and **zero-install desktop receiving** over both **USB cable** and **Wi-Fi**.

Works on **Galaxy S25 Ultra (One UI 7+)** and any **Android 10–16** phone — supports **both** PC/Browser streaming **AND** USB-C / HDMI external monitor desktop mode, with optional **Shizuku / ADB Boost**.

## Why DexPro Is More Reliable Than Samsung DeX

| Pain Point in Samsung DeX | How DexPro Solves It |
|---|---|
| Wireless DeX drops to blurry 720p on Wi-Fi dips | **1080p Resolution Lock** keeps `1920×1080` crisp and smoothly adjusts bitrate inside your configured floor instead |
| Random disconnects & 5-second lag spirals | **Bounded per-client queue + instant IDR recovery**: drops stale P-frames immediately and requests a fresh keyframe |
| DeX for PC removed on One UI 7 (S25 Ultra) | **Built-in WebCodecs 1080p60 receiver** runs in Chrome/Edge on Windows, macOS, Linux, or Chromebook — zero software install |
| Slow decoder startup after reconnect | **Cached SPS/PPS/VPS headers** prepended to every IDR keyframe + exponential backoff auto-reconnect (`<300 ms`) |
| Android kills stream in background | Foreground service (`mediaProjection\|connectedDevice`) + `PARTIAL_WAKE_LOCK` + `WIFI_MODE_FULL_LOW_LATENCY` |
| High latency over Miracast Wi-Fi | **USB Turbo mode** (`adb forward tcp:8080 tcp:8080`) gives `<15 ms` glass-to-glass latency at `20 Mbps` |

## Key Features

### 1. Locked 1080p60 Hardware Streaming Engine
- Direct `VirtualDisplay` → `MediaCodec` surface encoding (**zero CPU pixel copy**).
- **H.264 (AVC High 4.2)** default for universal GPU WebCodecs decoding, plus optional **H.265 (HEVC)**.
- `KEY_LOW_LATENCY = 1`, `KEY_MAX_B_FRAMES = 0`, `KEY_PRIORITY = 0` (realtime), `KEY_REPEAT_PREVIOUS_FRAME_AFTER = 100ms` (keeps static desktop text razor-sharp).
- Quality Presets:
  - **1080p60 USB Turbo**: `20 Mbps` (floor `10 Mbps`)
  - **1080p60 Crisp Wi-Fi**: `14 Mbps` (floor `6 Mbps`)
  - **1080p60 Balanced**: `8 Mbps` (floor `4 Mbps`)
  - **1080p30 Rock Solid**: `6 Mbps` (floor `3 Mbps`)
  - **720p60 Emergency**: `4 Mbps` (floor `2 Mbps`)
- Internal **48 kHz stereo audio streaming** via Android 10+ `AudioPlaybackCaptureConfiguration`.

### 2. Zero-Install WebCodecs Browser Receiver
Served straight from the phone (`http://<phone-ip>:8080` or `http://127.0.0.1:8080` over USB):
- GPU-accelerated **WebCodecs `VideoDecoder`** (`optimizeForLatency: true`, dynamic SPS `avc1.PPCCLL` parsing).
- Live telemetry HUD: resolution, FPS, Mbps, RTT ms, dropped frames, codec badge.
- Full mouse click / drag / wheel scroll, right-click = Back, middle-click = Home, keyboard typing, `Esc` / `Enter` / `Backspace`, `Ctrl+V` paste.
- Remote **App Launcher**, **Clipboard Sync**, **Drag-and-Drop File Transfer** (`Downloads/DexPro`), **1080p PNG Screenshot**, Fullscreen, Fit/Fill toggle, and optional **6-digit Wi-Fi PIN** lock.

### 3. External USB-C / HDMI Monitor Desktop Mode
- Automatically detects plugged-in monitors via `DisplayManager.DisplayListener`.
- Launches a native DeX-style **`ExternalDesktopPresentation`** with dark wallpaper, pinned dock, searchable Start Menu, clock, battery, and live stream status tray.
- Launches apps in multi-window mode (`FLAG_ACTIVITY_LAUNCH_ADJACENT`).
- Built-in **Phone Trackpad Mode** with OLED black dim saver, tap/double-tap/long-press/scroll, soft keyboard sender, and Android nav strip.

### 4. Standard Non-Root + Optional Shizuku / ADB Boost
- **Default (Zero Root)**: `MediaProjection` + `AccessibilityService` + `AudioPlaybackCapture`.
- **Optional Shizuku / ADB Boost** (Settings tab): safe reflection detection + one-tap freeform windowing enablement, optional `wm size` 1080p canvas override with one-tap factory reset, and USB Turbo `adb forward` command.

## Quick Start

### Option A — USB Turbo (Best Quality: 1080p60 @ 20 Mbps, <15 ms latency)
1. Install the DexPro APK on your phone and tap **Start 1080p60 Stream**.
2. Connect your phone via USB cable (with USB Debugging enabled).
3. On your PC, run:
   - **Windows**: `desktop-helper\start-usb.bat`
   - **macOS / Linux**: `./desktop-helper/start-usb.sh`
4. Chrome/Edge automatically opens in standalone desktop app mode at `http://127.0.0.1:8080`!

### Option B — Wi-Fi 5GHz / Wi-Fi 6+ (Zero Cable)
1. Tap **Start 1080p60 Stream** on your phone.
2. Open the displayed `http://<phone-ip>:8080` URL in Chrome/Edge on your PC/tablet/TV.
   - *Note*: Chrome/Edge requires a secure context for WebCodecs over plain HTTP LAN IPs. Either use USB Turbo (`http://127.0.0.1:8080`, always trusted!) or add the phone's origin in `chrome://flags/#unsafely-treat-insecure-origin-as-secure`.

### Option C — USB-C / HDMI External Monitor
1. Plug your phone into any monitor or TV via USB-C DisplayPort Alt Mode or HDMI adapter.
2. DexPro automatically opens its **External Desktop Shell** on the monitor.
3. Switch the phone app to the **Trackpad** tab to drive the desktop with OLED saver.

## Build & Unit Tests
```bash
# Run unit tests
gradle testDebugUnitTest

# Build debug APK
gradle assembleDebug
# Output: app/build/outputs/apk/debug/app-debug.apk

# Validate helper & receiver syntax
python3 -m py_compile desktop-helper/dexpro-connect.py
node --check app/src/main/assets/receiver/receiver.js
```
Pushing to `main` automatically runs `.github/workflows/android-build.yml` and publishes `DexPro-1080p60-debug-apk` as a downloadable GitHub Actions artifact.
