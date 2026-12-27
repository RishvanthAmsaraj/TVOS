"""The lake scene from Couch TV (made for that project from text by an image model, free to use), relit for four times
of day. The picture is taken apart into sky, clouds, the sky's reflection in the lake, the far mountain and the near
scenery; each is lit for its time and put back together. Usage: relight.py <backgrounds dir> <out dir> <scale 1|2>"""
import sys
import numpy as np
from PIL import Image, ImageDraw
from scipy.ndimage import gaussian_filter as gf, minimum_filter, maximum_filter, label, binary_dilation, binary_opening

import os; sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from mist import lake_mist

src, out, K = sys.argv[1], sys.argv[2], int(sys.argv[3])
WANT = sys.argv[4].split(',') if len(sys.argv) > 4 else ['dawn', 'day', 'dusk', 'night']
W, H = 1920 * K, 1080 * K
SHIFT = 56 * K          # the scenery sits this much lower: room for the clock above the peak
rng = np.random.default_rng(7)

def ss(a, b, x): t = np.clip((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t)
def luma(c): return c @ np.array([0.2126, 0.7152, 0.0722], np.float32)
def rgb(*c): return np.array(c, np.float32) / 255
def mix(a, b, t): return a + (b - a) * t
def ramp(t, stops):
    xs = [s[0] for s in stops]; cs = np.array([s[1] for s in stops], np.float32) / 255
    return np.stack([np.interp(t, xs, cs[:, k]) for k in range(3)], -1).astype(np.float32)

# --- the picture and its cut-out (the 4K copies: cleaner shadows, also when made small), moved down by SHIFT
def load(name, mode):
    i = Image.open(f'{src}/{name}').convert(mode)
    if i.size != (W, H): i = i.resize((W, H), Image.LANCZOS)
    return np.asarray(i).astype(np.float32) / 255
I = load('scene-night@2x.jpg', 'RGB')
A = load('scene-night-fg@2x.webp', 'RGBA')[..., 3]
top = I[:4 * K].mean(0)
grow = np.linspace(1, 0, SHIFT)[:, None, None]
slope = (I[:6 * K].mean(0) - I[60 * K:66 * K].mean(0)) / (60 * K)
pad = gf(top[None] + slope[None] * (SHIFT * grow) * 0.6, (0, 40 * K, 0))
pad = np.repeat(pad, 1, 0) if pad.shape[0] == SHIFT else np.repeat(pad, SHIFT, 0)
pad = pad + (rng.normal(0, 0.006, pad.shape[:2]))[..., None].astype(np.float32)
I = np.concatenate([np.clip(pad, 0, 1), I[:H - SHIFT]])
A = np.concatenate([np.zeros((SHIFT, W), np.float32), A[:H - SHIFT]])
A0 = A.copy()                                     # the clean cut-out, for the clock
yy, xx = np.mgrid[0:H, 0:W].astype(np.float32)
u, v = xx / W, yy / H
L = luma(I)
warm = ss(0.02, 0.10, I[..., 0] - I[..., 2]) * ss(0.10, 0.26, L) * (yy < (500 * K + SHIFT))
ridge = np.clip(gf((maximum_filter((A0 < 0.5).astype(np.float32), 151 * K if K == 1 else 301) > 0.5).astype(np.float32), 4 * K), 0, 1) * (np.abs(xx / W - 0.497) > 0.14) * (yy < 520 * K + SHIFT)
near_l = gf(minimum_filter(L, 7 * K), 4 * K)
warm = np.maximum(warm, ridge * ss(0.10, 0.20, L - near_l) * ss(0.14, 0.24, L))
A = A * (1 - gf(warm, 0.5 * K) * (A > 0))

# --- the clear sky under the clouds: a smooth surface fitted to the brighter sky, then what is darker is cloud
def fit(mask, keep, steps=6):
    ys, xs = np.where(mask); n = min(len(ys), 60000); p = rng.choice(len(ys), n, replace=False)
    ys, xs = ys[p], xs[p]; a, b = xs / W, ys / H
    F = lambda a, b: np.stack([np.ones_like(a), a, b, a * a, a * b, b * b, a * a * b, a * b * b, b ** 3, a ** 3, b ** 4], -1)
    X = F(a, b); w = np.ones(n); y = I[ys, xs]
    for _ in range(steps):
        c, *_ = np.linalg.lstsq(X * w[:, None], y * w[:, None], rcond=None)
        r = luma((X @ c).astype(np.float32)) - luma(y); w = np.where(r > keep, 0.02, 1.0)
    return lambda m: (F(u[m], v[m]) @ c).astype(np.float32)
sky = A < 0.02
B = np.zeros_like(I); s = fit(sky, 0.03); m = A < 0.999; B[m] = np.clip(s(m), 0.02, 1)
rel = np.where(m, (luma(B) - L) / np.maximum(luma(B), 0.05), 0)
# the thinnest pine tips, which the cut-out misses: far darker than any cloud, and right by the trees
tips = ss(0.68, 0.80, rel) * maximum_filter((A0 > 0.5).astype(np.uint8), 101 * K if K == 1 else 201) * (yy < 520 * K + SHIFT)
A, A0 = np.maximum(A, tips), np.maximum(A0, tips)
C = ss(0.03, 0.62, rel) * (1 - A)
k = 1 - gf((maximum_filter(A0, 9 * K) > 0.05).astype(np.float32), 1.5 * K)
k = np.where(k > 0.98, 1, 0).astype(np.float32)
fill = gf(C * k, 9 * K) / np.maximum(gf(k, 9 * K), 0.02)
C = gf(np.where(k > 0, C, fill), 1.0 * K) * ss(0.11, 0.2, v)
fine_k = k
fine = np.where(m, L - gf(L, 5 * K), 0) * fine_k            # the clouds' own texture

from scipy.ndimage import minimum as _nmin
def minimum_of(q, lab, n): return np.concatenate([[0], np.atleast_1d(_nmin(q, lab, np.arange(1, n + 1)))]) if n else np.zeros(1)
# --- the lake where it mirrors the sky: bright and smooth, inside its outline
poly = [(170, 884), (226, 806), (420, 748), (640, 660), (700, 622), (1260, 622), (1610, 750), (1570, 850), (1620, 896), (1700, 912), (1650, 975), (1500, 985),
        (1440, 1080), (400, 1080), (380, 1020), (330, 970), (290, 900), (299, 879), (234, 881)]
openw = [(222, 822), (420, 746), (640, 660), (720, 622), (1250, 622), (1606, 746), (1548, 862), (1520, 880), (1560, 900), (1330, 905), (1240, 915), (1240, 990), (900, 990), (880, 940), (500, 930), (474, 856), (430, 842), (330, 830), (298, 834), (292, 868), (262, 874), (222, 872)]
def area(pts, soft):
    pm = Image.new('L', (W, H), 0); ImageDraw.Draw(pm).polygon([(x * K, y * K + SHIFT) for x, y in pts], fill=255)
    return gf(np.asarray(pm).astype(np.float32) / 255, soft * K)
P, O = area(poly, 1.5), area(openw, 6)
lake = (area(openw, 1) > 0.95) & (L > 0.40)
Bw = np.zeros_like(I); s = fit(lake, 0.03); mw = P > 0.004; Bw[mw] = np.clip(s(mw), 0.05, 1)
r = np.where(mw, L / np.maximum(luma(Bw), 0.05), 0)
SKYLINE = (577 * K + SHIFT) / H                     # the far shore, where the mirror starts
ref = np.exp(-((u - 0.494) / 0.105) ** 4) * ss(0.0, 0.012, v - SKYLINE) * (1 - ss(0.17, 0.2, v - SKYLINE))
ref = np.clip(gf(ref * ss(0.3, 0.75, np.clip((I[..., 2] - I[..., 0]) / np.maximum(L, 0.02), 0, 1)), 2 * K), 0, 1)   # the mountain in the lake
# the clouds in the mirror, by place: they touch the mirrored trees, so their shape alone can't tell them apart
cz = np.zeros((H, W), np.float32)
for cx, cy, rx, ry in ((785, 732, 56, 20), (1085, 748, 62, 26), (1215, 760, 118, 30), (1000, 796, 74, 26), (1335, 832, 52, 20), (1450, 826, 60, 20), (1300, 790, 60, 26)):
    cz = np.maximum(cz, 1 - ss(0.8, 1.1, ((xx / K - cx) / rx) ** 2 + ((yy / K - SHIFT / K - cy) / ry) ** 2))
cloudy = (cz > 0.5) & (r > 0.36)
rc = np.where(cloudy, 1.0, r)
pools = (P > 0.5) & (rc > 0.68) & ~((yy > 1010 * K) & (xx > 673 * K) & (xx < 905 * K))     # not the pale rock at the bottom
W0 = (P > 0.5) & (rc > 0.62); lab, _ = label(W0); W0 = (lab == np.bincount(lab[(O > 0.95) & W0]).argmax()) | (W0 & (O > 0.5)) | pools     # and the pools between the grass
ring = np.clip(gf(maximum_filter(W0.astype(np.float32), 7 * K), 1.0 * K), 0, 1)
def low(q, size): return np.clip(gf(minimum_filter(q, size), size / 2.5), 0.05, 0.42)
d = mix(low(rc, 13 * K), 0.50, ref)
Wm = np.clip((rc - d) / (np.maximum(0.66, d + 0.14) - d), 0, 1) * ring * ss(0.0, 0.5, P)   # 1: mirrors the sky, 0: trees, rocks
open_ = 1 - np.clip(gf(maximum_filter(((rc < 0.6) & mw).astype(np.float32), 23 * K), 4 * K), 0, 1)
Cw = gf(np.clip(ss(0.05, 0.55, 1 - r) * W0 * O * np.maximum(open_, cz), 0, 1), 3 * K)
ripple = np.clip(np.where(mw, L - gf(L, 6 * K), 0) * open_ * (1 - np.clip(gf(cz, 6 * K) * 1.4, 0, 1)), -0.02, 0.02)

# --- near scenery and the far mountain
mt = np.exp(-((u - 0.497) / 0.18) ** 6) * ss(0.30, 0.36, v) * (1 - ss(0.555, 0.60, v)) * A
blue = np.clip((I[..., 2] - I[..., 0]) / np.maximum(L, 0.02), 0, 1)
mt = np.clip(gf(mt * ss(0.25, 0.7, blue) * ss(0.045, 0.10, gf(L, K)), 1.5 * K), 0, 1)     # the rock, not the trees before it
mt = np.maximum(mt, gf(((xx > 1096 * K) & (xx < 1264 * K) & (yy > 470 * K) & (yy < 566 * K)).astype(np.float32), 6 * K) * ss(0.11, 0.19, gf(L, K)) * A)     # the small peak beside it
solid = ((A > 0.985) & (Wm < 0.02) & (warm < 0.08)).astype(np.float32)
solid = minimum_filter(solid, 3 * K)
wsum, fillc = np.zeros((H, W), np.float32), np.zeros_like(I)
for sg, wt in ((2.5 * K, 1.0), (9 * K, 1e-3), (30 * K, 1e-6)):
    ks = gf(solid, sg) * wt; wsum += ks
    for ch in range(3): fillc[..., ch] += gf(I[..., ch] * solid, sg) * wt
fillc = fillc / np.maximum(wsum, 1e-9)[..., None]
land_src = mix(fillc, I, gf(solid, 0.6 * K)[..., None] * (solid > 0)[..., None])
# sunset light caught between the pines and in their reflection; gone when the sun is elsewhere
zone = np.clip(gf((maximum_filter(1 - A, 71 * K) > 0.5).astype(np.float32), 6 * K) * (v < SKYLINE) + (v >= SKYLINE - 0.01) * P * O, 0, 1)
warmth = zone * ss(0.0, 0.16, (land_src[..., 0] - land_src[..., 2]) / np.maximum(luma(land_src), 0.05))
lin = np.power(land_src, 2.2)
grey = luma(lin)[..., None]

def scenery(gain, cool=0.0, *, sat, tint, haze, haze_mt, mt_gain=1.0, green=0.0, gamma=1.0, rock=(1.0, 1.0, 1.0), rock_grey=0.0):
    return _scenery(gain, cool, sat, tint, haze, haze_mt, mt_gain, green, gamma, rock, rock_grey)
def _scenery(gain, cool, sat, tint, haze, haze_mt, mt_gain, green, gamma, rock, rock_grey):
    g = gain * (1 + (mt_gain - 1) * mt[..., None])
    c = grey + (lin - grey) * sat
    if cool: c = mix(c, np.minimum(grey, 0.012) * np.array([0.80, 1.06, 0.92], np.float32), warmth[..., None] * cool)
    both = np.clip(mt + ref, 0, 1)[..., None] * rock_grey     # bare rock, not blue glass
    c = mix(c, grey * np.array(rock, np.float32), both)
    if green:   # what is already greenish turns properly green in daylight
        gr = ss(0.0, 0.18, (lin[..., 1] - lin[..., 0]) / np.maximum(grey[..., 0], 1e-4))[..., None] * (1 - np.clip(mt + ref, 0, 1))[..., None]
        c = c * (1 + gr * np.array([0.30, 0.55, -0.35], np.float32) * green)
    c = 1 - np.exp(-np.clip(c, 0, 9) * g * np.array(tint, np.float32))
    c = np.power(np.clip(c, 0, 1), 1 / 2.2 * gamma)
    # air between us and what is far: the mountain most, the far trees a little
    far = np.exp(-np.abs(v - SKYLINE) / 0.055)[..., None] * haze_mt * 0.45 * ss(0.12, 0.3, 0.5 - np.abs(u - 0.5))[..., None]
    k = np.clip(mt[..., None] * haze_mt + far, 0, 0.85)
    return mix(c, np.array(haze, np.float32), k)

def build(p):
    e = np.clip(v / SKYLINE, 0, 1)                   # 0 top of the sky, 1 the horizon
    S = ramp(e, p['sky'])
    if 'glow' in p:
        gx, gy, rad, col, amt = p['glow']
        d = ((u - gx) * 1.78) ** 2 + (e * SKYLINE - gy) ** 2
        S = mix(S, np.array(col, np.float32) / 255, (amt * np.exp(-d / rad ** 2))[..., None])
    cl = ramp(e, p['cloud'])
    sm_ = gf(C, 5 * K); up_ = np.roll(sm_, -9 * K, 0) - np.roll(sm_, 9 * K, 0)        # > 0 on a cloud's upper side
    lit = cl * (1 - p.get('under', 0.0) * np.clip(0.35 - up_ * p.get('sun', 1) * 1.6, 0, 1)[..., None] * np.array([1.0, 0.82, 0.60], np.float32))
    lit = np.clip(lit + (np.clip(fine, -0.05, 0.05) * p.get('tex', 0.6) * ss(0.25, 0.8, sm_))[..., None], 0, 1)
    S = mix(S, lit, np.clip(C * p['cover'], 0, 1)[..., None])
    if p.get('stars'):
        S = S + stars(p['stars'], e)[..., None] * np.array([0.92, 0.95, 1.0], np.float32)
    # the lake: the same sky upside down, dimmer and a touch deeper, with its own ripples
    ew = np.clip(1 - (v - SKYLINE) / (1.02 - SKYLINE) * 0.92, 0, 1)
    M = ramp(ew, p['sky'])
    if 'glow' in p: M = mix(M, np.array(col, np.float32) / 255, (amt * 0.8 * np.exp(-(((u - gx) * 1.78) ** 2 + (ew * SKYLINE - gy) ** 2) / rad ** 2))[..., None])
    M = mix(M, ramp(ew, p['cloud']), np.clip(Cw * p['cover'] * 0.85, 0, 1)[..., None])
    M = np.clip(M * np.array(p['water'], np.float32) + (ripple * 1.3)[..., None], 0, 1)
    G = scenery(**p['land'])
    G = mix(G, M, Wm[..., None])
    if 'mist' in p:                                  # mist lying on the lake
        m_, c_ = lake_mist(W, H, K, luma(np.clip(G, 0, 1)), p['mist']); G = mix(G, c_, m_[..., None])
    a = A[..., None]
    X = S * (1 - a) + G * a
    if 'grade' in p: X = p['grade'](X)
    X = X + rng.normal(0, 0.0045, X.shape[:2])[..., None]   # fine grain: no bands in the gradients
    return np.clip(X, 0, 1)

def stars(count, e):
    q = np.random.default_rng(11); s = np.zeros((H, W), np.float32); big = np.zeros((H, W), np.float32)
    n = int(count)
    xs = q.integers(3, W - 3, n); ys = (q.random(n) ** 1.15 * SKYLINE * H).astype(int)
    b = np.minimum(q.pareto(1.9, n) * 0.16 + 0.05, 1.0)          # very many faint ones, very few bright
    s[ys, xs] = np.maximum(s[ys, xs], b)
    k = b > 0.62; big[ys[k], xs[k]] = b[k]
    fade = (1 - ss(0.45, 0.97, e)) * (1 - np.clip(C * 1.4, 0, 1)) * (A < 0.02)
    return np.clip(gf(s, 0.42 * K) * (3.0 if K == 1 else 9.0) + gf(big, 1.5 * K) * 3.2 * K * K, 0, 1) * fade

LOOKS = {
    # early: peach at the horizon under a pale blue, clouds lit from below, mist on the lake
    'dawn': dict(sky=[(0, (92, 122, 164)), (0.35, (150, 162, 188)), (0.62, (218, 182, 178)), (0.84, (248, 200, 164)), (1, (255, 218, 172))],
                 cloud=[(0, (190, 182, 198)), (0.5, (244, 188, 176)), (0.85, (255, 206, 164)), (1, (255, 214, 172))], cover=1.0, tex=0.9, under=0.16, sun=-1,
                 glow=(0.60, 0.50, 0.26, (255, 228, 176), 0.55), water=(0.87, 0.86, 0.88), mist=0.5,
                 land=dict(gain=2.7, sat=0.95, tint=(1.16, 1.0, 0.90), haze=(0.84, 0.70, 0.68), haze_mt=0.40, mt_gain=1.7, green=0.18, rock=(1.04, 0.98, 1.04), rock_grey=0.55)),
    # day: blue sky, white clouds, sun on the rock and the pines
    'day': dict(sky=[(0, (44, 106, 176)), (0.4, (90, 152, 210)), (0.75, (154, 198, 230)), (1, (206, 228, 240))],
                cloud=[(0, (240, 245, 250)), (0.6, (250, 252, 254)), (1, (255, 255, 255))], cover=1.0, tex=0.8, under=0.26,
                water=(0.66, 0.84, 0.86), land=dict(gain=7.6, cool=1.0, sat=1.12, tint=(1.12, 1.03, 0.80), haze=(0.66, 0.77, 0.88), haze_mt=0.24, mt_gain=1.05, green=0.6, rock=(1.0, 0.97, 1.16), rock_grey=0.88)),
    # night: deep blue, stars, the last of the light behind the peak
    'night': dict(sky=[(0, (9, 13, 25)), (0.45, (18, 28, 48)), (0.8, (35, 50, 78)), (1, (62, 80, 108))],
                  cloud=[(0, (19, 26, 42)), (0.6, (30, 41, 62)), (1, (46, 60, 86))], cover=0.7, tex=0.6, stars=3800,
                  glow=(0.54, 0.52, 0.22, (108, 126, 152), 0.40), water=(0.70, 0.76, 0.80),
                  land=dict(gain=0.62, cool=1.0, sat=0.6, tint=(0.70, 0.90, 1.30), haze=(0.14, 0.19, 0.30), haze_mt=0.34, mt_gain=1.7, rock=(0.9, 1.0, 1.18), rock_grey=0.6)),
}
for name, p in LOOKS.items():
    if name not in WANT: continue
    Image.fromarray((build(p) * 255 + 0.5).astype(np.uint8)).save(f'{out}/scene-{name}.jpg', quality=(93 if K == 1 else 90), subsampling=0)
# dusk is the picture itself, only its scenery opened up a little
if 'dusk' in WANT:
    d = np.clip(np.power(np.clip(I, 0, 1), 0.93), 0, 1)
    Image.fromarray((np.clip(I + (d - I) * A0[..., None], 0, 1) * 255 + 0.5).astype(np.uint8)).save(f'{out}/scene-dusk.jpg', quality=(93 if K == 1 else 90), subsampling=0)
    Image.fromarray((A0 * 255 + 0.5).astype(np.uint8)).save(f'{out}/scene-cut.png')
Image.fromarray((mt * 255 + 0.5).astype(np.uint8)).save(f'{out}/scene-rock.png')      # the far mountain, for the fog (fog.py)
print('ok', W, H, WANT)
