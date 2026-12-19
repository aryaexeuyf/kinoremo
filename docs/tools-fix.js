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
    document.querySelectorAll(".modal").forEach(function(m){
      m.addEventListener("click",function(e){
        if(e.target===m){
          if(typeof closeModal==="function")closeModal(m);
          else{m.classList.remove("open");m.style.display="none";document.body.classList.remove("lock")}
        }
      });
    });
    console.log("[tools-fix] close+open patched");
  }catch(e){console.error("[tools-fix]",e)}
})();
