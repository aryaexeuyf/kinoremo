# KinoRemo

**Cinematic Phone Control** — Elegant Android phone mirroring & remote control.

Local LAN low-latency H.264 + Cloud-ready multi-device web dashboard.

**by APTECH Dev**

---

## Features

- Modern, elegant dark UI (app + web)
- Multi-phone support on one web dashboard
- Phone Code based connection
- LocalStorage auto-save devices (no login needed)
- Auto stream on when web is open, auto cut when tab closed / idle
- Firebase Realtime Database for presence, device info & control commands
- Keep-alive Accessibility + battery optimization ready
- GitHub Actions APK build (coming)

## Quick Start (Web)

1. Open the GitHub Pages site (after enabling Pages on `docs/` folder)
2. Enter 6-digit Phone Code from the KinoRemo Android app
3. Device appears → monitor & control

## Android App

Based on excellent open-source [vitRemote](https://github.com/vitvu/vitRemote) (MIT).

Rebranded to **KinoRemo** with modern UI, new icon, and cloud presence.

APK will be available in Releases after GitHub Actions is fully configured.

## Firebase

Project: `xmiror-phone`  
Using **Realtime Database** only (as requested).

Paths used:
- `/devices/{phoneCode}` — presence + device info
- `/commands/{phoneCode}` — control commands from web
- `/streams/{phoneCode}` — optional low-res frames / signaling

## License

MIT (original work by vitvu, modifications by APTECH Dev)

---

**by APTECH Dev**
