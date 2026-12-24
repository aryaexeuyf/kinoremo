#!/usr/bin/env python3
from pathlib import Path
import base64, sys, subprocess
out_dir = Path("app/src/main/res/raw")
out_dir.mkdir(parents=True, exist_ok=True)
out = out_dir / "siren_police.ogg"
parts_dir = Path("scripts/siren_parts")
ok = False
if parts_dir.exists():
    parts = sorted([p for p in parts_dir.glob("siren_police.part*.b64") if p.stat().st_size > 200])
    if parts:
        try:
            b64 = "".join(p.read_text().strip() for p in parts)
            data = base64.b64decode(b64, validate=False)
            if len(data) >= 8000 and data[:4] == b"OggS":
                out.write_bytes(data)
                print("siren from USER parts", len(data), "n=", len(parts))
                ok = True
        except Exception as e:
            print("parts failed", e)
if out.exists() and out.stat().st_size >= 50000:
    print("keep existing", out.stat().st_size)
    ok = True
if not ok:
    print("WARNING synthesizing fallback only")
    r = subprocess.run(["ffmpeg","-y","-f","lavfi","-i","sine=frequency=800:duration=8","-c:a","libopus","-b:a","32k","-ac","1",str(out)], capture_output=True, text=True)
    if r.returncode != 0 or not out.exists():
        sys.exit(1)
print("ok", out.stat().st_size)
