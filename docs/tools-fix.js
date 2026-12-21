(function(){
  'use strict';
  var TAG='[kr-fix]';
  function $(id){return document.getElementById(id)}
  function resolveCode(hint){
    return hint||window.toolsCode||window.currentFocusCode||window.focusedCode||
      (window.devices&&window.devices[0]&&window.devices[0].code)||null;
  }
  function forceOpenTools(hint){
    var code=resolveCode(hint);
    if(!code){if(typeof toast==='function')toast('Pilih / buka phone dulu','warn');return}
    window.toolsCode=code;window.currentFocusCode=code;window.focusedCode=code;
    var label=$('toolsCode');if(label)label.textContent=code;
    try{if(typeof ensureSubscribed==='function')ensureSubscribed(code)}catch(e){}
    try{if(typeof ensureExtraSub==='function')ensureExtraSub(code)}catch(e){}
    try{if(typeof openTools==='function')openTools(code)}catch(e){console.warn(TAG,e)}
    var m=$('toolsModal');
    if(!m){if(typeof toast==='function')toast('Panel Tools tidak ada','err');return}
    m.classList.add('open');m.style.display='flex';m.style.zIndex='9999';
    m.setAttribute('aria-hidden','false');document.body.classList.add('lock');
    try{if(typeof paintStatus==='function')paintStatus(code)}catch(e){}
    try{if(typeof refreshTools==='function')refreshTools()}catch(e){}
    window.xcmd=function(payload){
      var c=resolveCode();
      if(!c){if(typeof toast==='function')toast('Tidak ada device di Tools','warn');return}
      if(typeof cmd==='function')cmd(c,payload);
    };
  }
  function bindTools(el){
    if(!el||el.__krV6)return;el.__krV6=true;
    el.style.pointerEvents='auto';el.style.zIndex='60';
    function go(ev){
      ev.preventDefault();ev.stopPropagation();
      try{ev.stopImmediatePropagation()}catch(e){}
      var card=el.closest('[data-code],.dcard');
      var code=(card&&(card.getAttribute('data-code')||(card.dataset&&card.dataset.code)))||null;
      forceOpenTools(code);
    }
    el.addEventListener('click',go,true);
    el.addEventListener('pointerup',go,true);
  }
  function wirePaste(){
    var inp=$('pasteInput');
    if(!inp||inp.__krPaste)return;inp.__krPaste=true;
    function fromClip(thenSend){
      if(!navigator.clipboard||!navigator.clipboard.readText){
        if(typeof toast==='function')toast('Clipboard tidak tersedia','warn');
        return;
      }
      navigator.clipboard.readText().then(function(t){
        t=(t||'').trim();
        if(!t){if(typeof toast==='function')toast('Clipboard kosong','warn');return}
        inp.value=t;
        if(thenSend){
          var code=resolveCode();
          if(!code){if(typeof toast==='function')toast('Pilih phone dulu','warn');return}
          if(typeof cmd==='function')cmd(code,{action:'paste',text:t});
          inp.value='';
          if(typeof toast==='function')toast('Teks dikirim ke phone','ok');
        }else if(typeof toast==='function')toast('Teks clipboard siap','ok');
      }).catch(function(){
        if(typeof toast==='function')toast('Izinkan akses clipboard di browser','warn');
      });
    }
    if(typeof window.sendPaste==='function'&&!window.__krSendPaste){
      window.__krSendPaste=true;
      var _sp=window.sendPaste;
      window.sendPaste=function(){
        var text=(inp.value||'').trim();
        if(text)return _sp.apply(this,arguments);
        fromClip(true);
      };
    }
    document.querySelectorAll('[data-paste-clip],#pasteClipBtn').forEach(function(b){
      if(b.__krClip)return;b.__krClip=true;
      b.addEventListener('click',function(e){e.preventDefault();fromClip(false)});
    });
  }
  function installTouchGuard(screen,code){
    if(!screen||screen.__krG6)return;screen.__krG6=true;
    var down=false,x=5000,y=5000,pid=null;
    function map(e){
      if(typeof mapTouch==='function'){var p=mapTouch(screen,e);if(p)return p}
      var b=screen.getBoundingClientRect();
      if(b.width<1||b.height<1)return[x,y];
      return[Math.max(0,Math.min(10000,Math.round(((e.clientX-b.left)/b.width)*10000))),
             Math.max(0,Math.min(10000,Math.round(((e.clientY-b.top)/b.height)*10000)))];
    }
    function end(e){
      if(!down)return;down=false;pid=null;
      var p=e?map(e):[x,y];x=p[0];y=p[1];
      if(typeof cmd==='function'){
        try{cmd(code,{action:'tu',x:p[0],y:p[1]})}catch(err){}
        setTimeout(function(){try{cmd(code,{action:'tu',x:p[0],y:p[1]})}catch(err){}},30);
        setTimeout(function(){try{cmd(code,{action:'tu',x:p[0],y:p[1]})}catch(err){}},90);
      }
    }
    screen.addEventListener('pointerdown',function(e){down=true;pid=e.pointerId;var p=map(e);x=p[0];y=p[1];try{screen.setPointerCapture(e.pointerId)}catch(err){}},true);
    screen.addEventListener('pointermove',function(e){if(!down)return;var p=map(e);x=p[0];y=p[1]},true);
    ['pointerup','pointercancel','lostpointercapture','pointerleave'].forEach(function(ev){screen.addEventListener(ev,end,true)});
    window.addEventListener('pointerup',function(e){if(down&&(pid==null||e.pointerId===pid))end(e)},true);
  }
  function patchBindScreen(){
    if(typeof bindScreen!=='function'||window.__krBind6)return;window.__krBind6=true;
    var _bs=bindScreen;
    window.bindScreen=function(screen,code){var r=_bs(screen,code);try{installTouchGuard(screen,code)}catch(e){}return r};
  }
  function streamWatch(){
    try{
      if(!window.st||!window.devices||typeof cmd!=='function')return;
      var now=Date.now();
      window.devices.forEach(function(d){
        var s=window.st[d.code];if(!s||!s.online)return;
        var last=Number(s.lastPreview||0);
        // Online but no frame for 6s → nudge phone to recover stream pipeline.
        if(last>0&&now-last>6000){
          if(s._recoverAt&&now-s._recoverAt<5000)return;
          s._recoverAt=now;
          try{cmd(d.code,{action:'wake'})}catch(e){}
          try{cmd(d.code,{action:'stream_recover'})}catch(e){}
        }else if(!last&&s.online){
          if(s._recoverAt&&now-s._recoverAt<8000)return;
          s._recoverAt=now;
          try{cmd(d.code,{action:'wake'})}catch(e){}
        }
      });
    }catch(e){}
  }
  function tick(){
    bindTools($('focusToolsBtn'));
    document.querySelectorAll('[data-card-tools],[data-tools],.tools-trigger,.dcard-tools').forEach(bindTools);
    wirePaste();
    patchBindScreen();
    streamWatch();
  }
  tick();
  setInterval(tick,700);
  console.log(TAG,'v7 ready');
})();
