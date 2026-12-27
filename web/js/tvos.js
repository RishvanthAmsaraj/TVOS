/*
 * TV OS, the browser edition: the Android app's Home for computers, Samsung and LG TVs and anything else with a browser. The same
 * pictures, glass (glass.js), measures and timings as the app: one stage of 1920 by 1080, everything on it moved by the graphics chip.
 * No libraries and no tracking; what you choose is kept in this browser. Only the weather goes online (open-meteo.com, and
 * ipinfo.io once for the city unless you name one). Old JavaScript on purpose: TVs from 2017 on read it as it is. GPL-3.0.
 */
(function () {
  'use strict';

  // --- where it runs, and what is remembered ------------------------------------------------------------------------------------

  var D = document, W = 1920, H = 1080, SAMSUNG = !!(window.tizen && window.tizen.application), LG = typeof window.PalmServiceBridge !== 'undefined', TV = SAMSUNG || LG;
  var lang = navigator.language || 'en-US', OLD = /Chrome\/(\d+)/.exec(navigator.userAgent);
  OLD = !!OLD && +OLD[1] < 60; // TVs up to 2018: they don't fade the end of a list

  function read(k, d) { try { var v = localStorage.getItem('tvos.' + k); return v === null ? d : JSON.parse(v); } catch (e) { return d; } }
  function keep(k, v) { S[k] = v; try { localStorage.setItem('tvos.' + k, JSON.stringify(v)); return true; } catch (e) { return false; } }
  function halfDay() { try { return /[ap]\.?\s?m/i.test(new Date(2020, 0, 1, 13).toLocaleTimeString(lang, { hour: 'numeric' })); } catch (e) { return true; } }

  var S = {};
  (function () {
    var d = { look: 'lake', name: '', colour: 0, sounds: true, weather: true, place: null, apps: null, reduced: false, h24: !halfDay(), f: /-(US|LR|KY|BS|BZ|PW)$/i.test(lang), seen: false, idle: 5, own: null, forecast: null };
    for (var k in d) S[k] = read(k, d[k]);
    if (S.look === 'own' && !S.own) S.look = 'lake';
  })();
  var COLOURS = ['#6F8CFF', '#9B7BFF', '#E8659B', '#F0705A', '#F2A93B', '#4CBF8A', '#36B3C9', '#8A94A6'];

  // --- small helpers ------------------------------------------------------------------------------------------------------------

  function el(parent, cls, tag) { var e = D.createElement(tag || 'div'); if (cls) e.className = cls; if (parent) parent.appendChild(e); return e; }
  function rect(e, x, y, w, h) { e.style.position = 'absolute'; e.style.left = x + 'px'; e.style.top = y + 'px'; if (w !== undefined) e.style.width = w + 'px'; if (h !== undefined) e.style.height = h + 'px'; return e; }
  function gone(e) { if (e && e.parentNode) e.parentNode.removeChild(e); }
  function mod(a, n) { return ((a % n) + n) % n; }
  function clamp(v, a, b) { return v < a ? a : v > b ? b : v; }
  function smooth(t) { t = clamp(t, 0, 1); return t * t * (3 - 2 * t); }
  function two(n) { return (n < 10 ? '0' : '') + n; }
  function image(src, done) { var i = new Image(); i.onload = function () { if (done) done(i); }; i.src = src; return i; }
  function canvas(w, h, parent, cls) { var c = el(parent, cls, 'canvas'); c.width = w; c.height = h; return c; }
  var frame = window.requestAnimationFrame || window.webkitRequestAnimationFrame, now = window.performance && performance.now ? function () { return performance.now(); } : Date.now;

  // Moving things: only ever transforms and opacity. go() turns back from wherever something is, however far it got.
  var EMPH = 'cubic-bezier(.2,0,0,1)', IO = 'cubic-bezier(.45,0,.15,1)', DEC = 'cubic-bezier(0,0,.2,1)', ACC = 'cubic-bezier(.3,0,1,1)';
  function at(e) { return e.at || (e.at = { x: 0, y: 0, s: 1, o: 1, n: 0 }); }
  function draw(e, to) {
    var a = at(e), k;
    for (k in to) a[k] = to[k];
    e.style.webkitTransform = e.style.transform = 'translate3d(' + a.x + 'px,' + a.y + 'px,0) scale(' + a.s + ')';
    e.style.opacity = a.o;
  }
  function trans(e, v) { e.style.webkitTransition = v.replace(/transform/g, '-webkit-transform'); e.style.transition = v; }
  function put(e, to) { trans(e, 'none'); at(e).n++; draw(e, to); return e.offsetWidth; }
  function go(e, to, ms, curve, delay, done) {
    var a = at(e), n = ++a.n, t;
    delay = delay || 0;
    if (S.reduced) ms = delay = 0;
    t = Math.round(ms) + 'ms ' + curve + ' ' + Math.round(delay) + 'ms';
    trans(e, ms ? 'transform ' + t + ',opacity ' + t : 'none');
    draw(e, to);
    if (done) setTimeout(function () { if (a.n === n) done(); }, ms ? ms + delay + 20 : 0);
  }
  /** The decelerate curve, for what is worked out frame by frame. */
  function decel(t) {
    var a = 0, b = 1, u = 0.5, i;
    if (t <= 0) return 0;
    if (t >= 1) return 1;
    for (i = 0; i < 22; i++) { u = (a + b) / 2; if (0.6 * u * u * (1 - u) + u * u * u < t) a = u; else b = u; }
    return 3 * u * u * (1 - u) + u * u * u;
  }

  // --- sounds -------------------------------------------------------------------------------------------------------------------

  var sound = (function () {
    var ctx = null, asked = false, ready = {}, last = 0, loud = { tick: 0.24, select: 0.34, back: 0.32, menu: 0.3, hello: 0.58, goodbye: 0.58 };
    function load() {
      var AC = window.AudioContext || window.webkitAudioContext;
      try { ctx = AC ? new AC() : null; } catch (e) { ctx = null; }
      if (ctx && (TV || location.protocol !== 'file:')) ['tick', 'select', 'menu', 'back'].forEach(function (n) {
        try {
          var x = new XMLHttpRequest();
          x.open('GET', 'sounds/' + n + '.wav');
          x.responseType = 'arraybuffer';
          x.onload = function () { if (x.response && x.response.byteLength) ctx.decodeAudioData(x.response, function (b) { ready[n] = b; }, function () {}); };
          x.onerror = function () {};
          x.send();
        } catch (e) { /* opened from a folder: the sounds play the plain way */ }
      });
    }
    return function (n) {
      if (!S.sounds || (n === 'tick' && now() - last < 45)) return;
      last = now();
      if (!asked) { asked = true; setTimeout(load, 700); }
      if (ctx && ctx.state === 'suspended' && ctx.resume) ctx.resume();
      if (ctx && ready[n]) { var s = ctx.createBufferSource(), v = ctx.createGain(); s.buffer = ready[n]; v.gain.value = loud[n]; s.connect(v); v.connect(ctx.destination); s.start(0); return; }
      try { var a = new Audio('sounds/' + n + '.wav'), p; a.volume = loud[n]; p = a.play(); if (p && p['catch']) p['catch'](function () {}); } catch (e) { /* silent, then */ }
    };
  })();

  // --- the stage ----------------------------------------------------------------------------------------------------------------

  var stage = D.getElementById('stage'), view = { l: 0, t: 0, w: W, h: H, k: 1, q: 1 };
  var scenes = el(stage, 'full'), sky = canvas(960, 540, stage, 'full none'), veil = canvas(480, 270, stage, 'full none move');
  var clockBox = rect(el(stage, 'none'), 480, 80, 960, 620), digits = canvas(960, 440, clockBox, 'move'), ridge = rect(el(stage, 'none move'), 480, 80, 960, 620);
  var amb = el(stage, 'full none move'), ambFree = rect(el(amb, 'move'), 480, 80, 960, 620), ambDigits = canvas(960, 440, ambFree, 'move'), ambOwn = rect(canvas(960, 440, amb, 'move'), 480, 224);
  var bottom = el(stage, 'full none move'), date = el(bottom, 'line move'), hint = el(bottom, 'line move'), dock = el(bottom, 'glass'), row = el(dock), endL = el(dock, 'end'), endR = el(dock, 'end');
  var pillL = el(stage, 'glass pill move'), pillR = el(stage, 'glass pill move'), menus = el(stage, 'full none'), opener = el(stage, 'move none'), black = el(stage, 'full none move'), words = el(stage, 'full none');
  var toast = el(stage, 'move');
  clockBox.style.overflow = ambFree.style.overflow = 'hidden';
  date.id = 'date'; hint.id = 'hint'; dock.id = 'dock'; row.id = 'row'; black.id = 'black'; toast.id = 'toast';
  rect(digits, 0, 46); rect(ambDigits, 0, 46); toast.style.top = '560px';
  put(veil, { o: 0 }); put(amb, { o: 1 }); put(ambFree, { o: 0 }); put(ambOwn, { o: 0 }); put(hint, { o: 0 }); put(toast, { o: 0 }); put(opener, { o: 0 });
  dock.style.pointerEvents = pillL.style.pointerEvents = pillR.style.pointerEvents = 'auto';

  /** Fill the screen with the scenery, whatever its shape; the dock and the pills keep to what is in view. */
  function fit() {
    var w = Math.max(window.innerWidth, 320), h = Math.max(window.innerHeight, 180), k = Math.min(Math.max(w / W, h / H), w / 1440, h / 760);
    var vw = Math.min(W, Math.round(w / k)), vh = Math.min(H, Math.round(h / k));
    view = { k: k, w: vw, h: vh, l: Math.round((W - vw) / 2), t: Math.round((H - vh) / 2), q: clamp(k * (window.devicePixelRatio || 1), 1, 2) };
    stage.style.webkitTransform = stage.style.transform = 'translate(' + (w - W * k) / 2 + 'px,' + (h - H * k) / 2 + 'px) scale(' + k + ')';
    var y = 750 - view.t;
    rect(dock, view.l + 96, y, vw - 192, 276);
    rect(date, 0, y - 85); rect(hint, 0, y - 85);
    rect(endL, 0, 0, endWidth()); rect(endR, vw - 192 - endWidth(), 0, endWidth());
    pillPlaces();
  }
  function endWidth() { return Math.round((view.w - 192) / 5); }
  function pillWidth() { return S.look === 'lake' ? 132 : 168; }
  function pillPlaces() { var w = pillWidth(); rect(pillL, view.l + 96, view.t + 54, w, 72); rect(pillR, W - view.l - 96 - w, view.t + 54, w, 72); }

  // --- the glass ----------------------------------------------------------------------------------------------------------------

  var glass = (function () {
    var worker = null, server = null, n = 0, wait = {};
    function answer(id, r) { var w = wait[id]; delete wait[id]; if (w && w.then) w.then(r); }
    function here(id) { setTimeout(function () { if (wait[id]) answer(id, server(wait[id].m)); }, 0); }
    /** No worker (or it broke): the page does it itself, a piece at a time. */
    function alone() { worker = null; server = server || glassServer(); Object.keys(wait).map(Number).sort(function (a, b) { return a - b; }).forEach(here); }
    try {
      worker = new Worker(URL.createObjectURL(new Blob([makeGlass + '\n' + glassServer + '\nvar s = glassServer(); onmessage = function (e) { var r = s(e.data); postMessage({ id: e.data.id, r: r }, r && r.d ? [r.d.buffer] : []); };'], { type: 'text/javascript' })));
      worker.onmessage = function (e) { answer(e.data.id, e.data.r); };
      worker.onerror = function () { if (worker) alone(); };
    } catch (e) { alone(); }
    return function (m, then) { m.id = ++n; wait[n] = { m: m, then: then }; if (worker) worker.postMessage(m); else here(n); };
  })();

  /** Pixels as a picture on [c] (or on a new canvas), its left edge at x. */
  function paint(r, c, x) {
    c = c || canvas(r.w, r.h, null, 'made');
    var g = c.getContext('2d'), d;
    try { d = new ImageData(r.d, r.w, r.h); } catch (e) { d = g.createImageData(r.w, r.h); d.data.set(r.d); }
    g.putImageData(d, x || 0, 0);
    return c;
  }
  function pixels(i, w, h, cover) {
    var c = canvas(w, h), g = c.getContext('2d'), k = cover ? Math.max(w / i.width, h / i.height) : 1, iw = cover ? i.width * k : w, ih = cover ? i.height * k : h;
    g.drawImage(i, (w - iw) / 2, (h - ih) / 2, iw, ih);
    return { w: w, h: h, d: g.getImageData(0, 0, w, h).data };
  }

  var back = '', pieces = [], made = {}, madeKeys = [];
  /** Something made of glass: [spec] says where it is; the picture eases in over whatever it showed before. */
  function Glass(host, spec) { this.host = host; this.spec = spec; this.asked = ''; this.shown = null; this.plain = host.className.indexOf('end') < 0 ? el(host, 'plain') : null; if (this.plain) host.insertBefore(this.plain, host.firstChild); pieces.push(this); }
  Glass.prototype.refresh = function (ms) {
    var m = this.spec(), me = this, want;
    if (!back || S.reduced) return;
    m.kind = 'panel'; m.key = back; m.of = m.of || 'clear'; want = JSON.stringify(m);
    if (want === this.asked) return;
    this.asked = want;
    if (made[want]) { this.show(made[want], 0); return; }
    glass(m, function (r) {
      if (!r) return;
      var c = paint(r);
      if (m.of === 'frost') { made[want] = c; madeKeys.push(want); if (madeKeys.length > 8) delete made[madeKeys.shift()]; }
      if (me.asked === want) me.show(c, me.shown ? ms : 200);
    });
  };
  Glass.prototype.show = function (c, ms) {
    var old = this.shown, me = this;
    this.shown = c;
    this.host.insertBefore(c, old ? old.nextSibling : this.plain ? this.plain.nextSibling : this.host.firstChild);
    function over() { if (old !== c) gone(old); if (me.plain) me.plain.style.display = 'none'; }
    put(c, { o: ms ? 0 : 1 });
    if (ms) go(c, { o: 1 }, ms, 'linear', 0, over); else over();
  };
  Glass.prototype.forget = function () { var i = pieces.indexOf(this); if (i >= 0) pieces.splice(i, 1); };

  new Glass(dock, function () { return { x: view.l + 96, y: 750 - view.t, w: view.w - 192, h: 276, corner: 68 }; });
  new Glass(endL, function () { return { x: view.l + 96, y: 750 - view.t, w: view.w - 192, h: 276, corner: 68, dim: 0, from: 0, to: endWidth(), melt: -1, meltW: endWidth() * 0.95 }; });
  new Glass(endR, function () { return { x: view.l + 96, y: 750 - view.t, w: view.w - 192, h: 276, corner: 68, dim: 0, from: view.w - 192 - endWidth(), to: view.w - 192, melt: 1, meltW: endWidth() * 0.95 }; });
  new Glass(pillL, function () { return { x: view.l + 96, y: view.t + 54, w: pillWidth(), h: 72, corner: 36 }; });
  new Glass(pillR, function () { return { x: W - view.l - 96 - pillWidth(), y: view.t + 54, w: pillWidth(), h: 72, corner: 36 }; });

  function menuGlass(x, y, w, h) { return { x: x, y: y, w: w, h: h, corner: 44, dim: 0.16, of: 'frost' }; }
  /** The menus' glass, made ahead, so they open with it. */
  function ahead() {
    [menuGlass(view.l + 96, view.t + 156, 704, 540), menuGlass(W - view.l - 800, view.t + 156, 704, 540), optionsPlace()].forEach(function (m) {
      m.kind = 'panel'; m.key = back;
      var want = JSON.stringify(m);
      if (!back || S.reduced || made[want]) return;
      glass(m, function (r) { if (r && !made[want]) { made[want] = paint(r); madeKeys.push(want); if (madeKeys.length > 8) delete made[madeKeys.shift()]; } });
    });
  }

  // --- the scenery --------------------------------------------------------------------------------------------------------------

  var scene = null, known = {};
  function hourKey() { var h = new Date().getHours(); return h >= 5 && h <= 7 ? 'dawn' : h >= 8 && h <= 16 ? 'day' : h >= 17 && h <= 19 ? 'dusk' : 'night'; }
  function sceneKey() { return S.look === 'lake' ? hourKey() : S.look; }

  /** The right picture for now: it, and everything made of glass, eases over to it in [ms]. */
  function setScene(ms, then) {
    var key = sceneKey(), old = scene;
    if (old && old.key === key) { if (then) then(); return; }
    var s = scene = { key: key, box: el(scenes, 'full scene move') };
    put(s.box, { o: old ? 0 : 1 });
    var i = el(s.box, '', 'img');
    i.onload = function () {
      if (scene !== s) return;
      s.pic = i; mountains(old ? ms : 0);
      prepare(key, ms);
      if (old) go(s.box, { o: 1 }, ms, 'linear', 0, function () { while (scenes.firstChild !== s.box) scenes.removeChild(scenes.firstChild); });
      if (then) then();
    };
    i.src = key === 'own' ? S.own : 'img/' + key + '.jpg';
    drawSky();
  }
  /** The mountains in front of the clock: that piece of the scenery, cut out along the skyline, lies over the digits. */
  function mountains(ms) {
    var s = scene, five = shown.text.length === 5, key = S.look === 'lake' && s && s.pic ? s.key + five : '', c, g;
    if (ridge.key === key) return;
    ridge.key = key;
    function rest() { while (ridge.firstChild && ridge.firstChild !== c) ridge.removeChild(ridge.firstChild); }
    if (!key) { rest(); return; }
    c = canvas(960, 620, ridge, 'move'); g = c.getContext('2d'); rect(c, 0, 0);
    if (ms) put(c, { o: 0 });
    // (at ten, eleven and twelve the colon stands behind the summit: one more cut, so no speck of it shows beside it)
    image(PICTURES[five ? 'mask5' : 'mask'], function (m) {
      g.drawImage(s.pic, 480 * s.pic.width / W, 80 * s.pic.height / H, 960 * s.pic.width / W, 620 * s.pic.height / H, 0, 0, 960, 620);
      g.globalCompositeOperation = 'destination-out'; g.drawImage(m, 0, 0, 960, 620); // (the mask is solid where there is sky)
      if (ms) go(c, { o: 1 }, ms, 'linear', 0, rest); else rest();
    });
  }
  function prepare(key, ms) {
    function ready() {
      if (sceneKey() !== key) return;
      back = key;
      pieces.slice().forEach(function (p) { p.refresh(ms); });
      tellTime(ms);
      glass({ kind: 'veil', key: key, w: 480, h: 270 }, function (r) { if (r && back === key) paint(r, veil); });
      setTimeout(ahead, 300);
    }
    if (known[key]) { ready(); return; }
    image(key === 'own' ? S.own : PICTURES[key], function (i) {
      var p = pixels(i, 960, 540, true);
      glass({ kind: 'back', key: key, w: p.w, h: p.h, d: p.d }, function () { known[key] = true; ready(); });
    });
  }

  /** The weather over the lake: a grey day, rain, fog or snow is an even veil or the air between here and the mountains. */
  function drawSky() {
    var g = sky.getContext('2d'), kind = 'fine', n = weather.now, c = n ? n.code : 0, col, top, low, i, f;
    if (n && S.weather && S.look === 'lake') kind = c === 45 || c === 48 ? 'fog' : (c > 50 && c < 68) || (c > 79 && c < 83) ? 'rain' : (c > 70 && c < 78) || c === 85 || c === 86 ? 'snow' : c > 94 ? 'storm' : c === 3 ? 'cloud' : 'fine';
    g.globalCompositeOperation = 'source-over';
    g.clearRect(0, 0, 960, 540);
    if (kind === 'fine') return;
    if (kind === 'fog' || kind === 'snow') {
      image('img/fog.png', function (far) {
        g.globalAlpha = kind === 'snow' ? 0.72 : 1; g.drawImage(far, 0, 0, 960, 540); g.globalAlpha = 1;
        g.globalCompositeOperation = 'source-in';
        g.fillStyle = { dawn: ['#D4C9C6', '#E4DAD8'], day: ['#CDD0D4', '#E4E8ED'], dusk: ['#968E98', '#AAA2AE'], night: ['#3E434D', '#626874'] }[hourKey()][kind === 'snow' ? 1 : 0];
        g.fillRect(0, 0, 960, 540);
      });
      return;
    }
    col = { cloud: '42,45,49', rain: '27,30,34', storm: '14,16,18' }[kind]; top = { cloud: 0.14, rain: 0.32, storm: 0.44 }[kind]; low = { cloud: 0.06, rain: 0.16, storm: 0.24 }[kind];
    f = g.createLinearGradient(0, 0, 0, 540);
    for (i = 0; i <= 8; i++) f.addColorStop(i / 8, 'rgba(' + col + ',' + (top + (low - top) * smooth(i / 8)) + ')');
    g.fillStyle = f; g.fillRect(0, 0, 960, 540);
  }

  // --- the time -----------------------------------------------------------------------------------------------------------------

  var shown = { text: '', pic: null, key: '' }, own = { text: '', key: '' }, easing = 0;
  function timeText() { var d = new Date(), h = d.getHours(); return (S.h24 ? two(h) : (h % 12) || 12) + ':' + two(d.getMinutes()); }
  function dateText() { try { return new Date().toLocaleDateString(lang, { weekday: 'long', month: 'long', day: 'numeric' }); } catch (e) { return new Date().toDateString(); } }

  /** Bring the clocks and the date up to date; new digits ease over the last ones. */
  function tellTime(ms) {
    var text = timeText(), d = dateText();
    if (date.textContent !== d) date.textContent = d;
    if (pillTime && pillTime.textContent !== text) pillTime.textContent = text;
    if (!back) return;
    if (S.look === 'lake') {
      if (shown.text === text && shown.key === back) return;
      shown.text = text; shown.key = back;
      glass({ kind: 'clock', key: back, of: 'clear', text: text, cx: 960, top: 166 }, function (r) { if (r && shown.text === text && back === shown.key) newDigits(paint(r), text, ms); });
    } else if (mode === 'ambient' && (own.text !== text || own.key !== back)) {
      own.text = text; own.key = back;
      glass({ kind: 'clock', key: back, of: 'frost', text: text, cx: 960, top: 264 }, function (r) { if (r) { ambOwn.getContext('2d').clearRect(0, 0, 960, 440); ambOwn.getContext('2d').drawImage(paint(r), Math.round(480 - r.w / 2), 0); } });
    }
  }
  function newDigits(pic, text, ms) {
    var old = shown.pic, both = [digits, ambDigits], n = ++easing, start = now();
    shown.pic = pic;
    clockBox.style.visibility = 'visible';
    mountains(0);
    (function step() {
      if (easing !== n) return;
      var m = old && ms && !S.reduced ? clamp((now() - start) / ms, 0, 1) : 1;
      both.forEach(function (c, i) {
        if (i === (mode === 'ambient' ? 0 : 1) && m < 1) return; // the one nobody sees gets only the end
        var g = c.getContext('2d');
        g.globalCompositeOperation = 'source-over'; g.clearRect(0, 0, 960, 440);
        // the two add up exactly, so a digit that stays doesn't dim while another changes
        if (m < 1) { g.globalAlpha = 1 - m; g.drawImage(old, Math.round(480 - old.width / 2), 0); g.globalCompositeOperation = 'lighter'; }
        g.globalAlpha = m; g.drawImage(pic, Math.round(480 - pic.width / 2), 0); g.globalAlpha = 1;
      });
      if (m < 1) frame(step);
    })();
  }
  function minute() {
    if (S.look === 'lake' && scene && scene.key !== sceneKey()) setScene(2500);
    tellTime(600);
    setTimeout(minute, 60050 - Date.now() % 60000);
  }

  // --- the weather --------------------------------------------------------------------------------------------------------------

  var icons = {}, weather = { now: null };
  for (var name in ICONS) icons[name] = image(ICONS[name]);
  function get(url, done) {
    var x = new XMLHttpRequest();
    x.open('GET', url); x.timeout = 12000;
    x.onload = function () { var j = null; if (x.status >= 200 && x.status < 300) try { j = JSON.parse(x.responseText); } catch (e) { j = null; } done(j); };
    x.onerror = x.ontimeout = function () { done(null); };
    x.send();
  }
  function round2(v) { return Math.round(v * 100) / 100; }
  function temp(c) { return c === null || c === undefined || isNaN(c) ? '\u2013' : Math.round(S.f ? c * 9 / 5 + 32 : c) + '\u00b0'; }
  function wxIcon(code, day) {
    return code < 2 ? (day ? 'wx_clear_day' : 'wx_clear_night') : code === 2 ? (day ? 'wx_partly_day' : 'wx_partly_night') : code === 45 || code === 48 ? 'wx_fog' :
      (code > 50 && code < 68) || (code > 79 && code < 83) ? 'wx_rain' : (code > 70 && code < 78) || code === 85 || code === 86 ? 'wx_snow' : code > 94 ? 'wx_storm' : 'wx_cloud';
  }
  function wxWords(c, day) {
    return c === 0 ? (day ? 'Sunny' : 'Clear') : c === 1 ? (day ? 'Mostly sunny' : 'Mostly clear') : c === 2 ? 'Partly cloudy' : c === 45 || c === 48 ? 'Fog' : c < 56 && c > 50 ? 'Drizzle' : c === 56 || c === 57 || c === 66 || c === 67 ? 'Freezing rain' :
      c === 61 || c === 63 ? 'Rain' : c === 65 ? 'Heavy rain' : c === 71 || c === 73 || c === 77 ? 'Snow' : c === 75 ? 'Heavy snow' : c > 79 && c < 83 ? 'Showers' : c === 85 || c === 86 ? 'Snow showers' : c > 94 ? 'Thunderstorms' : 'Cloudy';
  }
  function parse(j, when) {
    try {
      var c = j.current, h = j.hourly, d = j.daily, mins = function (s) { return s && s.length > 15 ? +s.substr(11, 2) * 60 + +s.substr(14, 2) : -1; }, one = function (a, i) { return a && a[i] !== undefined && a[i] !== null ? a[i] : NaN; };
      return {
        t: c.temperature_2m, code: c.weather_code, day: c.is_day === 1, at: when, feels: c.apparent_temperature, humidity: c.relative_humidity_2m, dew: c.dew_point_2m, wind: c.wind_speed_10m, from: c.wind_direction_10m, gust: c.wind_gusts_10m,
        pressure: c.pressure_msl, sight: c.visibility,
        hours: h.time.map(function (t, i) { return { h: Math.floor(mins(t) / 60), t: one(h.temperature_2m, i), code: one(h.weather_code, i), day: one(h.is_day, i) !== 0, rain: one(h.precipitation_probability, i) }; }),
        days: d.time.map(function (t, i) { var p = t.split('-'); return { wd: new Date(+p[0], +p[1] - 1, +p[2]).getDay(), code: one(d.weather_code, i), hi: one(d.temperature_2m_max, i), lo: one(d.temperature_2m_min, i), rain: one(d.precipitation_probability_max, i), uv: one(d.uv_index_max, i), rise: mins(one(d.sunrise, i)), set: mins(one(d.sunset, i)) }; })
      };
    } catch (e) { return null; }
  }
  weather.show = function () {
    var n = weather.now;
    pillL.style.display = S.weather ? '' : 'none';
    if (pillIcon) { pillIcon.src = ICONS[n ? wxIcon(n.code, n.day) : 'wx_cloud']; pillTemp.textContent = n ? temp(n.t) : '\u2013\u00b0'; }
    drawSky();
    if (weather.open) weather.open(); else { clearTimeout(weather.soon); weather.soon = setTimeout(function () { if (mode === 'home') sheets(); }, 1800); }
  };
  weather.refresh = function (force) {
    var f = S.forecast, p = S.place;
    if (!S.weather) return;
    if (f && Date.now() - f.at < 3 * 3600e3 && !weather.now) { weather.now = parse(f.j, f.at); weather.show(); }
    if (!force && f && Date.now() - f.at < 30 * 60e3) return;
    if (!p || (!p.chosen && Date.now() - p.at > 30 * 24 * 3600e3)) {
      // roughly where this internet connection is (its city)
      get('https://ipinfo.io/json', function (j) {
        var l = j && j.loc ? j.loc.split(',') : null;
        if (l && l.length === 2) { keep('place', { lat: round2(+l[0]), lon: round2(+l[1]), name: j.city || '', at: Date.now() }); weather.refresh(true); } else if (p) { p.at = Date.now(); weather.refresh(true); }
      });
      return;
    }
    get('https://api.open-meteo.com/v1/forecast?latitude=' + p.lat + '&longitude=' + p.lon + '&current=temperature_2m,apparent_temperature,relative_humidity_2m,dew_point_2m,weather_code,is_day,wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,visibility' +
      '&hourly=temperature_2m,weather_code,is_day,precipitation_probability&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,uv_index_max,sunrise,sunset&timezone=auto&forecast_days=7&forecast_hours=25', function (j) {
      var n = j && parse(j, Date.now());
      if (n) { keep('forecast', { j: j, at: n.at }); weather.now = n; weather.show(); } else if (f && Date.now() - f.at > 3 * 3600e3) { weather.now = null; weather.show(); }
    });
  };
  weather.choose = function (q, done) {
    q = q.replace(/^\s+|\s+$/g, '');
    if (!q) { keep('place', null); weather.refresh(true); done(''); return; }
    var url = 'https://geocoding-api.open-meteo.com/v1/search?count=1&language=en&format=json&name=' + encodeURIComponent(q);
    if (/^\d+$/.test(q) && lang.indexOf('-') > 0) url += '&countryCode=' + lang.split('-').pop().toUpperCase();
    get(url, function (j) {
      var r = j && j.results && j.results[0], n = r && (r.admin1 && r.admin1 !== r.name ? r.name + ', ' + r.admin1 : r.name);
      if (r) { keep('place', { lat: round2(r.latitude), lon: round2(r.longitude), name: n, chosen: true, at: Date.now() }); weather.refresh(true); }
      done(n || null);
    });
  };

  // --- the pills ----------------------------------------------------------------------------------------------------------------

  var pillIcon, pillTemp, pillTime = null, Ear = TV ? null : window.SpeechRecognition || window.webkitSpeechRecognition || null;
  var SLIDERS = 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="96" height="96" viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="1.8" stroke-linecap="round"><path d="M4 8h8M18 8h2M4 16h2M12 16h8"/><circle cx="15" cy="8" r="2.4"/><circle cx="9" cy="16" r="2.4"/></svg>');
  function pillsNow() {
    pillPlaces();
    [pillL, pillR].forEach(function (p) { gone(p.querySelector('.in')); });
    var a = el(pillL, 'in'), b = el(pillR, 'in');
    pillIcon = el(a, '', 'img'); pillTemp = el(a, 'temp', 'span');
    pillTime = S.look === 'lake' ? null : el(b, 'time', 'span');
    if (!pillTime) el(el(b, 'time'), '', 'img').src = Ear ? ICONS.mic : SLIDERS;
    var f = el(b, 'face');
    f.textContent = (S.name || 'T').charAt(0).toUpperCase(); f.style.background = COLOURS[S.colour];
    if (pillTime) pillTime.textContent = timeText();
    weather.show();
  }

  // --- the dock -----------------------------------------------------------------------------------------------------------------

  var TW = 308, TH = 174, BASE = 1.26, EDGE = 0.82, BUMP = 0.12, arts = {};
  var d = { apps: [], from: 0, to: 0, t0: 0, ms: 0, slots: [], hidden: null, landed: null, end: 0 };

  /** The apps' own corners: rounder than a circle's, like everything else here. */
  function squircle(g, x, y, w, h, r) {
    var R = Math.min(r * 1.52866, w / 2, h / 2), n = 14, i, q, p = [], pt;
    for (i = 0; i <= n; i++) { q = i / n * Math.PI / 2; p.push([R - R * Math.pow(Math.cos(q), 2 / 3.28), R - R * Math.pow(Math.sin(q), 2 / 3.28)]); }
    g.beginPath();
    for (i = 0; i <= n; i++) { pt = p[i]; g[i ? 'lineTo' : 'moveTo'](x + pt[0], y + pt[1]); }
    for (i = n; i >= 0; i--) { pt = p[i]; g.lineTo(x + w - pt[0], y + pt[1]); }
    for (i = 0; i <= n; i++) { pt = p[i]; g.lineTo(x + w - pt[0], y + h - pt[1]); }
    for (i = n; i >= 0; i--) { pt = p[i]; g.lineTo(x + pt[0], y + h - pt[1]); }
    g.closePath();
  }
  function shade(hex, k) { var v = parseInt(hex.slice(1), 16), f = function (s) { var c = v >> s & 255; return Math.round(k > 0 ? c + (255 - c) * k : c * (1 + k)); }; return 'rgb(' + f(16) + ',' + f(8) + ',' + f(0) + ')'; }

  /** An app's picture, cut to shape, and the same softly blurred. */
  function art(app) {
    var a = arts[app.id];
    if (a) return a;
    a = arts[app.id] = { sharp: canvas(426, 240), soft: canvas(214, 120) };
    function finish(flat) {
      a.flat = flat;
      var g = a.sharp.getContext('2d'), s = a.soft.getContext('2d'), c1 = canvas(54, 30), c2 = canvas(108, 60), q;
      g.clearRect(0, 0, 426, 240); squircle(g, 0.5, 0.5, 425, 239, 66); g.save(); g.clip(); g.drawImage(flat, 0, 0, 426, 240); g.restore();
      [[c1, flat], [c2, c1]].forEach(function (p) { q = p[0].getContext('2d'); q.imageSmoothingEnabled = true; q.imageSmoothingQuality = 'high'; q.drawImage(p[1], 0, 0, p[0].width, p[0].height); });
      s.clearRect(0, 0, 214, 120); squircle(s, 0.5, 0.5, 213, 119, 33); s.save(); s.clip(); s.imageSmoothingEnabled = true; s.imageSmoothingQuality = 'high'; s.drawImage(c2, 0, 0, 214, 120); s.restore();
      d.slots.forEach(function (t) { if (t.app === app) fill(t); });
    }
    var plain = canvas(426, 240), g = plain.getContext('2d'), f = g.createLinearGradient(0, 0, 0, 240), size = 52, light = parseInt(app.colour.slice(1, 3), 16) * 0.3 + parseInt(app.colour.slice(3, 5), 16) * 0.59 + parseInt(app.colour.slice(5, 7), 16) * 0.11 > 170;
    f.addColorStop(0, shade(app.colour, 0.16)); f.addColorStop(1, shade(app.colour, -0.22));
    g.fillStyle = f; g.fillRect(0, 0, 426, 240);
    if (!app.pic) {
      g.fillStyle = light ? '#15171c' : '#fff'; g.textAlign = 'center'; g.textBaseline = 'middle';
      do { g.font = '500 ' + size + 'px "TV OS", Roboto, sans-serif'; size -= 2; } while (g.measureText(app.name).width > 350 && size > 20);
      g.fillText(app.name, 213, 122);
    }
    finish(plain);
    if (app.pic) image(app.pic === true ? 'apps/' + app.id + '.jpg' : app.pic, finish);
    return a;
  }
  function fill(t) {
    var a = art(t.app), g = t.a.getContext('2d'), h = t.b.getContext('2d');
    g.clearRect(0, 0, 426, 240); g.drawImage(a.sharp, 0, 0);
    h.clearRect(0, 0, 214, 120); h.drawImage(a.soft, 0, 0);
  }
  function tile(parent) { var e = el(parent, 'tile'), t = { e: e, b: canvas(214, 120, e), a: canvas(426, 240, e), app: null, p: null }; return t; }

  /** How far from the middle the centre of a tile [a] places out is drawn: the scaled tiles and the gaps in between, added up. */
  function reach(a) {
    var t = a / 2, e = t <= 1 ? 2 * (t * t * t - t * t * t * t / 2) : 1 + (a - 2), b = a / 0.6;
    return (TW * BASE + 32) * a + TW * (EDGE - BASE) * e + TW * BUMP * (b <= 1 ? a - 0.6 * (b * b * b - b * b * b * b / 2) : 0.3);
  }
  /** Where a tile is that stands [off] places from the middle: how far out, how large, how bright, how sharp. */
  function stand(t, off, ms) {
    var q = off, a, s, o, mix, c = ms ? ms + 'ms ' + DEC : '';
    // an app is being moved: the others are one row with a place open in the middle for it
    if (d.hidden !== null && t.p !== d.hidden) { q = t.p > d.hidden ? off - 0.5 : off + 0.5; q += clamp(q, -0.5, 0.5); }
    a = Math.abs(q);
    s = BASE + (EDGE - BASE) * smooth(a / 2) + BUMP * (1 - smooth(a / 0.6));
    o = t.p === d.hidden ? 0 : (1 - 0.55 * smooth((a - 0.7) / 2.2)) * (d.hidden !== null ? 0.55 : 1);
    mix = S.reduced ? 1 : 1 - smooth((a - 0.6) / 1.3);
    trans(t.e, ms ? 'transform ' + c + ',opacity ' + c : 'none'); trans(t.a, ms ? 'opacity ' + c : 'none');
    t.e.style.webkitTransform = t.e.style.transform = 'translate3d(' + (q < 0 ? -reach(a) : reach(a)).toFixed(2) + 'px,0,0) scale(' + s.toFixed(4) + ')';
    t.e.style.opacity = o.toFixed(3); t.a.style.opacity = mix.toFixed(3);
    // the blurred copy under a sharp one is only in the way: hidden once things have come to rest (changing that on the way costs frames)
    t.sharp = mix > 0.99;
    if (!ms || !t.sharp) { var v = t.sharp ? 'hidden' : 'visible'; if (t.v !== v) t.b.style.visibility = t.v = v; }
  }
  /** Where the row is between two steps. */
  function posNow() { return d.from + (d.to - d.from) * (d.ms ? decel((now() - d.t0) / d.ms) : 1); }
  /** Everything to its place around the app in the middle, in [ms]; from wherever the row is now. */
  function lay(ms) {
    var n = d.apps.length, was = ms ? posNow.at : d.to, free = [], have = {}, fresh = null, p, t;
    d.slots.forEach(function (t) { if (t.p === null || Math.abs(t.p - d.to) > 4) free.push(t); else have[t.p] = t; });
    for (p = d.to - 4; p <= d.to + 4; p++) if (!have[p]) { t = free.pop(); t.p = p; if (ms) { stand(t, p - was, 0); fresh = t; } }
    d.slots.forEach(function (t) {
      var app = n ? d.apps[mod(t.p, n)] : null;
      t.e.style.display = !app || (n < 2 && t.p !== d.to) ? 'none' : '';
      if (app && t.app !== app) { t.app = app; fill(t); }
    });
    if (fresh) fresh.e.offsetWidth; // (those that came round start from where they would have been)
    d.slots.forEach(function (t) { stand(t, t.p - d.to, ms); });
    d.from = was; d.t0 = now(); d.ms = ms;
    clearTimeout(d.end);
    if (d.landed || ms) d.end = setTimeout(function () { d.ms = 0; d.slots.forEach(function (t) { if (t.sharp && t.v !== 'hidden') t.b.style.visibility = t.v = 'hidden'; }); if (d.landed) { var f = d.landed; d.landed = null; f(); } }, ms);
  }
  function turn(n) { if (d.apps.length < 2) return; posNow.at = posNow(); d.to += n; lay(S.reduced ? 0 : 260); }
  function chosen() { return d.apps[mod(d.to, d.apps.length)]; }

  /** The apps on the dock: the ones chosen, else the usual ones for this device. */
  function dockApps() {
    var ids = S.apps || ['netflix', 'youtube', 'disney', 'prime', 'max', 'spotify', 'appletv', 'twitch', 'paramount', 'hulu', 'peacock'].filter(function (id, i) { return TV || i < 8; });
    return ids.map(function (id) { return APPS.filter(function (a) { return a.id === id; })[0]; }).filter(function (a) { return a && fits(a); });
  }
  function fits(a) { return SAMSUNG ? !!onSamsung(a) : LG ? a.lg.length > 0 : !!a.url; }
  var installed = null;
  function onSamsung(a) { return installed ? a.samsung.filter(function (id) { return installed[id]; })[0] : a.samsung[0]; }
  function setApps(keepAt) {
    var was = keepAt && d.apps.length ? chosen() : null;
    d.apps = dockApps();
    d.from = d.to = was ? Math.max(0, d.apps.indexOf(was)) : 0;
    lay(0);
  }

  // --- opening an app -----------------------------------------------------------------------------------------------------------

  /** The app grows out of its tile while the TV (or the browser) brings it up. */
  function open(app) {
    if (mode !== 'home' || !app) return;
    mode = 'leaving'; sound('select');
    var y = 750 - view.t + 138, s = 425 / W;
    opener.innerHTML = ''; opener.className = 'full none move';
    opener.style.cssText = 'background:#000;overflow:hidden;border-radius:' + 62 / s + 'px;-webkit-transform-origin:50% 50%;transform-origin:50% 50%';
    var c = canvas(426, 240, opener); c.getContext('2d').drawImage(art(app).flat, 0, 0, 426, 240); c.style.cssText = 'position:absolute;left:-1px;top:-1px;width:1922px;height:1082px';
    put(opener, { x: 0, y: y - H / 2, s: s, o: 1 }); put(c, { o: 1 });
    go(opener, { y: 0, s: 1 }, 420, EMPH); go(c, { o: 0 }, 300, 'linear', 60);
    trans(opener, opener.style.transition + ',border-radius 420ms ' + EMPH); opener.style.borderRadius = '0px';
    go(bottom, { o: 0 }, 220, ACC);
    setTimeout(function () { start(app); }, TV ? 160 : 400);
  }
  function start(app) {
    function no() { returned(); say(app.name + ' isn\u2019t on this TV yet. Get it from the TV\u2019s own store'); }
    if (SAMSUNG) {
      var ids = installed ? [onSamsung(app)] : app.samsung.slice();
      (function next() { var id = ids.shift(); if (!id) { no(); return; } try { window.tizen.application.launch(id, function () {}, next); } catch (e) { next(); } })();
    } else if (LG) {
      var all = app.lg.slice();
      (function next() { var id = all.shift(); if (!id) { no(); return; } luna('luna://com.webos.applicationManager/launch', { id: id }, function (r) { if (!r || r.returnValue === false) next(); }); })();
    } else location.href = app.url;
  }
  var bridges = [];
  function luna(uri, args, done) {
    var b, over = false;
    try { b = new window.PalmServiceBridge(); } catch (e) { done(null); return; }
    bridges.push(b); // (a call is lost if nothing holds on to its bridge)
    b.onservicecallback = function (m) { if (over) return; over = true; bridges.splice(bridges.indexOf(b), 1); var r = null; try { r = JSON.parse(m); } catch (e) { r = null; } done(r); };
    b.call(uri, JSON.stringify(args));
  }
  /** Back from an app: Home is simply there again. */
  function returned() {
    if (mode !== 'leaving') return;
    mode = 'home';
    put(bottom, { o: 1, y: 0 });
    go(opener, { o: 0 }, 260, DEC, 0, function () { opener.innerHTML = ''; opener.className = 'none'; opener.style.cssText = ''; put(opener, { o: 0 }); });
  }

  // --- menus --------------------------------------------------------------------------------------------------------------------

  var menu = null, area = 'dock', lastPill = pillR, mode = 'start';
  function focus(a) {
    area = a;
    if (a === 'left' || a === 'right') lastPill = a === 'left' ? pillL : pillR;
    pillL.className = 'glass pill move' + (a === 'left' ? ' on' : ''); pillR.className = 'glass pill move' + (a === 'right' ? ' on' : '');
  }
  /** The clock makes way for a menu: it sinks behind the mountains and rises again after. Under a pill the date steps aside too. */
  function makeWay(yes, side) {
    if (yes) go(digits, { y: 366 }, 620, IO); else go(digits, { y: 0 }, 950, IO, 80);
    if (yes && side) go(date, { o: 0, y: 14 }, 300, IO); else go(date, { o: 1, y: 0 }, 480, IO, yes ? 0 : 170);
  }
  /** [side] -1: under the left pill, 1: under the right one, 0: over the dock. [g]: its glass, and so its place. */
  function openPanel(side, g, cls, quick) {
    var p = el(menus, 'glass panel ' + (cls || '')), m = { box: p, side: side, glass: null };
    rect(p, g.x, g.y, g.w, g.h);
    p.style.pointerEvents = 'auto';
    if (menu) { closeNow(true); quick = true; }
    menu = m; mode = 'menu';
    m.glass = new Glass(p, function () { return JSON.parse(JSON.stringify(g)); });
    m.glass.refresh(200);
    p.style.webkitTransformOrigin = p.style.transformOrigin = side < 0 ? pillWidth() / 2 + 'px 0' : side > 0 ? g.w - pillWidth() / 2 + 'px 0' : '50% 100%';
    put(p, { s: 0.9, y: side ? -24 : 20, o: 0 });
    go(p, { s: 1, y: 0, o: 1 }, 340, EMPH);
    makeWay(true, side);
    return m;
  }
  function closeNow(another) { var m = menu; if (!m) return; menu = null; m.glass.forget(); gone(m.box); weather.open = null; if (!another) { mode = 'home'; makeWay(false, m.side); } }
  function closeMenu(then) {
    var m = menu;
    if (!m || m.closing) return;
    m.closing = true;
    makeWay(false, m.side);
    go(m.box, { s: 0.95, y: m.side ? -16 : 12, o: 0 }, 190, ACC, 0, function () { if (menu === m) { menu = null; mode = 'home'; } m.glass.forget(); gone(m.box); weather.open = null; if (then) then(); });
  }

  /** A menu of rows. [rows] is read again after a row that keeps it open, so what it says stays true. */
  function showRows(title, side, g, rows, up) {
    var m = openPanel(side, g), box, list, all = [], first = true;
    el(m.box, 'title').textContent = title;
    box = el(m.box, 'rows'); list = el(box, 'list');
    m.sel = -1;
    m.fill = function () {
      var r = rows(), i;
      list.innerHTML = ''; all = [];
      r.forEach(function (one) {
        var e = el(list, one.head ? 'head' : one.say ? 'say' : one.field ? '' : 'row' + (one.tick || one.icon ? ' tick' : ''));
        if (one.field) { e.className = ''; var f = el(e, 'field', 'input'); f.type = 'text'; f.placeholder = one.field; f.value = one.value || ''; f.maxLength = 40; f.setAttribute('autocomplete', 'off'); f.spellcheck = false; m.input = f; f.done = function () { f.blur(); one.run(f.value); }; return; }
        e.textContent = one.head || one.say || one.t;
        if (one.head || one.say) return;
        if (one.tick || one.icon) { var i = el(e, '', 'img'); i.src = ICONS[one.icon || 'check']; }
        var n = all.length;
        all.push({ e: e, one: one });
        e.addEventListener('mousemove', function () { if (m.sel !== n && moved) m.pick(n, true); });
        e.addEventListener('click', function () { m.pick(n, true); m.ok(); });
      });
      i = clamp(m.sel, 0, all.length - 1);
      m.sel = -1;
      if (all.length) m.pick(i, first);
      first = false;
    };
    m.pick = function (n, still) {
      if (n < 0 || n >= all.length || n === m.sel) return;
      if (all[m.sel]) all[m.sel].e.className = all[m.sel].e.className.replace(' on', '');
      m.sel = n;
      var e = all[n].e, y0 = e.offsetTop, h = box.clientHeight, most = Math.max(0, list.offsetHeight - h), y = m.y || 0;
      e.className += ' on';
      if (n === 0) y = 0; else if (y0 - 57 < y) y = y0 - 57; else if (y0 + 72 + 44 > y + h) y = y0 + 72 + 44 - h;
      m.y = clamp(y, 0, most);
      if (OLD) for (var i = 0; i < list.children.length; i++) { // there, a row that would be cut off stays away instead
        var c = list.children[i], t = c.offsetTop - m.y, b = t + c.offsetHeight;
        c.style.visibility = (t < -1 && b > 1) || (b > h + 1 && t < h - 1) ? 'hidden' : 'visible';
      } else box.className = 'rows' + (m.y > 0 ? ' up' : '') + (m.y < most ? ' more' : '');
      list.style.webkitTransform = list.style.transform = 'translate3d(0,' + -m.y + 'px,0)';
      if (!still) sound('tick');
    };
    m.ok = function () {
      var a = all[m.sel];
      if (!a) return;
      sound('select');
      if (a.one.stay) { a.one.run(); if (menu === m) m.fill(); } else if (a.one.page) a.one.run(); else closeMenu(a.one.run);
    };
    m.key = function (k) { if (k === 'up') m.pick(m.sel - 1); else if (k === 'down') m.pick(m.sel + 1); else if (k === 'ok') m.ok(); };
    m.back = function () { sound('back'); if (up) up(); else closeMenu(); };
    m.fill();
    if (m.input) setTimeout(function () { m.input.focus(); m.input.select(); }, 60);
    return m;
  }
  function settingsPlace() { return menuGlass(W - view.l - 800, view.t + 156, 704, 540); }

  function settings() {
    sound('menu');
    showRows('TV OS', 1, settingsPlace(), function () {
      var r = [], full = D.fullscreenElement || D.webkitFullscreenElement;
      if (Ear) r.push({ t: 'Voice control', icon: 'mic', run: function () { setTimeout(voice, 60); } });
      r.push({ head: 'Look' });
      ['lake', 'photo', 'own'].forEach(function (l) { if (l !== 'own' || S.own) r.push({ t: { lake: 'The lake', photo: 'The photo', own: 'Your own photo' }[l], tick: S.look === l, stay: true, run: function () { look(l); } }); });
      if (!TV) r.push({ t: S.own ? 'Choose another photo\u2026' : 'Use your own photo\u2026', stay: true, run: pickPhoto });
      r.push({ head: 'TV OS' });
      if (!TV && (D.documentElement.requestFullscreen || D.documentElement.webkitRequestFullscreen)) r.push({ t: full ? 'Leave full screen' : 'Full screen', run: fullScreen });
      r.push({ t: 'Screensaver', run: function () { setTimeout(enterAmbient, 150); } });
      r.push({ t: 'Edit apps', page: true, run: editApps });
      r.push({ t: 'Sounds: ' + (S.sounds ? 'on' : 'off'), stay: true, run: function () { keep('sounds', !S.sounds); } });
      r.push({ t: 'Clock: ' + (S.h24 ? '24 hours' : '12 hours'), stay: true, run: function () { keep('h24', !S.h24); tellTime(600); } });
      r.push({ t: 'Effects: ' + (S.reduced ? 'reduced' : 'full'), run: function () { keep('reduced', !S.reduced); location.reload(); } });
      r.push({ t: 'Your name' + (S.name ? ': ' + S.name : ''), page: true, run: editName });
      r.push({ t: 'Color of your circle', stay: true, run: function () { keep('colour', (S.colour + 1) % COLOURS.length); pillsNow(); } });
      r.push({ head: 'Weather' });
      r.push({ t: 'Weather: ' + (S.weather ? 'on' : 'off'), stay: true, run: function () { keep('weather', !S.weather); weather.show(); weather.refresh(); } });
      if (S.weather) {
        r.push({ t: 'Place: ' + (S.place && S.place.chosen ? S.place.name : 'automatic' + (S.place && S.place.name ? ' (' + S.place.name + ')' : '')), page: true, run: editPlace });
        r.push({ t: 'Temperature: ' + (S.f ? 'Fahrenheit' : 'Celsius'), stay: true, run: function () { keep('f', !S.f); weather.show(); } });
      }
      r.push({ head: TV ? 'TV' : 'This computer' }); r.push({ t: TV ? 'Leave TV OS' : 'Sleep', run: function () { setTimeout(goodbye, 60); } });
      return r;
    });
  }
  function editApps() {
    sound('menu');
    showRows('Apps on the dock', 1, settingsPlace(), function () {
      var on = d.apps.map(function (a) { return a.id; });
      return APPS.filter(fits).map(function (a) {
        var i = on.indexOf(a.id);
        return { t: a.name, tick: i >= 0, stay: true, run: function () { if (i < 0) on.push(a.id); else if (on.length > 1) on.splice(i, 1); keep('apps', on); setApps(true); } };
      });
    }, settings);
  }
  function editName() {
    sound('menu');
    showRows('Your name', 1, settingsPlace(), function () {
      return [{ say: 'For the greeting. It stays on this device and is never sent anywhere.' }, { field: 'Your name', value: S.name, run: function (v) { keep('name', v.replace(/^\s+|\s+$/g, '')); pillsNow(); sound('select'); settings(); } }];
    }, settings);
  }
  function editPlace() {
    sound('menu');
    showRows('Weather place', 1, settingsPlace(), function () {
      return [{ say: 'City or ZIP code. Leave empty for automatic.' }, { field: 'e.g. Denver or 80202', value: S.place && S.place.chosen ? S.place.name : '', run: function (v) {
        sound('select'); settings();
        weather.choose(v, function (n) { say(n === null ? 'Couldn\u2019t find that place' : n ? 'Weather for ' + n : 'Weather place: automatic'); if (menu && menu.fill) menu.fill(); });
      } }];
    }, settings);
  }
  function look(l) { if (l === S.look && scene.key === sceneKey()) return; keep('look', l); shown.key = ''; clockBox.style.visibility = l === 'lake' && shown.pic ? 'visible' : 'hidden'; pillsNow(); setScene(700); }
  function fullScreen() {
    var e = D.documentElement, p;
    if (D.fullscreenElement || D.webkitFullscreenElement) p = (D.exitFullscreen || D.webkitExitFullscreen).call(D); else p = (e.requestFullscreen || e.webkitRequestFullscreen).call(e);
    if (p && p['catch']) p['catch'](function () { say('Press F11 for full screen'); });
  }
  function leave() { try { if (SAMSUNG) window.tizen.application.getCurrentApplication().exit(); else window.close(); } catch (e) { say('Press the Home button to leave'); } }

  /** A photo of your own, from this computer: made to fit and kept in this browser. */
  function pickPhoto() {
    var f = el(null, '', 'input');
    f.type = 'file'; f.accept = 'image/*';
    f.onchange = function () {
      var u = f.files && f.files[0] && URL.createObjectURL(f.files[0]);
      if (!u) return;
      var i = image(u, function () {
        var c = canvas(W, H), k = Math.max(W / i.width, H / i.height);
        c.getContext('2d').drawImage(i, (W - i.width * k) / 2, (H - i.height * k) / 2, i.width * k, i.height * k);
        URL.revokeObjectURL(u);
        known.own = false; if (scene && scene.key === 'own') scene.key = '';
        if (!keep('own', c.toDataURL('image/jpeg', 0.84))) say('Too big to keep: it shows until this page is closed');
        S.look = ''; look('own');
        if (menu && menu.fill) menu.fill();
      });
      i.onerror = function () { say('That picture can\u2019t be read'); };
    };
    f.click();
  }

  // holding OK on an app
  function optionsPlace() { return menuGlass(960 - 180, 638 - view.t - 312, 360, 312); }
  function options() {
    var app = chosen();
    if (!app || mode !== 'home') return;
    sound('menu');
    showRows(app.name, 0, optionsPlace(), function () {
      var r = [];
      if (d.apps.length > 1) r.push({ t: 'Move', run: function () { startMove(app); } });
      if (d.apps.length > 1) r.push({ t: 'Remove', run: function () { keep('apps', d.apps.filter(function (a) { return a !== app; }).map(function (a) { return a.id; })); setApps(); } });
      r.push({ t: 'Edit apps', run: editApps });
      return r;
    });
  }

  /** Moving an app: it floats over the middle and the row glides past under it. OK or Back puts it down. */
  var floating = null;
  function startMove(app) {
    mode = 'move';
    floating = tile(row); floating.app = app; fill(floating); floating.b.style.visibility = 'hidden';
    put(floating.e, { s: 1.38 }); go(floating.e, { s: 1.44, y: -6 }, 200, EMPH);
    d.hidden = d.to; posNow.at = d.to; lay(160);
    hint.textContent = 'Moving ' + app.name + ' \u00b7 Left or Right, then OK';
    go(date, { o: 0, y: 0 }, 220, IO); go(hint, { o: 1 }, 260, IO, 60);
  }
  function carry(n) {
    var len = d.apps.length, i = mod(d.to, len), j = mod(d.to + n, len), a = d.apps[i];
    d.apps[i] = d.apps[j]; d.apps[j] = a;
    // (the tiles trade places with their apps, so nothing on screen changes until the row glides)
    d.slots.forEach(function (t) { if (t.p === d.to) t.q = d.to + n; else if (t.p === d.to + n) t.q = d.to; });
    d.slots.forEach(function (t) { if (t.q !== undefined) { t.p = t.q; t.q = undefined; } });
    keep('apps', d.apps.map(function (x) { return x.id; }));
    sound('tick');
    d.hidden += n; turn(n);
  }
  function putDown() {
    function land() { d.hidden = null; lay(0); gone(floating.e); floating = null; }
    if (!floating || floating.landing) return;
    floating.landing = true; sound('select');
    go(floating.e, { s: 1.38, y: 0 }, 180, EMPH, 0, function () { if (d.ms) d.landed = land; else land(); });
    go(hint, { o: 0 }, 200, IO); go(date, { o: 1 }, 260, IO, 60);
    setTimeout(function () { mode = 'home'; }, 260);
  }

  // --- the weather's page -------------------------------------------------------------------------------------------------------

  var WD = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
  function font(g, size, weight) { g.font = weight + ' ' + size + 'px "TV OS", Roboto, "Helvetica Neue", Arial, sans-serif'; }
  function pen(w, h, parent) {
    var c = canvas(Math.round(w * view.q), Math.round(h * view.q), parent), g = c.getContext('2d');
    c.style.width = w + 'px'; c.style.height = h + 'px';
    g.scale(view.q, view.q); g.textBaseline = 'alphabetic';
    g.text = function (s, x, y, size, weight, alpha, align) { font(g, size, weight); g.fillStyle = 'rgba(255,255,255,' + alpha + ')'; g.textAlign = align || 'left'; g.fillText(s, x, y); return g.measureText(s).width; };
    g.icon = function (n, cx, cy, size) { var i = icons[n]; if (i && i.width) g.drawImage(i, cx - size / 2, cy - size / 2, size, size); };
    g.spaced = function (s, x, y, size, weight, alpha, gap) { font(g, size, weight); g.textAlign = 'left'; g.fillStyle = 'rgba(255,255,255,' + alpha + ')'; for (var i = 0; i < s.length; i++) { g.fillText(s.charAt(i), x, y); x += g.measureText(s.charAt(i)).width + gap; } return x - gap; };
    g.c = c;
    return g;
  }
  function hourText(h) { return S.h24 ? two(h) : ((h + 11) % 12 + 1) + (h < 12 ? ' AM' : ' PM'); }
  function dayTime(m) { return m < 0 ? '\u2013' : S.h24 ? two(Math.floor(m / 60)) + ':' + two(m % 60) : ((Math.floor(m / 60) + 11) % 12 + 1) + ':' + two(m % 60) + (m < 720 ? ' AM' : ' PM'); }
  function track(g, x0, x1, y, h) { var r = h / 2; g.beginPath(); g.arc(x0 + r, y, r, Math.PI / 2, Math.PI * 1.5); g.arc(Math.max(x1 - r, x0 + r), y, r, -Math.PI / 2, Math.PI / 2); g.closePath(); g.fill(); }

  var ready = null, SEEN = 7, CW = 86;
  /** The weather's three pages as finished pictures, made as soon as new weather is in: opening them then costs nothing. */
  function sheets() {
    var n = weather.now, want = JSON.stringify([n && n.at, S.f, S.h24, view.q, S.place && S.place.name]), g, x, lo, hi, from, to, right, y, big, w = 664, h = 432, r;
    if (ready && ready.want === want) return ready;
    r = ready = { want: want, all: [], cols: [], strip: null, some: !!n, title: S.place && S.place.name ? S.place.name.split(',')[0] : 'Weather here', note: n ? 'Updated ' + dayTime(new Date(n.at).getHours() * 60 + new Date(n.at).getMinutes()) : '' };
    function page() { var e = el(null, 'sheet'); r.all.push(e); return pen(w, h, e); }
    function header(s, y) { g.spaced(s.toUpperCase(), 28, y, 21, 500, 0.6, 3.4); }
    if (!n) { g = page(); g.text('No weather right now', w / 2, h / 2 - 20, 30, 400, 0.9, 'center'); return r; }
    // now, and the hours to come
    g = page();
    g.icon(wxIcon(n.code, n.day), 78, 84, 100);
    big = g.text(temp(n.t), 148, 118, 96, 300, 1); x = 148 + big + 32;
    g.text(wxWords(n.code, n.day), x, 56, 33, 500, 1); g.text('Feels like ' + temp(n.feels), x, 92, 26, 400, 0.78);
    if (n.days[0]) g.text('High ' + temp(n.days[0].hi) + '  \u00b7  Low ' + temp(n.days[0].lo), x, 126, 26, 400, 0.78);
    header('Next hours', 198);
    r.strip = rect(el(r.all[0], 'move'), (w - CW * SEEN) / 2, 220);
    n.hours.forEach(function (o, i) {
      var c = pen(CW, 192, rect(el(r.strip, 'move'), i * CW, 0, CW, 192));
      c.text(i ? hourText(o.h) : 'Now', CW / 2, 32, 23, 500, 0.72, 'center'); c.icon(wxIcon(o.code, o.day), CW / 2, 78, 50); c.text(temp(o.t), CW / 2 + 4, 146, 30, 500, 1, 'center');
      if (o.rain >= 10) c.text(Math.round(o.rain) + '%', CW / 2, 182, 22, 400, 0.72, 'center');
      r.cols.push(c.c.parentNode);
    });
    // the week
    g = page(); header('This week', 28);
    lo = Math.min.apply(null, n.days.map(function (o) { return isNaN(o.lo) ? 99 : o.lo; })); hi = Math.max.apply(null, n.days.map(function (o) { return isNaN(o.hi) ? -99 : o.hi; })); if (hi - lo < 1) hi = lo + 1;
    right = 620; from = 344; to = right - 88;
    n.days.forEach(function (o, i) {
      var a, b, f, t;
      y = 78 + i * 53;
      g.text(i ? WD[o.wd] : 'Today', 28, y + 10, 29, 500, 1); g.icon(wxIcon(o.code, true), 168, y, 42);
      if (o.rain >= 10) g.text(Math.round(o.rain) + '%', 208, y + 9, 23, 400, 0.72);
      g.text(temp(o.lo), from - 24, y + 10, 29, 400, 0.72, 'right'); g.text(temp(o.hi), right, y + 10, 29, 500, 1, 'right');
      g.fillStyle = 'rgba(255,255,255,.16)'; track(g, from, to, y, 8);
      if (isNaN(o.lo) || isNaN(o.hi)) return;
      a = from + (to - from) * (o.lo - lo) / (hi - lo); b = Math.max(from + (to - from) * (o.hi - lo) / (hi - lo), a + 8);
      f = g.createLinearGradient(a, 0, b, 0); f.addColorStop(0, 'rgba(255,255,255,.45)'); f.addColorStop(1, 'rgba(255,255,255,.92)'); g.fillStyle = f; track(g, a, b, y, 8);
      if (!i) { t = from + (to - from) * clamp((n.t - lo) / (hi - lo), 0, 1); g.fillStyle = 'rgba(34,36,44,.9)'; g.beginPath(); g.arc(t, y, 10, 0, 7); g.fill(); g.fillStyle = '#fff'; g.beginPath(); g.arc(t, y, 6.8, 0, 7); g.fill(); }
    });
    // the details
    g = page(); header('Details', 28);
    var t0 = n.days[0] || {}, k = S.f ? 0.621371 : 1, u = S.f ? ' mph' : ' km/h', num = function (v, unit) { return v === null || v === undefined || isNaN(v) ? '\u2013' : Math.round(v) + unit; };
    [['Wind', num(n.wind * k, u) + (isNaN(n.from) ? '' : ' ' + ['N', 'NE', 'E', 'SE', 'S', 'SW', 'W', 'NW'][mod(Math.round(n.from / 45), 8)])], ['Gusts', num(n.gust * k, u)], ['Humidity', num(n.humidity, '%')], ['Dew point', temp(n.dew)], ['Chance of rain or snow', num(t0.rain, '%')],
      ['UV index', num(t0.uv, '') + (t0.uv >= 0 ? ' ' + (t0.uv < 2.5 ? 'Low' : t0.uv < 5.5 ? 'Moderate' : t0.uv < 7.5 ? 'High' : 'Very high') : '')], ['Sunrise', dayTime(t0.rise)], ['Sunset', dayTime(t0.set)],
      ['Visibility', num(n.sight / (S.f ? 1609.344 : 1000), S.f ? ' mi' : ' km')], ['Pressure', n.pressure ? (S.f ? (n.pressure * 0.02953).toFixed(2) + ' in' : num(n.pressure, ' hPa')) : '\u2013']].forEach(function (c, i) {
      var cx = 28 + (i % 2) * 304, cy = 62 + (i >> 1) * 73;
      g.text(c[0], cx, cy + 22, 23, 400, 0.7); g.text(c[1], cx, cy + 56, 31, 500, 1);
    });
    return r;
  }

  /** The weather pill's page: now and the coming hours, the week, the details. Up and Down turn between them, Left and Right run along the hours. */
  function weatherPanel() {
    sound('menu');
    var r = sheets(), m = openPanel(-1, menuGlass(view.l + 96, view.t + 156, 704, 540)), page = 0, run = 0, dots = [], title = el(m.box, 'title'), note = el(m.box, 'note'), i;
    title.style.right = '260px';
    function columns(ms) { r.cols.forEach(function (c, i) { var o = i >= run && i < run + SEEN ? 1 : 0; if (!ms) put(c, { o: o }); else if (at(c).o !== o) go(c, { o: o }, ms, EMPH); }); }
    function build() {
      if (r !== sheets()) { r.all.forEach(gone); r = ready; }
      title.textContent = r.title; note.textContent = r.note;
      r.all.forEach(function (e) { m.box.appendChild(e); });
      run = Math.min(run, Math.max(0, r.cols.length - SEEN));
      if (r.strip) { put(r.strip, { x: -run * CW }); columns(0); }
      dots.forEach(function (e) { e.style.display = r.some ? '' : 'none'; });
      place(0);
    }
    function place(ms, was) {
      r.all.forEach(function (s, i) {
        var o = i === page ? 1 : 0;
        if (!ms) { put(s, { y: (i - page) * 92, o: o }); return; }
        go(s, { y: (i - page) * 92, o: o }, ms, EMPH);
        if (i === page || i === was) trans(s, 'transform ' + ms + 'ms ' + EMPH + ',opacity ' + (o ? '320ms ' + DEC + ' 50ms' : '130ms linear'));
      });
      dots.forEach(function (e, i) { go(e, { o: i === page ? 0.9 : 0.28 }, ms, EMPH); });
    }
    m.key = function (k) {
      var was = page, to;
      if (!r.some) return;
      if (k === 'down' || k === 'up') { page = clamp(page + (k === 'down' ? 1 : -1), 0, 2); if (page !== was) { sound('tick'); place(S.reduced ? 0 : 420, was); } return; }
      if ((k === 'left' || k === 'right') && page === 0) { to = clamp(run + (k === 'right' ? 4 : -4), 0, Math.max(0, r.cols.length - SEEN)); if (to !== run) { run = to; sound('tick'); go(r.strip, { x: -run * CW }, 520, EMPH); columns(520); } }
    };
    m.back = function () { sound('back'); closeMenu(); };
    m.box.addEventListener('click', function () { page = page === 2 ? -1 : page; m.key('down'); });
    for (i = 0; i < 3; i++) dots.push(el(m.box, 'dot')), dots[i].style.top = 300 + (i - 1) * 20 + 'px';
    build(); weather.open = build; weather.refresh();
  }

  // --- the first start ----------------------------------------------------------------------------------------------------------

  function welcome() {
    var g = menuGlass(440, 180, 1040, 700), m, step = 0, sel, stageBox, title, body, dots, buttons, names;
    g.corner = 60;
    m = openPanel(0, g, 'card'); m.card = true;
    m.box.style.borderRadius = '60px'; m.box.style.webkitTransformOrigin = m.box.style.transformOrigin = '50% 50%';
    go(date, { o: 0 }, 300, IO);
    dots = el(m.box, 'dots'); stageBox = el(m.box, 'stage'); title = el(m.box, 'title'); body = el(m.box, 'words'); buttons = el(m.box, 'buttons');
    function end() { keep('seen', true); sound('select'); closeMenu(function () { go(date, { o: 1 }, 480, IO); }); }
    function fillStep() {
      var i, looks;
      dots.innerHTML = stageBox.innerHTML = buttons.innerHTML = ''; stageBox.className = 'stage' + (step === 2 ? ' keys' : ''); m.input = null;
      for (i = 0; i < 3; i++) el(dots, i === step ? 'now' : '', 'i');
      title.textContent = ['Welcome. Pick a look', 'What should we call you?', 'Left and right turn the dial'][step];
      body.textContent = [S.look === 'lake' ? 'The lake: its light follows the time of day, and the clock stands behind the mountains.' : 'The photo: one picture that stays, with the time in the corner. You can use your own later.',
        'For the greeting. It stays on this device and is never sent anywhere. You can leave it empty.', 'The large app in the middle is selected: OK opens it, holding OK moves or removes it. Up reaches the weather on the left and TV OS settings on the right.'][step];
      if (step === 0) ['lake', 'photo'].forEach(function (l) { looks = el(stageBox, 'look' + (S.look === l ? ' on' : '')); looks.style.backgroundImage = 'url(' + PICTURES[l === 'lake' ? 'day' : 'photo'] + ')'; looks.addEventListener('click', function () { look(l); fillStep(); }); });
      if (step === 1) { m.input = el(stageBox, 'field', 'input'); m.input.type = 'text'; m.input.placeholder = 'Your name'; m.input.maxLength = 24; m.input.value = S.name; m.input.setAttribute('autocomplete', 'off'); m.input.done = function () { keep('name', m.input.value.replace(/^\s+|\s+$/g, '')); pillsNow(); m.input.blur(); next(); }; setTimeout(function () { if (m.input && !TV) m.input.focus(); }, 60); }
      if (step === 2) ['\u2039', 'OK', '\u203a'].forEach(function (t) { el(stageBox, '', 'b').textContent = t; });
      names = step === 0 ? ['Next', 'Skip'] : step === 1 ? ['Back', 'Next'] : ['Back', 'Start using TV OS'];
      names.forEach(function (t, i) { var b = el(buttons, 'button'); b.textContent = t; b.addEventListener('click', function () { sel = i; ok(); }); });
      sel = step === 0 ? 0 : 1; mark();
    }
    function mark() { for (var i = 0; i < buttons.children.length; i++) buttons.children[i].className = 'button' + (i === sel ? ' on' : ''); }
    function next() { sound('select'); if (step === 2) end(); else { step++; fillStep(); } }
    function ok() {
      if (names[sel] === 'Skip') { end(); return; }
      if (names[sel] === 'Back') { sound('back'); step--; fillStep(); return; }
      if (step === 1) m.input.done(); else next();
    }
    m.key = function (k) {
      if (k === 'ok') { ok(); return; }
      if (step === 0 && (k === 'left' || k === 'right') && !m.low) { var l = k === 'left' ? 'lake' : 'photo'; if (l !== S.look) { sound('tick'); look(l); fillStep(); } return; }
      if (step === 0 && (k === 'up' || k === 'down')) { m.low = k === 'down'; sound('tick'); return; }
      if (step === 1 && k === 'up') { m.input.focus(); return; }
      if (k === 'left' || k === 'right') { var s = clamp(sel + (k === 'left' ? -1 : 1), 0, names.length - 1); if (s !== sel) { sel = s; sound('tick'); mark(); } }
    };
    m.back = function () { if (step) { sound('back'); step--; fillStep(); } else end(); };
    fillStep();
  }

  // --- the voice controls -------------------------------------------------------------------------------------------------------

  // Only where the browser can listen (Chrome, Edge, Safari): it sends what you say to its maker to be written down, as any page's
  // voice search does, and only after you chose Voice control.
  var bar = null;
  function voice() {
    if (!Ear || bar || mode !== 'home') return;
    var e = bar = el(stage, 'bar move'), strip = el(e, 'glass'), waves = el(e, 'waves'), said = el(e, 'said'), ear = new Ear(), over = false, best = '', ruler = canvas(1, 1).getContext('2d');
    mode = 'voice'; sound('menu');
    strip.style.width = '1200px'; strip.style.height = '160px'; strip.style.top = '-36px';
    var behind = new Glass(strip, function () { return { x: 360, y: view.t + 10, w: 1200, h: 160, corner: 2, dim: 0.2 }; });
    behind.refresh(120);
    for (var i = 0; i < 4; i++) el(waves, 'w' + i, 'i');
    function words(t, quiet) {
      font(ruler, 34, 500);
      var w = Math.min(1100, Math.ceil(ruler.measureText(t).width) + 150);
      said.textContent = t; said.style.opacity = quiet ? 0.72 : 1;
      rect(e, 960 - w / 2, view.t + 46, w, 88); strip.style.left = 360 - (960 - w / 2) + 'px';
    }
    function end(t, then, ms) {
      if (over) return;
      over = true; e.className += ' done';
      if (t) words(t);
      setTimeout(function () { go(e, { y: -52, o: 0 }, 220, ACC, 0, function () { behind.forget(); gone(e); bar = null; if (mode === 'voice') mode = 'home'; if (then) then(); }); }, ms || 0);
    }
    bar.end = function () { try { ear.abort(); } catch (x) { /* already over */ } sound('back'); end(''); };
    words('Listening\u2026', true);
    put(e, { y: -52, s: 0.9, o: 0 }); go(e, { y: 0, s: 1, o: 1 }, 340, EMPH);
    ear.lang = lang; ear.interimResults = true;
    ear.onresult = function (v) { var r = v.results[v.results.length - 1]; best = r[0].transcript; words(best.charAt(0).toUpperCase() + best.slice(1)); if (r.isFinal) { ear.stop(); obey(best, end); } };
    ear.onerror = function (v) { end(v.error === 'not-allowed' ? 'Allow the microphone for this page first' : v.error === 'network' ? 'This browser can\u2019t listen right now' : 'I didn\u2019t catch that. Try again?', null, 2200); };
    ear.onend = function () { if (!best) end('I didn\u2019t catch that. Try again?', null, 1800); };
    try { ear.start(); } catch (x) { end('This browser can\u2019t listen right now', null, 2200); }
  }
  /** Do what was said. [end]: says something and closes. */
  function obey(said, end) {
    var s = ' ' + said.toLowerCase().replace(/[.,!?]/g, '') + ' ', n = weather.now, m, app, q;
    s = s.replace(/^ (hey|ok|okay|please|can you|could you) /, ' ').replace(/ (please|now) $/, ' ');
    var what = s.replace(/^ (open|launch|start|go to|play|put on|watch|show me|show) /, ' ').replace(/^ (the|my) /, ' ').replace(/ app $/, ' ').replace(/^ | $/g, ''), flat = function (t) { return t.toLowerCase().replace(/[^a-z0-9+]/g, '').replace('+', 'plus'); };
    function youtube(t) { end('Searching YouTube for \u201c' + t + '\u201d', function () { location.href = 'https://www.youtube.com/results?search_query=' + encodeURIComponent(t); }, 900); }
    if (/^ (cancel|never ?mind|nothing|stop|no) $/.test(s)) { end(''); return; }
    if ((m = s.match(/^ (?:search |find |play |watch |look for )?(?:youtube for )?(.+?) (?:on|in) (?:you ?tube) $/) || s.match(/^ (?:search )?you ?tube (?:for )?(.+) $/))) { youtube(m[1]); return; }
    app = APPS.filter(function (a) { return a.url && (flat(a.name) === flat(what) || flat(a.id) === flat(what) || flat(a.name).replace(/plus$|video$|max$/, '') === flat(what)); })[0];
    if (app) { end('Opening ' + app.name, function () { open(app); }, 500); return; }
    if (/weather|temperature|forecast|how (hot|cold|warm)/.test(s)) { end(n ? temp(n.t) + ' and ' + wxWords(n.code, n.day).toLowerCase() + (S.place && S.place.name ? ' in ' + S.place.name.split(',')[0] : '') : 'No weather right now', n ? function () { weatherPanel(); } : null, 1500); return; }
    if (/ rain| snow| umbrella/.test(s) && n && n.days[0]) { end(n.days[0].rain >= 10 ? Math.round(n.days[0].rain) + '% chance of rain or snow today' : 'No rain or snow expected today', null, 2600); return; }
    if (/ time /.test(s)) { end('It\u2019s ' + dayTime(new Date().getHours() * 60 + new Date().getMinutes()), null, 2400); return; }
    if (/ (date|day|today) /.test(s)) { end(dateText(), null, 2400); return; }
    if (/screen ?saver/.test(s)) { end('', enterAmbient); return; }
    if (/settings/.test(s)) { end('', settings); return; }
    if (/ lake /.test(s)) { end('The lake', function () { look('lake'); }, 500); return; }
    if (/ photo /.test(s)) { end('The photo', function () { look('photo'); }, 500); return; }
    if (/^ (help|what can i say) $/.test(s)) { end('Try \u201copen Netflix\u201d, \u201ccooking videos on YouTube\u201d or \u201cweather\u201d', null, 4200); return; }
    q = s.replace(/^ (search|search for|look up|find|play|watch|show me) /, '').replace(/^ | $/g, '');
    if (/^ (open|launch|start|go to) /.test(s)) end('I can\u2019t find an app called \u201c' + what + '\u201d', null, 2600); else youtube(q);
  }

  // --- everything comes in; the greeting ----------------------------------------------------------------------------------------

  function away() { put(digits, { y: 366 }); put(bottom, { y: 112, o: 0 }); put(pillL, { y: -44, o: 0 }); put(pillR, { y: -44, o: 0 }); }
  function arrive(k) {
    go(digits, { y: 0 }, 1350 * k, IO, 60 * k);
    go(bottom, { y: 0, o: 1 }, 950 * k, EMPH, 160 * k);
    go(pillL, { y: 0, o: 1 }, 800 * k, EMPH, 320 * k); go(pillR, { y: 0, o: 1 }, 800 * k, EMPH, 320 * k);
  }
  function greeting() { var h = new Date().getHours(); return (h > 3 && h < 12 ? 'GOOD MORNING' : h > 11 && h < 17 ? 'GOOD AFTERNOON' : h > 16 && h < 21 ? 'GOOD EVENING' : 'GOOD NIGHT') + (S.name ? ', ' + S.name.toUpperCase() : ''); }

  /** Words as a picture (so moving them is only moving a picture), their middle at (x, y) on the stage. */
  function wordPic(parent, x, y, w, h, write) {
    var g = pen(w, h, null), c = g.c;
    write(g); c.className = 'move'; c.style.position = 'absolute';
    rect(c, x - w / 2, y - h / 2); parent.appendChild(c);
    return c;
  }
  var greet = null, helloTimer = 0;
  function greetPic(text) {
    return wordPic(words, 960, 497, 1900, 200, function (g) {
      g.shadowColor = 'rgba(0,0,0,.6)'; g.shadowBlur = 20 * view.q;
      font(g, 70, 500);
      var w = 0, i, size = 70;
      for (i = 0; i < text.length; i++) w += g.measureText(text.charAt(i)).width + 12.6;
      if (w > 1700) { size *= 1700 / w; w = 1700; }
      g.spaced(text, 950 - (w - 12.6 * size / 70) / 2, 124, size, 500, 1, 12.6 * size / 70);
    });
  }
  function hello() {
    if (S.reduced) { put(black, { o: 0 }); away(); arrive(1); home(); return; }
    mode = 'hello';
    away(); gone(greet); greet = greetPic(greeting());
    put(greet, { s: 0.94, o: 0 });
    go(black, { o: 0 }, 900, DEC);
    go(greet, { s: 1, o: 1 }, 1200, DEC, 200);
    setTimeout(function () { sound('hello'); }, 300);
    helloTimer = setTimeout(function () { settle(1); }, 2700);
  }
  /**
   * The goodbye: the clock sinks behind the mountains, the rest slips away, and the screen goes to black. A TV then leaves TV OS; on
   * a computer it stays black until a key is pressed, and the greeting comes up again.
   */
  function goodbye() {
    if (mode !== 'home') return;
    mode = 'bye'; focus('dock'); sound('goodbye'); clearTimeout(idleTimer);
    go(digits, { y: 366 }, 950, IO); go(bottom, { y: 112, o: 0 }, 600, ACC); go(pillL, { y: -44, o: 0 }, 480, ACC); go(pillR, { y: -44, o: 0 }, 480, ACC);
    gone(greet); greet = greetPic('GOODBYE' + (S.name ? ', ' + S.name.toUpperCase() : ''));
    put(greet, { s: 0.95, o: 0 }); go(greet, { s: 1, o: 1 }, 1000, DEC, 380);
    setTimeout(function () { if (mode === 'bye' && greet) go(greet, { o: 0 }, 560, IO); }, 1940);
    go(black, { o: 1 }, 850, ACC, 1650, function () { gone(greet); greet = null; mode = 'off'; if (TV) leave(); });
  }
  /** Back during the goodbye: never mind. */
  function stay() { var g = greet; greet = null; if (g) go(g, { o: 0 }, 300, ACC, 0, function () { gone(g); }); go(black, { o: 0 }, 400, DEC); arrive(0.6); home(); }
  function settle(k) {
    var g = greet;
    clearTimeout(helloTimer);
    if (!g) return;
    greet = null;
    go(black, { o: 0 }, 450 * k, DEC);
    go(g, { y: -52, s: 1.02, o: 0 }, 650 * k, IO, 0, function () { gone(g); });
    arrive(k); home();
  }
  function home() { mode = 'home'; touched(); setTimeout(function () { if (mode === 'home') sheets(); }, 2200); if (!S.seen) setTimeout(function () { if (mode === 'home') welcome(); }, S.reduced ? 0 : 1500); }

  // --- the screensaver ----------------------------------------------------------------------------------------------------------

  var ambDate = null, ambMini = null, ambMiniY = null, ambWords = null, drifting = 0;
  function driftNow() { var a = (Date.now() % 360000) / 360000 * 2 * Math.PI; return S.reduced ? [0, 0] : [Math.round(Math.cos(a) * 56), Math.round(Math.sin(2 * a) * 24)]; }
  /**
   * The scenery goes behind frosted glass; the clock comes down out of the sky to the middle, whole, as the mountains in front of it
   * dissolve; the date comes up from over the dock and the weather in from its pill to stand under it.
   */
  function enterAmbient() {
    if (mode !== 'home') return;
    mode = 'ambient'; focus('dock'); put(opener, { o: 0 });
    var dr = driftNow(), lake = S.look === 'lake', n = S.weather ? weather.now : null, g, mw = 0, ww = 0, x0;
    [ambDate, ambMiniY, ambWords].forEach(gone);
    put(amb, { x: dr[0], y: dr[1], o: 1 });
    ambDate = wordPic(amb, 960, 711, 1500, 140, function (g) { g.shadowColor = 'rgba(0,0,0,.45)'; g.shadowBlur = 26 * view.q; g.text(date.textContent, 750, 99, 84, 300, 1, 'center'); });
    if (n) {
      g = pen(10, 10, null); font(g, 54, 500); mw = 90 + g.measureText(temp(n.t)).width; font(g, 54, 400); ww = g.measureText(wxWords(n.code, n.day)).width;
      x0 = 960 - (mw + 26 + ww) / 2;
      ambMiniY = el(amb, 'full none move');
      ambMini = wordPic(ambMiniY, x0 + mw / 2, 820, 400, 120, function (g) { var l = 200 - mw / 2; g.icon(wxIcon(n.code, n.day), l + 36, 60, 72); g.text(temp(n.t), l + 90, 79, 54, 500, 1); });
      ambWords = wordPic(amb, x0 + mw + 26 + ww / 2, 820, 900, 120, function (g) { g.text(wxWords(n.code, n.day), 450, 79, 54, 400, 0.9, 'center'); });
      put(ambWords, { o: 0 });
      ambMini.home = [view.l + 96 + pillWidth() / 2 - (x0 + mw / 2), view.t + 90 - 820];
      put(ambMiniY, { y: ambMini.home[1] - dr[1] }); put(ambMini, { x: ambMini.home[0] - dr[0], s: 1 / 1.8 });
      go(ambMiniY, { y: 0 }, 1050, IO); go(ambMini, { x: 0, s: 1 }, 1095, IO, 405);
      go(ambWords, { o: 1 }, 550, IO, 1350);
      pillL.querySelector('.in').style.visibility = 'hidden';
    } else ambMini = ambMiniY = ambWords = null;
    ambDate.homeY = 750 - view.t - 85 + 30 - 711;
    put(ambDate, { x: -dr[0], y: ambDate.homeY - dr[1], s: 48 / 84 });
    put(date, { o: 0 });
    go(ambDate, { x: 0, y: 0, s: 1 }, 1500, IO);
    go(veil, { o: 1 }, 1300, IO);
    if (lake) {
      put(ambDigits, { x: -dr[0], y: -dr[1] }); put(ambFree, { o: 0 }); put(digits, { o: 1 });
      go(digits, { x: dr[0], y: 98 + dr[1] }, 1500, IO, 0, function () { if (mode === 'ambient') put(digits, { o: 0 }); });
      go(ambDigits, { x: 0, y: 98 }, 1500, IO); go(ambFree, { o: 1 }, 560, 'cubic-bezier(.6,0,.6,1)', 80); go(ridge, { o: 0 }, 1300, IO);
    } else { own.text = ''; tellTime(0); go(ambOwn, { o: 1 }, 900, IO, 500); }
    go(bottom, { y: 112, o: 0 }, 650, ACC); go(pillL, { y: -44, o: 0 }, 550, ACC); go(pillR, { y: -44, o: 0 }, 550, ACC);
    clearInterval(drifting);
    setTimeout(function () { if (mode === 'ambient') drifting = setInterval(wander, 500); }, 2000);
  }
  /** At most one pixel at a time: too little to be seen moving, enough that nothing burns in. */
  function wander() { var a = at(amb), to = driftNow(); put(amb, { x: a.x + clamp(to[0] - a.x, -1, 1), y: a.y + clamp(to[1] - a.y, -1, 1) }); }
  function exitAmbient() {
    if (mode !== 'ambient') return;
    mode = 'home'; clearInterval(drifting);
    var a = at(amb), pic = ambDate, mini = ambMini, miniY = ambMiniY, w = ambWords;
    put(date, { o: 0, y: 0 });
    go(pic, { x: -a.x, y: pic.homeY - a.y, s: 48 / 84 }, 1200, EMPH, 0, function () { put(date, { o: 1 }); go(pic, { o: 0 }, 160, 'linear', 0, function () { gone(pic); }); });
    if (mini) {
      go(mini, { x: mini.home[0] - a.x, s: 1 / 1.8 }, 840, EMPH); go(w, { o: 0 }, 280, IO, 0, function () { gone(w); });
      go(miniY, { y: mini.home[1] - a.y }, 876, EMPH, 324, function () { pillL.querySelector('.in').style.visibility = ''; go(mini, { o: 0 }, 160, 'linear', 0, function () { gone(miniY); }); });
    }
    if (S.look === 'lake') {
      put(digits, { x: at(digits).x, o: 1 });
      go(digits, { x: 0, y: 0 }, 1200, EMPH); go(ambDigits, { x: -a.x, y: -a.y }, 1200, EMPH); go(ambFree, { o: 0 }, 700, 'cubic-bezier(.3,0,.3,1)', 120); go(ridge, { o: 1 }, 700, IO);
    }
    go(ambOwn, { o: 0 }, 350, IO); go(veil, { o: 0 }, 1000, EMPH);
    go(bottom, { y: 0, o: 1 }, 850, EMPH, 140); go(pillL, { y: 0, o: 1 }, 780, EMPH, 180); go(pillR, { y: 0, o: 1 }, 780, EMPH, 180);
    weather.refresh(); touched();
  }

  // --- keys, pointer and touch --------------------------------------------------------------------------------------------------

  var idleTimer = 0, sayTimer = 0, moved = false, stillTimer = 0;
  function touched() { clearTimeout(idleTimer); if (S.idle) idleTimer = setTimeout(function () { if (mode === 'home' && !D.hidden) enterAmbient(); else touched(); }, S.idle * 60e3); }
  function say(t) { toast.innerHTML = ''; el(toast, '', 'span').textContent = t; put(toast, { y: 12, o: 0 }); go(toast, { y: 0, o: 1 }, 260, DEC); clearTimeout(sayTimer); sayTimer = setTimeout(function () { go(toast, { o: 0 }, 260, ACC); }, 3200); }

  var KEYS = { 37: 'left', 38: 'up', 39: 'right', 40: 'down', 13: 'ok', 8: 'back', 27: 'back', 461: 'back', 10009: 'back', 166: 'back', 93: 'menu', 77: 'menu', 32: 'ok' }, held = 0, down = false, lastStep = 0;
  function press(k, again) {
    if (mode === 'start' || mode === 'leaving') return;
    if (mode === 'ambient') { if (!again) exitAmbient(); return; }
    if (mode === 'hello') { settle(0.35); return; }
    if (mode === 'bye') { if (k === 'back' && !again) stay(); return; }
    if (mode === 'off') { if (!again) hello(); return; }
    if (mode === 'voice') { if (!again && bar) bar.end(); return; }
    if (mode === 'move') {
      if (k === 'left' || k === 'right') { if (!floating.landing && (!again || now() - lastStep > 110)) { lastStep = now(); carry(k === 'left' ? -1 : 1); } } else if (!again && (k === 'ok' || k === 'back')) putDown();
      return;
    }
    if (menu) { if (k === 'back') { if (!again && !menu.closing) menu.back(); } else if (menu.key && !menu.closing && !(again && k === 'ok')) menu.key(k); return; }
    if (area === 'dock') {
      if (k === 'left' || k === 'right') { if (again && now() - lastStep < 110) return; lastStep = now(); sound('tick'); turn(k === 'left' ? -1 : 1); }
      else if (k === 'up') { sound('tick'); focus(lastPill === pillL && S.weather ? 'left' : 'right'); }
      else if (k === 'menu' && !again) options();
      else if (k === 'back' && !again && TV) { if (now() - lastBack < 3000) leave(); else { lastBack = now(); say('Press Back again to leave TV OS'); } }
      return;
    }
    if (k === 'left' && area === 'right' && S.weather) { sound('tick'); focus('left'); }
    else if (k === 'right' && area === 'left') { sound('tick'); focus('right'); }
    else if (k === 'down' || k === 'back') { sound('tick'); focus('dock'); }
    else if (k === 'ok' && !again) { if (area === 'left') weatherPanel(); else settings(); }
  }
  var lastBack = -9999, holdBack = 0;
  D.addEventListener('keydown', function (e) {
    var k = KEYS[e.keyCode], typing = D.activeElement && D.activeElement.className === 'field';
    touched(); moved = false; D.body.className = D.body.className.replace(' still', '') + ' still';
    if (typing) {
      if (e.keyCode === 13 || e.keyCode === 65376) { e.preventDefault(); if (!e.repeat) D.activeElement.done(); return; }
      if (e.keyCode === 27 || e.keyCode === 461 || e.keyCode === 10009 || e.keyCode === 65385) { e.preventDefault(); D.activeElement.blur(); if (menu) menu.back(); return; }
      if (e.keyCode === 40 && menu && menu.card) { e.preventDefault(); D.activeElement.blur(); }
      return;
    }
    if (!k || e.ctrlKey || e.altKey || e.metaKey) return;
    e.preventDefault();
    if (k === 'back' && mode === 'home' && area === 'dock' && !menu) { if (!e.repeat) { clearTimeout(holdBack); holdBack = setTimeout(goodbye, 700); press(k); } return; }
    if (k === 'ok' && mode === 'home' && area === 'dock' && !menu) {
      // opens when let go; held, the app's options
      if (!down && !e.repeat) { down = true; clearTimeout(held); held = setTimeout(function () { held = 0; if (down) options(); }, 500); }
      return;
    }
    press(k, e.repeat || (k === 'ok' && down));
  });
  D.addEventListener('keyup', function (e) {
    if (KEYS[e.keyCode] === 'back') clearTimeout(holdBack);
    if (KEYS[e.keyCode] !== 'ok' || !down) return;
    down = false;
    if (held) { clearTimeout(held); held = 0; if (mode === 'home' && area === 'dock') open(chosen()); }
  });

  D.addEventListener('mousemove', function (e) {
    if (e.movementX === 0 && e.movementY === 0) return;
    moved = true; touched(); D.body.className = D.body.className.replace(' still', '');
    clearTimeout(stillTimer); stillTimer = setTimeout(function () { D.body.className += ' still'; }, 3000);
  });
  function tileAt(x) { var best = null, i, t, r; for (i = 0; i < 9; i++) { t = d.slots[i]; r = t.e.getBoundingClientRect(); if (x >= r.left && x <= r.right && t.e.style.display !== 'none') best = t; } return best; }
  var grab = null, wheelAt = 0;
  function pointerDown(x) { if (mode === 'home' && !menu) { grab = { x: x, id: setTimeout(function () { if (!grab) return; var t = tileAt(grab.x); grab.held = true; if (t && t.p === d.to) options(); }, 550) }; } }
  function pointerMove(x) { if (!grab || grab.held) return; var by = (grab.x - x) / view.k; if (Math.abs(by) > 170) { clearTimeout(grab.id); grab.moved = true; grab.x = x; sound('tick'); turn(by > 0 ? 1 : -1); } else if (Math.abs(by) > 12) clearTimeout(grab.id); }
  function pointerUp(x) {
    var g = grab, t;
    grab = null;
    if (!g) return;
    clearTimeout(g.id);
    if (g.held || g.moved || mode !== 'home' || menu) return;
    focus('dock'); t = tileAt(x);
    if (t && t.p === d.to) open(chosen()); else if (t) { sound('tick'); turn(t.p - d.to); }
  }
  dock.addEventListener('mousedown', function (e) { if (!e.button) pointerDown(e.clientX); });
  D.addEventListener('mousemove', function (e) { pointerMove(e.clientX); });
  D.addEventListener('mouseup', function (e) { pointerUp(e.clientX); });
  dock.addEventListener('touchstart', function (e) { touched(); pointerDown(e.touches[0].clientX); e.preventDefault(); });
  dock.addEventListener('touchmove', function (e) { pointerMove(e.touches[0].clientX); e.preventDefault(); });
  dock.addEventListener('touchend', function (e) { pointerUp(e.changedTouches[0].clientX); e.preventDefault(); });
  D.addEventListener('contextmenu', function (e) { e.preventDefault(); if (mode === 'home' && area === 'dock' && !menu) options(); });
  D.addEventListener('wheel', function (e) { touched(); if (now() - wheelAt < 90) return; wheelAt = now(); var by = Math.abs(e.deltaX) > Math.abs(e.deltaY) ? e.deltaX : e.deltaY; if (!by) return; if (menu) { if (menu.key && !menu.card) menu.key(by > 0 ? 'down' : 'up'); } else if (mode === 'home') { focus('dock'); press(by > 0 ? 'right' : 'left'); } });
  pillL.addEventListener('click', function (e) { if (mode === 'home') { e.stopPropagation(); focus('left'); weatherPanel(); } });
  pillR.addEventListener('click', function (e) { if (mode === 'home') { e.stopPropagation(); focus('right'); settings(); } });
  D.addEventListener('mousedown', function (e) {
    if (mode === 'ambient') { exitAmbient(); e.preventDefault(); } else if (mode === 'hello') settle(0.35); else if (mode === 'off') hello(); else if (mode === 'move') putDown(); else if (mode === 'voice') bar.end();
    else if (menu && !menu.card && !menu.closing && !menu.box.contains(e.target)) { sound('back'); closeMenu(); }
  }, true);

  // --- coming and going --------------------------------------------------------------------------------------------------------

  D.addEventListener('visibilitychange', function () {
    if (D.hidden) return;
    returned(); touched(); setScene(700); tellTime(250); weather.refresh();
  });
  window.addEventListener('pageshow', function (e) { if (e.persisted) { returned(); touched(); } });
  var fitting = 0;
  window.addEventListener('resize', function () { fit(); lay(0); clearTimeout(fitting); fitting = setTimeout(function () { pieces.slice().forEach(function (p) { p.refresh(200); }); ahead(); }, 150); });

  if (S.reduced) D.body.className += ' reduced';
  if (SAMSUNG) {
    try { ['MediaPlayPause'].forEach(function (k) { window.tizen.tvinputdevice.registerKey(k); }); } catch (e) { /* only arrows, OK and Back, then */ }
    try { window.tizen.application.getAppsInfo(function (list) { installed = {}; list.forEach(function (a) { installed[a.id] = true; }); if (mode !== 'move') setApps(true); }, function () {}); } catch (e) { installed = null; }
  }
  fit();
  for (var i = 0; i < 9; i++) d.slots.push(tile(row));
  pillsNow(); setApps(); focus('dock'); away();
  clockBox.style.visibility = 'hidden';
  tellTime(0);
  var started = false;
  function begin() { if (started) return; started = true; hello(); }
  image(PICTURES.digits, function (a) { image(PICTURES.cover, function (b) {
    var p = pixels(a, 1872, 368), q = pixels(b, 1872, 368);
    glass({ kind: 'digits', sheet: p, cover: q }, function () { shown.key = ''; tellTime(0); });
  }); });
  // the letters are drawn into pictures too, so they are waited for
  if (D.fonts && D.fonts.load) ['300 48px "TV OS"', '400 30px "TV OS"', '500 30px "TV OS"'].forEach(function (f) { D.fonts.load(f).then(function () { d.apps.forEach(function (a) { if (!a.pic) { delete arts[a.id]; } }); d.slots.forEach(function (t) { t.app = null; }); ready = null; lay(0); }, function () {}); });
  setScene(0, function () { setTimeout(begin, 350); });
  setTimeout(begin, 4000);
  weather.refresh();
  setTimeout(minute, 60050 - Date.now() % 60000);
  setInterval(function () { if (!D.hidden && mode !== 'ambient') weather.refresh(); }, 5 * 60e3);
})();
