#!/usr/bin/env python3
from pathlib import Path
import base64, sys
parts=[]
for i in range(10):
    f=Path(f"scripts/lbo_{i}.b64")
    if f.exists(): parts.append(f.read_text().strip())
    else: break
if not parts:
    print("no lbo parts"); sys.exit(0)
data=base64.b64decode("".join(parts))
Path("scripts/patch_lock_blank_overlay.py").write_bytes(data)
print("decoded lock_blank_overlay", len(data))
