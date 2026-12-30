# World in 3D

The page behind the World in 3D tile (`World3DTile.kt`), experimental. It draws the country around the car in WebGL 2, from open data fetched as the car moves.

| Source | Used for |
|---|---|
| OpenFreeMap, OpenStreetMap | Roads, land, places, buildings outside France |
| IGN BD TOPO | France: building heights, roads with their altitude, hedges, church towers, pylons, wind turbines |
| IGN BD ORTHO | France: the ground and the roof colours |
| IGN RGE ALTI, else the Terrarium tiles | Terrain |
| IGN RPG | France: crops and pasture |
| IGN LiDAR HD (heights above the ground), the land registry's plots | France: garden walls, hedges, bushes and trees around the houses |

Façades nobody photographed, single trees where the laser survey has not flown, animals and the car are made up.

## Walls, hedges and trees from the laser survey

Where the plots are small (houses and gardens), the worker reads the survey's heights a metre a pixel, 400 m at a time, as its tinted picture (`heights` in `worker.js`). A piece of a plot's boundary with something 0.5 to 2.6 m tall on it is a hedge where the aerial photo is green, else a wall. Up to 6 m it is a tall hedge when the photo is green or dark, and left out otherwise. Nothing is drawn on a road. Green things that tall inside the plots are bushes, taller ones trees, and a tree from the map is dropped where the survey saw none. A wire fence is too thin for the survey and is not drawn. On the lowest quality none of this is fetched or drawn. Outside France nothing of this is drawn: the map tiles used carry no walls or fences.

## Real walls

Road watch on the phone photographs each building's wall once (`WallTextures.kt` in the Companion, `WorldWalls.kt` here) and again only when it sees it a fifth wider. The page does not draw the photo: it is metres off and half roof, hedge and parked cars. It reads the wall's colour and whether it is brick from it (`look` in `walls.js`, checked by `node look.selftest.mjs`) and draws the nearest 256 buildings in the drawn brick or render of that colour, windows as on any other house; a house like them in the same square, never photographed, borrows theirs. A photo that shows too little wall says nothing and the house keeps its own look. Where the street was also described (next paragraph), the description's colour and material win over the photo's: under cloud or at dusk the camera sees a cream wall grey or brown (32 of 35 photos on two drives). A rendered wall read from a photo alone is lifted to daylight brightness. One exception: a photo of a plainly light wall that is not brick is kept when the street was said to be brick (it is the white house across from the brick one). Brick said as a colour is pulled a third towards grey, and house walls get a little warm light back from the ground so that a wall in shade keeps its colour.

The phone also sends what it has had said of each street (`StreetLooks.kt` in the Companion, `WorldLooks.kt` here: walls' and roofs' colours, material, metres between windows, about a spot every few dozen metres). A house within 45 m of such a spot, with no photo of its own or of its like, is drawn so. Floors, shops and balconies are not drawn from it: the heights are the survey's.

Without `#live`, Textures takes a kept clip too: `clip.mp4`, `road.jsonl` and `clip.json` together. The best frame for each wall is chosen from the notes alone, so only those frames of the video are opened.

## Build

`npm install && npm run build` writes `app/src/main/assets/world3d/index.html`. The built page is committed: the Android build needs no Node.

## What the app calls

With `#live` the page has no controls of its own. Dashwheel calls `window.dashwheel`:

- `fix(lat, lon, headingDeg, speedMs)` at each GPS fix
- `route(polyline6, traffic)` the guided route, `null` without one; `traffic` a letter for each stretch of its line (`l` flows, `m`, `h`, `s` stands, `u` not known), empty without word of it
- `look('Day' | 'Night')` and `view('close' | 'high' | 'bird')`
- `mode('map' | 'drive')` the flat map or the 3D drive
- `options({q,walls,sharp,shadows,car})` what the driver chose: the quality (0 the best to 3, -1 for the page to choose) and the heavy parts left on
- `car()` the driver's own 3D car came, changed or went: it reads `car.glb` again and keeps its drawn car when there is none; parts named `Wheel_*` turn and `Lamp_head_*`, `Lamp_tail_*` light at night
- `looks()` new street looks came: it reads `looks.json` again (each `[lat, lon, walls, roof, material, spacing]`)

The walls, fences, hedges and lamps Gemini saw along streets driven come the same way (`props.json`, each `[kind, lat, lon, heading, length, colour]`, read again on `props()`). The worker merges them with the laser survey: a plot's edge the laser measured within 5 m of one takes Gemini's kind and colour and keeps the laser's height; one with no laser edge near is stood at a usual height (wall 1.5 m, fence 1.2 m, hedge 1.4 m); lamps are 7 m posts. Only at the two finest qualities, and only in squares built after they came.

Rules fill in what no source gives (a rule never replaces something measured or seen): the centre line is solid in a bend under some 150 m of radius, over a crest and by a junction, 30 m either side; where Gemini saw two lamps or more by a road the row goes on at their spacing and side, else a built-up street gets a lamp every 30 m, on alternate sides when wider than 8 m; a gap under 3 m between two stretches of wall or hedge in line is closed. In a built-up street a fence stands on a 40 cm wall and a wall under 0.9 m carries a railing up to 1.5 m. The floors Gemini counted share the height the survey measured (a floor of 2.3 to 4.5 m), also on a house whose colour comes from a photo; without a count the floors follow the height to the eaves (under 3.6 m one, under 6.6 m two, under 10 m three, then one every 3.2 m) and share it evenly; that floor height rides in the whole part of the walls' seed (`aux.w`, tenths of a metre). A track is not drawn where a road crosses it.

What the laser finds with nothing seen by the phone gets its type from its height: in a built-up street under 1.4 m it is a low wall with wire or white rails over it, taller it is a full wall, rendered or bare concrete (never brick: three filmed drives showed none). A wall the phone saw without a colour counts as not seen. A fence or wall nobody saw takes the colour of the nearest one of its kind seen with its colour, within 60 m: a street is fenced alike. The wooden power and phone poles come from the phone too (`LidarTiles.kt` sends those it finds in the survey as `pole` props): the page's own copy of the survey, a metre a pixel, does not hold one. A hedge is told from a wall by its thickness: the laser's 1 m squares beside the line are still high for a hedge; a thick line is then a hedge as soon as the photo is green or dark there.
- `walls()` new wall photos came: it reads `walls/index.json` and `walls/<id>.jpg` again (`tex` in the list names another wall's photo to wear)
- `state()` answers `loading`, `ready`, `offline` or `nogl`

Without `#live` the page is a simulated drive for trying it in a browser on a computer.

## Libraries

three.js (MIT), MapLibre GL JS (BSD-3-Clause), earcut (ISC), pbf and vector-tile (BSD-3-Clause): their notices ship in `app/src/main/assets/world3d/LICENSES.txt`.

The tarmac is drawn, not photographed: dark, in soft blotches with its grit, a darker patch of new tarmac now and then and a sealed crack wandering along. Its noise starts again every 64 m along a road: the hash loses its grain into streaks a kilometre from the road's start.

The noise behind the ground, road, walls and sky is made once at the start (`NZ` in `app.js`) and read from two small textures: worked out per pixel it was over a third of a frame. A new square goes to the graphics chip one part a frame (`soon`), and in the car the page draws 30 frames a second, evenly.

More rules, all in `worker.js` and each marked `Rule:` there: no centre line on a road under 4.5 m; where a smaller road meets a bigger one (tertiary or more) a broken white line across its own lane, a solid one before a main road, and in a built-up street a zebra crossing behind it (white patches laid on the road, type 7 in the road mesh); at the finest quality a kerb stone 12 cm high along built-up streets; where the survey found a pole by a road outside the built-up area the line of poles runs on, one every 40 m on that side; what Gemini saw of a fence or hedge with its colour holds for the rest of that frontage's line, 25 m either way; houses that touch are one row and share material and colour (the map's footprints share their corners). Not coded, for want of data: dropped kerbs and gates facing them (nothing says where a plot's entrance is) and ditches.

Near the car the aerial photo is a hand's width a pixel: within 60 m it only gives the colour and a drawn grain gives the detail (blades where it is green, grit elsewhere; `groundM` in `app.js`).

Two styles, chosen in the tile's options (`dashwheel.options({style})`, `uCel`): as it looks, or a cartoon, where the drawn grain goes flat (`h21` answers a constant), the light falls in five steps and colours are a little stronger. The sky and the car's model are not restyled; no outlines are drawn.

Lamps: never two within 25 m from the rules, the default spacing is 40 m, and two seen within 15 m are one lamp seen twice.

## Photographed materials

`src/tex/*.jpg` are five free materials from ambientCG (CC0, no credit needed): grass, gravel, tarmac, render, brick, 512 px, each brought to a mean of 128. `soil.jpg` and `slabs.jpg` are our own, made once by `make_ground.py`. The page multiplies them onto the colour the data gives (aerial photo, wall colour), so they add grain and never change a house's colour. They are inlined in the built page, about 0.5 MB. The cartoon style does not use them. In `det()` there is no `?:` around the lookup: Windows' shader translator fails on it without a message.

## Woods as one block

A wood more than 55 m from a road is drawn as one block of canopy in 12 m cells (`can` in `worker.js`), in the season's leaf colour, and only its rim keeps trees. Near the roads trees are still planted one by one. Tree bark keeps its own brown, and the aerial photo's navy shade under trees is turned to dark ground.

## The near photo is a ring

`near.js` keeps the sharp aerial photo around the car in one texture read wrapped: tile (x, y) sits at (x mod n, y mod n). Moving on sends only the new tiles, two a frame, then the mipmaps. Sending the whole 2048 px picture at once froze the view for about 65 ms every second or two at High. The brightness and saturation lift is done in the shader, and the photo fades in when it first shows.

## Nothing pops in

A tree changes from its far picture to its near shape over a band of distance: `sow()` puts it in both lists there, and each pixel picks one by a fixed dot pattern (`FADEV`, `FADEF`, `uFd` in `app.js`). The band ends 20 m inside the near range because trees are sown again only every 18 m. Grass covers its whole 34 m disc and thins out the same way between 18 and 27 m. shortcut: when a kind's near list is full, the trees left over are far pictures only and vanish inside the band; raise `CAPN` if a dense wood shows holes near the car.

## Small things

- 3D grass tufts are off at every quality (`grass:0` in `LV`): the driver did not want them. The code is still there.
- A car following a route stays on top of the ground where no road is drawn under it (`onGround`), a car park's lanes for one.
- The materials are saved at JPEG quality 90 without colour subsampling: at 84 their 8 px blocks showed on a phone screen close to the car.
- Windows: bays are 3 to 4 m wide and three in ten are left blank. `building()` stretches each wall's bays to a whole number so none is cut at the wall's end, and a wall shorter than half a bay gets none. shortcut: a house whose bay width comes from a phone photo still starts its bays at the wall's corner and can cut the last one; fit those too when the slot's bay is known to the worker.
- Roads meet at one height: a road's surveyed altitude and another's laser ground can be metres apart, which put a crossing road over the car. `build()` bends the smaller road to the bigger one over 40 m, four passes. shortcut: a few car-park aisles still disagree after four passes (4 of 172 crossings at the test place); solve all junctions together if it shows.
- The far land (`farMesh`, a point every 200 m) drops below every built square (`sink`): on a valley side it stood above the street and hid it under a plain olive sheet.
- Kerbs follow the slope as one line (two faces per stretch) instead of one flat stone per stretch.
- The aerial photo's own shade (long and navy blue in winter, dark cars on a car park) is lifted and loses its blue in the ground shader: on a phone screen it read as dark blue ground.
- Miniature style (`style:2`, `setStyle`): the page lays a blur over the top and bottom of the view and strengthens the colours with CSS, no second drawing pass. shortcut: the blur bands are fixed to the screen, not to depth; a real depth blur needs a second pass.
- On a route the car's heading is the line from its back wheels to its front wheels on the lane (`show`), so it no longer slides sideways in bends.
- The miniature blur is set per view (`body[data-v]`): in the close view only the far distance and the screen's bottom edge go soft, or the road ahead could not be read.
- The camera stays out of buildings (`clearBack`): it comes in to just short of the first tall wall between it and the car, and eases back out. It reads the square's wall list, so walls of the next square are not seen. shortcut: only the square under the car is tested; test the neighbour too if the camera clips at a square's edge.
- Shops, cafés, banks and filling stations named on the map get a name board on the nearest wall (`signs`), at most 20 a square, 12 of them chains, shown within 160 m, off in Low. A chain shows its logo instead when Wikimedia Commons holds that logo as public domain: `node make_logos.mjs` asks each file's licence again, refuses any other and writes `src/logos.json` (`node logos.selftest.mjs`). The rest keep their name in letters. Public domain is about copyright only: the logos stay trademarks, so they go on that brand's own shops and nowhere else in the app.
- No side slip in bends: the lane offset is read between the route's points (`laneOff`), the route's corners are rounded (`trace`), and the car points along its own wheels. Measured on two town routes with the harness's `drive.mjs`: 0 frames over 15 degrees of slip, 39 before.
- The ground is redrawn (`groundM`): the aerial photo, averaged over some 6 m, only says what is there (green, paved, bare earth) and its tint; the ground is then a clean sharp material of that kind. `town` (worker) says how near a building is, so that bare land is a field in the country and a yard in a village. The option Ground: Aerial photo (`uPhoto`) lays the photo itself down instead.
- Bends are smooth: the route is read as a cubic B-spline (`smp`), the camera and a car without a route turn like a damped spring (`glide`). Turning jolts of the car, 99th percentile over 60 s of a town route: 227 before, 27 after.
- A swipe turns the world round the car, up and down tilts the view (`swipe`, `orbit`); it comes back 5 s after the finger left, once the car moves. A tap changes the view. In the tile the dashboard's pages then turn from their edges only.
- Water is laid on the 2 m grid row by row (`rows`). Asking every cell took 15 s beside a wide river: a square of Bordeaux came in 35 s on a fast PC, 6 s now.
- The ground never covers a street: its corners go down wherever it stands above a road (after `hAt`). In Chamonix 3.2 % of the road's surface was under it, 0.01 % now.
- Far mountains are woods, rock and snow by slope and height (`farMesh`). shortcut: heights for the Alps and Pyrenees.
- The test page's own controls look like the head unit's (`World3DTile.kt`): sign, Map and Drive switch, options button. Change both together.
- `street-compare.mjs` puts the real street beside ours, from Panoramax's open photos, for public test routes only. Not Google Street View: its terms forbid it. The next three lines come from it.
- Water (rivers, lakes, sea) is painted by the worker in one blue of its own and drawn as water by `groundM`: from the aerial photo a river became a lawn.
- Brick shows only where it does in reality: `brk` in the worker, by region. The record gives what a wall is built of, and a brick wall is rendered nearly everywhere but in the north and round Toulouse.
- Windows of blocks of 10 m and more stand a fifth closer than a house's.
- Town blocks (10 m and more): no blank bays, the record's floor count where it fits the height (2.5 to 4.2 m a floor), and a ground floor of its own: shop windows on a street's side where the record says housing and trade share the building (`usage_1`, `usage_2`), else a stone base. Street photos of Strasbourg and Nice showed full rows of windows over shops; ours were bare walls. The seed's hundreds carry it to the shader (`blk`). Limit: every such street wall is shops from end to end, the record does not say which bays are.
- Roofs of town blocks the record gives no height for (525 of 623 round Strasbourg's centre) were all flat; the street photos show pitched ones. Recorded tiles or slates, else the square's commonest kind of roof, now make them pitched, as high as the nearest measured block's (3 m without one). A fixed 5 m was tried and undone: a low 1967 block in Trélazé got a steep roof its photo does not show. Limit: no mansards nor dormers.
- A big low building (900 m² and more, under 14 m) is sheet metal only on business land, for sports, or as a shop under 8 m. IGN's kind "Industriel, agricole ou commercial" also covers town centre palaces and schools: alone it makes a shed only on business land, or under 9 m with no floors on record.
- Rendered walls within 40 km of eight French cities take that city's own colours (`TOWN` in the worker), measured once by `facade_colours.py` on Panoramax photos under Etalab 2.0 (source to be named wherever the table goes). 22 to 89 walls a city, so a tendency, not a survey; elsewhere the six creams stay.
- A building IGN gives no height for (Beauvais cathedral: 0.1 m) takes OpenStreetMap's shapes standing inside it, and so does a church OpenStreetMap has drawn in parts. A church is never a shed and has tall pointed windows.
- Churches, castles, monuments and large buildings without a height are built from the laser survey (`surveyed`, `measured`), at most 8 a square, not in Low. Copying its heights looked like a melted rock, so it only gives the volumes: gutter, ridge, spire. Walls, windows and buttresses are drawn by rule. About 4500 triangles and 25 ms for a 60 m nave. Limit: no flying buttresses nor rose windows, and a gable end comes out as a hipped roof.
- Beauvais cathedral has no open model, so `beauvais.mjs` draws one from the laser heights (its number, 900001, is ours). Its south arm was under a site roof when surveyed: it mirrors the north one. `node beauvais.mjs <folder>`, then `make_models.mjs <folder> <folder>/beauvais.json`, which keeps the other models.
- Signs: a stop or give way sign stands with each line painted by rule, so it is deduced, not surveyed. Panoramax's rules forbid asking it for signs along a drive; its published export gives the camera's place, not the sign's.
- Tram tracks come from the map tiles. Where the sharp photo is missing, a zebra lies where a mapped footpath crosses a built-up street. A footpath on paved ground is not drawn: it is the pavement.
- Zebras and car parks are read off IGN's sharp aerial photo (20 cm a pixel), loaded within 50 m of the route, in High and Medium only (`sharpPhoto` in `worker.js`, `src/marks.js`, `node marks.selftest.mjs`). Against 145 crossings OpenStreetMap maps as marked in five towns, a threshold of .8 found 55 %, and 88 % of what it drew was a mapped crossing. The threshold was chosen on those same towns, so expect a little less elsewhere. The rest hide under trees, deep shade or cars. Where the photo shows the road, a crossing expected by rule is drawn only on a weaker hint (.5) of it.
- Bays are looked for inside IGN's car parks (`equipement_de_transport`), straight or slanted. Only the paint is drawn, no parked cars. Car parks under trees come out partly wrong.
- Tried and left out: cars parked along a street. On the same five towns about two rows in ten were real, the others were roofs, trees and shadows.
- Road lines: 3 m strokes with 10 m gaps in the middle, 1.33 m gaps for the 50 m before a solid line, 3.5 m gaps at the edges and none in town. Strokes and gaps come from the French Wikipedia page on road markings; the official text (IISR, 7th part) could not be opened. The 50 m and the bare edges in town are our own choice.
- A square whose photo or IGN data did not answer is asked for again after 20 s, 1 min and 3 min, and changes only for a complete one.
- On the move a new square comes up out of the ground in 1.6 s, and far trees fade out before they are dropped.
- South of 44.3° N by the Mediterranean: umbrella pines, palms under 90 m, and most leaves stay green in winter.
- A road comes down with the ground dug beside it; a gap over 45 cm gets a bank. Water is levelled within one water body only, never across land.
- Landmarks tied to OpenStreetMap by its `3dmr` tag stand as real models: `app/src/main/assets/world3d/models`, 22 in France, public domain only, made light by `make_models.mjs` (colour textures at 512, 14000 triangles at most), read from the app and never asked of 3dmr.eu, which would tell it where the car is. The worker drops the buildings under one (`landmarks`). Left out: Eiffel Tower (its first author is not known), Millau viaduct (the car drives on it, ours is already drawn). `MODELS=1 node build.mjs out.html` puts them inside a test page.
- IGN gives 5000 buildings a request at most: a full answer is asked again by quarters (Marseille has 14254 in one square, two thirds of its houses were missing).
