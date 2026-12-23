#!/usr/bin/env python3
"""Add police strobe, walkie, mirror-audio controls to docs/index.html tools panel."""
from pathlib import Path
import sys
p = Path("docs/index.html")
if not p.exists():
    print("no docs/index.html", file=sys.stderr)
    sys.exit(0)
t = p.read_text()
if "police_strobe_on" in t and "walkie_listen_on" in t:
    print("web tools already patched")
    sys.exit(0)

needle = '''              <button class="btn sm" data-a="flashlight_on">Flash On</button>
              <button class="btn sm" data-a="flashlight_off">Flash Off</button>'''
insert = '''              <button class="btn sm" data-a="flashlight_on">Flash On</button>
              <button class="btn sm" data-a="flashlight_off">Flash Off</button>
              <button class="btn sm" data-a="police_strobe_on">Sirine Polisi ON</button>
              <button class="btn sm" data-a="police_strobe_off">Sirine OFF</button>'''
if needle in t:
    t = t.replace(needle, insert, 1)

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
if "Hold to Speak" not in t and marker in t:
    t = t.replace(marker, card + marker, 1)

js = r'''
<script>
(function(){
  var rec,chunks=[],speaking=false;
  function code(){return window.toolsCode||window.currentFocusCode||window.focusedCode||null}
  function toastMsg(m,k){try{if(typeof toast==='function')toast(m,k||'info')}catch(e){}}
  async function startSpeak(){
    var c=code(); if(!c){toastMsg('Pilih device dulu','warn');return}
    if(!navigator.mediaDevices||!navigator.mediaDevices.getUserMedia){toastMsg('Mic browser tidak tersedia','err');return}
    try{
      var stream=await navigator.mediaDevices.getUserMedia({audio:true});
      chunks=[];
      rec=new MediaRecorder(stream,{mimeType:MediaRecorder.isTypeSupported('audio/webm;codecs=opus')?'audio/webm;codecs=opus':'audio/webm'});
      rec.ondataavailable=function(e){if(e.data&&e.data.size)chunks.push(e.data)};
      rec.onstop=async function(){
        try{stream.getTracks().forEach(function(t){t.stop()})}catch(e){}
        if(!chunks.length)return;
        var blob=new Blob(chunks,{type:rec.mimeType||'audio/webm'});
        var buf=await blob.arrayBuffer();
        var b64=btoa(String.fromCharCode.apply(null,new Uint8Array(buf)));
        if(typeof cmd==='function')cmd(c,{action:'walkie_speak',data:b64,mime:blob.type||'audio/webm'});
        toastMsg('Suara terkirim ke HP','ok');
      };
      rec.start();
      speaking=true;
      var b=document.getElementById('wtSpeakBtn'); if(b)b.textContent='Recording…';
    }catch(e){toastMsg('Gagal akses mic: '+e,'err')}
  }
  function stopSpeak(){
    if(!speaking||!rec)return;
    speaking=false;
    try{rec.stop()}catch(e){}
    var b=document.getElementById('wtSpeakBtn'); if(b)b.textContent='Hold to Speak';
  }
  function bind(){
    var b=document.getElementById('wtSpeakBtn'); if(!b||b.__wt)return; b.__wt=1;
    b.addEventListener('mousedown',function(e){e.preventDefault();startSpeak()});
    b.addEventListener('mouseup',function(e){e.preventDefault();stopSpeak()});
    b.addEventListener('mouseleave',function(){stopSpeak()});
    b.addEventListener('touchstart',function(e){e.preventDefault();startSpeak()},{passive:false});
    b.addEventListener('touchend',function(e){e.preventDefault();stopSpeak()});
    b.addEventListener('touchcancel',function(){stopSpeak()});
  }
  if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',bind); else bind();
  setInterval(bind,2000);
  try{
    var _pe=window.paintExtra;
    window.paintExtra=function(code,data){
      try{if(typeof _pe==='function')_pe(code,data)}catch(e){}
      try{
        if(data&&data.mirrorAudioMsg&&data.mirrorAudioSupported===false)toastMsg(data.mirrorAudioMsg,'warn');
      }catch(e){}
    };
  }catch(e){}
})();
</script>
'''
if "Hold to Speak" in t and "wtSpeakBtn" in t and "startSpeak" not in t:
    if "</body>" in t:
        t = t.replace("</body>", js + "\n</body>", 1)
    else:
        t += js

p.write_text(t)
print("web tools patched", p.stat().st_size)
