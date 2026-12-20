(function () {
  'use strict';
  var TAG = '[kr-fix]';
  function $(id) { return document.getElementById(id); }
  function resolveCode(hint) {
    return hint || window.toolsCode || window.currentFocusCode || window.focusedCode ||
      (window.devices && window.devices[0] && window.devices[0].code) || null;
  }
  function forceOpenTools(hint) {
    var code = resolveCode(hint);
    if (!code) {
      if (typeof toast === 'function') toast('Pilih / buka phone dulu', 'warn');
      return;
    }
    window.toolsCode = code;
    window.currentFocusCode = code;
    window.focusedCode = code;
    var label = $('toolsCode');
    if (label) label.textContent = code;
    try { if (typeof ensureSubscribed === 'function') ensureSubscribed(code); } catch (e) {}
    try { if (typeof ensureExtraSub === 'function') ensureExtraSub(code); } catch (e) {}
    try { if (typeof openTools === 'function') openTools(code); } catch (e) { console.warn(TAG, e); }
    var m = $('toolsModal');
    if (!m) { if (typeof toast === 'function') toast('Panel Tools tidak ada', 'err'); return; }
    m.classList.add('open');
    m.style.display = 'flex';
    m.style.zIndex = '9999';
    m.setAttribute('aria-hidden', 'false');
    document.body.classList.add('lock');
    try { if (typeof paintStatus === 'function') paintStatus(code); } catch (e) {}
    try { if (typeof refreshTools === 'function') refreshTools(); } catch (e) {}
    window.xcmd = function (payload) {
      var c = resolveCode();
      if (!c) { if (typeof toast === 'function') toast('Tidak ada device di Tools', 'warn'); return; }
      if (typeof cmd === 'function') cmd(c, payload);
    };
  }
  function bindTools(el) {
    if (!el || el.__krToolsV5) return;
    el.__krToolsV5 = true;
    el.style.pointerEvents = 'auto';
    el.style.zIndex = '60';
    function go(ev) {
      ev.preventDefault(); ev.stopPropagation();
      try { ev.stopImmediatePropagation(); } catch (e) {}
      var card = el.closest('[data-code], .dcard');
      var code = (card && (card.getAttribute('data-code') || (card.dataset && card.dataset.code))) || null;
      forceOpenTools(code);
    }
    el.addEventListener('click', go, true);
    el.addEventListener('pointerup', go, true);
  }
  function scanTools() {
    bindTools($('focusToolsBtn'));
    document.querySelectorAll('[data-card-tools],[data-tools],.tools-trigger,.dcard-tools').forEach(bindTools);
    var close = $('toolsClose');
    if (close && !close.__krCloseV5) {
      close.__krCloseV5 = true;
      close.addEventListener('click', function (ev) {
        ev.preventDefault(); ev.stopPropagation();
        var m = $('toolsModal');
        if (typeof closeModal === 'function') closeModal(m);
        else if (m) { m.classList.remove('open'); m.style.display = 'none'; document.body.classList.remove('lock'); }
        window.toolsCode = null;
      }, true);
    }
  }
  function patchOffline() {
    try {
      if (window.__krStateOfV5 || typeof stateOf !== 'function') return;
      window.__krStateOfV5 = true;
      window.stateOf = function (s) {
        if (!s) return 'loading';
        if (!s.ready) return 'loading';
        var now = Date.now();
        var seen = Number(s.lastSeen || 0);
        var alive = s.online === true || (seen > 0 && now - seen < 90000);
        if (!alive) return 'offline';
        if (s.screenOn === false) return 'off';
        return 'online';
      };
      try { window.OFFLINE_MS = 90000; } catch (e) {}
    } catch (e) {}
  }
  function streamWatch() {
    try {
      if (!window.st || !window.devices || typeof cmd !== 'function') return;
      var now = Date.now();
      window.devices.forEach(function (d) {
        var s = window.st[d.code];
        if (!s || !s.online) return;
        var last = Number(s.lastPreview || 0);
        if (last > 0 && now - last > 14000) {
          if (s._recoverAt && now - s._recoverAt < 8000) return;
          s._recoverAt = now;
          try { cmd(d.code, { action: 'wake' }); } catch (e) {}
        }
      });
    } catch (e) {}
  }
  function installTouchGuard(screen, code) {
    if (!screen || screen.__krGuardV5) return;
    screen.__krGuardV5 = true;
    var down = false, x = 5000, y = 5000, pid = null;
    function map(e) {
      if (typeof mapTouch === 'function') {
        var p = mapTouch(screen, e);
        if (p) return p;
      }
      var b = screen.getBoundingClientRect();
      if (b.width < 1 || b.height < 1) return [x, y];
      return [
        Math.max(0, Math.min(10000, Math.round(((e.clientX - b.left) / b.width) * 10000))),
        Math.max(0, Math.min(10000, Math.round(((e.clientY - b.top) / b.height) * 10000)))
      ];
    }
    function end(e) {
      if (!down) return;
      down = false; pid = null;
      var p = e ? map(e) : [x, y];
      x = p[0]; y = p[1];
      if (typeof cmd === 'function') {
        try { cmd(code, { action: 'tu', x: p[0], y: p[1] }); } catch (err) {}
        setTimeout(function () { try { cmd(code, { action: 'tu', x: p[0], y: p[1] }); } catch (err) {} }, 25);
        setTimeout(function () { try { cmd(code, { action: 'tu', x: p[0], y: p[1] }); } catch (err) {} }, 80);
        setTimeout(function () { try { cmd(code, { action: 'tu', x: p[0], y: p[1] }); } catch (err) {} }, 160);
      }
    }
    screen.addEventListener('pointerdown', function (e) {
      down = true; pid = e.pointerId;
      var p = map(e); x = p[0]; y = p[1];
      try { screen.setPointerCapture(e.pointerId); } catch (err) {}
    }, true);
    screen.addEventListener('pointermove', function (e) {
      if (!down) return;
      var p = map(e); x = p[0]; y = p[1];
    }, true);
    ['pointerup', 'pointercancel', 'lostpointercapture', 'pointerleave'].forEach(function (ev) {
      screen.addEventListener(ev, end, true);
    });
    window.addEventListener('pointerup', function (e) {
      if (down && (pid == null || e.pointerId === pid)) end(e);
    }, true);
  }
  function patchBindScreen() {
    if (typeof bindScreen !== 'function' || window.__krBindV5) return;
    window.__krBindV5 = true;
    var _bs = bindScreen;
    window.bindScreen = function (screen, code) {
      var r = _bs(screen, code);
      try { installTouchGuard(screen, code); } catch (e) {}
      return r;
    };
  }
  function tick() {
    scanTools();
    patchOffline();
    patchBindScreen();
    streamWatch();
  }
  tick();
  setInterval(tick, 700);
  console.log(TAG, 'v5 ready');
})();
