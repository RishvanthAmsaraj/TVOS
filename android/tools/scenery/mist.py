"""Mist on the lake at sunrise, the way it lies there (used by relight.py).

It is a low layer on the water, not a band across the picture. How much of it we look through depends on how far away the
water is: a lot at the far shore, next to nothing in front of us, so it follows the shoreline's perspective by itself. At the
far shore it climbs a little way up the feet of the trees and frays; the near banks and boulders stand in front of it. It
drifts in streaks that get longer and flatter with distance, and it takes the light of where it is: warm under the open sky,
cool and dim in the shade of the forest. (The first version was one flat band at the far shore's height, over everything:
"like a png overlaid on an image".)"""
import numpy as np
from scipy.ndimage import gaussian_filter as gf, map_coordinates

# where the water meets the land, left to right (1920 x 1080 pixels of the finished picture)
WATERLINE = [(0, 690), (60, 688), (110, 687), (130, 681), (205, 682), (250, 676), (300, 673), (350, 670), (400, 667), (432, 661), (450, 652), (480, 648),
             (520, 647), (560, 644), (600, 642), (640, 642), (700, 639), (760, 637), (820, 635), (900, 634), (960, 633), (1010, 632), (1050, 634), (1085, 640),
             (1150, 642), (1200, 643), (1235, 646), (1265, 650), (1300, 652), (1345, 655), (1395, 660), (1445, 662), (1500, 668), (1550, 671), (1610, 675),
             (1660, 678), (1720, 680), (1780, 683), (1850, 687), (1919, 690)]
EYE = 619.0                     # our eye level: where a lake without a far shore would end
FAR = 633.0                     # the far shore


def ss(a, b, x): t = np.clip((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t)


def clouds(seed, size=512):
    """Soft noise that repeats, 0..1 around 0.5: big shapes with smaller ones in them."""
    q = np.random.default_rng(seed); out = np.zeros((size, size), np.float32)
    for sg, w in ((40, 1.0), (18, .62), (8, .38), (3.5, .2)):
        n = gf(q.standard_normal((size, size)).astype(np.float32), sg, mode='wrap'); out += w * n / n.std()
    return np.clip(.5 + out / out.std() * .2, 0, 1)


def look_up(tex, x, y):
    """[tex] at (x, y), in units of its largest shapes."""
    return map_coordinates(tex, [y * 90.0, x * 90.0], order=1, mode='grid-wrap').astype(np.float32)


def lake_mist(W, H, K, L, strength=1.0):
    """(how much of the mist's colour, that colour) for each pixel; [L]: how light the scenery is there without it."""
    y, x = np.mgrid[0:H, 0:W].astype(np.float32); x /= K; y /= K
    wx, wy = zip(*WATERLINE)
    shore = gf(np.interp(np.arange(W) / K, wx, wy).astype(np.float32), 5 * K)[None]
    far = (FAR - EYE)
    land = shore - y                                    # > 0: this high above the water's edge
    near = np.maximum(np.where(land > 0, shore, y) - EYE, far * .8)
    dist = far / near                                   # 1 at the far shore, .5 half as far, ...
    a, b, c = clouds(21), clouds(22), clouds(23)
    # on the water: streaks lying flat, so squeezed by the perspective like everything on it
    lane = look_up(a, (x - 930) * dist / 210 + 3.1, dist * 5.2) * .6 + look_up(b, (x - 930) * dist / 80 + 1.7, dist * 13) * .4
    # in the air at the far shore: how high it climbs changes along it, and its top frays
    rise = look_up(b, x / 260 + .4, np.full_like(x, .37))
    fray = look_up(c, x / 105 + y / 120, y / 78 + .2) * .6 + look_up(a, x / 44 - y / 60, y / 36) * .4
    tall = far * (.45 + 2.3 * ss(.3, .8, rise))
    up = np.maximum(land, 0) / tall
    air = np.exp(-up ** 1.25) * mix(1.0, .40 + 1.2 * ss(.30, .72, fray), ss(.15, 1.2, up))
    air = air * ss(.40, .85, dist)                      # the banks to the left and right come nearer, in front of it
    air = air * mix(.62, 1.0, ss(.03, .22, gf(L, 1.2 * K)))        # it is thickest between the trunks, behind the first trees
    water = mix(.70 + .6 * lane, 1.9 * ss(.40, .78, lane), ss(.75, .30, dist))      # closed far out, only wisps near us
    t = gf(np.where(land > 0, air * (.80 + .4 * lane), water), (.7 * K, 1.6 * K))
    depth = 1.15 * strength * dist ** 1.7 * t * (1 - ss(700, 860, y)) * (1 - ss(1690, 1800, x)) * ss(-60, 120, x)
    w = np.exp(-((x - 965) / 330) ** 2)[..., None]      # under the open sky, or in the forest's shade
    colour = mix(np.array((150, 156, 172), np.float32), np.array((240, 218, 206), np.float32), w) / 255
    return np.clip(1 - np.exp(-depth), 0, .92), colour


def mix(a, b, t): return a + (b - a) * t
