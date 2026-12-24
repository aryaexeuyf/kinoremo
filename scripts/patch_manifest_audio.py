#!/usr/bin/env python3
from pathlib import Path

p = Path("app/src/main/AndroidManifest.xml")
t = p.read_text()

for permission in ("RECORD_AUDIO", "MODIFY_AUDIO_SETTINGS", "REQUEST_DELETE_PACKAGES"):
    tag = '    <uses-permission android:name="android.permission.' + permission + '" />'
    if tag not in t:
        anchor = '    <uses-permission android:name="android.permission.INTERNET" />\n'
        if anchor not in t:
            raise SystemExit("INTERNET permission anchor missing")
        t = t.replace(anchor, anchor + tag + "\n", 1)
        print(permission + " added")
    else:
        print(permission + " present")

p.write_text(t)
print("manifest ok", p.stat().st_size)
