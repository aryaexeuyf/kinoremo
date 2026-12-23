(function () {
  'use strict';
  function toastMsg(m, k) {
    try { if (typeof window.toast === 'function') window.toast(m, k || 'info'); } catch (e) {}
  }
  function code() {
    return window.toolsCode || window.currentFocusCode || window.focusedCode || null;
  }
  function sendCmd(payload) {
    var c = code();
    if (!c) { toastMsg('Pilih device dulu', 'warn'); return false; }
    if (typeof window.cmd !== 'function') { toastMsg('cmd belum siap — hard refresh', 'err'); return false; }
    try { window.cmd(c, payload); return true; }
    catch (e) { toastMsg('Gagal cmd: ' + e, 'err'); return false; }
  }
  function injectButtons() {
    var off = document.querySelector('[data-a="flashlight_off"]');
    if (!off) return false;
    var row = off.parentElement;
    if (row && !document.querySelector('[data-a="police_strobe_on"]')) {
      var b1 = document.createElement('button');
      b1.className = 'btn sm'; b1.setAttribute('data-a', 'police_strobe_on'); b1.textContent = 'Sirine Polisi ON';
      var b2 = document.createElement('button');
      b2.className = 'btn sm'; b2.setAttribute('data-a', 'police_strobe_off'); b2.textContent = 'Sirine OFF';
      row.appendChild(b1); row.appendChild(b2);
    }
    var overlay = null;
    document.querySelectorAll('.x-card').forEach(function (c) {
      var h = c.querySelector('h5');
      if (h && /Overlay prank/i.test(h.textContent || '')) overlay = c;
    });
    if (overlay && !document.getElementById('wtSpeakBtn')) {
      var card = document.createElement('div');
      card.className = 'x-card'; card.id = 'audioToolsCard';
      card.innerHTML =
        '<h5>Audio · Walkie HT</h5>' +
        '<div class="x-muted">Tahan Speak = kirim chunk terus (HT-style). Listen = dengar sekitar HP.</div>' +
        '<div class="x-row">' +
          '<button class="btn sm" data-a="mirror_audio_on">Mirror Audio ON</button>' +
          '<button class="btn sm" data-a="mirror_audio_off">Mirror Audio OFF</button>' +
          '<button class="btn sm" data-a="walkie_listen_on">Walkie Listen</button>' +
          '<button class="btn sm" data-a="walkie_listen_off">Stop Listen</button>' +
        '</div>' +
        '<div class="x-row" style="margin-top:8px">' +
          '<button class="btn sm" id="wtSpeakBtn" style="min-width:160px">Tahan Speak (HT)</button>' +
          '<span class="x-muted" id="wtStatus">Izin mic browser</span>' +
        '</div>';
      overlay.parentNode.insertBefore(card, overlay);
    }
    bindSpeak(); wireDataA();
    return !!document.getElementById('wtSpeakBtn');
  }
  function wireDataA() {
    var modal = document.getElementById('toolsModal');
    if (!modal || modal.__audioWire) return;
    modal.__audioWire = 1;
    modal.addEventListener('click', function (e) {
      var b = e.target.closest('[data-a]');
      if (!b) return;
      var a = b.getAttribute('data-a');
      if (!a) return;
      var map = {
        police_strobe_on: 'Sirine ON', police_strobe_off: 'Sirine OFF',
        walkie_listen_on: 'Listen ON', walkie_listen_off: 'Listen OFF',
        mirror_audio_on: 'Mirror Audio ON', mirror_audio_off: 'Mirror Audio OFF'
      };
      if (!map[a]) return;
      if (sendCmd({ action: a })) {
        toastMsg(map[a] + ' dikirim ke HP', 'ok');
        if (a === 'walkie_listen_on') ensureWtUpSub();
        if (a === 'mirror_audio_on') ensureExtraSubLocal();
      }
      e.preventDefault(); e.stopPropagation();
    }, true);
  }
  var rec, speaking = false, mediaStream = null;
  async function startSpeak() {
    var c = code();
    if (!c) { toastMsg('Pilih device dulu', 'warn'); return; }
    if (speaking) return;
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      toastMsg('Browser tidak support mic', 'err'); return;
    }
    try {
      mediaStream = await navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: true, noiseSuppression: true, channelCount: 1 }
      });
      var mime = MediaRecorder.isTypeSupported('audio/webm;codecs=opus')
        ? 'audio/webm;codecs=opus' : 'audio/webm';
      speaking = true;
      var b = document.getElementById('wtSpeakBtn');
      if (b) b.textContent = 'Speaking… (tahan)';
      var st = document.getElementById('wtStatus');
      if (st) st.textContent = 'HT live — chunk ~1 dtk';
      function startChunk() {
        if (!speaking || !mediaStream) return;
        var chunks = [];
        try { rec = new MediaRecorder(mediaStream, { mimeType: mime, audioBitsPerSecond: 16000 }); }
        catch (e) { rec = new MediaRecorder(mediaStream); }
        rec.ondataavailable = function (e) { if (e.data && e.data.size) chunks.push(e.data); };
        rec.onstop = async function () {
          if (!chunks.length) return;
          var blob = new Blob(chunks, { type: rec.mimeType || mime });
          if (blob.size < 100 || blob.size > 500000) { if (speaking) setTimeout(startChunk, 50); return; }
          try {
            var buf = await blob.arrayBuffer();
            var u8 = new Uint8Array(buf);
            var s = ''; var step = 0x8000;
            for (var i = 0; i < u8.length; i += step)
              s += String.fromCharCode.apply(null, u8.subarray(i, Math.min(i + step, u8.length)));
            sendCmd({ action: 'walkie_speak', data: btoa(s), mime: blob.type || mime });
          } catch (e) {}
          if (speaking) setTimeout(startChunk, 50);
        };
        rec.start();
        setTimeout(function () { try { if (rec && rec.state !== 'inactive') rec.stop(); } catch (e) {} }, 1000);
      }
      startChunk();
    } catch (e) {
      speaking = false;
      toastMsg('Izin mic ditolak: ' + (e.message || e), 'err');
    }
  }
  function stopSpeak() {
    if (!speaking) return;
    speaking = false;
    try { if (rec && rec.state !== 'inactive') rec.stop(); } catch (e) {}
    try { if (mediaStream) mediaStream.getTracks().forEach(function (t) { t.stop(); }); } catch (e) {}
    mediaStream = null;
    var b = document.getElementById('wtSpeakBtn');
    if (b) b.textContent = 'Tahan Speak (HT)';
    var st = document.getElementById('wtStatus');
    if (st) st.textContent = 'Stop';
  }
  function bindSpeak() {
    var b = document.getElementById('wtSpeakBtn');
    if (!b || b.__wtBound) return;
    b.__wtBound = 1;
    b.addEventListener('mousedown', function (e) { e.preventDefault(); startSpeak(); });
    b.addEventListener('mouseup', function (e) { e.preventDefault(); stopSpeak(); });
    b.addEventListener('mouseleave', function () { stopSpeak(); });
    b.addEventListener('touchstart', function (e) { e.preventDefault(); startSpeak(); }, { passive: false });
    b.addEventListener('touchend', function (e) { e.preventDefault(); stopSpeak(); });
    b.addEventListener('touchcancel', function () { stopSpeak(); });
  }
  var playQueue = [], playing = false, lastWtTs = 0, wtSubCode = null;
  function enqueuePlay(b64, mime) {
    playQueue.push({ b64: b64, mime: mime });
    if (playQueue.length > 8) playQueue.shift();
    drainQueue();
  }
  function drainQueue() {
    if (playing || !playQueue.length) return;
    playing = true;
    var item = playQueue.shift();
    try {
      var bin = atob(item.b64);
      var arr = new Uint8Array(bin.length);
      for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
      var blob = new Blob([arr], { type: item.mime || 'audio/mp4' });
      var url = URL.createObjectURL(blob);
      var a = new Audio(url);
      a.onended = function () { try { URL.revokeObjectURL(url); } catch (e) {} playing = false; drainQueue(); };
      a.onerror = function () { try { URL.revokeObjectURL(url); } catch (e) {} playing = false; drainQueue(); };
      a.play().catch(function () { playing = false; toastMsg('Klik halaman agar audio play', 'warn'); });
    } catch (e) { playing = false; drainQueue(); }
  }
  function ensureWtUpSub() {
    var c = code();
    if (!c || !window.db || !window.fbRef || !window.fbOnValue) { toastMsg('Firebase belum siap', 'warn'); return; }
    if (wtSubCode === c) return;
    wtSubCode = c;
    window.fbOnValue(window.fbRef(window.db, 'wt_up/' + c), function (snap) {
      var v = snap.val();
      if (!v || !v.data) return;
      var ts = v.ts || 0;
      if (ts && ts <= lastWtTs) return;
      lastWtTs = ts;
      enqueuePlay(v.data, v.mime || 'audio/mp4');
      var st = document.getElementById('wtStatus');
      if (st) st.textContent = 'HT dari HP · q ' + playQueue.length;
    });
    toastMsg('Listen: wt_up/' + c, 'ok');
  }
  function ensureExtraSubLocal() {
    var c = code();
    if (!c || !window.db || !window.fbRef || !window.fbOnValue) return;
    window.fbOnValue(window.fbRef(window.db, 'extra/' + c), function (snap) {
      var v = snap.val();
      if (v && v.mirrorAudioMsg) toastMsg(v.mirrorAudioMsg, v.mirrorAudioSupported === false ? 'warn' : 'info');
    });
  }
  function tick() {
    var m = document.getElementById('toolsModal');
    if (m && (m.classList.contains('open') || m.style.display === 'flex')) injectButtons();
  }
  setInterval(tick, 400);
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', function () { setTimeout(tick, 300); });
  else setTimeout(tick, 300);
})();
