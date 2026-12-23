#!/usr/bin/env python3
"""Write res/raw/siren_police.ogg from scripts/siren_parts/*.b64 (user siren)."""
from pathlib import Path
import base64, sys

out_dir = Path("app/src/main/res/raw")
out_dir.mkdir(parents=True, exist_ok=True)
out = out_dir / "siren_police.ogg"

parts_dir = Path("scripts/siren_parts")
parts = sorted(parts_dir.glob("siren_police.part*.b64")) if parts_dir.exists() else []
if parts:
    b64 = "".join(p.read_text().strip() for p in parts)
    data = base64.b64decode(b64)
    if len(data) >= 2000 and data[:4] == b"OggS":
        out.write_bytes(data)
        print("siren from parts", len(data), out)
        raise SystemExit(0)
    print("parts invalid", len(data) if data else 0, file=sys.stderr)

print("no valid siren parts", file=sys.stderr)
sys.exit(1)
