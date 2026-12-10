#!/bin/sh
# Road watch's drawn views of a clip today and dressed from the laser survey (lidar_scene.py), side by side:
#   sh lidar_views.sh <clip-part> <from-s> <to-s> [every-n-frames] [tag]   -> <clip>/lidar/<tag>/compare-<s>.jpg
# W: the checkout whose replay draws (default the lidar branch's worktree); REC: the dressed recording to draw.
W=${W:-/d/development/dashwheel-lidar}
B=$W/tools/roadwatch-replay/build/install/roadreplay/bin/roadreplay
cd /d/development/dashwheel/clips
d=$(ls -d *$1* | head -1)
tag=${5:-views}
o=$d/lidar/$tag; rm -rf $o; mkdir -p $o
REC=${REC:-$d/lidar/road.lidar.jsonl}
for st in flat solid seat; do for p in no yes; do
  x=""; [ $st != flat ] && x="--style $st"
  rec=$d/road.jsonl; [ $p = yes ] && rec=$REC
  sh $B $d/clip.mp4 --detections $d/det.jsonl --clip $d/clip.json --rec $rec --bonnet 0.99 --sheets $o/$st-$p --every ${4:-150} --from $(($2*30)) --max $(($3*30)) $x >/dev/null 2>$o/$st-$p.log &
done; done; wait
../.venv-train/Scripts/python -I - "$o" <<'EOF'
import sys, os, glob, numpy as np
from PIL import Image, ImageDraw
o = sys.argv[1]
views = [('flat', '3D road - Flat'), ('solid', '3D road - 3D'), ('seat', 'Dashboard')]
sheets = sorted(glob.glob(f'{o}/flat-no/sheet*.jpg'))
k = 0
for s in range(len(sheets)):
    rows = np.asarray(Image.open(sheets[s])).shape[0] // 360
    for r in range(rows):
        def cell(v, p, right=True):
            a = np.asarray(Image.open(f'{o}/{v}-{p}/sheet{s:02d}.jpg'))[r * 360:(r + 1) * 360]
            return a[:, 640:] if right else a[:, :640]
        film = cell('flat', 'no', False)
        if film.mean() > 250: continue
        img = Image.fromarray(np.concatenate([np.concatenate([film, cell('seat', 'yes')], 1)] +
                                             [np.concatenate([cell(v, 'no'), cell(v, 'yes')], 1) for v, _ in views], 0))
        dr = ImageDraw.Draw(img)
        labels = [(648, 6, 'Dashboard with LiDAR (beside the camera)')]
        for i, (v, t) in enumerate(views):
            labels += [(8, 360 * (i + 1) + 6, t + ': today'), (648, 360 * (i + 1) + 6, t + ': with LiDAR')]
        for x, y, t in labels:
            dr.rectangle((x - 4, y - 2, x + 8 + 7 * len(t), y + 14), fill=(0, 0, 0)); dr.text((x, y), t, fill=(255, 255, 255))
        img.save(f'{o}/compare-{k:02d}.jpg', quality=85); k += 1
print(k, 'comparisons in', o)
EOF
