(function(){
  try{
    var style=document.createElement("style");
    style.textContent=".modal{z-index:200!important}.modal.open{display:flex!important;z-index:200!important}#focusToolsBtn,.tools-trigger{pointer-events:auto!important;z-index:50;position:relative}";
    document.head.appendChild(style);

    if(typeof closeModal==="function"){
      var _cm=closeModal;
      window.closeModal=function(m){
        if(m){m.style.display="";m.style.zIndex="";}
        try{return _cm(m)}catch(e){
          if(m){m.classList.remove("open");m.style.display="none";}
          document.body.classList.remove("lock");
        }
      };
    }
    if(typeof openModal==="function"){
      var _om=openModal;
      window.openModal=function(m){
        if(m){m.style.zIndex="200";m.style.display="flex";m.classList.add("open");}
        return _om.apply(this, arguments);
      };
    }

    function forceOpenTools(code){
      code=code||window.currentFocusCode||window.focusedCode;
      if(!code){if(typeof toast==="function")toast("Buka phone dulu","warn");return}
      try{ if(typeof openTools==="function") openTools(code); }catch(e){}
      var m=document.getElementById("toolsModal");
      if(m){
        m.style.zIndex="200";
        m.style.display="flex";
        m.classList.add("open");
        m.setAttribute("aria-hidden","false");
        document.body.classList.add("lock");
      }
    }

    function bindToolsBtn(el){
      if(!el||el.__krToolsBound)return;
      el.__krToolsBound=true;
      el.addEventListener("click",function(ev){
        ev.preventDefault();ev.stopPropagation();
        forceOpenTools();
      },true);
      el.addEventListener("pointerup",function(ev){
        ev.preventDefault();ev.stopPropagation();
        forceOpenTools();
      },true);
    }
    bindToolsBtn(document.getElementById("focusToolsBtn"));
    document.querySelectorAll("[data-card-tools],[data-tools],.tools-trigger").forEach(bindToolsBtn);

    ["toolsClose","addClose"].forEach(function(id){
      var b=document.getElementById(id);
      if(!b)return;
      b.addEventListener("click",function(ev){
        ev.preventDefault();ev.stopPropagation();
        var mid=id==="toolsClose"?"toolsModal":"addModal";
        var m=document.getElementById(mid);
        if(typeof closeModal==="function")closeModal(m);
        else if(m){m.classList.remove("open");m.style.display="none";document.body.classList.remove("lock")}
      },true);
    });

    /* Stuck touch: always fire tu on any pointer end */
    function installGuard(screen, code){
      if(!screen||screen.__krGuard2)return;
      screen.__krGuard2=true;
      var down=false,x=5000,y=5000,pid=null;
      function map(e){
        if(typeof mapTouch==="function")return mapTouch(screen,e);
        var b=screen.getBoundingClientRect();
        if(b.width<1)return[x,y];
        return [Math.max(0,Math.min(10000,Math.round(((e.clientX-b.left)/b.width)*10000))),
                Math.max(0,Math.min(10000,Math.round(((e.clientY-b.top)/b.height)*10000)))];
      }
      function end(e){
        if(!down)return;
        down=false;pid=null;
        var p=e?map(e):[x,y];
        if(typeof cmd==="function"){
          cmd(code,{action:"tu",x:p[0],y:p[1]});
          setTimeout(function(){try{cmd(code,{action:"tu",x:p[0],y:p[1]})}catch(err){}},45);
        }
      }
      screen.addEventListener("pointerdown",function(e){down=true;pid=e.pointerId;var p=map(e);x=p[0];y=p[1]},true);
      screen.addEventListener("pointerup",end,true);
      screen.addEventListener("pointercancel",end,true);
      screen.addEventListener("lostpointercapture",end,true);
      window.addEventListener("pointerup",function(e){if(down&&(pid==null||e.pointerId===pid))end(e)},true);
      window.addEventListener("blur",function(){end(null)});
      document.addEventListener("visibilitychange",function(){if(document.hidden)end(null)});
    }

    if(typeof bindScreen==="function"){
      var _bs=bindScreen;
      window.bindScreen=function(screen,code){
        var r=_bs(screen,code);
        try{installGuard(screen,code)}catch(e){}
        return r;
      };
    }

    console.log("[tools-fix] v3 tools+touch");
  }catch(e){console.error("[tools-fix]",e)}
})();
