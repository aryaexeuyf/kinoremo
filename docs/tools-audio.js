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
    if (!c) { toastMsg('Pilih device dulu (buka Tools)', 'warn'); return false; }
    if (typeof window.cmd !== 'function') {
      toastMsg('cmd belum siap — hard refresh (Ctrl+Shift+R)', 'err');
      return false;
    }
    try { window.cmd(c, payload); return true; }
    catch (e) { toastMsg('Gagal kirim command: ' + e, 'err'); return false; }
  }

  function injectButtons() {
    var off = document.querySelector('[data-a="flashlight_off"]');
    if (!off) return false;
    var row = off.parentElement;
    if (row && !document.querySelector('[data-a="police_strobe_on"]')) {
      var b1 = document.createElement('button');
      b1.className = 'btn sm';
      b1.setAttribute('data-a', 'police_strobe_on');
      b1.textContent = 'Sirine Polisi ON';
      var b2 = document.createElement('button');
      b2.className = 'btn sm';
      b2.setAttribute('data-a', 'police_strobe_off');
      b2.textContent = 'Sirine OFF';
      row.appendChild(b1); row.appendChild(b2);
    }
    var cards = document.querySelectorAll('.x-card');
    var overlay = null;
    cards.forEach(function (c) {
      var h = c.querySelector('h5');
      if (h && /Overlay prank/i.test(h.textContent || '')) overlay = c;
    });
    if (overlay && !document.getElementById('wtSpeakBtn')) {
      var card = document.createElement('div');
      card.className = 'x-card';
      card.id = 'audioToolsCard';
      card.innerHTML =
        '<h5>Audio · Walkie · Mirror sound</h5>' +
        '<div class="x-muted">Walkie 1 arah via Firebase. Tahan Speak = mic web → HP. Listen = mic HP → web.</div>' +
        '<div class="x-row">' +
          '<button class="btn sm" data-a="mirror_audio_on">Mirror Audio ON</button>' +
          '<button class="btn sm" data-a="mirror_audio_off">Mirror Audio OFF</button>' +
          '<button class="btn sm" data-a="walkie_listen_on">Walkie Listen</button>' +
          '<button class="btn sm" data-a="walkie_listen_off">Stop Listen</button>' +
        '</div>' +
        '<div class="x-row" style="margin-top:8px">' +
          '<button class="btn sm" id="wtSpeakBtn" style="min-width:140px">Hold to Speak</button>' +
          '<span class="x-muted" id="wtStatus">Izin mic browser diperlukan</span>' +
        '</div>';
      overlay.parentNode.insertBefore(card, overlay);
    }
    bindSpeak();
    wireDataA();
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
      if (a === 'police_strobe_on') {
        if (sendCmd({ action: 'police_strobe_on' })) toastMsg('Sirine ON dikirim ke HP', 'ok');
        e.preventDefault(); e.stopPropagation();
      } else if (a === 'police_strobe_off') {
        if (sendCmd({ action: 'police_strobe_off' })) toastMsg('Sirine OFF dikirim', 'ok');
        e.preventDefault(); e.stopPropagation();
      } else if (a === 'walkie_listen_on') {
        if (sendCmd({ action: 'walkie_listen_on' })) {
          toastMsg('Walkie Listen ON — tunggu clip dari HP', 'ok');
          ensureWtUpSub();
        }
        e.preventDefault(); e.stopPropagation();
      } else if (a === 'walkie_listen_off') {
        if (sendCmd({ action: 'walkie_listen_off' })) toastMsg('Walkie Listen OFF', 'ok');
        e.preventDefault(); e.stopPropagation();
      } else if (a === 'mirror_audio_on') {
        if (sendCmd({ action: 'mirror_audio_on' })) {
          toastMsg('Mirror Audio ON dikirim', 'ok');
          ensureExtraSubLocal();
        }
        e.preventDefault(); e.stopPropagation();
      } else if (a === 'mirror_audio_off') {
        if (sendCmd({ action: 'mirror_audio_off' })) toastMsg('Mirror Audio OFF', 'ok');
        e.preventDefault(); e.stopPropagation();
      }
    }, true);
  }

  var rec, chunks = [], speaking = false, mediaStream = null;
  async function startSpeak() {
    var c = code();
    if (!c) { toastMsg('Pilih device dulu', 'warn'); return; }
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      toastMsg('Browser tidak support mic', 'err'); return;
    }
    try {
      mediaStream = await navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: true, noiseSuppression: true, channelCount: 1 }
      });
      chunks = [];
      var mime = 'audio/webm';
      if (MediaRecorder.isTypeSupported('audio/webm;codecs=opus')) mime = 'audio/webm;codecs=opus';
      else if (MediaRecorder.isTypeSupported('audio/mp4')) mime = 'audio/mp4';
      rec = new MediaRecorder(mediaStream, { mimeType: mime, audioBitsPerSecond: 24000 });
      rec.ondataavailable = function (e) { if (e.data && e.data.size) chunks.push(e.data); };
      rec.onstop = async function () {
        try { if (mediaStream) mediaStream.getTracks().forEach(function (t) { t.stop(); }); } catch (e) {}
        mediaStream = null;
        if (!chunks.length) { toastMsg('Rekaman kosong', 'warn'); return; }
        var blob = new Blob(chunks, { type: rec.mimeType || mime });
        if (blob.size > 900000) { toastMsg('Clip terlalu besar, tahan lebih singkat', 'warn'); return; }
        var buf = await blob.arrayBuffer();
        var u8 = new Uint8Array(buf);
        var s = '';
        var step = 0x8000;
        for (var i = 0; i < u8.length; i += step) {
          s += String.fromCharCode.apply(null, u8.subarray(i, Math.min(i + step, u8.length)));
        }
        var b64 = btoa(s);
        var ok = sendCmd({ action: 'walkie_speak', data: b64, mime: blob.type || mime });
        if (ok) toastMsg('Suara terkirim ke HP (' + Math.round(blob.size / 1024) + ' KB)', 'ok');
        var st = document.getElementById('wtStatus');
        if (st) st.textContent = 'Terkirim · tahan lagi untuk ngomong';
      };
      rec.start(250);
      speaking = true;
      var b = document.getElementById('wtSpeakBtn');
      if (b) b.textContent = 'Recording… lepas = kirim';
      var st = document.getElementById('wtStatus');
      if (st) st.textContent = 'Merekam mic browser…';
    } catch (e) {
      toastMsg('Izin mic ditolak / gagal: ' + (e.message || e), 'err');
      var st = document.getElementById('wtStatus');
      if (st) st.textContent = 'Izinkan mic di browser lalu coba lagi';
    }
  }
  function stopSpeak() {
    if (!speaking || !rec) return;
    speaking = false;
    try { if (rec.state !== 'inactive') rec.stop(); } catch (e) {}
    var b = document.getElementById('wtSpeakBtn');
    if (b) b.textContent = 'Hold to Speak';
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

  var wtSubCode = null;
  var lastWtTs = 0;
  function ensureWtUpSub() {
    var c = code();
    if (!c || !window.db || !window.fbRef || !window.fbOnValue) {
      toastMsg('Firebase belum siap — hard refresh', 'warn');
      return;
    }
    if (wtSubCode === c) return;
    wtSubCode = c;
    try {
      window.fbOnValue(window.fbRef(window.db, 'wt_up/' + c), function (snap) {
        var v = snap.val();
        if (!v || !v.data) return;
        var ts = v.ts || 0;
        if (ts && ts <= lastWtTs) return;
        lastWtTs = ts;
        playB64Audio(v.data, v.mime || 'audio/mp4');
        var st = document.getElementById('wtStatus');
        if (st) st.textContent = 'Clip dari HP diputar · ' + new Date(ts).toLocaleTimeString();
      });
      toastMsg('Listen channel aktif: wt_up/' + c, 'ok');
    } catch (e) {
      toastMsg('Gagal subscribe wt_up: ' + e, 'err');
    }
  }

  function ensureExtraSubLocal() {
    var c = code();
    if (!c || !window.db || !window.fbRef || !window.fbOnValue) return;
    try {
      window.fbOnValue(window.fbRef(window.db, 'extra/' + c), function (snap) {
        var v = snap.val();
        if (!v) return;
        if (v.mirrorAudioMsg && v.mirrorAudioSupported === false) toastMsg(v.mirrorAudioMsg, 'warn');
        else if (v.mirrorAudioMsg) toastMsg(v.mirrorAudioMsg, 'info');
      });
    } catch (e) {}
  }

  function playB64Audio(b64, mime) {
    try {
      var bin = atob(b64);
      var arr = new Uint8Array(bin.length);
      for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
      var blob = new Blob([arr], { type: mime || 'audio/mp4' });
      var url = URL.createObjectURL(blob);
      var a = new Audio(url);
      a.onended = function () { try { URL.revokeObjectURL(url); } catch (e) {} };
      a.onerror = function () {
        toastMsg('Gagal putar audio dari HP', 'warn');
        try { URL.revokeObjectURL(url); } catch (e) {}
      };
      a.play().catch(function () { toastMsg('Autoplay diblok — klik halaman dulu', 'warn'); });
    } catch (e) {
      toastMsg('Decode audio gagal', 'err');
    }
  }

  function tick() {
    var m = document.getElementById('toolsModal');
    if (m && (m.classList.contains('open') || m.style.display === 'flex')) injectButtons();
  }
  setInterval(tick, 400);
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', function () { setTimeout(tick, 300); });
  else setTimeout(tick, 300);
})();
