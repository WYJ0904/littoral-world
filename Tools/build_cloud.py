"""Regenerate Littoral's tileable cloud density volume.
Run with python build_cloud.py PATH_TO_PACK_ROOT. Requires NumPy.
Channels contain a band-limited field, two cellular scales, and fine variation.
"""
from pathlib import Path
from itertools import product
import sys
import numpy as np
SIZE = 96
def volume():
    rng = np.random.default_rng(5012026)
    shape=(SIZE,)*3
    x = np.fft.fftfreq(SIZE)*SIZE
    r2 = x[:,None,None]**2+x[None,:,None]**2+x[None,None,:]**2
    def smooth(band):
        field = rng.normal(size=shape)
        spectrum = np.fft.fftn(field)*np.exp(-r2/(2*band**2))
        out = np.fft.ifftn(spectrum).real
        return (out-out.mean())/out.std()
    def cells(count):
        seeds = rng.uniform(.06,.94,(count,count,count,3)).astype(np.float32)
        grid = (np.arange(SIZE,dtype=np.float32)+.5)*(count/SIZE)
        base = np.floor(grid).astype(int)
        idx = np.ix_(base,base,base)
        offsets = np.ix_(grid-base,grid-base,grid-base)
        dist = np.full(shape, 8.,dtype=np.float32)
        for delta in product((-1,0,1),repeat=3):
            p = seeds[tuple((idx[i]+delta[i])%count for i in range(3))]
            d = sum((offsets[i]-delta[i]-p[...,i])**2 for i in range(3))
            np.minimum(d,dist,out=dist)
        return 1.-np.sqrt(dist)
    field = .50+.13*smooth(2.4)+.061*smooth(5.8)+.034*smooth(11.5)
    detail = .50+.128*smooth(8.)+.073*smooth(17.)
    rgba = np.stack([field,cells(7),cells(17),detail],axis=-1)
    return np.round(np.clip(rgba,0,1)*255).astype(np.uint8).tobytes()
if __name__=='__main__':
    path=Path(sys.argv[1])/'shaders'/'volume'/'weather.bin'
    path.parent.mkdir(exist_ok=True)
    path.write_bytes(volume())
    print(path, path.stat().st_size)

