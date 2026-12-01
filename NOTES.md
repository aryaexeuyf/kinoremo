# KinoRemo Development Notes

## Brand
- Name: **KinoRemo**
- Tagline: Cinematic Phone Control
- Watermark: **by APTECH Dev** (app + web)

## Firebase (Updated)

**Realtime Database URL:**  
`https://xmiror-phone-default-rtdb.asia-southeast1.firebasedatabase.app`

Already set in `docs/index.html`.

### Recommended Rules (start open for testing, then tighten)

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

## Web Features (Live)

- Multi-device dashboard
- LocalStorage persistence
- Auto viewer heartbeat → phone can detect when web is open
- Auto cut on tab close / visibility hidden
- PWA ready (manifest + service worker + installable)
- Tap on screen area sends tap command
- Device info panel
- Watermark by APTECH Dev

## GitHub Pages

Already configured by owner.  
URL should be: `https://aryaexeuyf.github.io/kinoremo/`

## Next: Android App

- Full source rebrand from vitRemote (MIT)
- Package: `com.aptech.kinoremo`
- Firebase presence writer + command listener
- Modern UI + watermark
- Icon set
- GitHub Actions APK release

## Critical Note on Streaming

High quality continuous H.264 over pure Firebase RTDB is not practical.  
Current design uses RTDB for presence + commands + optional low-res preview.  
Local LAN streaming remains the high-performance path.
