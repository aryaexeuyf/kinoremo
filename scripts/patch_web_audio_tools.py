#!/usr/bin/env python3
"""Patch docs/index.html: sirine/walkie/mirror buttons + load tools-audio.js"""
from pathlib import Path
import sys
p = Path("docs/index.html")
if not p.exists():
    print("no docs/index.html")
    sys.exit(0)
t = p.read_text()
changed = False

needle = '''              <button class="btn sm" data-a="flashlight_on">Flash On</button>
              <button class="btn sm" data-a="flashlight_off">Flash Off</button>'''
insert = '''              <button class="btn sm" data-a="flashlight_on">Flash On</button>
              <button class="btn sm" data-a="flashlight_off">Flash Off</button>
              <button class="btn sm" data-a="police_strobe_on">Sirine Polisi ON</button>
              <button class="btn sm" data-a="police_strobe_off">Sirine OFF</button>'''
if needle in t and "police_strobe_on" not in t:
    t = t.replace(needle, insert, 1)
    changed = True

card = '''
          <div class="x-card">
            <h5>Audio · Walkie · Mirror sound</h5>
            <div class="x-muted">Walkie 1 arah (tahan Speak). Mirror audio butuh Android 10+ &amp; izin mic.</div>
            <div class="x-row">
              <button class="btn sm" data-a="mirror_audio_on">Mirror Audio ON</button>
              <button class="btn sm" data-a="mirror_audio_off">Mirror Audio OFF</button>
              <button class="btn sm" data-a="walkie_listen_on">Walkie Listen</button>
              <button class="btn sm" data-a="walkie_listen_off">Stop Listen</button>
            </div>
            <div class="x-row" style="margin-top:8px">
              <button class="btn sm" id="wtSpeakBtn" style="min-width:140px">Hold to Speak</button>
              <span class="x-muted" id="wtStatus">Lepas = kirim clip ke HP</span>
            </div>
          </div>
'''
marker = '''          <div class="x-card">
            <h5>Overlay prank / lock</h5>'''
if marker in t and "Hold to Speak" not in t:
    t = t.replace(marker, card + marker, 1)
    changed = True

if "tools-audio.js" not in t:
    if "</body>" in t:
        t = t.replace("</body>", '<script src="tools-audio.js" defer></script>\n</body>', 1)
        changed = True

if changed:
    p.write_text(t)
    print("web tools patched", p.stat().st_size)
else:
    print("web tools already patched")
