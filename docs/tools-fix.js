(function(){
  try{
    var style=document.createElement("style");
    style.textContent=".modal{z-index:130!important}.modal.open{display:flex!important;z-index:130!important}";
    document.head.appendChild(style);
    if(typeof closeModal==="function"){
      var _cm=closeModal;
      window.closeModal=function(m){
        if(m){m.style.display="";m.style.zIndex="";m.style.visibility="";m.style.opacity="";}
        try{return _cm(m)}catch(e){
          if(m){m.classList.remove("open");m.setAttribute("aria-hidden","true");m.style.display="none";}
          document.body.classList.remove("lock");
        }
      };
    }
    if(typeof openModal==="function"){
      var _om=openModal;
      window.openModal=function(m){
        if(m){m.style.zIndex="140";m.style.display="flex";}
        return _om.apply(this, arguments);
      };
    }
    function forceTools(code){
      code=code||window.currentFocusCode||window.focusedCode;
      if(!code){if(typeof toast==="function")toast("Buka phone dulu","warn");return}
      if(typeof openTools==="function")openTools(code);
      var m=document.getElementById("toolsModal");
      if(m){m.style.zIndex="140";m.style.display="flex";m.classList.add("open");m.setAttribute("aria-hidden","false");document.body.classList.add("lock")}
    }
    var btn=document.getElementById("focusToolsBtn");
    if(btn){
      btn.addEventListener("click",function(ev){
        ev.preventDefault();ev.stopPropagation();
        forceTools();
      }, true);
    }
    ["toolsClose","addClose"].forEach(function(id){
      var b=document.getElementById(id);
      if(!b)return;
      b.addEventListener("click",function(ev){
        ev.preventDefault();ev.stopPropagation();
        var mid=id==="toolsClose"?"toolsModal":"addModal";
        var m=document.getElementById(mid);
        if(typeof closeModal==="function")closeModal(m);
        else if(m){m.classList.remove("open");m.style.display="none";document.body.classList.remove("lock")}
      }, true);
    });

    function installStuckTouchGuard(screen, code){
      if(!screen || screen.__krTouchGuard) return;
      screen.__krTouchGuard = true;
      var down=false, x0=5000, y0=5000, pid=null;
      function map(e){
        if(typeof mapTouch==="function") return mapTouch(screen, e);
        var b=screen.getBoundingClientRect();
        if(b.width<1||b.height<1) return [x0,y0];
        return [
          Math.max(0,Math.min(10000,Math.round(((e.clientX-b.left)/b.width)*10000))),
          Math.max(0,Math.min(10000,Math.round(((e.clientY-b.top)/b.height)*10000)))
        ];
      }
      function end(e){
        if(!down) return;
        down=false; pid=null;
        var p = e ? map(e) : [x0,y0];
        if(typeof cmd==="function") cmd(code,{action:"tu",x:p[0],y:p[1]});
      }
      screen.addEventListener("pointerup", end, true);
      screen.addEventListener("pointercancel", end, true);
      screen.addEventListener("lostpointercapture", end, true);
      screen.addEventListener("pointerdown", function(e){
        down=true; pid=e.pointerId;
        var p=map(e); x0=p[0]; y0=p[1];
      }, true);
      window.addEventListener("pointerup", function(e){
        if(down && (pid==null || e.pointerId===pid)) end(e);
      }, true);
      window.addEventListener("blur", function(){ end(null); });
      document.addEventListener("visibilitychange", function(){ if(document.hidden) end(null); });
    }

    if(typeof bindScreen==="function"){
      var _bs=bindScreen;
      window.bindScreen=function(screen, code){
        var r=_bs(screen, code);
        try{ installStuckTouchGuard(screen, code); }catch(e){}
        return r;
      };
    }
    document.querySelectorAll("[data-code],.phone-screen,.focus-screen").forEach(function(el){
      var code = el.getAttribute("data-code") || window.currentFocusCode || window.focusedCode;
      if(code) try{ installStuckTouchGuard(el, code); }catch(e){}
    });
    try{
      var mo=new MutationObserver(function(muts){
        muts.forEach(function(m){
          m.addedNodes && m.addedNodes.forEach(function(n){
            if(n.nodeType!==1) return;
            var screens = [];
            if(n.matches && n.matches("[data-code]")) screens.push(n);
            if(n.querySelectorAll) screens = screens.concat([].slice.call(n.querySelectorAll("[data-code],.phone-screen,.focus-screen")));
            screens.forEach(function(el){
              var code=el.getAttribute("data-code")||window.currentFocusCode||window.focusedCode;
              if(code) installStuckTouchGuard(el, code);
            });
          });
        });
      });
      mo.observe(document.body,{childList:true,subtree:true});
    }catch(e){}

    console.log("[tools-fix] touch-guard + modal ok");
  }catch(e){console.error("[tools-fix]",e)}
})();
