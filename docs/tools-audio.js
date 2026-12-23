(function () {
  'use strict';

  function toastMsg(m, k) {
    try {
      if (typeof window.toast === 'function') window.toast(m, k || 'info');
    } catch (e) {}
  }
  function code() {
    return window.toolsCode || window.currentFocusCode || window.focusedCode || null;
  }
  function sendCmd(payload) {
    var c = code();
    if (!c) {
      toastMsg('Pilih / buka Tools device dulu', 'warn');
      return false;
    }
    var fn = window.cmd;
    if (typeof fn !== 'function') {
      toastMsg('cmd belum siap — hard refresh web (Ctrl+Shift+R)', 'err');
      return false;
    }
    fn(c, payload);
    return true;
  }

  function injectButtons() {
    if (document.getElementById('wtSpeakBtn') && document.querySelector('[data-a="police_strobe_on"]')) {
      bindSpeak();
      return true;
    }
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
      row.appendChild(b1);
      row.appendChild(b2);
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
      card.innerHTML =
        '<h5>Audio · Walkie · Mirror sound</h5>' +
        '<div class="x-muted">Tahan Speak = kirim suara ke HP (izin mic). Listen = dengar mic HP.</div>' +
        '<div class="x-row">' +
        '<button class="btn sm" data-a="mirror_audio_on">Mirror Audio ON</button>' +
        '<button class="btn sm" data-a="mirror_audio_off">Mirror Audio OFF</button>' +
        '<button class="btn sm" data-a="walkie_listen_on">Walkie Listen</button>' +
        '<button class="btn sm" data-a="walkie_listen_off">Stop Listen</button>' +
        '</div>' +
        '<div class="x-row" style="margin-top:8px">' +
        '<button class="btn sm" id="wtSpeakBtn" style="min-width:140px">Hold to Speak</button>' +
        '<span class="x-muted" id="wtStatus">Izin mic · lepas = kirim</span>' +
        '</div>';
      overlay.parentNode.insertBefore(card, overlay);
    }
    bindSpeak();
    return !!document.getElementById('wtSpeakBtn');
  }

  var recChunks = [];
  var mediaStream = null;
  var mediaRec = null;
  var speaking = false;
  var audioCtx = null;

  function encodeWav(samples, sampleRate) {
    var buffer = new ArrayBuffer(44 + samples.length * 2);
    var view = new DataView(buffer);
    function w(str, o) {
      for (var i = 0; i < str.length; i++) view.setUint8(o + i, str.charCodeAt(i));
    }
    w('RIFF', 0);
    view.setUint32(4, 36 + samples.length * 2, true);
    w('WAVE', 8);
    w('fmt ', 12);
    view.setUint32(16, 16, true);
    view.setUint16(20, 1, true);
    view.setUint16(22, 1, true);
    view.setUint32(24, sampleRate, true);
    view.setUint32(28, sampleRate * 2, true);
    view.setUint16(32, 2, true);
    view.setUint16(34, 16, true);
    w('data', 36);
    view.setUint32(40, samples.length * 2, true);
    var o = 44;
    for (var i = 0; i < samples.length; i++, o += 2) {
      var s = Math.max(-1, Math.min(1, samples[i]));
      view.setInt16(o, s < 0 ? s * 0x8000 : s * 0x7fff, true);
    }
    return buffer;
  }

  async function startSpeak(ev) {
    if (ev) ev.preventDefault();
    if (speaking) return;
    var c = code();
    if (!c) {
      toastMsg('Pilih device dulu', 'warn');
      return;
    }
    if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
      toastMsg('Browser tidak support mic', 'err');
      return;
    }
    try {
      mediaStream = await navigator.mediaDevices.getUserMedia({
        audio: { echoCancellation: true, noiseSuppression: true, channelCount: 1 },
      });
      audioCtx = new (window.AudioContext || window.webkitAudioContext)({ sampleRate: 16000 });
      var src = audioCtx.createMediaStreamSource(mediaStream);
      var proc = audioCtx.createScriptProcessor(4096, 1, 1);
      recChunks = [];
      proc.onaudioprocess = function (e) {
        var input = e.inputBuffer.getChannelData(0);
        recChunks.push(new Float32Array(input));
      };
      src.connect(proc);
      proc.connect(audioCtx.destination);
      mediaRec = { src: src, proc: proc };
      speaking = true;
      var b = document.getElementById('wtSpeakBtn');
      if (b) b.textContent = 'Recording…';
      var st = document.getElementById('wtStatus');
      if (st) st.textContent = 'Rekam… lepas untuk kirim';
    } catch (e) {
      toastMsg('Izin mic ditolak / gagal: ' + e, 'err');
    }
  }

  function stopSpeak(ev) {
    if (ev) ev.preventDefault();
    if (!speaking) return;
    speaking = false;
    var b = document.getElementById('wtSpeakBtn');
    if (b) b.textContent = 'Hold to Speak';
    try {
      if (mediaRec) {
        try {
          mediaRec.proc.disconnect();
          mediaRec.src.disconnect();
        } catch (e) {}
      }
      if (mediaStream)
        mediaStream.getTracks().forEach(function (t) {
          t.stop();
        });
    } catch (e) {}
    var rate = (audioCtx && audioCtx.sampleRate) || 16000;
    try {
      if (audioCtx) audioCtx.close();
    } catch (e) {}
    audioCtx = null;
    mediaRec = null;
    mediaStream = null;
    if (!recChunks.length) {
      toastMsg('Tidak ada audio', 'warn');
      return;
    }
    var len = 0;
    recChunks.forEach(function (a) {
      len += a.length;
    });
    var samples = new Float32Array(len);
    var o = 0;
    recChunks.forEach(function (a) {
      samples.set(a, o);
      o += a.length;
    });
    recChunks = [];
    var max = rate * 5;
    if (samples.length > max) samples = samples.subarray(0, max);
    var wav = encodeWav(samples, rate);
    var u8 = new Uint8Array(wav);
    var s = '';
    var step = 0x8000;
    for (var i = 0; i < u8.length; i += step) {
      s += String.fromCharCode.apply(null, u8.subarray(i, Math.min(i + step, u8.length)));
    }
    var b64 = btoa(s);
    if (sendCmd({ action: 'walkie_speak', data: b64, mime: 'audio/wav' })) {
      toastMsg('Suara dikirim ke HP', 'ok');
      var st = document.getElementById('wtStatus');
      if (st) st.textContent = 'Terkirim';
    }
  }

  function bindSpeak() {
    var b = document.getElementById('wtSpeakBtn');
    if (!b || b.__wtBound) return;
    b.__wtBound = 1;
    b.addEventListener('mousedown', startSpeak);
    b.addEventListener('mouseup', stopSpeak);
    b.addEventListener('mouseleave', stopSpeak);
    b.addEventListener('touchstart', startSpeak, { passive: false });
    b.addEventListener('touchend', stopSpeak, { passive: false });
    b.addEventListener('touchcancel', stopSpeak);
  }

  var lastWtTs = 0;
  var wtUnsub = null;
  function subscribeWtUp() {
    var c = code();
    if (!c || !window.db || !window.fbRef || !window.fbOnValue) return;
    try {
      if (wtUnsub) {
        try {
          wtUnsub();
        } catch (e) {}
        wtUnsub = null;
      }
      var r = window.fbRef(window.db, 'wt_up/' + c);
      wtUnsub = window.fbOnValue(r, function (snap) {
        var v = snap.val();
        if (!v || !v.data) return;
        var ts = v.ts || 0;
        if (ts && ts <= lastWtTs) return;
        lastWtTs = ts;
        playB64(v.data, v.mime || 'audio/mp4');
      });
    } catch (e) {
      console.warn('wt_up sub', e);
    }
  }

  function playB64(b64, mime) {
    try {
      var bin = atob(b64);
      var arr = new Uint8Array(bin.length);
      for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
      var blob = new Blob([arr], { type: mime || 'audio/mp4' });
      var url = URL.createObjectURL(blob);
      var a = new Audio(url);
      a.onended = function () {
        URL.revokeObjectURL(url);
      };
      a.play().catch(function (err) {
        console.warn('play', err);
      });
    } catch (e) {
      console.warn('playB64', e);
    }
  }

  try {
    var _pe = window.paintExtra;
    window.paintExtra = function (code, data) {
      try {
        if (typeof _pe === 'function') _pe(code, data);
      } catch (e) {}
      try {
        if (data && data.mirrorAudioMsg) {
          toastMsg(data.mirrorAudioMsg, data.mirrorAudioSupported === false ? 'warn' : 'info');
        }
      } catch (e) {}
    };
  } catch (e) {}

  setInterval(function () {
    var m = document.getElementById('toolsModal');
    if (m && (m.classList.contains('open') || m.style.display === 'flex')) {
      injectButtons();
      subscribeWtUp();
    }
  }, 500);

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', function () {
      injectButtons();
    });
  } else injectButtons();
})();
