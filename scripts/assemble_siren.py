#!/usr/bin/env python3
from pathlib import Path
import base64, sys
parts_dir = Path("app/src/main/res/raw_parts")
out_dir = Path("app/src/main/res/raw")
out_dir.mkdir(parents=True, exist_ok=True)
parts = sorted(parts_dir.glob("siren_police.part*.b64"))
if not parts:
    print("no siren parts", file=sys.stderr)
    sys.exit(1)
b64 = "".join(p.read_text().strip() for p in parts)
data = base64.b64decode(b64)
out = out_dir / "siren_police.ogg"
out.write_bytes(data)
print("siren assembled", out, len(data))
