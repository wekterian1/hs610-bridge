**English** | [Türkçe](README.tr.md)

# HS610 Bridge — Huion HS610 Android Driver for Krita

A lightweight Android USB-to-`/dev/uinput` bridge for the **Huion HS610** (`256c:0064` / `256c:006d`) graphics tablet, bringing **0°/90°/180°/270° rotation**, **8192 pressure levels**, **±60° tilt**, **12 programmable express keys**, **touch ring**, and a **floating touch shortcut bar** to Android tablets (tested for 16:10 panels like Redmi Pad 2 and Krita).

## Download

- **[Download APK — Latest Release (`hs610-bridge.apk`)](https://github.com/wekterian1/hs610-bridge/releases/latest/download/hs610-bridge.apk)**
- **[Releases Page](https://github.com/wekterian1/hs610-bridge/releases)**

> **Requirements:**
> - Android 10+ (API 29+), `arm64-v8a`
> - USB OTG / Host support
> - **[Shizuku](https://shizuku.rikka.app/)** running in the background (started once via Wireless Debugging or ADB; root is not required)

## Why Shizuku?

Standard Android apps cannot open `/dev/uinput` due to SELinux and Linux device permissions. HS610 Bridge uses Shizuku (`uid=2000`) **once at startup** to launch the native `libhs610_uinputd.so` daemon, then streams pen events directly over a zero-allocation 20-byte binary pipe. You do not need to keep the Shizuku UI open while drawing; you only need to re-start Shizuku after a device reboot.

## Features

- **Full HS610 Support (`256c:0064` & `256c:006d`):** Claims the HID interface (`claimInterface(..., force=true)`), initializes UC-Logic string descriptors (`0xC8`, `0x64`, `0xC9`), and parses 12-byte pen, express-key, and touch-ring reports.
- **Rotation & Aspect Ratio:** `0°`, `90°`, `180°`, `270°` clockwise rotation (including tilt vector rotation), plus **Full Area** vs **Aspect-Preserved (16:10 / 10:16)** modes.
- **Pen & Tilt Controls:**
  - Pressure toggle & curve (`Soft γ=0.7`, `Linear γ=1.0`, `Firm γ=1.4`)
  - Tilt toggle & independent `Invert Tilt X` / `Invert Tilt Y`
  - Configurable Pen Button 1 & 2 (`Native Stylus`, `Eraser E`, `Color Picker Ctrl`, `Undo Ctrl+Z`, `Pan Space`)
- **Krita Shortcuts & Floating Touch Bar:**
  - All 12 express keys (`K1–K12`) and Touch Ring (`Brush Size [ / ]` or `Zoom Ctrl+ / Ctrl-`) are editable in-app and persisted in `SharedPreferences`.
  - Optional draggable, collapsible **Floating Touch Bar** (`SYSTEM_ALERT_WINDOW`) that stays on top of Krita for quick tablet taps.
- **Bilingual UI:** Instant in-app **English / Türkçe** switcher.
- **Low-Latency Pipeline:** Zero-copy USB read buffer, 20-byte binary pipe (`O(1)` parsing in `uinput_daemon.c`), duplicate frame skipping, and separate virtual stylus (`INPUT_PROP_POINTER`, `BUS_USB`) + virtual keyboard `/dev/uinput` devices.

## Quick Start

1. Install and start **Shizuku** (via Wireless Debugging or ADB).
2. Install **[hs610-bridge.apk](releases/hs610-bridge.apk)** and plug in your Huion HS610 via USB OTG.
3. Open **HS610 Bridge**, grant **Shizuku** permission and **USB** permission when prompted.
4. *(Optional)* Enable **Floating Touch Bar** and grant "Display over other apps" permission.
5. Tap **Start**, switch to **Krita**, and draw.

## Building from Source (Termux / Android)

```bash
# Run in plain Termux (not PRoot) so clang can compile arm64 native binaries:
bash scripts/build-native.sh
bash scripts/termux-build.sh
```

The built APK will be at `app/build/outputs/apk/debug/app-debug.apk`.
