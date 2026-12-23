#!/usr/bin/env python3
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
t = p.read_text()
if "Manifest.permission.RECORD_AUDIO" in t:
    print("RECORD_AUDIO already in MainActivity")
else:
    if "need.add(Manifest.permission.CAMERA)" in t:
        t = t.replace(
            "need.add(Manifest.permission.CAMERA)",
            "need.add(Manifest.permission.CAMERA)\n"
            "        need.add(Manifest.permission.RECORD_AUDIO)",
            1,
        )
        p.write_text(t)
        print("RECORD_AUDIO added to runtime list")
    else:
        print("CAMERA marker missing", file=sys.stderr)
        sys.exit(1)

mp = Path("app/src/main/AndroidManifest.xml")
mt = mp.read_text()
if "RECORD_AUDIO" not in mt:
    if 'android.permission.CAMERA" />' in mt:
        mt = mt.replace(
            'android.permission.CAMERA" />',
            'android.permission.CAMERA" />\n    <uses-permission android:name="android.permission.RECORD_AUDIO" />',
            1,
        )
    else:
        mt = mt.replace(
            "<application",
            '    <uses-permission android:name="android.permission.RECORD_AUDIO" />\n    <application',
            1,
        )
    mp.write_text(mt)
    print("RECORD_AUDIO added to manifest")
else:
    print("manifest already has RECORD_AUDIO")
