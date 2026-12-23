#!/usr/bin/env python3
"""Add RECORD_AUDIO to MainActivity runtime permission request list."""
from pathlib import Path
import sys
p = Path("app/src/main/java/com/aptech/kinoremo/MainActivity.kt")
t = p.read_text()
if "RECORD_AUDIO" in t:
    print("RECORD_AUDIO already in MainActivity")
    sys.exit(0)
# after CAMERA permission add
if "Manifest.permission.CAMERA" in t:
    t = t.replace(
        "need.add(Manifest.permission.CAMERA)",
        "need.add(Manifest.permission.CAMERA)\n        need.add(Manifest.permission.RECORD_AUDIO)",
        1,
    )
    p.write_text(t)
    print("RECORD_AUDIO added to runtime perms")
else:
    print("CAMERA marker missing", file=sys.stderr)
    sys.exit(1)
