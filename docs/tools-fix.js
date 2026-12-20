(function(){
  'use strict';
  var TAG='[kr-fix]';

  function $(id){return document.getElementById(id)}

  /* ---- Tools: rebind forever (GH Pages loads UI async) ---- */
  function forceOpenTools(code){
    try{
      code = code || window.currentFocusCode || window.focusedCode || window.toolsCode;
      if(!code){
        var card=document.querySelector('.dcard[data-code],.phone-card[data-code]');
        if(card) code=card.getAttribute('data-code');
      }
      if(!code){ if(typeof toast==='function') toast('Pilih phone dulu','warn'); return; }
      window.toolsCode=code;
      try{ if(typeof openTools==='function') openTools(code); }catch(e){ console.warn(TAG,e); }
      var m=$('toolsModal');
      if(!m){ if(typeof toast==='function') toast('Panel Tools tidak ada','err'); return; }
      m.classList.add('open');
      m.style.display='flex';
      m.style.zIndex='9999';
      m.setAttribute('aria-hidden','false');
      document.body.classList.add('lock');
      var label=$('toolsCode'); if(label) label.textContent=code;
    }catch(err){ console.error(TAG,'forceOpenTools',err); }
  }

  function bindTools(el){
    if(!el || el.__krToolsV4) return;
    el.__krToolsV4=true;
    el.style.pointerEvents='auto';
    el.style.zIndex=String(Math.max(50, parseInt(getComputedStyle(el).zIndex||'0',10)||0));
    ['click','pointerup'].forEach(function(ev){
      el.addEventListener(ev, function(e){
        e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
        forceOpenTools();
      }, true);
    });
  }

  function scanTools(){
    bindTools($('focusToolsBtn'));
    document.querySelectorAll('[data-card-tools],[data-tools],.tools-trigger,.dcard-tools').forEach(bindTools);
    var close=$('toolsClose');
    if(close && !close.__krClose){
      close.__krClose=true;
      close.addEventListener('click', function(e){
        e.preventDefault(); e.stopPropagation();
        var m=$('toolsModal');
        if(typeof closeModal==='function') closeModal(m);
        else if(m){ m.classList.remove('open'); m.style.display='none'; document.body.classList.remove('lock'); }
      }, true);
    }
  }

  /* ---- Offline: presence != stream ---- */
  function patchOffline(){
    try{
      if(typeof stateOf!=='function') return;
      if(window.__krStateOfPatched) return;
      window.__krStateOfPatched=true;
      var _so=stateOf;
      window.stateOf=function(s){
        if(!s) return 'loading';
        if(!s.ready) return 'loading';
        // Online if device heartbeat recent OR hasService / lastSeen within 90s
        var now=Date.now();
        var seen=Number(s.lastSeen||0);
        var alive = s.online===true || (seen>0 && (now-seen)<90000);
        if(!alive) return 'offline';
        if(s.screenOn===false) return 'off';
        return 'online';
      };
      // Soften periodic aging: only offline after 90s without device updates
      if(typeof OFFLINE_MS!=='undefined'){
        try{ window.OFFLINE_MS=90000; }catch(e){}
      }
    }catch(e){ console.warn(TAG,'offline',e); }
  }

  /* ---- Stream recover when preview stale but device online ---- */
  function streamWatch(){
    try{
      if(!window.st || !window.devices) return;
      var now=Date.now();
      (window.devices||[]).forEach(function(d){
        var code=d.code;
        var s=window.st[code];
        if(!s || !s.online) return;
        var last=Number(s.lastPreview||0);
        if(last>0 && now-last>12000){
          // nudge phone to wake stream
          if(typeof cmd==='function'){
            try{ cmd(code,{action:'wake'}); }catch(e){}
            try{
              if(typeof quality==='string' && window.db && typeof ref==='function' && typeof set==='function'){
                set(ref(window.db,'quality/'+code),{mode:quality,ts:Date.now()});
              }
            }catch(e){}
          }
          s._recoverAt=now;
        }
      });
    }catch(e){}
  }

  /* ---- Touch stuck: capture phase double-tu + edge leave ---- */
  function installTouchGuard(screen, code){
    if(!screen || screen.__krGuardV4) return;
    screen.__krGuardV4=true;
    var down=false, x=5000, y=5000, pid=null;
    function map(e){
      if(typeof mapTouch==='function'){
        var p=mapTouch(screen,e);
        if(p) return p;
      }
      var b=screen.getBoundingClientRect();
      if(b.width<1||b.height<1) return [x,y];
      return [
        Math.max(0, Math.min(10000, Math.round(((e.clientX-b.left)/b.width)*10000))),
        Math.max(0, Math.min(10000, Math.round(((e.clientY-b.top)/b.height)*10000)))
      ];
    }
    function end(e){
      if(!down) return;
      down=false; pid=null;
      var p = e ? map(e) : [x,y];
      x=p[0]; y=p[1];
      if(typeof cmd==='function'){
        try{ cmd(code,{action:'tu',x:p[0],y:p[1]}); }catch(err){}
        setTimeout(function(){ try{ cmd(code,{action:'tu',x:p[0],y:p[1]}); }catch(err){} }, 30);
        setTimeout(function(){ try{ cmd(code,{action:'tu',x:p[0],y:p[1]}); }catch(err){} }, 90);
      }
    }
    screen.addEventListener('pointerdown', function(e){
      down=true; pid=e.pointerId;
      var p=map(e); x=p[0]; y=p[1];
      try{ screen.setPointerCapture(e.pointerId); }catch(err){}
    }, true);
    screen.addEventListener('pointermove', function(e){
      if(!down) return;
      var p=map(e); x=p[0]; y=p[1];
    }, true);
    screen.addEventListener('pointerup', end, true);
    screen.addEventListener('pointercancel', end, true);
    screen.addEventListener('lostpointercapture', end, true);
    screen.addEventListener('pointerleave', function(e){ if(down) end(e); }, true);
    window.addEventListener('pointerup', function(e){ if(down && (pid==null || e.pointerId===pid)) end(e); }, true);
  }

  function patchBindScreen(){
    if(typeof bindScreen!=='function' || window.__krBindPatched) return;
    window.__krBindPatched=true;
    var _bs=bindScreen;
    window.bindScreen=function(screen, code){
      var r=_bs(screen, code);
      try{ installTouchGuard(screen, code); }catch(e){}
      return r;
    };
    // also guard already-mounted screens
    document.querySelectorAll('.screen-el, [data-screen]').forEach(function(el){
      var code=el.getAttribute('data-code')||window.currentFocusCode;
      if(code) try{ installTouchGuard(el, code); }catch(e){}
    });
  }

  /* ---- Mirror switch feedback ---- */
  function patchMirror(){
    try{
      if(typeof xcmd!=='function') return;
      var arms=document.querySelectorAll('[data-arm="capture_mode"], [data-q-mirror]');
      // handled by UI; ensure cmd always sends capture_mode
    }catch(e){}
  }

  function tick(){
    scanTools();
    patchOffline();
    patchBindScreen();
    streamWatch();
  }

  tick();
  setInterval(tick, 800);
  document.addEventListener('DOMContentLoaded', tick);
  window.addEventListener('load', tick);

  console.log(TAG, 'v4 ready');
})();
