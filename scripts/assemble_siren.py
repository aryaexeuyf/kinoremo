#!/usr/bin/env python3
"""Create res/raw/siren_police.ogg — prefer base64 parts, else synthesize police wail."""
from pathlib import Path
import base64, sys, subprocess

out_dir = Path("app/src/main/res/raw")
out_dir.mkdir(parents=True, exist_ok=True)
out = out_dir / "siren_police.ogg"

parts_dir = Path("scripts/siren_parts")
ok = False
if parts_dir.exists():
    parts = sorted(parts_dir.glob("siren_police.part*.b64"))
    parts = [p for p in parts if p.stat().st_size > 100]
    if parts:
        try:
            b64 = "".join(p.read_text().strip() for p in parts)
            data = base64.b64decode(b64, validate=False)
            if len(data) >= 8000 and data[:4] == b"OggS":
                out.write_bytes(data)
                print("siren from parts", len(data))
                ok = True
            else:
                print("parts not valid ogg", len(data) if data else 0)
        except Exception as e:
            print("parts failed", e)

if not ok:
    cmd = [
        "ffmpeg", "-y",
        "-f", "lavfi",
        "-i", "sine=frequency=700:sample_rate=44100:duration=28",
        "-f", "lavfi",
        "-i", "sine=frequency=1000:sample_rate=44100:duration=28",
        "-filter_complex",
        "[0][1]amix=inputs=2:duration=longest,tremolo=f=1.2:d=0.95,volume=2.5",
        "-c:a", "libopus", "-b:a", "64k", "-ac", "1",
        str(out),
    ]
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0 or not out.exists():
        r2 = subprocess.run([
            "ffmpeg", "-y",
            "-f", "lavfi",
            "-i", "sine=frequency=850:duration=28",
            "-af", "tremolo=f=2:d=0.9,volume=2",
            "-c:a", "libopus", "-b:a", "48k", "-ac", "1",
            str(out),
        ], capture_output=True, text=True)
        if r2.returncode != 0 or not out.exists():
            print((r.stderr or "")[-500:], file=sys.stderr)
            sys.exit(1)
        print("siren single-tone fallback", out.stat().st_size)
    else:
        print("siren synthesized police-wail", out.stat().st_size)

print("ok", out, out.stat().st_size)
