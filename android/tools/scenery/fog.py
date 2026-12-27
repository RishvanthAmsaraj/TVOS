"""How much foggy or snowy air there is between us and each part of the scene (assets/scene/fog.png; Sky.kt lays it over the
picture in the weather's colour): by distance, as in real fog. The far mountain and the end of the lake nearly go, the
trees on both sides stand clearer the nearer they are, and what is at our feet stays as it is.
  fog.py <relit pictures> <assets/scene>        (after relight.py: it needs scene-cut.png and scene-rock.png)"""
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter as gf
from mist import EYE, FAR, WATERLINE, lake_mist, mix, ss

src, out = sys.argv[1:3]
W, H = 1920, 1080
load = lambda n, m: np.asarray(Image.open(f'{src}/{n}').convert(m).resize((W, H), Image.LANCZOS)).astype(np.float32) / 255
cut, rock = load('scene-cut.png', 'L'), load('scene-rock.png', 'L')
L = load('scene-day.jpg', 'RGB') @ np.array([.2126, .7152, .0722], np.float32)
y, x = np.mgrid[0:H, 0:W].astype(np.float32)
wx, wy = zip(*WATERLINE)
shore = gf(np.interp(np.arange(W), wx, wy).astype(np.float32), 8)[None]
dist = (FAR - EYE) / np.maximum(np.where(y < shore, shore, y) - EYE, (FAR - EYE) * .8)     # 1 at the far shore
sky = .22 + .42 * ss(.12, .5, y / H)                               # thin overhead, thick towards the horizon
wood = .85 * dist ** .85 * (1 - .6 * ss(1770, 1870, x))            # the spruce at the right edge is right beside us
water = .62 * dist ** 1.15
far = .95 + .55 * ss(450, 590, y)                                  # the mountain's foot stands deepest in it
depth = mix(sky, mix(np.where(y < shore, wood, water), far, rock), cut)
m, _ = lake_mist(W, H, 1, L, 1.3)
fog = 1 - np.exp(-(gf(depth, .8) - np.log(1 - m)))
small = np.asarray(Image.fromarray(fog.astype(np.float32)).resize((W // 2, H // 2), Image.BOX))
Image.fromarray((np.clip(small * 255 + np.random.default_rng(9).random(small.shape), 0, 255)).astype(np.uint8)).save(f'{out}/fog.png', optimize=True)
print('fog', 'mountain %.2f, far shore %.2f, sides %.2f, our feet %.2f' % (fog[480, 960], fog[633, 960], fog[500, 200], fog[1000, 960]))
