"""Makes the ground materials no free photo set gave us as we need them: python make_ground.py (numpy and Pillow), once.

Writes src/tex/soil.jpg (a worked field) and src/tex/slabs.jpg (paving slabs), 512 px for 2 m of ground, seamless,
each with a mean of 128 like the photographed ones, so that it adds grain and never changes the colour under it.
"""
import numpy as np
from PIL import Image

N = 512
rng = np.random.default_rng(7)
fy, fx = np.meshgrid(np.fft.fftfreq(N) * N, np.fft.fftfreq(N) * N, indexing="ij")
R = np.hypot(fx, fy)


def noise(lo, hi, slope=1.0):
    """Seamless noise with features between N/hi and N/lo pixels, mean 0, deviation 1."""
    f = np.fft.fft2(rng.standard_normal((N, N))) * ((R >= lo) & (R <= hi)) / np.maximum(R, 1) ** slope
    a = np.fft.ifft2(f).real
    return (a - a.mean()) / a.std()


def lit(h, strength):
    """The height map under a low sun."""
    return strength * (np.roll(h, 1, 1) - np.roll(h, -1, 1) + np.roll(h, 1, 0) - np.roll(h, -1, 0))


def save(name, grey, tint):
    grey = (grey - grey.mean()) / grey.std()
    a = 128 + grey[..., None] * 30 * np.array(tint)
    a = np.clip(a, 12, 244)
    a += 128 - a.mean((0, 1))
    a = np.clip(a, 0, 255).astype(np.uint8)
    seam = np.abs(a[:, 0].astype(int) - a[:, -1]).mean(), np.abs(a[:, 1].astype(int) - a[:, 0]).mean()
    assert seam[0] < seam[1] * 1.6 + 2, f"{name} shows a seam: {seam}"
    assert np.abs(a.mean((0, 1)) - 128).max() < 3, f"{name} would change the ground's colour"
    Image.fromarray(a).save(f"src/tex/{name}.jpg", quality=88, subsampling=0)


y, x = np.mgrid[0:N, 0:N] / N

# A field: lumps of three sizes, darker in the hollows, over soft rows 40 cm apart.
lumps = np.maximum(noise(8, 30), -0.4) + 0.55 * np.maximum(noise(28, 80), -0.2) + 0.22 * noise(80, 220, 0.5)
rows = 0.5 * np.sin(2 * np.pi * 5 * x + 0.5 * noise(1, 5))
h = lumps + rows
save("soil", lit(h, 1.6) + 0.55 * h, (1.0, 0.98, 0.94))

# Slabs of 50 by 33 cm, each course shifted by half a slab: its own shade, a thin dark joint, worn grain and a few stains.
course = np.floor(y * 6).astype(int)
u = x * 4 + 0.5 * (course % 2)
slab = np.floor(u).astype(int) % 4
tone = rng.normal(0, 1, (6, 4))[course, slab]
edge = np.minimum(np.minimum(u % 1, 1 - u % 1) / 4, np.minimum(y * 6 % 1, 1 - y * 6 % 1) / 6) * N
joint = np.clip((edge + 0.35 * noise(20, 90)) / 2.2, 0, 1)
save("slabs", 0.42 * tone + 3.2 * joint + 0.22 * noise(2, 9) + 0.38 * noise(60, 250, 0.2) + lit(joint, 0.5), (1.0, 1.0, 0.98))
print("ground: ok")
