# KinoRemo Development Notes

## Brand
- Name: **KinoRemo**
- Tagline: Remote Device Console
- Watermark: **by APTECH Dev**

## Cloud transport

Realtime Database:
`https://xmiror-phone-default-rtdb.asia-southeast1.firebasedatabase.app`

Paths:
- `/devices/{phoneCode}` — presence, status, screen dimensions, FPS, app inventory and clipboard results
- `/commands/{phoneCode}/queue/{pushId}` — ordered input/action records
- `/viewers/{phoneCode}/{viewerId}` — browser viewer heartbeat
- `/quality/{phoneCode}` — JPEG preview profile
- `/previews/{phoneCode}` — latest JPEG preview

The dashboard uses child records in the command queue so pointer events are not overwritten by a single shared command value. The Android bridge removes each processed queue entry. Queue writes and preview publishing should be checked against the deployed RTDB rules before rollout.

## Streaming limits

The cloud dashboard uses the Android Accessibility screenshot API and JPEG previews over Firebase RTDB. The app keeps only the latest pending preview write to avoid an ever-growing queue of stale frames. It reports received/produced FPS, but this is not a guaranteed frame rate and is not H.264 streaming.

The embedded/local vitRemote path remains the H.264 + WebSocket path for lower-latency use on the same LAN. Firebase RTDB is not a practical transport for continuous high-quality H.264 video.

## Browser dashboard

- Responsive device console with actual image-content coordinate mapping.
- Pointer events map to the visible contained image region, not the unused letterbox bars.
- Mouse wheel sends vertical swipe gestures.
- Device list and settings persist per browser profile.
- Auto-restore is enabled by default.
- Firebase listeners are detached when a device is removed.
- Clipboard bridge is enabled by default and can be toggled in the sidebar.
- Gesture records are per device and saved to browser local storage. Max duration is 30 minutes. Playback begins from Home, supports loop and locks manual controls until stopped or playback ends.
- Service worker cache version must be incremented when publishing dashboard changes.

## App manager limits

- The app list is scoped to launchable apps visible through Android package visibility.
- Hide/unhide calls `DevicePolicyManager.setApplicationHidden`. This requires KinoRemo to be provisioned as the **Device Owner**; normal Device Admin or Accessibility permission does not grant this capability.
- Uninstall opens Android's system confirmation UI. System apps and KinoRemo itself are excluded.
- Clipboard retrieval can be blocked by Android's background clipboard privacy restrictions. The UI reports when Android refuses a read.

## Firebase security (critical)

Never deploy public unauthenticated rules such as `".read": true` and `".write": true` for devices, commands, previews, or viewer data. Those rules expose device data and allow unauthenticated users who can guess a code to submit remote-control commands.

The current client uses a public Firebase configuration and six-digit pairing codes; those are identifiers, not authentication. For internet-facing production use, add Firebase Authentication and a secure pairing/authorization design, then write restrictive RTDB Security Rules that scope every device path to its authorized owner. Do not consider the sample open rules from earlier development notes safe.

## Build and checks

GitHub Actions:
- Pull requests to `main`: validate dashboard module JavaScript syntax and build the Android release APK.
- Pushes to `main`: build APK.
- Tags matching `v*`: build and publish a GitHub Release.

Always verify on real Android hardware before claiming touch alignment, clipboard behavior, device-owner actions or stream quality are fully validated. Behavior depends on Android version, OEM policy, network, screenshot permissions and browser support.
