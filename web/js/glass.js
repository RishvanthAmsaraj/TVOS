/*
 * TV OS's liquid glass, worked out pixel by pixel: the same recipe as in the Android app (Glass.kt), so the two editions look alike.
 * The picture behind softly shows through; near an edge the glass curves and bends it inwards; a neutral grey tint, a sheen from the
 * top left and a thin rim that catches the light. Each piece is worked out once and is then only a picture, so nothing is blurred
 * while things move: that is what keeps small TVs smooth. No page and no network in here, so it also runs in a worker.
 * Old JavaScript on purpose: TVs from 2017 on read it as it is. Part of TV OS, GPL-3.0.
 */
function makeGlass() {
  'use strict';
  var TR = 34 / 255, TG = 36 / 255, TB = 44 / 255, TINT = 0.24, RICH = 1.35, BAND = 26, DEPTH = 34, LX = -0.55, LY = -0.83, REACH = 1.52866, SQ = 3.28;
  var c = new Float32Array(3);
  function clamp(v, a, b) { return v < a ? a : v > b ? b : v; }

  /* the colour of picture p ({w, h, d: RGBA}, covering a screen `screen` wide) at (x, y) */
  function sample(p, screen, x, y) {
    var k = p.w / screen, fx = clamp(x * k - 0.5, 0, p.w - 1.001), fy = clamp(y * k - 0.5, 0, p.h - 1.001), ix = fx | 0, iy = fy | 0, tx = fx - ix, ty = fy - iy;
    var o = (iy * p.w + ix) * 4, q = o + p.w * 4, d = p.d, k0 = (1 - tx) * (1 - ty) / 255, k1 = tx * (1 - ty) / 255, k2 = (1 - tx) * ty / 255, k3 = tx * ty / 255;
    c[0] = d[o] * k0 + d[o + 4] * k1 + d[q] * k2 + d[q + 4] * k3;
    c[1] = d[o + 1] * k0 + d[o + 5] * k1 + d[q + 1] * k2 + d[q + 5] * k3;
    c[2] = d[o + 2] * k0 + d[o + 6] * k1 + d[q + 2] * k2 + d[q + 6] * k3;
  }
  function tint(rich, bright, amount) {
    var l = 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2], keep = 1 - amount;
    c[0] = clamp((l + (c[0] - l) * rich) * bright, 0, 1) * keep + TR * amount;
    c[1] = clamp((l + (c[1] - l) * rich) * bright, 0, 1) * keep + TG * amount;
    c[2] = clamp((l + (c[2] - l) * rich) * bright, 0, 1) * keep + TB * amount;
  }
  function rim(d, at, width, base, gain, f, power, far) {
    var line = 1 - Math.abs(d - at) / width;
    return line <= 0 ? 0 : line * (base + gain * Math.pow(Math.abs(f), power) * (f > 0 ? 1 : far));
  }
  function smooth(a, b, x) { var t = clamp((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t); }
  function noise(v) { v ^= v << 13; v ^= v >>> 17; v ^= v << 5; return v; }
  function put(out, o, a, seed) {
    var n = (seed & 255) / 255; out[o] = c[0] * 255 + n | 0; out[o + 1] = c[1] * 255 + n | 0; out[o + 2] = c[2] * 255 + n | 0; out[o + 3] = a * 255 + 0.5 | 0;
  }
  function sheenAt(s) { return s < 0.42 ? 0.17 - (0.17 - 0.035) * (s / 0.42) : 0.035 + 0.04 * ((s - 0.42) / 0.58); }

  /**
   * A panel at (x, y), w by h, over picture `back`. A corner of half its height or more makes a capsule. dim darkens it for text. melt -1
   * or 1: a frosted end over the dock's apps, solid at the outer edge and gone meltW further in; only columns from..to are worked out.
   */
  function panel(back, screen, x, y, w, h, corner, dim, from, to, melt, meltW) {
    dim = dim || 0; from = from || 0; to = to === undefined ? w : to; melt = melt || 0;
    var u = screen / 1920, cw = to - from, out = new Uint8ClampedArray(cw * h * 4), hw = w / 2, hh = h / 2, capsule = corner * 2 >= Math.min(w, h);
    var r = capsule ? Math.min(hw, hh) : Math.min(corner * REACH, hw, hh), band = Math.min(BAND * u, Math.min(hw, hh) * 0.45), depth = DEPTH * u * (band / (BAND * u));
    var sheenLen = w * 0.34 + h * 0.94, keep = 1 - dim, inBand = (band | 0) + 1, inCorner = (r | 0) + 1, far = 40 * u;
    for (var j = 0; j < h; j++) {
      var yy = j + 0.5, dy = yy - hh, qy = Math.abs(dy) - hh + r, seed = Math.imul ? Math.imul(j + 1, 0x2545F491) : ((j + 1) * 0x2545F) | 1, o = j * cw * 4;
      var calm = yy > far && h - yy > far, side = Math.max(qy > 0 ? inCorner : inBand, far);
      for (var i = from; i < to; i++, o += 4) {
        var xx = i + 0.5, s = (xx * 0.34 + yy * 0.94) / sheenLen, white, a = 1;
        if (calm && xx > side && w - xx > side) {
          sample(back, screen, x + xx, y + yy); tint(RICH, 1, TINT); white = sheenAt(s);
        } else {
          var dx = xx - hw, qx = Math.abs(dx) - hw + r, d, nx = 0, ny = 0;
          if (qx > 0 && qy > 0) {
            var ax = qx / r, ay = qy / r, len;
            if (capsule) { len = Math.sqrt(ax * ax + ay * ay); d = r * (1 - len); if (len > 1e-4) { nx = ax / len; ny = ay / len; } }
            else {
              var px = Math.pow(ax, SQ - 1), py = Math.pow(ay, SQ - 1), sum = px * ax + py * ay, g = Math.sqrt(px * px + py * py);
              if (g > 1e-6) { len = Math.pow(sum, 1 / SQ); d = r * (1 - len) / (g * len / sum); nx = px / g; ny = py / g; } else d = r;
            }
            if (dx < 0) nx = -nx;
            if (dy < 0) ny = -ny;
          } else if (qx > qy) { d = r - qx; nx = dx < 0 ? -1 : 1; } else { d = r - qy; ny = dy < 0 ? -1 : 1; }
          if (d <= -0.5) continue;
          if (d < band) { var k = 1 - Math.max(d, 0) / band; k = k * k * depth; sample(back, screen, x + xx - nx * k, y + yy - ny * k); } else sample(back, screen, x + xx, y + yy);
          tint(RICH, 1, TINT);
          var e = d / u, shine = 0, f = nx * LX + ny * LY;
          if (e < 40) { if (e < 2.4) shine = rim(e, 1, 1.25, 0.20, 0.62, f, 2.2, 0.62); shine += Math.exp(-Math.max(e, 0) / 7) * (0.05 + 0.10 * Math.max(f, 0)); }
          white = 1 - (1 - sheenAt(s)) * (1 - Math.min(shine, 1)); a = Math.min(d + 0.5, 1);
        }
        for (var n = 0; n < 3; n++) { var v = c[n] * keep; c[n] = v + (1 - v) * white; }
        if (melt) a *= 0.98 * (1 - smooth(0, meltW, melt < 0 ? xx : w - xx));
        seed = noise(seed); put(out, o, a, seed);
      }
    }
    return { w: cw, h: h, d: out };
  }

  var STARTS = [0, 176, 352, 528, 704, 880, 1056, 1232, 1408, 1584, 1760, 1872], DIGIT_W = 167.88, COLON_W = 103.12, MARGIN = 40, PAD = 4;
  function clockWidth(text) { var w = 0; for (var i = 0; i < text.length; i++) w += text[i] === ':' ? COLON_W : DIGIT_W; return w; }

  /* The time in glass digits 360 pixels tall, centred on cx with their tops at `top`. sheet: the digits' surface (normals), cover: their shape. */
  function clock(back, screen, sheet, coverSheet, text, cx, top) {
    var tw = clockWidth(text), w = (tw + 0.999 | 0) + 2 * MARGIN, h = 360 + 2 * MARGIN, x0 = cx - w / 2, y0 = top - MARGIN, cover = new Float32Array(w * h), glyph = new Int32Array(w * h), pen = MARGIN + (w - 2 * MARGIN - tw) / 2, i, j, o;
    for (var t = 0; t < text.length; t++) {
      var g = text[t] === ':' ? 10 : +text[t], left = (pen + 0.5 | 0) - PAD, tp = MARGIN - PAD, sx = STARTS[g], sw = STARTS[g + 1] - sx;
      for (j = 0; j < Math.min(sheet.h, h - tp); j++) for (i = 0; i < Math.min(sw, w - left); i++) {
        var q = (j * sheet.w + sx + i) * 4, al = coverSheet.d[q] / 255; o = (tp + j) * w + left + i;
        if (al > cover[o]) { cover[o] = al; glyph[o] = sheet.d[q] << 16 | sheet.d[q + 1] << 8 | sheet.d[q + 2]; }
      }
      pen += text[t] === ':' ? COLON_W : DIGIT_W;
    }
    var shadow = new Float32Array(w * h); shadow.set(cover.subarray(0, (h - 7) * w), 7 * w); shadow = box3(shadow, w, h, 12);
    var out = new Uint8ClampedArray(w * h * 4), sheenLen = (w - 2 * MARGIN) * 0.34 + (h - 2 * MARGIN) * 0.94;
    for (j = 0; j < h; j++) {
      var seed = Math.imul ? Math.imul(j + 1, 0x2545F491) : ((j + 1) * 0x2545F) | 1;
      for (i = 0; i < w; i++) {
        o = j * w + i; var a = cover[o], sh = shadow[o] * 0.30;
        if (a <= 0.002) { out[o * 4 + 3] = sh < 0.002 ? 0 : sh * 255 + 0.5; continue; }
        var p = glyph[o], nx = ((p >> 16 & 255) - 128) / 127, ny = ((p >> 8 & 255) - 128) / 127, d = (p & 255) / 8, k = Math.pow(clamp(1 - d / 20, 0, 1), 1.6) * 30;
        sample(back, screen, x0 + i + 0.5 - nx * k, y0 + j + 0.5 - ny * k); tint(1.3, 1.16, 0);
        var f = nx * LX + ny * LY, s = ((i - MARGIN) * 0.34 + (j - MARGIN) * 0.94) / sheenLen;
        var sheen = s < 0.5 ? 0.42 - 0.32 * Math.max(s, 0) / 0.5 : s < 0.75 ? 0.10 - 0.02 * (s - 0.5) / 0.25 : 0.08 + 0.12 * Math.min((s - 0.75) / 0.25, 1);
        var shine = Math.min(1, rim(d, 1.2, 1.5, 0.28, 0.66, f, 1.8, 0.75) + Math.exp(-d / 4) * (0.06 + 0.16 * Math.max(f, 0)));
        var white = 1 - 0.80 * (1 - sheen) * (1 - shine), z = (d - 5) / 3, shade = 1 - 0.16 * Math.exp(-z * z) * Math.max(-f, 0), all = a + sh * (1 - a);
        for (var n = 0; n < 3; n++) c[n] = (c[n] + (1 - c[n]) * white) * shade * a / all;
        seed = noise(seed); put(out, o * 4, all, seed);
      }
    }
    return { w: w, h: h, d: out, margin: MARGIN };
  }

  function box3(a, w, h, r) {
    var b = new Float32Array(w * h), k = 1 / (2 * r + 1), x, y, i, o, sum;
    for (var n = 0; n < 3; n++) {
      for (y = 0; y < h; y++) {
        o = y * w; sum = a[o] * (r + 1); for (i = 1; i <= r; i++) sum += a[o + Math.min(i, w - 1)];
        for (x = 0; x < w; x++) { b[o + x] = sum * k; sum += a[o + Math.min(x + r + 1, w - 1)] - a[o + Math.max(x - r, 0)]; }
      }
      var col = new Float32Array(w); for (x = 0; x < w; x++) col[x] = b[x] * (r + 1);
      for (i = 1; i <= r; i++) { o = Math.min(i, h - 1) * w; for (x = 0; x < w; x++) col[x] += b[o + x]; }
      for (y = 0; y < h; y++) {
        o = y * w; var add = Math.min(y + r + 1, h - 1) * w, sub = Math.max(y - r, 0) * w;
        for (x = 0; x < w; x++) { a[o + x] = col[x] * k; col[x] += b[add + x] - b[sub + x]; }
      }
    }
    return a;
  }
  /* close to a gaussian blur of about 1.1 times the radius */
  function blur(p, r) {
    var n = p.w * p.h, out = new Uint8ClampedArray(n * 4), a = new Float32Array(n), i;
    for (var ch = 0; ch < 3; ch++) { for (i = 0; i < n; i++) a[i] = p.d[i * 4 + ch]; a = box3(a, p.w, p.h, r); for (i = 0; i < n; i++) out[i * 4 + ch] = a[i] + 0.5; }
    for (i = 3; i < n * 4; i += 4) out[i] = 255;
    return { w: p.w, h: p.h, d: out };
  }
  function shrink(p, by) {
    var w = p.w / by | 0, h = p.h / by | 0, out = new Uint8ClampedArray(w * h * 4), n = by * by;
    for (var y = 0; y < h; y++) for (var x = 0; x < w; x++) {
      var r = 0, g = 0, b = 0; for (var j = 0; j < by; j++) for (var i = 0; i < by; i++) { var q = ((y * by + j) * p.w + x * by + i) * 4; r += p.d[q]; g += p.d[q + 1]; b += p.d[q + 2]; }
      var o = (y * w + x) * 4; out[o] = r / n + 0.5; out[o + 1] = g / n + 0.5; out[o + 2] = b / n + 0.5; out[o + 3] = 255;
    }
    return { w: w, h: h, d: out };
  }
  /* the screensaver's veil: the whole picture behind frosted glass, a touch lighter through the middle */
  function veil(back, w, h) {
    var out = new Uint8ClampedArray(w * h * 4);
    for (var j = 0; j < h; j++) {
      var seed = Math.imul ? Math.imul(j + 1, 0x2545F491) : ((j + 1) * 0x2545F) | 1, v = (j + 0.5) / h;
      for (var i = 0; i < w; i++) {
        var u = (i + 0.5) / w; sample(back, w, i + 0.5, j + 0.5); tint(1.2, 1, TINT);
        var keep = 0.62 - 0.24 * ((u - 0.5) * (u - 0.5) + (v - 0.48) * (v - 0.48)); for (var n = 0; n < 3; n++) c[n] = c[n] * keep + 0.02;
        seed = noise(seed); put(out, (j * w + i) * 4, 1, seed);
      }
    }
    return { w: w, h: h, d: out };
  }
  return { panel: panel, clock: clock, blur: blur, shrink: shrink, veil: veil };
}

/* Answers what TV OS asks of the glass, one message at a time: in a worker where there is one, else on the page itself. */
function glassServer() {
  'use strict';
  var g = makeGlass(), backs = {}, digits = null;
  return function (m) {
    if (m.kind === 'back') { var p = { w: m.w, h: m.h, d: m.d }; backs[m.key] = { clear: g.blur(p, 3), frost: g.blur(g.shrink(p, 4), 2) }; return { ok: 1 }; }
    if (m.kind === 'digits') { digits = m; return { ok: 1 }; }
    var b = backs[m.key];
    if (!b) return null;
    if (m.kind === 'panel') return g.panel(b[m.of], 1920, m.x, m.y, m.w, m.h, m.corner, m.dim, m.from, m.to, m.melt, m.meltW);
    if (m.kind === 'clock') return digits && g.clock(b[m.of], 1920, digits.sheet, digits.cover, m.text, m.cx, m.top);
    if (m.kind === 'veil') return g.veil(b.frost, m.w, m.h);
    return null;
  };
}
