# World in 3D

The page behind the World in 3D tile (`World3DTile.kt`), experimental. It draws the country around the car in WebGL 2, from open data fetched as the car moves.

| Source | Used for |
|---|---|
| OpenFreeMap, OpenStreetMap | Roads, land, places, buildings outside France |
| IGN BD TOPO | France: building heights, roads with their altitude, hedges, church towers, pylons, wind turbines |
| IGN BD ORTHO | France: the ground and the roof colours |
| IGN RGE ALTI, else the Terrarium tiles | Terrain |
| IGN RPG | France: crops and pasture |

Façades nobody photographed, single trees outside the mapped woods, animals and the car are made up.

## Real walls

Road watch on the phone photographs each building's wall once (`WallTextures.kt` in the Companion, `WorldWalls.kt` here) and again only when it sees it a fifth wider. The page lays the nearest 64 on their buildings; a house like them in the same square, never photographed, borrows theirs.

Without `#live`, Textures takes a kept clip too: `clip.mp4`, `road.jsonl` and `clip.json` together. The best frame for each wall is chosen from the notes alone, so only those frames of the video are opened.

## Build

`npm install && npm run build` writes `app/src/main/assets/world3d/index.html`. The built page is committed: the Android build needs no Node.

## What the app calls

With `#live` the page has no controls of its own. Dashwheel calls `window.dashwheel`:

- `fix(lat, lon, headingDeg, speedMs)` at each GPS fix
- `route(polyline6, traffic)` the guided route, `null` without one; `traffic` a letter for each stretch of its line (`l` flows, `m`, `h`, `s` stands, `u` not known), empty without word of it
- `look('Day' | 'Night')` and `view('close' | 'high' | 'bird')`
- `mode('map' | 'drive')` the flat map or the 3D drive
- `walls()` new wall photos came: it reads `walls/index.json` and `walls/<id>.jpg` again
- `state()` answers `loading`, `ready`, `offline` or `nogl`

Without `#live` the page is a simulated drive for trying it in a browser on a computer.

## Libraries

three.js (MIT), MapLibre GL JS (BSD-3-Clause), earcut (ISC), pbf and vector-tile (BSD-3-Clause): their notices ship in `app/src/main/assets/world3d/LICENSES.txt`.
