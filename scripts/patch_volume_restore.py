#!/usr/bin/env python3
"""Ensure volume save/restore never leaves 100% after prank/HT."""
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/ExtraControl.kt")
t = p.read_text()

t2 = t.replace(
    "am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), AudioManager.FLAG_SHOW_UI)",
    "am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC), 0)",
)
t2 = t2.replace(
    "am.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusicVol, AudioManager.FLAG_SHOW_UI)",
    "am.setStreamVolume(AudioManager.STREAM_MUSIC, savedMusicVol, 0)",
)
if t2 != t:
    t = t2
    print("stripped FLAG_SHOW_UI")

if "walkieListening = true" in t and "savedVolHt" in t:
    if "savedVolHt = am.getStreamVolume" not in t:
        t = t.replace(
            "walkieListening = true",
            "walkieListening = true\n"
            "            try {\n"
            "                val am = audioManager()\n"
            "                if (am != null && savedVolHt < 0) savedVolHt = am.getStreamVolume(AudioManager.STREAM_MUSIC)\n"
            "                maxMusicVolHidden()\n"
            "            } catch (_: Exception) {}",
            1,
        )
        print("ht vol save on")
    if "restoreMusicVol(savedVolHt)" not in t:
        t = t.replace(
            "walkieListening = false",
            "walkieListening = false\n"
            "            try { restoreMusicVol(savedVolHt); savedVolHt = -1 } catch (_: Exception) {}",
            1,
        )
        print("ht vol restore off")

if "mp.start()" in t and "mp.setVolume(1f, 1f)" not in t:
    t = t.replace("mp.start()", "mp.setVolume(1f, 1f); mp.start()", 1)
    print("mp volume 1f")

if t.count("{") != t.count("}"):
    print("brace", t.count("{"), t.count("}"), file=sys.stderr)
    sys.exit(1)
p.write_text(t)
print("volume restore ok")
