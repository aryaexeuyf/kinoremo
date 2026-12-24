#!/usr/bin/env python3
from pathlib import Path
import base64
parts = []
for i in range(3):
    p = Path(f"scripts/stab_b64_{i}.txt")
    if p.exists():
        parts.append(p.read_text().strip())
if len(parts) < 3:
    print("missing stab parts")
else:
    data = base64.b64decode("".join(parts))
    Path("scripts/patch_extra_stability.py").write_bytes(data)
    print("restored stability", len(data))
