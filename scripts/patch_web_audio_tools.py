#!/usr/bin/env python3
from pathlib import Path
import sys
p = Path("docs/index.html")
if not p.exists():
    print("no index"); sys.exit(0)
t = p.read_text()
changed = False

if "window.cmd=cmd" not in t and "window.cmd = cmd" not in t:
    anchor = 'if("serviceWorker" in navigator)navigator.serviceWorker.register("./sw.js").catch(()=>{});'
    expose = (
        "window.cmd=cmd;window.db=db;window.fbRef=ref;window.fbOnValue=onValue;"
        "window.fbSet=set;window.toast=toast;"
        "\n"
    )
    if anchor in t:
        t = t.replace(anchor, expose + anchor, 1)
        changed = True
        print("exposed globals")
    else:
        print("anchor missing", file=sys.stderr)

needle = '''              <button class="btn sm" data-a="flashlight_on">Flash On</button>
              <button class="btn sm" data-a="flashlight_off">Flash Off</button>'''
insert = '''              <button class="btn sm" data-a="flashlight_on">Flash On</button>
              <button class="btn sm" data-a="flashlight_off">Flash Off</button>
              <button class="btn sm" data-a="police_strobe_on">Sirine Polisi ON</button>
              <button class="btn sm" data-a="police_strobe_off">Sirine OFF</button>'''
if "police_strobe_on" not in t and needle in t:
    t = t.replace(needle, insert, 1)
    changed = True

card = '''
          <div class="x-card">
            <h5>Audio · Walkie · Mirror sound</h5>
            <div class="x-muted">Tahan Speak = kirim ke HP (izin mic). Listen = dengar mic HP.</div>
            <div class="x-row">
              <button class="btn sm" data-a="mirror_audio_on">Mirror Audio ON</button>
              <button class="btn sm" data-a="mirror_audio_off">Mirror Audio OFF</button>
              <button class="btn sm" data-a="walkie_listen_on">Walkie Listen</button>
              <button class="btn sm" data-a="walkie_listen_off">Stop Listen</button>
            </div>
            <div class="x-row" style="margin-top:8px">
              <button class="btn sm" id="wtSpeakBtn" style="min-width:140px">Hold to Speak</button>
              <span class="x-muted" id="wtStatus">Izin mic · lepas = kirim</span>
            </div>
          </div>
'''
marker = '''          <div class="x-card">
            <h5>Overlay prank / lock</h5>'''
if "wtSpeakBtn" not in t and "tools-audio.js" not in t and marker in t:
    t = t.replace(marker, card + marker, 1)
    changed = True

if "tools-audio.js" not in t:
    t = t.replace("</body>", '<script src="tools-audio.js" defer></script>\n</body>', 1)
    changed = True

if "window.toolsCode=code" not in t and "function openTools(code)" in t:
    t = t.replace("function openTools(code){", "function openTools(code){window.toolsCode=code;", 1)
    changed = True

p.write_text(t)
print("web patch", changed, p.stat().st_size)
