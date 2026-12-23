#!/usr/bin/env python3
"""Create app/src/main/res/raw/siren_police.ogg for police prank."""
from pathlib import Path
import base64, sys, subprocess

out_dir = Path("app/src/main/res/raw")
out_dir.mkdir(parents=True, exist_ok=True)
out = out_dir / "siren_police.ogg"

parts_dir = Path("app/src/main/res/raw_parts")
ok = False
if parts_dir.exists():
    # Prefer numbered part00, part01, ... only (ignore leftover part0 placeholders)
    parts = sorted(parts_dir.glob("siren_police.part[0-9][0-9].b64"))
    if parts:
        try:
            b64 = "".join(p.read_text().strip() for p in parts)
            data = base64.b64decode(b64, validate=False)
            if len(data) >= 8000 and data[:4] == b"OggS":
                out.write_bytes(data)
                print("siren from parts", len(data))
                ok = True
            else:
                print("parts not valid ogg", len(data))
        except Exception as e:
            print("parts failed", e)

if not ok:
    # Always available on ubuntu-latest runners
    cmd = [
        "ffmpeg", "-y",
        "-f", "lavfi",
        "-i", "sine=frequency=780:duration=1",
        "-f", "lavfi",
        "-i", "sine=frequency=960:duration=1",
        "-filter_complex",
        "[0][1]concat=n=2:v=0:a=1,aloop=loop=13:size=44100*2,volume=2",
        "-t", "28",
        "-c:a", "libopus", "-b:a", "48k", "-ac", "1",
        str(out),
    ]
    # simpler portable fallback
    cmd2 = [
        "ffmpeg", "-y",
        "-f", "lavfi",
        "-i", "sine=frequency=880:duration=28",
        "-af", "tremolo=f=2.5:d=0.85,volume=2",
        "-c:a", "libopus", "-b:a", "48k", "-ac", "1",
        str(out),
    ]
    r = subprocess.run(cmd2, capture_output=True, text=True)
    if r.returncode != 0 or not out.exists():
        print("ffmpeg failed", r.returncode, file=sys.stderr)
        print((r.stderr or "")[-1000:], file=sys.stderr)
        # last resort: copy any existing or create minimal silence via ffmpeg pcm
        r3 = subprocess.run([
            "ffmpeg", "-y", "-f", "lavfi", "-i", "anullsrc=r=16000:cl=mono", "-t", "2",
            "-c:a", "libopus", "-b:a", "16k", str(out)
        ], capture_output=True, text=True)
        if r3.returncode != 0 or not out.exists():
            print((r3.stderr or "")[-500:], file=sys.stderr)
            sys.exit(1)
        print("siren silence fallback", out.stat().st_size)
    else:
        print("siren synthesized", out.stat().st_size)

if not out.exists() or out.stat().st_size < 500:
    print("siren missing", file=sys.stderr)
    sys.exit(1)
print("ok", out, out.stat().st_size)
