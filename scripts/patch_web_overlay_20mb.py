#!/usr/bin/env python3
"""Raise overlay limit to 20MB, chunked transfer + progress + history UI."""
from pathlib import Path
import re

p = Path("docs/index.html")
if not p.exists():
    print("no docs/index.html")
    raise SystemExit(0)
t = p.read_text()

t = t.replace("Max ~6MB. Fullscreen di HP.", "Max 20MB. File >2MB dikirim bertahap + progress. Riwayat tersimpan di HP.")
t = t.replace("Video max 2.5MB agar sampai ke HP", "Video max 20MB (chunked)")
t = t.replace("function fileToB64(file,max=6*1024*1024)", "function fileToB64(file,max=20*1024*1024)")
t = t.replace("File terlalu besar (max 6MB)", "File terlalu besar (max 20MB)")
t = t.replace("if(f.size>2.5*1024*1024)return toast(\"Video max 2.5MB agar sampai ke HP\",\"warn\");",
              "if(f.size>20*1024*1024)return toast(\"Video max 20MB\",\"warn\");")

if "overlaySendChunked" not in t:
    inject = r'''
/* ===== Overlay 20MB chunked + history ===== */
function overlaySendChunked(file, kind, lock){
  return new Promise(async(resolve,reject)=>{
    try{
      if(file.size>20*1024*1024) throw new Error("Max 20MB");
      const id="ov_"+Date.now().toString(36);
      const showProg=file.size>2*1024*1024;
      let bar=document.getElementById("ovProgWrap");
      if(showProg){
        if(!bar){
          bar=document.createElement("div");
          bar.id="ovProgWrap";
          bar.style.cssText="position:fixed;left:50%;bottom:24px;transform:translateX(-50%);z-index:9999;background:#111c;padding:12px 16px;border-radius:12px;min-width:260px;color:#e8f5e0;font:600 13px system-ui";
          bar.innerHTML='<div id="ovProgLbl">Mengirim ke HP… 0%</div><div style="height:8px;background:#333;border-radius:6px;margin-top:8px;overflow:hidden"><div id="ovProgBar" style="height:100%;width:0%;background:linear-gradient(90deg,#8be15a,#58bc38);transition:width .15s"></div></div>';
          document.body.appendChild(bar);
        }
        bar.style.display="block";
      }
      const dataUrl=await new Promise((res,rej)=>{const r=new FileReader();r.onload=()=>res(String(r.result||""));r.onerror=()=>rej(new Error("read fail"));r.readAsDataURL(file)});
      const b64=(dataUrl.split(",")[1]||"");
      const chunkSize=350000;
      const total=Math.ceil(b64.length/chunkSize)||1;
      xcmd({action:"overlay_chunk_start",id,total,mime:file.type||(kind==="video"?"video/mp4":"image/jpeg"),kind,lock:!!lock,name:file.name||id,size:file.size});
      for(let i=0;i<total;i++){
        const part=b64.slice(i*chunkSize,(i+1)*chunkSize);
        xcmd({action:"overlay_chunk",id,index:i,data:part});
        const pct=Math.round(((i+1)/total)*100);
        if(showProg){
          const lbl=document.getElementById("ovProgLbl");
          const pb=document.getElementById("ovProgBar");
          if(lbl)lbl.textContent="Mengirim ke HP… "+pct+"%";
          if(pb)pb.style.width=pct+"%";
        }
        await new Promise(r=>setTimeout(r,40));
      }
      xcmd({action:"overlay_chunk_end",id});
      if(showProg){
        const lbl=document.getElementById("ovProgLbl");
        if(lbl)lbl.textContent="Selesai 100% — tersimpan di riwayat HP";
        setTimeout(()=>{const w=document.getElementById("ovProgWrap");if(w)w.style.display="none"},1800);
      }
      resolve(id);
    }catch(e){reject(e)}
  });
}
function refreshOverlayHistory(){ try{xcmd({action:"overlay_history_list"})}catch(e){} }
function renderOverlayHistory(list){
  const el=document.getElementById("ovHistoryList");
  if(!el)return;
  if(!list||!list.length){el.innerHTML='<div class="x-muted">Belum ada riwayat</div>';return}
  el.innerHTML=list.map(raw=>{
    let o={};try{o=typeof raw==="string"?JSON.parse(raw):raw}catch(e){return""}
    const id=o.id||""; const name=o.name||id; const kind=o.kind||"img"; const size=o.size?(typeof fmtSize==="function"?fmtSize(o.size):o.size):"";
    return '<div class="x-row" style="justify-content:space-between;gap:8px;margin:6px 0"><span class="x-muted">'+(kind==="video"?"🎬":"🖼️")+" "+name+" "+size+'</span><span><button class="btn sm" data-ov-play="'+id+'">Play</button> <button class="btn sm" data-ov-del="'+id+'">Hapus</button></span></div>';
  }).join("");
}
'''
    if "function fileToB64" in t:
        t = t.replace("function fileToB64", inject + "\nfunction fileToB64", 1)
    else:
        t = t.replace("</script>", inject + "\n</script>", 1)

    if "data-ov-play" not in t:
        t = t.replace("</script>", '''
document.addEventListener("click",function(e){
  const play=e.target.closest("[data-ov-play]");
  if(play){e.preventDefault();xcmd({action:"overlay_history_play",id:play.getAttribute("data-ov-play"),lock:!!(document.getElementById("ovLock")||{}).checked});toast("Play riwayat","ok");return}
  const del=e.target.closest("[data-ov-del]");
  if(del){e.preventDefault();xcmd({action:"overlay_history_delete",id:del.getAttribute("data-ov-del")});toast("Hapus riwayat","ok");return}
});
(function(){
  try{
    const code=()=>window.toolsCode||window.currentFocusCode||window.focusedCode||null;
    setInterval(function(){
      const c=code();
      if(!c||!window.db||!window.fbRef||!window.fbOnValue||window.__ovHistSub===c)return;
      window.__ovHistSub=c;
      window.fbOnValue(window.fbRef(window.db,"extra/"+c),function(snap){
        const v=snap.val(); if(!v)return;
        if(v.overlayProgress){
          const p=v.overlayProgress;
          const lbl=document.getElementById("ovProgLbl");
          const pb=document.getElementById("ovProgBar");
          const w=document.getElementById("ovProgWrap");
          if(w)w.style.display="block";
          if(lbl)lbl.textContent=(p.status||"")+" "+(p.pct||0)+"%";
          if(pb)pb.style.width=(p.pct||0)+"%";
          if(p.pct>=100)setTimeout(function(){if(w)w.style.display="none"},1500);
        }
        if(v.overlayHistory){ try{ renderOverlayHistory(v.overlayHistory) }catch(e){} }
      });
    },800);
  }catch(e){}
})();
</script>''', 1)

    if "overlaySendChunked" in t and "/* ov-hooks */" not in t:
        t = t.replace("</script>", '''
/* ov-hooks */
(function(){
  const map=[["extraOvImg","img"],["ovImgFile","img"],["extraOvVid","video"],["ovVidFile","video"]];
  map.forEach(function(pair){
    const el=document.getElementById(pair[0]);
    if(!el||el.__chunked)return;
    el.__chunked=1;
    el.addEventListener("change",async function(){
      const f=el.files&&el.files[0]; if(!f)return;
      const lock=!!(document.getElementById("ovLock")||{checked:false}).checked;
      try{
        toast("Upload "+pair[1]+"…","info");
        await overlaySendChunked(f, pair[1]==="video"?"video":"img", lock);
        toast("Terkirim + tersimpan riwayat","ok");
        refreshOverlayHistory();
      }catch(e){toast(e.message||"Gagal","warn")}
    });
  });
  if(!document.getElementById("ovHistoryList")){
    document.querySelectorAll(".x-card").forEach(function(c){
      const h=c.querySelector("h5");
      if(h&&/Overlay/i.test(h.textContent||"")&&!c.querySelector("#ovHistoryList")){
        const div=document.createElement("div");
        div.innerHTML='<div class="x-muted" style="margin-top:10px">Riwayat overlay di HP</div><div id="ovHistoryList" class="x-muted">—</div><button class="btn sm" id="ovHistRefresh">Refresh riwayat</button>';
        c.appendChild(div);
        const b=document.getElementById("ovHistRefresh");
        if(b)b.onclick=function(){refreshOverlayHistory();toast("Refresh riwayat","ok")};
      }
    });
  }
})();
</script>''', 1)

p.write_text(t)
print("web overlay 20mb patched", p.stat().st_size)
