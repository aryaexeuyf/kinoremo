#!/usr/bin/env python3
"""Create app/src/main/res/raw/siren_police.ogg from parts or keep committed file."""
from pathlib import Path
import base64, sys, subprocess

out_dir = Path("app/src/main/res/raw")
out_dir.mkdir(parents=True, exist_ok=True)
out = out_dir / "siren_police.ogg"

if out.exists() and out.stat().st_size >= 50000:
    print("keep existing siren", out.stat().st_size)
    sys.exit(0)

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
                print("siren from parts", len(data), "n=", len(parts))
                ok = True
            else:
                print("parts invalid", len(data) if data else 0)
        except Exception as e:
            print("parts failed", e)

if not ok:
    print("WARNING: no real siren parts — synthesizing temporary tone")
    r = subprocess.run([
        "ffmpeg", "-y",
        "-f", "lavfi", "-i", "sine=frequency=700:duration=14",
        "-f", "lavfi", "-i", "sine=frequency=1000:duration=14",
        "-filter_complex", "[0][1]amix=inputs=2,tremolo=f=1.2:d=0.95,volume=2.5",
        "-c:a", "libopus", "-b:a", "48k", "-ac", "1", str(out),
    ], capture_output=True, text=True)
    if r.returncode != 0 or not out.exists():
        print((r.stderr or "")[-600:], file=sys.stderr)
        sys.exit(1)
    print("siren synthesized", out.stat().st_size)

print("ok", out, out.stat().st_size)
