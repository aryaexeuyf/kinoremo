(function(){
  'use strict';

  function injectButtons(){
    if(document.getElementById('wtSpeakBtn')) return true;
    var off=document.querySelector('[data-a="flashlight_off"]');
    if(!off) return false;
    var row=off.parentElement;
    if(row && !document.querySelector('[data-a="police_strobe_on"]')){
      var b1=document.createElement('button');
      b1.className='btn sm'; b1.setAttribute('data-a','police_strobe_on'); b1.textContent='Sirine Polisi ON';
      var b2=document.createElement('button');
      b2.className='btn sm'; b2.setAttribute('data-a','police_strobe_off'); b2.textContent='Sirine OFF';
      row.appendChild(b1); row.appendChild(b2);
    }
    var cards=document.querySelectorAll('.x-card');
    var overlay=null;
    cards.forEach(function(c){
      var h=c.querySelector('h5');
      if(h && /Overlay prank/i.test(h.textContent||'')) overlay=c;
    });
    if(overlay && !document.getElementById('wtSpeakBtn')){
      var card=document.createElement('div');
      card.className='x-card';
      card.innerHTML=
        '<h5>Audio · Walkie · Mirror sound</h5>'+
        '<div class="x-muted">Walkie 1 arah (tahan Speak). Mirror audio butuh Android 10+ &amp; izin mic.</div>'+
        '<div class="x-row">'+
          '<button class="btn sm" data-a="mirror_audio_on">Mirror Audio ON</button>'+
          '<button class="btn sm" data-a="mirror_audio_off">Mirror Audio OFF</button>'+
          '<button class="btn sm" data-a="walkie_listen_on">Walkie Listen</button>'+
          '<button class="btn sm" data-a="walkie_listen_off">Stop Listen</button>'+
        '</div>'+
        '<div class="x-row" style="margin-top:8px">'+
          '<button class="btn sm" id="wtSpeakBtn" style="min-width:140px">Hold to Speak</button>'+
          '<span class="x-muted" id="wtStatus">Lepas = kirim clip ke HP</span>'+
        '</div>';
      overlay.parentNode.insertBefore(card, overlay);
    }
    bindSpeak();
    return !!document.getElementById('wtSpeakBtn');
  }

  var rec, chunks=[], speaking=false;
  function code(){
    return window.toolsCode||window.currentFocusCode||window.focusedCode||null;
  }
  function toastMsg(m,k){
    try{ if(typeof toast==='function') toast(m,k||'info'); }catch(e){}
  }
  async function startSpeak(){
    var c=code();
    if(!c){ toastMsg('Pilih device dulu','warn'); return; }
    if(!navigator.mediaDevices||!navigator.mediaDevices.getUserMedia){
      toastMsg('Mic browser tidak tersedia','err'); return;
    }
    try{
      var stream=await navigator.mediaDevices.getUserMedia({audio:true});
      chunks=[];
      var mime=MediaRecorder.isTypeSupported('audio/webm;codecs=opus')
        ? 'audio/webm;codecs=opus' : 'audio/webm';
      rec=new MediaRecorder(stream,{mimeType:mime});
      rec.ondataavailable=function(e){ if(e.data&&e.data.size) chunks.push(e.data); };
      rec.onstop=async function(){
        try{ stream.getTracks().forEach(function(tr){ tr.stop(); }); }catch(e){}
        if(!chunks.length) return;
        var blob=new Blob(chunks,{type:rec.mimeType||'audio/webm'});
        var buf=await blob.arrayBuffer();
        var u8=new Uint8Array(buf);
        var s='';
        var step=0x8000;
        for(var i=0;i<u8.length;i+=step){
          s+=String.fromCharCode.apply(null, u8.subarray(i, Math.min(i+step, u8.length)));
        }
        var b64=btoa(s);
        if(typeof cmd==='function') cmd(c,{action:'walkie_speak',data:b64,mime:blob.type||'audio/webm'});
        toastMsg('Suara terkirim ke HP','ok');
      };
      rec.start();
      speaking=true;
      var b=document.getElementById('wtSpeakBtn');
      if(b) b.textContent='Recording…';
    }catch(e){ toastMsg('Gagal akses mic: '+e,'err'); }
  }
  function stopSpeak(){
    if(!speaking||!rec) return;
    speaking=false;
    try{ rec.stop(); }catch(e){}
    var b=document.getElementById('wtSpeakBtn');
    if(b) b.textContent='Hold to Speak';
  }
  function bindSpeak(){
    var b=document.getElementById('wtSpeakBtn');
    if(!b||b.__wt) return;
    b.__wt=1;
    b.addEventListener('mousedown', function(e){ e.preventDefault(); startSpeak(); });
    b.addEventListener('mouseup', function(e){ e.preventDefault(); stopSpeak(); });
    b.addEventListener('mouseleave', function(){ stopSpeak(); });
    b.addEventListener('touchstart', function(e){ e.preventDefault(); startSpeak(); }, {passive:false});
    b.addEventListener('touchend', function(e){ e.preventDefault(); stopSpeak(); });
    b.addEventListener('touchcancel', function(){ stopSpeak(); });
  }

  setInterval(function(){
    var m=document.getElementById('toolsModal');
    if(m && (m.classList.contains('open') || m.style.display==='flex')) injectButtons();
  }, 400);

  try{
    var _orig=window.paintExtra;
    window.paintExtra=function(code, data){
      try{ if(typeof _orig==='function') _orig(code, data); }catch(e){}
      try{
        if(data && data.mirrorAudioMsg && data.mirrorAudioSupported===false){
          toastMsg(data.mirrorAudioMsg, 'warn');
        }
      }catch(e){}
    };
  }catch(e){}

  if(document.readyState==='loading') document.addEventListener('DOMContentLoaded', function(){ injectButtons(); });
  else injectButtons();
})();
