#!/usr/bin/env python3
from pathlib import Path
p = Path("app/src/main/AndroidManifest.xml")
t = p.read_text()
if "RECORD_AUDIO" not in t:
    if "android.permission.CAMERA" in t:
        t = t.replace(
            'android.permission.CAMERA" />',
            'android.permission.CAMERA" />\n    <uses-permission android:name="android.permission.RECORD_AUDIO" />',
            1,
        )
    else:
        t = t.replace(
            "<application",
            '<uses-permission android:name="android.permission.RECORD_AUDIO" />\n    <application',
            1,
        )
    p.write_text(t)
    print("RECORD_AUDIO added")
else:
    print("RECORD_AUDIO present")
print("manifest ok", p.stat().st_size)
