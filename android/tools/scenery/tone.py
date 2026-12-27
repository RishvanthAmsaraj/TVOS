"""Natural colours for the scenery: turns the pictures' colourfulness down so they read as photographs, the strongest
colours most (a vivid sky is calmed more than a grey rock), and leaves light and shade alone. It works in Oklab, where equal
steps look equal, so no hue shifts. Run between relight.py and build_assets.py: tone.py <relit pictures> <out dir> [dawn,...]"""
import os, shutil, sys
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from PIL import Image

src, out = sys.argv[1:3]
KEEP, KNEE, LIFT = 0.86, 0.11, 0.015        # how much colour stays, from what strength it is calmed more, a breath of light
M1 = np.array([[.4122214708, .5363325363, .0514459929], [.2119034982, .6806995451, .1073969566], [.0883024619, .2817188376, .6299787005]], np.float32)
M2 = np.array([[.2104542553, .7936177850, -.0040720468], [1.9779984951, -2.4285922050, .4505937099], [.0259040371, .7827717662, -.8086757660]], np.float32)
I1, I2 = np.linalg.inv(M1).astype(np.float32), np.linalg.inv(M2).astype(np.float32)


def tone(c):
    lin = np.where(c <= .04045, c / 12.92, ((c + .055) / 1.055) ** 2.4).astype(np.float32)
    lab = np.cbrt(np.maximum(lin @ M1.T, 0)) @ M2.T
    c = np.hypot(lab[..., 1], lab[..., 2]) + 1e-6
    k = KEEP * (KNEE + c * .35) / (KNEE + c)
    lab[..., 1] *= k; lab[..., 2] *= k
    lab[..., 0] += LIFT * (1 - lab[..., 0]) * lab[..., 0]
    lin = np.clip(((lab @ I2.T) ** 3) @ I1.T, 0, 1)
    return np.where(lin <= .0031308, lin * 12.92, 1.055 * lin ** (1 / 2.4) - .055)


def one(n):
    i = np.asarray(Image.open(f'{src}/scene-{n}.jpg').convert('RGB')).astype(np.float32) / 255
    noise = np.random.default_rng(5).random(i.shape[:2])[..., None]     # rounded with noise: no bands in the calmer skies
    Image.fromarray(np.clip(tone(i) * 255 + noise, 0, 255).astype(np.uint8)).save(f'{out}/scene-{n}.jpg', quality=95, subsampling=0)
    return n


os.makedirs(out, exist_ok=True)
shutil.copy(f'{src}/scene-cut.png', f'{out}/scene-cut.png')
with ThreadPoolExecutor(2) as ex: print('toned', *ex.map(one, sys.argv[3].split(',') if len(sys.argv) > 3 else ('dawn', 'day', 'dusk', 'night')))
