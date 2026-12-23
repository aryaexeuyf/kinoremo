#!/usr/bin/env python3
"""Assemble siren_police.ogg from base64 parts, or synthesize fallback on CI."""
from pathlib import Path
import base64, sys, subprocess

out_dir = Path("app/src/main/res/raw")
out_dir.mkdir(parents=True, exist_ok=True)
out = out_dir / "siren_police.ogg"

parts_dir = Path("app/src/main/res/raw_parts")
parts = sorted(parts_dir.glob("siren_police.part*.b64")) if parts_dir.exists() else []
ok = False
if parts:
    try:
        b64 = "".join(p.read_text().strip() for p in parts)
        data = base64.b64decode(b64)
        if len(data) >= 50000:
            out.write_bytes(data)
            print("siren assembled from parts", out, len(data))
            ok = True
        else:
            print("parts too small", len(data))
    except Exception as e:
        print("parts decode failed", e)

if not ok:
    cmd = [
        "ffmpeg", "-y",
        "-f", "lavfi",
        "-i", "sine=frequency=900:duration=28",
        "-af", "tremolo=f=3:d=0.9,volume=2",
        "-c:a", "libopus", "-b:a", "48k", "-ac", "1",
        str(out),
    ]
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0 or not out.exists():
        print((r.stderr or "")[-800:], file=sys.stderr)
        sys.exit(1)
    print("siren synthesized", out, out.stat().st_size)

if not out.exists() or out.stat().st_size < 1000:
    print("siren missing", file=sys.stderr)
    sys.exit(1)
