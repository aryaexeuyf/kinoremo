(function(){
  'use strict';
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
  function bind(){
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
  if(document.readyState==='loading') document.addEventListener('DOMContentLoaded', bind);
  else bind();
  setInterval(bind, 2000);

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

  window.playWtUp=function(b64, mime){
    try{
      var bin=atob(b64);
      var arr=new Uint8Array(bin.length);
      for(var i=0;i<bin.length;i++) arr[i]=bin.charCodeAt(i);
      var blob=new Blob([arr],{type:mime||'audio/mp4'});
      var url=URL.createObjectURL(blob);
      var a=new Audio(url);
      a.onended=function(){ URL.revokeObjectURL(url); };
      a.play().catch(function(){});
    }catch(e){}
  };
})();
