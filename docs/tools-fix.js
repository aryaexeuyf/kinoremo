(function(){
  try{
    var style=document.createElement('style');
    style.textContent='.modal{z-index:130!important}.modal.open{display:flex!important;z-index:130!important}';
    document.head.appendChild(style);
    function forceTools(code){
      if(typeof openTools==='function' && code){
        openTools(code);
        var m=document.getElementById('toolsModal');
        if(m){m.style.zIndex='140';m.style.display='flex';m.classList.add('open');m.setAttribute('aria-hidden','false');document.body.classList.add('lock');}
      }
    }
    var btn=document.getElementById('focusToolsBtn');
    if(btn){
      btn.addEventListener('click',function(ev){
        ev.preventDefault();ev.stopPropagation();
        var code=window.currentFocusCode||window.focusedCode;
        forceTools(code);
      }, true);
    }
    if(typeof openModal==='function'){
      var _om=openModal;
      window.openModal=function(m){
        if(m){m.style.zIndex='140';m.style.display='flex';}
        return _om.apply(this, arguments);
      };
    }
    try{ if(window.focusView) focusView.style.zIndex=''; }catch(e){}
    console.log('[tools-fix] ok');
  }catch(e){console.error('[tools-fix]',e)}
})();
