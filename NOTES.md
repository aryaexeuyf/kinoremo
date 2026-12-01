# KinoRemo Development Notes

## Brand
- Name: **KinoRemo**
- Tagline: Cinematic Phone Control
- Watermark: **by APTECH Dev** (app + web)

## Architecture Decision (Critical)

**Pure Firebase Realtime Database video streaming is NOT viable** for production quality.

Reasons:
- RTDB has strict size & write-rate limits
- Base64 H.264 frames = high latency + high cost + bandwidth explosion
- Multi-user will hit quotas quickly

**Chosen hybrid approach:**
1. Keep original excellent local H.264 + WebSocket server (LAN / USB)
2. Firebase RTDB used for:
   - Device presence (`/devices/{code}`)
   - Device info / battery / model
   - Control commands (`/commands/{code}`)
   - Viewer heartbeat (`/viewers/{code}/{viewerId}`) → phone auto-starts / stops stream
   - Optional low-res JPEG preview (throttled)
3. Future: WebRTC signaling over Firebase for true global low-latency

## Firebase Setup Required by Owner

1. Go to Firebase Console → Project `xmiror-phone`
2. Create **Realtime Database** (not Firestore)
3. Set rules (temporary open for testing, then lock):

```json
{
  "rules": {
    ".read": true,
    ".write": true
  }
}
```

Later tighten to:
```json
{
  "rules": {
    "devices": {
      "$code": {
        ".read": true,
        ".write": true
      }
    },
    "commands": {
      "$code": {
        ".read": true,
        ".write": true
      }
    },
    "viewers": {
      "$code": {
        ".read": true,
        ".write": true
      }
    }
  }
}
```

4. Copy the **databaseURL** (looks like `https://xmiror-phone-default-rtdb.asia-southeast1.firebasedatabase.app`) and update `docs/index.html` if different from the placeholder.

## Next Steps

- [x] Web multi-device dashboard + localStorage + auto on/off
- [ ] Full Android source rebrand (package com.aptech.kinoremo)
- [ ] Modern Material 3 UI + watermark in app
- [ ] Icon set
- [ ] Firebase presence + command listener in RemoteService
- [ ] GitHub Actions full APK build + release

## Original Source
Based on vitRemote by vitvu (MIT License). Copyright notice retained.
