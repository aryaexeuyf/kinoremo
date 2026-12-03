# KinoRemo

**Remote Device Console** — multi-device Android screen viewing and remote control by APTECH Dev.

The project has two different transport paths:

- **Cloud dashboard (GitHub Pages + Firebase RTDB):** device presence, queued remote input, clipboard commands, app-management requests, and JPEG screen previews.
- **Local vitRemote web server:** H.264/WebCodecs streaming over WebSocket for lower latency on a local network.

Cloud JPEG preview is intentionally not described as a 30/60 FPS H.264 stream. Actual delivery rate depends on the phone, Android screenshot API, Firebase/network latency, browser, and device load.

## Web dashboard

Open: https://aryaexeuyf.github.io/kinoremo/

Features:
- Pair multiple phones by their 6-digit Phone Code.
- Browser-local device restore (enabled by default).
- Responsive dashboard with per-device online state and received FPS.
- Touch and mouse input with image-aware coordinate mapping.
- Mouse wheel to phone swipe.
- Per-device clipboard bridge (default ON; can be switched OFF).
- Per-device gesture recording and replay, stored in the current browser's local storage, with loop and a 30-minute recording limit.
- Per-device app list and supported app actions.

Gesture recordings and the paired-device list are stored in the browser profile that created them. Clearing site data or using another browser/profile removes access to those local records.

## Android app

Source is under `app/`. It uses an Accessibility Service for remote input and the Android screenshot APIs for cloud previews. Enable the service on the phone and turn on Cloud in KinoRemo before connecting the web dashboard.

Some Android actions have platform limits:
- Hide/unhide requires KinoRemo to be provisioned as **Device Owner**. Enabling ordinary Accessibility or Device Admin is not enough.
- Uninstall launches Android's confirmation UI. It is not a silent uninstall tool.
- Clipboard reads can be restricted by Android while the app is in the background or when clipboard privacy rules apply.

## Build

A GitHub Actions workflow builds the APK and runs a JavaScript syntax check for the dashboard on pull requests and pushes to `main`. APK artifacts are attached to successful workflow runs; tagged builds publish a GitHub Release.

## Firebase

Firebase Realtime Database is used for presence, commands, quality preferences and preview frames. Relevant paths:

- `/devices/{phoneCode}`
- `/commandQueue/{phoneCode}/{pushId}`
- `/touchQueue/{phoneCode}/{pushId}` (ordered pointer phases for live touch)
- `/commands/{phoneCode}` (legacy command compatibility)
- `/viewers/{phoneCode}/{viewerId}`
- `/quality/{phoneCode}`
- `/previews/{phoneCode}`

**Security warning:** the Firebase web config is public by design, and a six-digit code is not authentication. Do not expose an RTDB instance with public read/write rules to the internet. The sample open rules in old development notes are unsafe for production. Before real public use, implement Firebase Authentication, per-device authorization and restrictive RTDB Security Rules.

## License and upstream

KinoRemo contains modifications based on [vitRemote](https://github.com/vitvu/vitRemote), which is MIT licensed. Review the upstream license and retain required notices when redistributing.

**by APTECH Dev**


## Transport compatibility note

Current builds use `commandQueue/{phoneCode}` for ordered navigation/tool commands and `touchQueue/{phoneCode}/{pushId}` as an ordered child queue for live pointer phases. The dashboard also updates the legacy `commands/{phoneCode}` value for older APKs' basic command compatibility. Live touch through the dedicated `touchQueue` path requires the matching current Android APK.
