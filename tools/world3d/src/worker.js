// Builds one 1.6 km square of world (terrain, roads, bridges, buildings, plants) from OpenStreetMap tiles + elevation.
// World axes, in metres from the route's start: x east, y up, z south.
import Pbf from 'pbf';
import {VectorTile, classifyRings} from '@mapbox/vector-tile';
import earcut from 'earcut';
import MODELS from './models.json';
import {zebras as zebrasOn,bays} from './marks.js';

let W; // {ox,oy,K,S,tiles,dem,route}
const N=2**14, DN=2**12*256;
const clamp=(v,a,b)=>v<a?a:v>b?b:v, mix=(a,b,t)=>a+(b-a)*t, smooth=t=>{t=clamp(t,0,1);return t*t*(3-2*t)};
const rng=seed=>{let s=(seed^0x9e3779b9)>>>0;return()=>{s=(s+0x6D2B79F5)>>>0;let t=Math.imul(s^s>>>15,1|s);t^=t+Math.imul(t^t>>>7,61|t);return((t^t>>>14)>>>0)/4294967296}};
const ROAD={motorway:[11.4,6],trunk:[10.4,5],primary:[8,4],secondary:[7,3],tertiary:[6,2],minor:[5,1],service:[3.4,0],track:[2.6,-1]};
const RAMP=4.6;

/* ---------- data ---------- */
const cache=new Map();
function vec(x,y){const k=x+'/'+y;if(!cache.has(k)){const p=fetch(W.tiles.replace('{z}',14).replace('{x}',x).replace('{y}',y)).then(r=>{if(r.status===404||r.status===204)return null;if(!r.ok)throw Error('map '+r.status);return r.arrayBuffer()}).then(b=>parse(b,x,y));p.catch(()=>cache.delete(k));cache.set(k,p);if(cache.size>21)cache.delete(cache.keys().next().value)}return cache.get(k)}
const dems=new Map();
function dem(x,y){const k=x+'/'+y;if(!dems.has(k))(dems.size>8&&dems.delete(dems.keys().next().value),dems).set(k,fetch(W.dem.replace('{z}',12).replace('{x}',x).replace('{y}',y)).then(r=>{if(!r.ok)throw 0;return r.blob()}).then(b=>createImageBitmap(b,{colorSpaceConversion:'none',premultiplyAlpha:'none'})).then(i=>{const c=new OffscreenCanvas(256,256).getContext('2d',{willReadFrequently:true});c.drawImage(i,0,0);const d=c.getImageData(0,0,256,256).data,o=new Float32Array(65536);for(let j=0;j<65536;j++)o[j]=d[j*4]*256+d[j*4+1]+d[j*4+2]/256-32768;return o}).catch(()=>{setTimeout(()=>dems.delete(k),2e4);return null}));return dems.get(k)}

/* ---------- French open data (IGN Géoplateforme): surveyed buildings, roads with altitude, hedges, crops, landmarks, terrain, aerial photos ---------- */
const IGN='https://data.geopf.fr/';let busy=0;const waitQ=[];
async function get(url,kind){while(busy>=12)await new Promise(r=>waitQ.push(r));busy++;try{for(let k=0;;k++){const r=await fetch(url);if(r.status===429&&k<3){await new Promise(q=>setTimeout(q,900*(k+1)));continue}if(!r.ok)throw Error(r.status);return await r[kind]()}}finally{busy--;waitQ.shift()?.()}}
const lonlat=(x,z)=>{const a=x/W.K+W.ox,b=z/W.K+W.oy;return[a*360-180,Math.atan(Math.sinh(Math.PI*(1-2*b)))*180/Math.PI]};
const toW=p=>{const a=(p[0]+180)/360,f=p[1]*Math.PI/180,b=(1-Math.log(Math.tan(f)+1/Math.cos(f))/Math.PI)/2;return[(a-W.ox)*W.K,(b-W.oy)*W.K,p[2]]};
async function wfs(layer,props,x0,z0,x1,z1){const[w,n]=lonlat(x0,z0),[e,s]=lonlat(x1,z1);const j=await get(`${IGN}wfs/ows?SERVICE=WFS&VERSION=2.0.0&REQUEST=GetFeature&TYPENAMES=${layer}&OUTPUTFORMAT=application/json&COUNT=5000&SRSNAME=EPSG:4326&PROPERTYNAME=${props}&BBOX=${w.toFixed(6)},${s.toFixed(6)},${e.toFixed(6)},${n.toFixed(6)},CRS:84`,'json');return j.features.filter(f=>f.geometry)}
// Landmarks with a model of their own (make_models.mjs) that reach into a square: where each stands, and whether it covers a place.
const landmarks=(x0,z0,S)=>MODELS.map(m=>{const[x,z]=toW([m.lon,m.lat]);if(x+m.x0>x0+S||z+m.z0>z0+S||x+m.x0+m.nx*m.c<x0||z+m.z0+m.nz*m.c<z0)return null;const b=m.bits||(m.bits=Uint8Array.from(atob(m.b),c=>c.charCodeAt(0)));
  return{id:m.id,x,z,m,on(u,v){const i=Math.floor((u-x-m.x0)/m.c),j=Math.floor((v-z-m.z0)/m.c),k=j*m.nx+i;return i>=0&&j>=0&&i<m.nx&&j<m.nz&&!!(b[k>>3]&1<<(k&7))}}}).filter(Boolean);
const polysOf=g=>(g.type==='Polygon'?[g.coordinates]:g.type==='MultiPolygon'?g.coordinates:[]).map(p=>p.map(r=>r.map(toW)));
const linesOf=g=>(g.type==='LineString'?[g.coordinates]:g.type==='MultiLineString'?g.coordinates:[]).map(l=>l.map(toW));
// The page's quality, 0 the best: at the lowest the plots and the laser survey are left out, so a slow screen loads and draws what it did before them.
let Q=1,GW=true /* the driver's own choice: garden walls and hedges */;
function ign(tx,ty,hi){const S=W.S,x0=(tx/N-W.ox)*W.K,z0=(ty/N-W.oy)*W.K,x1=x0+S,z1=z0+S,[lo,la]=lonlat(x0,z0);
  return(async()=>{if(lo<-5.3||lo>9.7||la<41.2||la>51.2)return null;const f=(l,p,m=0)=>wfs(l,p,x0-m,z0-m,x1+m,z1+m).catch(e=>null),B='BDTOPO_V3:',BAT='nature,usage_1,usage_2,construction_legere,nombre_d_etages,materiaux_des_murs,materiaux_de_la_toiture,hauteur,altitude_minimale_sol,altitude_maximale_toit,altitude_minimale_toit,geometrie';
    let[bat,veg,rpg,pts,pyl,wire,road,tank,park]=await Promise.all([f(B+'batiment',BAT),f(B+'zone_de_vegetation','nature,geometrie'),f('RPG.LATEST:parcelles_graphiques','code_cultu,code_group,geom'),f(B+'construction_ponctuelle','nature,nature_detaillee,hauteur,geometrie'),f(B+'pylone','hauteur,geometrie'),f(B+'ligne_electrique','voltage,geometrie'),f(B+'troncon_de_route','nature,largeur_de_chaussee,nombre_de_voies,position_par_rapport_au_sol,geometrie',45),f(B+'reservoir','nature,hauteur,geometrie'),Q>1?null:f(B+'equipement_de_transport','nature,geometrie')]);
    // the land registry's plots, a quarter of the square at a time: a town's quarter stays under the 5000 a request gives
    const h=S/2,Q4=[[0,0],[h,0],[0,h],[h,h]];
    /* Rule: a request gives 5000 buildings at most, and the middle of Marseille has more in a square: most of its houses were missing. When it is full, ask by quarters; one on a line comes twice and is kept once. */
    if(bat&&bat.length>4900){const P=await Promise.all(Q4.map(([i,j])=>wfs(B+'batiment',BAT,x0+i,z0+j,x0+i+h,z0+j+h).catch(()=>[])));bat=[...new Map([bat,...P].flat().map(f=>[f.id,f])).values()]}
    const par=Q>1||!GW?[]:(await Promise.all(Q4.map(([i,j])=>wfs('CADASTRALPARCELS.PARCELLAIRE_EXPRESS:parcelle','geom',x0+i,z0+j,x0+i+h,z0+j+h).catch(()=>[])))).flat();
    if(bat&&Q<=2)await Promise.all(bat.filter(f=>LASER(f.properties)).map(f=>[f,polysOf(f.geometry).map(P=>P[0])]).filter(([,R])=>R.length===1&&Math.abs(area(R[0]))>=150).sort((a,b)=>Math.abs(area(b[1][0]))-Math.abs(area(a[1][0]))).slice(0,8).map(async([f,R])=>{f.properties.g=await surveyed(bounds(R[0])).catch(()=>null)}));
    return{bat,veg,rpg,pts,pyl,wire,road,tank,par,park}})()}
// The buildings worth their measured shape: churches, castles, monuments, and large ones the record has no height for.
const LASER=p=>p.usage_1==='Religieux'||/Eglise|Chapelle|Ch.teau|Tour, donjon|Monument|Arc de triomphe/.test(p.nature||'')||!(+p.hauteur>=1.5||p.nombre_d_etages);
// The laser survey's heights above the ground over a box, a metre apart, as numbers: the tinted picture (heights) says nothing above 9 m.
async function surveyed(b){const M=40075016.686,k=M/W.K,x=Math.floor(b[0])-2,z=Math.floor(b[1])-2,w=Math.min(300,Math.ceil(b[2])+2-x),h=Math.min(300,Math.ceil(b[3])+2-z),L=(x+W.ox*W.K)*k-M/2,T=M/2-(z+W.oy*W.K)*k;
  const q=await(await get(`${IGN}wms-r/wms?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=IGNF_LIDAR-HD_MNH_ELEVATION.ELEVATIONGRIDCOVERAGE.WGS84G&STYLES=&FORMAT=image/x-bil;bits=32&CRS=EPSG:3857&BBOX=${L},${T-h*k},${L+w*k},${T}&WIDTH=${w}&HEIGHT=${h}`,'blob')).arrayBuffer();if(q.byteLength!==w*h*4)return null;
  const f=new Float32Array(q),g=new Float32Array(w*h),n=[];let any=0;
  /* the middle of the nine about each: birds, masts and single stray points go, edges stay */
  for(let j=0;j<h;j++)for(let i=0;i<w;i++){n.length=0;for(let v=-1;v<2;v++)for(let u=-1;u<2;u++){const e=f[clamp(j+v,0,h-1)*w+clamp(i+u,0,w-1)];if(e>-50&&e<400)n.push(e)}n.sort((a,b)=>a-b);const e=n.length?n[n.length>>1]:0;g[j*w+i]=e;if(e>3)any++}
  return any>40?{g,x,z,w,h}:null}
/* ---------- garden walls and hedges: what the laser survey (IGN LiDAR HD) finds standing on a plot's boundary ---------- */
// The survey's heights above the ground over a square, a metre a pixel, read off its tinted picture (a seventh of the
// weight of the numbers): the red runs 148 at the ground to 244 at 9 m. Null where the survey has not flown yet.
async function heights(x0,z0,n){const M=40075016.686,k=M/W.K,L=(x0+W.ox*W.K)*k-M/2,T=M/2-(z0+W.oy*W.K)*k;
  const b=await get(`${IGN}wms-r/wms?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=IGNF_LIDAR-HD_MNH_ELEVATION.ELEVATIONGRIDCOVERAGE.WGS84G&STYLES=hypso_mnh&FORMAT=image/png&CRS=EPSG:3857&BBOX=${L},${T-n*k},${L+n*k},${T}&WIDTH=${n}&HEIGHT=${n}`,'blob'),i=await createImageBitmap(b,{colorSpaceConversion:'none',premultiplyAlpha:'none'});
  const c=new OffscreenCanvas(n,n).getContext('2d',{willReadFrequently:true});c.drawImage(i,0,0);i.close();const d=c.getImageData(0,0,n,n).data,o=new Float32Array(n*n);let any=0;for(let j=0;j<n*n;j++){o[j]=d[j*4+3]?(d[j*4]-148)/10.4:0;if(d[j*4+3])any=1}return any?o:null}
/**
 * Pieces of the small plots' boundaries where something 0.5 to 6 m tall stands, as [ax,az,bx,bz,height]: those [first]
 * says yes to before the others, [max] at most. [h] gives the height standing at a place, null where no picture was read;
 * [sq] the squares read.
 */
async function fences(par,x0,z0,ok,first,max){const T=400,seen=new Set(),E=[],sq=new Map();
  for(const f of par)for(const P of polysOf(f.geometry)){if(Math.abs(area(P[0]))>4000)continue; // a field's edge is a hedge already, or nothing
    for(const r of P)for(let i=1;i<r.length;i++){const a=r[i-1],b=r[i],L=Math.hypot(b[0]-a[0],b[1]-a[1]),k=[a,b].map(p=>Math.round(p[0]*4)+','+Math.round(p[1]*4)).sort().join();if(L<1.5||seen.has(k))continue;seen.add(k);
      const n=Math.ceil(L/3);for(let j=0;j<n;j++){const p=[mix(a[0],b[0],j/n),mix(a[1],b[1],j/n),mix(a[0],b[0],(j+1)/n),mix(a[1],b[1],(j+1)/n)];if(ok((p[0]+p[2])/2,(p[1]+p[3])/2))E.push([...p,(b[1]-a[1])/L,-(b[0]-a[0])/L])}}}
  const F=e=>first((e[0]+e[2])/2,(e[1]+e[3])/2)?0:1;E.sort((a,b)=>F(a)-F(b));
  const key=e=>Math.floor(((e[0]+e[2])/2-x0)/T)+'/'+Math.floor(((e[1]+e[3])/2-z0)/T),count=new Map();for(const e of E)count.set(key(e),(count.get(key(e))||0)+1);
  // only the squares with enough boundaries to be worth their picture
  for(const[k,c]of count)if(c>=12){const[i,j]=k.split('/').map(Number);sq.set(k,heights(x0+i*T-2,z0+j*T-2,T+4).then(g=>g&&{g,x:x0+i*T-2,z:z0+j*T-2,n:T+4}).catch(()=>null))}
  const out=[];for(const e of E){const q=await sq.get(key(e));if(!q)continue;const at=(x,z)=>q.g[clamp(z-q.z|0,0,q.n-1)*q.n+clamp(x-q.x|0,0,q.n-1)];
    // the tallest thing within a metre of the line, at three places along the piece; the middle one of the three
    const h=[.17,.5,.83].map(t=>{const x=mix(e[0],e[2],t),z=mix(e[1],e[3],t);return Math.max(at(x,z),at(x+e[4],z+e[5]),at(x-e[4],z-e[5]))}).sort((a,b)=>a-b)[1];
    if(h>=.5&&h<=6&&out.length<max)out.push([e[0],e[1],e[2],e[3],h])}
  const got=new Map();for(const[k,q]of sq){const v=await q;if(v)got.set(k,v)}
  return{walls:out,sq:[...got.values()],h(x,z){const q=got.get(Math.floor((x-x0)/T)+'/'+Math.floor((z-z0)/T));return q?q.g[clamp(z-q.z|0,0,q.n-1)*q.n+clamp(x-q.x|0,0,q.n-1)]:null}}}
async function ortho(tx,ty,z,P){ // aerial photo tiles, stitched
  const m=2**(z-14),q=P/m,c=new OffscreenCanvas(P,P),g=c.getContext('2d');let ok=0;const jobs=[];for(let j=0;j<m;j++)for(let i=0;i<m;i++)jobs.push(get(`${IGN}wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=ORTHOIMAGERY.ORTHOPHOTOS&STYLE=normal&FORMAT=image/jpeg&TILEMATRIXSET=PM&TILEMATRIX=${z}&TILEROW=${ty*m+j}&TILECOL=${tx*m+i}`,'blob').then(createImageBitmap).then(b=>{g.drawImage(b,i*q,j*q,q,q);b.close();ok++}).catch(()=>{}));
  await Promise.all(jobs);return ok>=m*m*.95?c:null}
/* The sharpest photo (20 cm a pixel) within some 50 m of the route in this square, as brightness, odd where it is green, a tree over the ground: what is painted there. The same pieces are laid on the ground near the car (near.js), so most come from the browser's store. Gives g(x,z), -1 where there is none. */
async function sharpPhoto(tx,ty){const z=2**19,m=32,R=W.route,k=z/W.K,T=new Map();for(let i=0;i<R.x.length&&T.size<260;i++)for(const a of[-50,0,50])for(const b of[-50,0,50]){const X=Math.floor((R.x[i]+a)*k+W.ox*z),Y=Math.floor((R.z[i]+b)*k+W.oy*z);if((X/m|0)===tx&&(Y/m|0)===ty)T.set(X+'/'+Y,null)}
  if(!T.size)return null;const c=new OffscreenCanvas(256,256).getContext('2d',{willReadFrequently:true});let late=false;
  await Promise.race([new Promise(r=>setTimeout(r,8000)),Promise.all([...T.keys()].map(async q=>{const[X,Y]=q.split('/'),b=await createImageBitmap(await get(`${IGN}wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=ORTHOIMAGERY.ORTHOPHOTOS&STYLE=normal&FORMAT=image/jpeg&TILEMATRIXSET=PM&TILEMATRIX=19&TILEROW=${Y}&TILECOL=${X}`,'blob'));if(late)return;c.drawImage(b,0,0);b.close();const d=c.getImageData(0,0,256,256).data,o=new Uint8Array(65536);for(let i=0;i<65536;i++){const r=d[i*4],g=d[i*4+1],l=d[i*4+2];o[i]=(.3*r+.59*g+.11*l&254)|(g>r+6&&g>l+2)}T.set(q,o)}).map(p=>p.catch(()=>{})))]);late=true;
  let lk='',lt=null;return(x,y)=>{const u=x*k+W.ox*z,v=y*k+W.oy*z,X=Math.floor(u),Y=Math.floor(v),q=X+'/'+Y;if(q!==lk){lk=q;lt=T.get(q)}return lt?lt[((v-Y)*256|0)*256+((u-X)*256|0)]:-1}}
async function fineTerrain(x0,z0,size){ // RGE ALTI, resampled on a lattice shared by all squares
  const M=40075016.686,q=12,c=q*W.K/M,ax=x0+W.ox*W.K,az=z0+W.oy*W.K,gx=Math.floor(ax/c)-3,gz=Math.floor(az/c)-3,n=Math.ceil(size/c)+7,h=M/2;
  const L=(gx-.5)*q-h,T=h-(gz-.5)*q,ab=await get(`${IGN}wms-r/wms?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=ELEVATION.ELEVATIONGRIDCOVERAGE.HIGHRES&STYLES=normal&FORMAT=image/x-bil;bits=32&CRS=EPSG:3857&BBOX=${L},${T-n*q},${L+n*q},${T}&WIDTH=${n}&HEIGHT=${n}`,'arrayBuffer');
  if(ab.byteLength<n*n*4)throw Error('terrain');const g=new Float32Array(ab,0,n*n);let bad=0;for(const v of g)if(!(v>-60&&v<4900))bad++;if(bad>n*n*.02)throw Error('terrain gaps');if(bad)for(let i=0;i<g.length;i++)if(!(g[i]>-60&&g[i]<4900))g[i]=g[i?i-1:1];
  return spline(g,n,gx*c-W.ox*W.K,gz*c-W.oy*W.K,c)}
function spline(g,n,bx,bz,c){return(x,z)=>{const u=clamp((x-bx)/c,1,n-2.01),v=clamp((z-bz)/c,1,n-2.01),i=Math.round(u),j=Math.round(v),f=u-i,q=v-j;
    const a=[.5*(.5-f)**2,.75-f*f,.5*(.5+f)**2],b=[.5*(.5-q)**2,.75-q*q,.5*(.5+q)**2];let s=0;for(let y=0;y<3;y++)for(let k=0;k<3;k++)s+=g[(j+y-1)*n+i+k-1]*a[k]*b[y];return s}}

function parse(ab,tx,ty){
  const o={trams:[],lines:[],polys:[],builds:[],poi:[],tx,ty};if(!ab||!ab.byteLength)return o;
  const t=new VectorTile(new Pbf(ab)),X=(tx/N-W.ox)*W.K,Y=(ty/N-W.oy)*W.K;
  const conv=(r,k)=>r.map(p=>[X+p.x*k,Y+p.y*k]);
  const each=(n,f)=>{const L=t.layers[n];if(L)for(let i=0;i<L.length;i++)f(L.feature(i),W.S/L.extent)};
  each('transportation',(f,k)=>{const p=f.properties;if(f.type!==2)return;const c=p.class==='path'?'path':p.class==='rail'?'rail':p.class==='busway'||p.class==='raceway'?'service':p.class;
    if(p.class==='transit'&&p.subclass==='tram'&&!p.brunnel){for(const l of f.loadGeometry())for(const q of clipLine(conv(l,k),X,Y,X+W.S,Y+W.S))o.trams.push(q);return}
    if(!ROAD[c]&&c!=='path'&&c!=='rail')return;if(p.brunnel==='tunnel'||p.subclass==='corridor')return;
    for(const l of f.loadGeometry())for(const q of clipLine(conv(l,k),X,Y,X+W.S,Y+W.S))
      o.lines.push({p:q,c,ramp:!!p.ramp,one:p.oneway===1||p.oneway===-1,br:p.brunnel==='bridge',own:tx+'/'+ty})});
  const poly=(n,m)=>each(n,(f,k)=>{if(f.type!==3)return;const c=m(f.properties);if(c)for(const r of classifyRings(f.loadGeometry()))o.polys.push({c,r:r.map(q=>conv(q,k))})});
  poly('landuse',p=>({residential:'res',suburb:'res',neighbourhood:'res',industrial:'ind',commercial:'ind',retail:'ind',railway:'ind',cemetery:'grass',pitch:'pitch',playground:'grass',stadium:'grass'})[p.class]);
  poly('landcover',p=>p.class==='wood'?'wood':p.class==='farmland'?(p.subclass==='orchard'?'orchard':'farm'):p.class==='grass'?(p.subclass==='park'||p.subclass==='garden'?'park':'grass'):p.class==='sand'?'sand':p.class==='wetland'?'grass':0);
  poly('park',()=>0);poly('water',()=>'water');
  each('waterway',(f,k)=>{if(f.type===2&&f.properties.brunnel!=='tunnel')for(const l of f.loadGeometry())o.polys.push({c:'stream',w:f.properties.class==='river'?9:f.properties.class==='canal'?12:2.4,l:conv(l,k)})});
  each('building',(f,k)=>{const p=f.properties;if(p.hide_3d)return;for(const r of classifyRings(f.loadGeometry()))o.builds.push({r:r.map(q=>conv(q,k)),h:+p.render_height||5,h0:+p.render_min_height||0,col:p.colour})});
  each('poi',(f,k)=>{const p=f.properties,n=p['name:fr']||p.name;if(f.type!==1||!n||/^(bus|bicycle_parking|gate|bollard|entrance|swimming_pool)$/.test(p.class))return;for(const g of f.loadGeometry())for(const q of conv(g,k))o.poi.push([q[0],q[1],n,p.class,+p.rank||99])});
  each('place',(f,k)=>{const p=f.properties;if(f.type===1&&p.name&&/^(city|town|village|hamlet)$/.test(p.class))for(const g of f.loadGeometry())for(const q of conv(g,k))o.poi.push([q[0],q[1],p.name,'place',0])});
  return o}
function clipLine(l,x0,y0,x1,y1){const out=[];let cur=null;
  for(let i=0;i<l.length-1;i++){const[a,b]=[l[i],l[i+1]],dx=b[0]-a[0],dy=b[1]-a[1];let t0=0,t1=1,ok=true;
    for(const[p,q]of[[-dx,a[0]-x0],[dx,x1-a[0]],[-dy,a[1]-y0],[dy,y1-a[1]]]){if(p===0){if(q<0)ok=false}else{const r=q/p;if(p<0)t0=Math.max(t0,r);else t1=Math.min(t1,r)}}
    if(!ok||t0>=t1){cur=null;continue}
    if(!cur||t0>0){cur=[[a[0]+dx*t0,a[1]+dy*t0]];out.push(cur)}cur.push([a[0]+dx*t1,a[1]+dy*t1]);if(t1<1)cur=null}
  return out.filter(l=>l.length>1)}

/* ---------- mesh helpers ---------- */
class Mesh{constructor(){this.k=0;this.q=0;this.cap=16384;this.P=new Float32Array(this.cap*3);this.N=new Int8Array(this.cap*4);this.C=new Uint8Array(this.cap*4);this.A=new Float32Array(this.cap*4);this.I=new Uint32Array(this.cap*2);const m=this;this.i={push(...v){if(m.q+v.length>m.I.length){const o=new Uint32Array(m.I.length*1.6|0);o.set(m.I);m.I=o}for(const x of v)m.I[m.q++]=x}}}
  grow(){this.cap=this.cap*1.6|0;const g=(a,T,n)=>{const o=new T(this.cap*n);o.set(a);return o};this.P=g(this.P,Float32Array,3);this.N=g(this.N,Int8Array,4);this.C=g(this.C,Uint8Array,4);this.A=g(this.A,Float32Array,4)}
  v(x,y,z,nx,ny,nz,c,u,w,m,s){const k=this.k++;if(k>=this.cap)this.grow();const a=k*3,b=k*4;this.P[a]=x-this.ox;this.P[a+1]=y;this.P[a+2]=z-this.oz;this.N[b]=nx*127;this.N[b+1]=ny*127;this.N[b+2]=nz*127;this.C[b]=c[0];this.C[b+1]=c[1];this.C[b+2]=c[2];this.C[b+3]=255;this.A[b]=u;this.A[b+1]=w;this.A[b+2]=m;this.A[b+3]=s;return k}
  quad(a,b,c,d){this.i.push(a,b,c,a,c,d)}
  face(pts,n,c,uv,m,s){const k=pts.map((p,i)=>this.v(p[0],p[1],p[2],n[0],n[1],n[2],c,uv[i][0],uv[i][1],m,s));for(let i=2;i<k.length;i++)this.i.push(k[0],k[i-1],k[i])}
  wall(a,b,y0,y1,n,c,m,s,u0=0,base=y0){const L=Math.hypot(b[0]-a[0],b[1]-a[1]);this.face([[a[0],y0,a[1]],[b[0],y0,b[1]],[b[0],y1,b[1]],[a[0],y1,a[1]]],[n[0],0,n[1]],c,[[u0,y0-base],[u0+L,y0-base],[u0+L,y1-base],[u0,y1-base]],m,s)}
  box(cx,cz,ux,uz,hl,hw,y0,y1,c,m=0){const P=(s,t)=>[cx+ux*s-uz*t,cz+uz*s+ux*t],q=[P(-hl,-hw),P(hl,-hw),P(hl,hw),P(-hl,hw)],n=[[uz,-ux],[ux,uz],[-uz,ux],[-ux,-uz]];
    for(let i=0;i<4;i++)this.wall(q[i],q[(i+1)%4],y0,y1,n[i],c,m,0);this.face(q.map(p=>[p[0],y1,p[1]]),[0,1,0],c,[[0,0],[0,0],[0,0],[0,0]],m,0)}
  out(){const k=this.k;return{p:this.P.slice(0,k*3),n:this.N.slice(0,k*4),c:this.C.slice(0,k*4),a:this.A.slice(0,k*4),i:this.I.slice(0,this.q)}}}
const area=r=>{let s=0;for(let i=0;i<r.length-1;i++)s+=r[i][0]*r[i+1][1]-r[i+1][0]*r[i][1];return s/2};
const lenOf=p=>{let s=0;for(let i=1;i<p.length;i++)s+=Math.hypot(p[i][0]-p[i-1][0],p[i][1]-p[i-1][1]);return s};
function chaikin(p,k=2){while(k--){const o=[p[0]];for(let i=0;i<p.length-1;i++){const a=p[i],b=p[i+1];if(i)o.push([a[0]*.75+b[0]*.25,a[1]*.75+b[1]*.25]);if(i<p.length-2)o.push([a[0]*.25+b[0]*.75,a[1]*.25+b[1]*.75])}o.push(p[p.length-1]);p=o}return p}
function resample(p,step){const L=lenOf(p),n=Math.max(1,Math.round(L/step)),o=[];let i=0,acc=0,sl=Math.hypot(p[1][0]-p[0][0],p[1][1]-p[0][1]);
  for(let k=0;k<=n;k++){const d=L*k/n;while(acc+sl<d-1e-6&&i<p.length-2){acc+=sl;i++;sl=Math.hypot(p[i+1][0]-p[i][0],p[i+1][1]-p[i][1])}const t=sl?clamp((d-acc)/sl,0,1):0;o.push([mix(p[i][0],p[i+1][0],t),mix(p[i][1],p[i+1][1],t),d])}return o}
/* The cells of an n by n grid that lie inside a shape, as runs [a,b) of each row j: the same answer as inside() on every cell, but each side is met once a row. Asking every cell took 15 s for a river. */
function rows(rs,x0,z0,g,n,run){for(let j=0;j<n;j++){const y=z0+j*g,c=[];for(const r of rs)for(let i=0,k=r.length-1;i<r.length;k=i++){const a=r[i],b=r[k];if((a[1]>y)!==(b[1]>y))c.push((b[0]-a[0])*(y-a[1])/(b[1]-a[1])+a[0])}
  c.sort((a,b)=>a-b);for(let i=0;i+1<c.length;i+=2){const a=Math.max(0,Math.ceil((c[i]-x0)/g)),b=Math.min(n,Math.ceil((c[i+1]-x0)/g));if(b>a)run(j,a,b)}}}
function inside(x,y,rs){let c=false;for(const r of rs)for(let i=0,j=r.length-1;i<r.length;j=i++){const a=r[i],b=r[j];if((a[1]>y)!==(b[1]>y)&&x<(b[0]-a[0])*(y-a[1])/(b[1]-a[1])+a[0])c=!c}return c}
function bounds(r){let a=1e9,b=-1e9,c=1e9,d=-1e9;for(const p of r){if(p[0]<a)a=p[0];if(p[0]>b)b=p[0];if(p[1]<c)c=p[1];if(p[1]>d)d=p[1]}return[a,c,b,d]}
const cross=(a,b,c,d)=>{const r=[b[0]-a[0],b[1]-a[1]],s=[d[0]-c[0],d[1]-c[1]],k=r[0]*s[1]-r[1]*s[0];if(Math.abs(k)<1e-9)return false;const t=((c[0]-a[0])*s[1]-(c[1]-a[1])*s[0])/k,u=((c[0]-a[0])*r[1]-(c[1]-a[1])*r[0])/k;return t>0&&t<1&&u>0&&u<1};

/* ---------- elevation: smooth surface through blurred samples ---------- */
async function elevation(x0,z0,size,cell){ // returns h(x,z)
  const px=W.K/DN,c=cell*px,gx=Math.floor((x0+W.ox*W.K)/c)-3,gz=Math.floor((z0+W.oy*W.K)/c)-3,n=Math.ceil(size/c)+7,R=cell===1?2:0,m=n+2*R;
  const raw=new Float32Array(m*m),need=new Map();
  for(let j=0;j<m;j++)for(let i=0;i<m;i++){const X=(gx+i-R)*cell,Y=(gz+j-R)*cell,k=(X>>8)+'/'+(Y>>8);if(!need.has(k))need.set(k,dem(X>>8,Y>>8))}
  const got=new Map();for(const[k,p]of need)got.set(k,await p);
  for(let j=0;j<m;j++)for(let i=0;i<m;i++){const X=(gx+i-R)*cell,Y=(gz+j-R)*cell,d=got.get((X>>8)+'/'+(Y>>8));raw[j*m+i]=d?d[(Y&255)*256+(X&255)]:80}
  let g=raw;
  if(R){g=new Float32Array(n*n);const w=[1,4,6,4,1];for(let j=0;j<n;j++)for(let i=0;i<n;i++){let s=0;for(let b=0;b<5;b++)for(let a=0;a<5;a++)s+=raw[(j+b)*m+i+a]*w[a]*w[b];g[j*n+i]=s/256}}
  const bx=gx*c-W.ox*W.K,bz=gz*c-W.oy*W.K;
  return spline(g,n,bx,bz,c)}

/* ---------- which bridges rise, and the ramps up to them ---------- */
function lifts(lines){
  const ends=new Map(),key=(x,z)=>Math.round(x/3)+','+Math.round(z/3);
  const near=p=>{const o=[],i=Math.round(p[0]/3),j=Math.round(p[1]/3);for(let a=-1;a<2;a++)for(let b=-1;b<2;b++)for(const e of ends.get((i+a)+','+(j+b))||[])if(Math.hypot(e.p[0]-p[0],e.p[1]-p[1])<1.6)o.push(e);return o};
  const box=lines.map(l=>bounds(l.p));
  for(const l of lines){l.len=lenOf(l.p);l.lift=[];l.up=0;for(const e of[0,1]){const p=e?l.p[l.p.length-1]:l.p[0],k=key(...p);if(!ends.has(k))ends.set(k,[]);ends.get(k).push({l,e,p})}}
  const Q=[];
  lines.forEach((l,i)=>{if(!l.br||l.c==='path')return;let hit=false;const a=box[i];
    for(let j=0;j<lines.length&&!hit;j++){const m=lines[j],b=box[j];if(m.br||m.c==='path'||m.c==='track'||b[0]>a[2]||b[2]<a[0]||b[1]>a[3]||b[3]<a[1])continue;
      for(let u=0;u<l.p.length-1&&!hit;u++)for(let v=0;v<m.p.length-1;v++)if(cross(l.p[u],l.p[u+1],m.p[v],m.p[v+1])){hit=true;break}}
    l.up=hit?(l.c==='motorway'||l.c==='trunk'?5:6.2):.5;if(hit){const R=l.c==='motorway'||l.c==='trunk'?260:130;Q.push([l,0,l.up,R,0],[l,1,l.up,R,0])}});
  let guard=0;
  while(Q.length&&guard++<900){const[l,e,L,R,d]=Q.shift(),p=e?l.p[l.p.length-1]:l.p[0];
    for(const n of near(p)){const m=n.l;if(m===l||m.br&&m.up>1||m.lift.some(q=>q.e===n.e&&q.d<=d+.1))continue;m.lift.push({e:n.e,L,R,d});if(d+m.len<R)Q.push([m,1-n.e,L,R,d+m.len])}}}
const liftAt=(l,s)=>{if(l.br&&l.up>1)return l.up;let h=l.up;for(const q of l.lift){const d=q.d+(q.e?l.len-s:s);if(d<q.R)h=Math.max(h,q.L*smooth(1-d/q.R))}return h};

/* ---------- buildings ---------- */
/* Rule: a rendered wall within 40 km of a city measured has one of that city's own colours: green and blue against red, palest to warmest. Measured once on street photos crossed with IGN's buildings (tools/world3d/facade_colours.py); the photos' brightness says nothing of the paint, so it is not kept.
   Source: Panoramax pictures under Etalab 2.0, by the cities and IGN, December 2026. */
const TOWN=[[45.189,5.726,[[.96,.94],[.92,.89],[.91,.83],[.89,.8],[.84,.75],[.81,.64]]],[50.632,3.058,[[.98,.94],[.97,.92],[.97,.89],[.94,.86],[.93,.83],[.85,.74]]],[45.764,4.836,[[.97,.94],[.95,.93],[.94,.89],[.92,.86],[.91,.82],[.88,.74]]],[43.296,5.376,[[.98,.94],[.95,.9],[.95,.86],[.93,.83],[.92,.8],[.89,.74]]],[43.61,3.876,[[.98,.97],[.96,.94],[.95,.92],[.93,.9],[.93,.88],[.93,.84]]],[43.7,7.272,[[.95,.89],[.92,.82],[.91,.76],[.89,.73],[.85,.68],[.84,.62]]],[48.583,7.75,[[.99,.98],[.96,.93],[.94,.89],[.93,.86],[.9,.83],[.82,.73]]],[43.604,1.444,[[.94,.91],[.94,.85],[.9,.83],[.87,.79],[.86,.75],[.81,.7]]]];
const townColours=(lo,la)=>{let b=40,t=null;for(const c of TOWN){const d=Math.hypot((lo-c[1])*Math.cos(la*Math.PI/180),la-c[0])*111.3;if(d<b){b=d;t=c[2]}}return t};
const render=(t,k)=>{const c=t[k|0],v=214+26*(k%1);return[v,v*c[0],v*c[1]]};
const PLASTER=[[232,222,202],[222,208,182],[240,235,224],[214,200,176],[228,214,190],[236,226,196]],BRICK=[[166,92,70],[178,104,80],[150,82,64],[186,116,90]];
const SLATE=[[74,80,92],[84,88,98],[64,70,82]],TILE=[[138,82,62],[156,92,68],[122,76,60],[112,84,72]];
function obb(r){let best=null;for(let i=0;i<r.length-1;i++){const dx=r[i+1][0]-r[i][0],dy=r[i+1][1]-r[i][1],l=Math.hypot(dx,dy);if(l<1)continue;const x=dx/l,y=dy/l;let a=1e9,b=-1e9,c=1e9,d=-1e9;
  for(const p of r){const s=p[0]*x+p[1]*y,t=-p[0]*y+p[1]*x;a=Math.min(a,s);b=Math.max(b,s);c=Math.min(c,t);d=Math.max(d,t)}const A=(b-a)*(d-c);if(!best||A<best.A)best={A,x,y,a,b,c,d}}return best}
function gable(m,o,a,b,c,d,y,eave,pitch,wall,mat,roof,s,hip){ // rectangle in the building's own axes
  let{x,y:yy}=o;if(b-a<d-c){[x,yy,a,b,c,d]=[-yy,x,c,d,-b,-a]}
  const P=(u,t,h)=>[u*x-t*yy,h,u*yy+t*x],mid=(c+d)/2,hw=(d-c)/2,rh=Math.min(hw*pitch,16),top=y+eave+rh,e=.35,ov=.28,hp=hip?hw*.8:0,ny=1/Math.hypot(1,pitch),nh=pitch*ny;
  for(const g of[-1,1]){const t=mid+g*(hw+e),yb=y+eave-e*pitch,L=b-a,sl=(hw+e)/ny;const q=[P(a-ov,t,yb),P(b+ov,t,yb),P(b+ov-hp,mid,top),P(a-ov+hp,mid,top)];
    m.face(q,[-yy*g*nh,ny,x*g*nh],roof,[[0,0],[L,0],[L-hp,sl],[hp,sl]],5,s);
    m.face([P(a-ov,t,yb-.16),P(b+ov,t,yb-.16),P(b+ov,t,yb),P(a-ov,t,yb)],[-yy*g,0,x*g],[236,232,222],[[0,0],[0,0],[0,0],[0,0]],0,s)}
  for(const g of[-1,1]){const u=g<0?a:b;if(hip){const q=[P(u+g*ov,mid-hw-e,y+eave-e*pitch),P(u+g*ov,mid+hw+e,y+eave-e*pitch),P(u+g*(ov-hp),mid,top)];m.face(q,[x*g*.7,.7,yy*g*.7],roof,[[0,0],[2*hw,0],[hw,hw]],5,s)}
    else m.face([P(u,c,y+eave),P(u,d,y+eave),P(u,mid,top-.05)],[x*g,0,yy*g],wall,[[0,0],[2*hw,0],[hw,rh]],mat===1?6:7,s)}
  return{P,mid,a,b,top}}
/** A building in the shape the laser measured, over squares some metre wide laid along its own length: roofs smooth, every drop an upright wall. [B.g]: heights above the ground (surveyed). */
function measured(m,B,H,cx,cz,wall){const R=B.r,o=R[0],q=B.g,s=.5,y=H(cx,cz);let ux,uz,a=1e9,b=-1e9,c=1e9,d=-1e9;
  /* the way most of its walls run, square corners counted as one: the smallest box about a cathedral lies askew */
  {let best=-1;const E=[];for(let i=1;i<o.length;i++){const dx=o[i][0]-o[i-1][0],dz=o[i][1]-o[i-1][1],l=Math.hypot(dx,dz);if(l>.3)E.push([Math.atan2(dz,dx),l])}
    for(let k=0;k<90;k++){const t=k*Math.PI/180;let w=0;for(const[e,l]of E){const f=Math.abs(Math.sin((e-t)*2));if(f<.14)w+=l*(1-f*4)}if(w>best){best=w;ux=Math.cos(t);uz=Math.sin(t)}}
    for(const p of o){const u=p[0]*ux+p[1]*uz,t=-p[0]*uz+p[1]*ux;a=Math.min(a,u);b=Math.max(b,u);c=Math.min(c,t);d=Math.max(d,t)}}
  const st=Math.max(1.1,Math.sqrt((b-a)*(d-c)/4200)),nx=Math.max(1,Math.round((b-a)/st)),nz=Math.max(1,Math.round((d-c)/st)),sx=(b-a)/nx,sz=(d-c)/nz,X=(u,t)=>[u*ux-t*uz,u*uz+t*ux];
  const at=(x,z)=>{const u=clamp(x-q.x-.5,0,q.w-1.001),v=clamp(z-q.z-.5,0,q.h-1.001),i=u|0,j=v|0,k=j*q.w+i,g=q.g;return mix(mix(g[k],g[k+1],u-i),mix(g[k+q.w],g[k+q.w+1],u-i),v-j)};
  let h=new Float32Array(nx*nz);const G=(i,j)=>i<0||j<0||i>=nx||j>=nz?0:h[j*nx+i];
  for(let j=0;j<nz;j++)for(let i=0;i<nx;i++){const p=X(a+(i+.5)*sx,c+(j+.5)*sz);h[j*nx+i]=inside(p[0],p[1],R)?Math.max(2.5,at(p[0],p[1])):0}
  /* The survey is read as a few clean volumes, not copied: squares within 2.6 m of their neighbour are one roof (R0 its number); a piece under 30 square metres (a pinnacle, a flying buttress) goes to what it touches most, edges are straightened by the majority about each square, and each roof is evened out by itself. */
  const M=nx*nz,D=2.6,R0=new Int32Array(M),near=k=>{const i=k%nx,o=[];if(i)o.push(k-1);if(i<nx-1)o.push(k+1);if(k>=nx)o.push(k-nx);if(k<M-nx)o.push(k+nx);return o};
  const raw=h.slice(),size=[0];const label=()=>{R0.fill(0);size.length=1;for(let k=0;k<M;k++)if(h[k]&&!R0[k]){const id=size.length,st=[k];R0[k]=id;let n=0;while(st.length){const e=st.pop();n++;for(const w of near(e))if(h[w]&&!R0[w]&&Math.abs(h[w]-h[e])<D){R0[w]=id;st.push(w)}}size.push(n)}};label();
  // a square given to roof [id] takes the height of that roof's squares about it
  const give=(k,id)=>{let t=0,n=0;const i=k%nx,j=k/nx|0;for(let v=-2;v<3;v++)for(let u=-2;u<3;u++)if(i+u>=0&&i+u<nx&&j+v>=0&&j+v<nz){const w=(j+v)*nx+i+u;if(R0[w]===id&&w!==k){t+=h[w];n++}}if(n){R0[k]=id;h[k]=t/n}};
  {const min=30/(sx*sz);for(let r=0;r<14;r++){let c=0;const E=[];for(let k=0;k<M;k++)if(R0[k]&&size[R0[k]]<min){const n={};for(const w of near(k))if(R0[w]&&size[R0[w]]>=min)n[R0[w]]=(n[R0[w]]||0)+1;const id=Object.keys(n).sort((a,b)=>n[b]-n[a])[0];if(id)E.push([k,+id])}for(const e of E){give(...e);c++}if(!c)break}
    for(let r=0;r<6;r++){const E=[];for(let j=0;j<nz;j++)for(let i=0;i<nx;i++){const k=j*nx+i,n={};for(let v=-2;v<3;v++)for(let u=-2;u<3;u++){const w=i+u<0||j+v<0||i+u>=nx||j+v>=nz?0:R0[(j+v)*nx+i+u];n[w]=(n[w]||0)+1}const id=+Object.keys(n).sort((a,b)=>n[b]-n[a])[0];if(id!==R0[k]&&n[id]>13)E.push([k,id])}for(const[k,id]of E)if(id)give(k,id);else{R0[k]=0;h[k]=0}if(!E.length)break}
    /* Each roof then is planes from its gutter up to its ridge, both at the heights measured: a square stands by its distance to the roof's free edge, one against something higher (an aisle by its nave) leans on it. */
    const V=new Map();for(let k=0;k<M;k++)if(R0[k]){let q=V.get(R0[k]);if(!q)V.set(R0[k],q={c:[],e:[],l:[]});q.c.push(k);const i=k%nx,j=k/nx|0;let edge=0;for(const[u,v]of[[1,0],[-1,0],[0,1],[0,-1]]){const x=i+u,z=j+v,w=x<0||z<0||x>=nx||z>=nz?-1:z*nx+x;if(w<0||!R0[w]||R0[w]!==R0[k]&&h[w]<h[k]){q.e.push([i+u/2,j+v/2]);edge=1}}if(edge)q.l.push(h[k])}
    const f=h.slice(),pct=(a,t)=>a[clamp(a.length*t|0,0,a.length-1)];
    for(const{c,e,l}of V.values()){const hs=c.map(k=>h[k]).sort((a,b)=>a-b);if(!e.length){const v=pct(hs,.5);for(const k of c)f[k]=v;continue}
      l.sort((a,b)=>a-b);const eave=pct(l,.4),top=pct(hs,.93),di=c.map(k=>{const i=k%nx,j=k/nx|0;let d=1e9;for(const[u,v]of e){const q=((i-u)*sx)**2+((j-v)*sz)**2;if(q<d)d=q}return Math.sqrt(d)}),dm=pct([...di].sort((a,b)=>a-b),.97)*.92||1,up=top-eave<1.5?0:top-eave;
      c.forEach((k,n)=>f[k]=eave+up*Math.min(1,di[n]/dm))}
    h=f}
  const same=(i,j,p,r)=>i+p>=0&&j+r>=0&&i+p<nx&&j+r<nz&&R0[(j+r)*nx+i+p]===R0[j*nx+i];
  // a square's corner: the mean of the squares about it that are of its roof
  const K=(i,j,u,v)=>{const e=G(i,j);let t=e,k=1;for(const[p,r]of[[u,0],[0,v],[u,v]]){if(same(i,j,p,r)){t+=G(i+p,j+r);k++}}return t/k};
  /* a church's roof: the photo's colour where it is plainly tile or copper, else slate; from above the photo is mostly shade */
  const pr=B.roof,rc=!B.lancets?pr||[98,102,110]:pr&&pr[0]>pr[2]*1.35&&pr[0]>95?pr.map(v=>Math.min(200,v*1.15)):pr&&pr[1]>pr[0]*1.06&&pr[1]>pr[2]?[104,142,126]:[136,142,154];let lo=y;for(const p of o)lo=Math.min(lo,H(p[0],p[1]));lo-=.6;
  const P=(u,t,e)=>{const p=X(a+u*sx,c+t*sz);return[p[0],y+e,p[1]]};
  for(let j=0;j<nz;j++)for(let i=0;i<nx;i++){const e=G(i,j);if(!e)continue;const q=[K(i,j,-1,-1),K(i,j,1,-1),K(i,j,1,1),K(i,j,-1,1)],gu=(q[1]+q[2]-q[0]-q[3])/2/sx,gv=(q[2]+q[3]-q[0]-q[1])/2/sz,L=Math.hypot(gu,gv,1);
    const n=[-(gu*ux-gv*uz)/L,1/L,-(gu*uz+gv*ux)/L],along=Math.abs(gu)>Math.abs(gv);m.face([P(i,j,q[0]),P(i+1,j,q[1]),P(i+1,j+1,q[2]),P(i,j+1,q[3])],n,rc,[[i,j],[i+1,j],[i+1,j+1],[i,j+1]].map(([u,v])=>along?[v*sz,u*sx*1.5]:[u*sx,v*sz*1.5]),5,s);
    // the drop to each neighbour lower than this one
    for(const[du,dv,k0,k1,p0,p1]of[[1,0,1,2,[i+1,j],[i+1,j+1]],[-1,0,3,0,[i,j+1],[i,j]],[0,1,2,3,[i+1,j+1],[i,j+1]],[0,-1,0,1,[i,j],[i+1,j]]]){const w=G(i+du,j+dv);if(w>=e)continue;
      const b0=w?w-.8:lo-y,t0=q[k0],t1=q[k1];if(same(i,j,du,dv))continue;
      const g=[du*ux-dv*uz,du*uz+dv*ux],l=du?sz:sx,u0=du?j*sz:i*sx;m.face([P(...p0,b0),P(...p1,b0),P(...p1,t1),P(...p0,t0)],[g[0],0,g[1]],wall,[[u0,b0],[u0+l,b0],[u0+l,t1],[u0,t0]],4,s)}}
  // Spires and slender towers, too steep to be a roof above: what stood 9 m or more over the volume kept and tops the whole building by 5 (a buttress does not), as an eight-sided shaft and its point
  {const T=new Uint8Array(M),all=h.reduce((a,b)=>Math.max(a,b),0);for(let k=0;k<M;k++){if(T[k]||!(raw[k]-h[k]>9))continue;const st=[k],c=[];T[k]=1;while(st.length){const e=st.pop();c.push(e);for(const w of near(e))if(!T[w]&&raw[w]-h[w]>9){T[w]=1;st.push(w)}}
    const A=c.length*sx*sz;if(A<5)continue;const v=c.map(e=>raw[e]).sort((a,b)=>a-b),top=v[v.length-1];if(top<all+5)continue;const lowest=Math.min(...c.map(e=>h[e]))||0,W=c.map(e=>raw[e]-h[e]),w=W.reduce((a,b)=>a+b),R1=clamp(Math.sqrt(A/2.83),1.2,9);
    const cu=c.reduce((t,e,i)=>t+(e%nx+.5)*W[i],0)/w,cv=c.reduce((t,e,i)=>t+((e/nx|0)+.5)*W[i],0)/w,mid=Math.max(lowest+2,Math.min(v[v.length*.35|0],top-R1*2.2)),C=(q,r,e)=>P(cu+Math.cos(q)*r/sx,cv+Math.sin(q)*r/sz,e);
    for(let q=0;q<8;q++){const a0=(q-.5)*Math.PI/4,a1=(q+.5)*Math.PI/4,g=[Math.cos(q*Math.PI/4),Math.sin(q*Math.PI/4)],n=[g[0]*ux-g[1]*uz,0,g[0]*uz+g[1]*ux],l=R1*.765;
      m.face([C(a0,R1,lowest-1),C(a1,R1,lowest-1),C(a1,R1,mid),C(a0,R1,mid)],n,wall,[[0,0],[l,0],[l,mid-lowest],[0,mid-lowest]],4,s);m.face([C(a0,R1*1.06,mid),C(a1,R1*1.06,mid),C(q*Math.PI/4,.05,top+1)],[n[0]*.95,.3,n[2]*.95],top-mid>18?wall:rc,[[0,0],[l,0],[l/2,top-mid]],top-mid>18?4:5,s);
      if(B.lancets&&R1>2){const p=C(a0,R1,0),e=C(a1,R1,0),L=Math.hypot(e[0]-p[0],e[2]-p[2]);if(L>=1.5)slit(m,p,e,L,n,y+lowest+(mid-lowest)*.45,y+lowest+(mid-lowest)*.88,s)}}}}
  // windows along each straight run of wall, the low ones and those above the side roofs
  if(B.lancets)for(const[du,dv]of[[1,0],[-1,0],[0,1],[0,-1]]){const A=du?nx:nz,N=du?nz:nx,l=du?sz:sx,g=[du*ux-dv*uz,du*uz+dv*ux];
    for(let r=0;r<A;r++){let from=-1,top=0,bot=0;const get=k=>du?[G(r,k),G(r+du,k)]:[G(k,r),G(k,r+dv)];
      for(let k=0;k<=N;k++){const[e,w]=k<N?get(k):[0,0],ok=e-w>4;if(from>=0&&(!ok||Math.abs(e-top/(k-from))>D||Math.abs(w-bot/(k-from))>D)){const n=k-from,t=top/n,f=bot/n,side=(du||dv)>0?1:0,p=du?P(r+side,from,0):P(from,r+side,0),q=du?P(r+side,k,0):P(k,r+side,0),L=n*l;
          lancets(m,[p[0],p[2]],(q[0]-p[0])/L,(q[2]-p[2])/L,L,g,y+f,()=>t-f,s,wall);from=-1}
        if(ok){if(from<0){from=k;top=bot=0}top+=e;bot+=w}}}}}
/* Rule: a church's walls carry tall pointed windows, one every 6 m or so with a stone bar up its middle, and a stepped buttress between two; none on a wall too short for it. [top]: the wall's height. */
function slit(m,p,e,L,n,b0,b1,s){if(b1-b0<2)return;const w=L*.2,X=(o,v)=>[mix(p[0],e[0],.5+o/L)+n[0]*.08,v,mix(p[2],e[2],.5+o/L)+n[2]*.08],Z=[0,0];m.face([X(-w,b0),X(w,b0),X(w,b1),X(0,b1+w*1.8),X(-w,b1)],n,[52,64,84],[Z,Z,Z,Z,Z],0,s)}
function lancets(m,a,dx,dz,l,n,y,top,s,wall){if(l<3.6)return;const N=Math.max(1,Math.round(l/6)),hh=top(l/2),bay=l/N;if(hh<4)return;
  const w=Math.min(1.7,hh*.09+.3,bay*.27),b0=y+hh*.2,b1=y+Math.min(hh*.84-w*1.9,hh*.74),Z=[0,0],J=[[.3,.05,[206,196,172]],[0,.1,[52,64,84]]];if(b1-b0<w)return;
  for(let k=0;k<N;k++){const c=(k+.5)*bay,P=(o,v,e)=>[a[0]+dx*(c+o)+n[0]*e,v,a[1]+dz*(c+o)+n[1]*e],F=(p,q)=>m.face(p,[n[0],0,n[1]],q,p.map(()=>Z),0,s);
    for(const[g,e,q]of J){const W=w+g;F([P(-W,b0-g,e),P(W,b0-g,e),P(W,b1,e),P(-W,b1,e)],q);F([P(-W,b1,e),P(W,b1,e),P(W*.62,b1+W*1.05,e),P(-W*.62,b1+W*1.05,e)],q);F([P(-W*.62,b1+W*1.05,e),P(W*.62,b1+W*1.05,e),P(0,b1+W*1.75,e)],q)}
    if(w>.7)F([P(-.09,b0,.14),P(.09,b0,.14),P(.09,b1+w*1.6,.14),P(-.09,b1+w*1.6,.14)],J[0][2])}
  if(wall&&hh>7)for(let k=0;k<=N;k++){const c=clamp(k*bay,.45,l-.45);for(const[d,t]of[[1.3,.55],[.7,.86]])m.box(a[0]+dx*c+n[0]*d/2,a[1]+dz*c+n[1]*d/2,dx,dz,.42,d/2,y-.5,y+hh*t,wall,4)}}
function building(m,B,H,bound,wl,street){
  const R=B.r,o=R[0],A=Math.abs(area(o));if(A<5||o.length<4)return null;const bb=bounds(o),cx=(bb[0]+bb[2])/2,cz=(bb[1]+bb[3])/2;if(!bound(cx,cz))return null;
  const r=rng(Math.round(cx*7)*92821^Math.round(cz*7)*68917),s=r(),y=H(cx,cz),h0=B.h0,bx=obb(o);if(!bx)return null;
  let lo=y;for(const p of o)lo=Math.min(lo,H(p[0],p[1]));lo-=.6;
  const I=B.ign,small=I?(I.use==='Annexe'||A<24):A<30,known=!!I||Math.abs(B.h-5)>.01,relig=I&&(I.use==='Religieux'||/Eglise|Chapelle|Château/.test(I.nat)),shed=I?!relig&&((/Agricole|Industriel/.test(I.use)||(/industriel|agricole/i.test(I.nat)||I.light)&&(B.ind||B.h<9&&I.fl<2))&&A>90||A>900&&B.h<14&&!relig&&I.fl<3&&I.use!=='Résidentiel'&&I.use2!=='Résidentiel'&&(B.ind||/Sportif/.test(I.use)||B.h<8&&/Commercial/.test(I.use)) /* Rule: big and low is a shed on business land, for sports, or as a shop under 8 m (IGN files a town hall under commerce too); elsewhere it is a school, an office or a hall, with walls and windows */):A>700&&B.h<13,mw=I&&I.wall,rg=B.gs?rng(B.gs):r /* houses in a row are built alike */,bk=B.brk??.42,brick=/[1-6]/.test(mw||'')?mw==='4'&&(bk>.3||rg()<.15):rg()<bk,W1=B.tc&&!relig&&!brick&&mw!=='6'?render(B.tc,rg()*6):relig||mw==='1'||mw==='2'?[[204,192,168],[194,184,160],[212,202,182]][rg()*3|0]:mw==='6'?[128,92,66]:brick?BRICK[rg()*4|0]:PLASTER[rg()*6|0],mat=shed?3:small||relig||mw==='6'?4:brick?1:2;
  if(B.g){B.lancets=relig;measured(m,B,H,cx,cz,relig||!B.tc?[[228,217,194],[220,208,184],[234,225,206]][r()*3|0]:W1);return{bb,cx,cz,mat:4}}
  let h=known?B.h:shed?7+r()*3:small?2.5:A>260?6.4+r()*2:4+(r()<.55?2.6:0)+r()*.6;
  const col=shed?[[206,210,212],[188,196,202],[214,206,190],[170,184,192]][r()*4|0]:W1,sg=area(o)>0?1:-1;
  const pitched=!h0&&(I?I.rise>.7:h<16&&!shed)&&bx.d-bx.c>2.2&&bx.b-bx.a>2.2,roof=B.roof||(I&&I.roof==='1'?TILE[r()*4|0]:I&&I.roof==='2'?SLATE[r()*3|0]:r()<.55?SLATE[r()*3|0]:TILE[r()*4|0]);
  let rects=null;
  if(pitched){ // split the footprint into rectangles so L- and U-shaped farms get real ridges
    const q=o.slice(0,-1).map(p=>[p[0]*bx.x+p[1]*bx.y,-p[0]*bx.y+p[1]*bx.x]);const uniq=v=>{v.sort((a,b)=>a-b);const o=[v[0]];for(const k of v)if(k-o[o.length-1]>1.1)o.push(k);return o};
    const xs=uniq(q.map(p=>p[0])),ys=uniq(q.map(p=>p[1]));
    if(xs.length>1&&ys.length>1&&xs.length<12&&ys.length<12){const nx=xs.length-1,ny=ys.length-1,g=[];q.push(q[0]);let left=0;
      for(let j=0;j<ny;j++)for(let i=0;i<nx;i++){const k=inside((xs[i]+xs[i+1])/2,(ys[j]+ys[j+1])/2,[q])?1:0;g.push(k);left+=k}
      const done=g.map(()=>0);rects=[];while(left>0&&rects.length<6){let best=null;for(let j=0;j<ny;j++)for(let i=0;i<nx;i++)for(let b=j;b<ny;b++)for(let a=i;a<nx;a++){let ok=true,nw=0;for(let v=j;v<=b&&ok;v++)for(let u=i;u<=a;u++){if(!g[v*nx+u]){ok=false;break}if(!done[v*nx+u])nw+=(xs[u+1]-xs[u])*(ys[v+1]-ys[v])}if(!ok)break;if(nw&&(!best||nw>best.nw))best={nw,i,j,a,b}}
        if(!best)break;for(let v=best.j;v<=best.b;v++)for(let u=best.i;u<=best.a;u++)if(!done[v*nx+u]){done[v*nx+u]=1;left--}
        if(xs[best.a+1]-xs[best.i]>1.8&&ys[best.b+1]-ys[best.j]>1.8)rects.push([xs[best.i],xs[best.a+1],ys[best.j],ys[best.b+1]])}}}
  let pitch=.62+r()*.42;if(I&&rects&&rects.length){const hw=Math.max(...rects.map(q=>Math.min(q[1]-q[0],q[3]-q[2])))/2;pitch=clamp(I.rise/hw,.12,2.2)}const rise=rects?Math.min(...rects.map(q=>Math.min(q[1]-q[0],q[3]-q[2])))/2*pitch:0;
  if(rects&&known&&!I)h=Math.max(2.6,h-Math.min(rise,h*.4));
  // Rule: a house's floors follow its height to the eaves (under 3.6 m one, under 6.6 m two, under 10 m three, then one every 3.2 m) and share it evenly, so no row of windows is cut at the top.
  // The floor's height rides in the whole part of the seed the walls carry (tenths of a metre): the page's shader reads it there.
  /* Rule: a town block (10 m and more) has the floors the record counts, where they fit its height. Its wall on a street carries shops on the ground floor when the record says housing and trade share it, else a stone base; the seed's hundreds say which: 1 a block, 2 with shops. */
  const nfl=h<3.6?1:h<6.6?2:h<10?3:I&&I.fl&&h/I.fl>2.5&&h/I.fl<4.2?I.fl:Math.round(h/3.2),trade=I&&[I.use,I.use2].sort().join()==='Commercial et services,Résidentiel',sF=s+Math.round(clamp(h/nfl,2.4,4.2)*10);
  for(const ring of R){let u=0;const g=area(ring)>0?1:-1,f=ring===o?1:-1;for(let i=0;i<ring.length-1;i++){const a=ring[i],b=ring[i+1],l=Math.hypot(b[0]-a[0],b[1]-a[1]);if(l<.05)continue;const n=[g*f*(b[1]-a[1])/l,-g*f*(b[0]-a[0])/l];
    if(wl&&f>0&&l>=3&&!small)wl.push(m.k,(a[0]+b[0])/2-m.ox,(a[1]+b[1])/2-m.oz,n[0],n[1],l,h,(b[0]-a[0])/l*n[1]-(b[1]-a[1])/l*n[0]>0?1:0);
    /* Rule: a wall carries a whole number of window bays, stretched a little to fit, so none is cut at its end; a wall too short for one has none. The bay's width is the shader's own (3 to 4 m by the seed). */
    const gx=3+((s*7.3)%1),fk=sF+(h<10||h0?0:trade&&f>0&&street((a[0]+b[0])/2+n[0]*3,(a[1]+b[1])/2+n[1]*3)&&Math.abs(H((a[0]+b[0])/2,(a[1]+b[1])/2)-y)<1?200:100),nb=Math.round(l/gx/(h>=10?.8:1)), /* a town block's bays stand closer than a house's: 2.4 to 3.2 m on the street photos compared */y0=h0?y+h0:lo,y1=y+h;
    if((mat===1||mat===2)&&nb<1)m.wall(a,b,y0,y1,n,col,mat===1?6:7,sF,0,y);
    else if(mat===1||mat===2){const U=nb*gx;m.face([[a[0],y0,a[1]],[b[0],y0,b[1]],[b[0],y1,b[1]],[a[0],y1,a[1]]],[n[0],0,n[1]],col,[[0,y0-y],[U,y0-y],[U,y1-y],[0,y1-y]],mat,fk)}
    else m.wall(a,b,y0,y1,n,col,mat,sF,0,y);
    if(relig)lancets(m,a,(b[0]-a[0])/l,(b[1]-a[1])/l,l,n,y+(h0||0),()=>h-(h0||0),s);
    u+=l}}
  if(rects&&rects.length){for(const q of rects){const g=gable(m,bx,...q,y,h,pitch,col,mat===4?4:mat,roof,sF,r()<.18&&!small&&!shed);
      if(!small&&!shed&&!relig&&r()<.75){const u=g.a+(g.b-g.a)*(.12+r()*.76),p=g.P(u,g.mid+.4,0);m.box(p[0],p[2],bx.x,bx.y,.42,.32,g.top-1.1,g.top+.95,[150,92,72],1)}}}
  else{const flat=[],holes=[];R.forEach((q,i)=>{if(i)holes.push(flat.length/2);for(let k=0;k<q.length-1;k++)flat.push(q[k][0],q[k][1])});const t=earcut(flat,holes),rc=B.roof||(shed?[156,162,168]:[120,122,128]),b=m.k;
    for(let i=0;i<flat.length;i+=2)m.v(flat[i],y+h,flat[i+1],0,1,0,rc,flat[i],flat[i+1],10,s);for(const i of t)m.i.push(b+i);
    if(!shed&&h>9)for(let i=0;i<o.length-1;i++){const a=o[i],b=o[i+1],l=Math.hypot(b[0]-a[0],b[1]-a[1])||1;m.wall(a,b,y+h,y+h+.7,[sg*(b[1]-a[1])/l,-sg*(b[0]-a[0])/l],col,0,s)}}
  return{bb,cx,cz,mat}}

/* ---------- one chunk ---------- */
/** What Gemini saw along the streets driven (the phone's Road watch), each [kind, x, z, heading, length, colour]: set by the page. */
let SEEN=[];
async function build(tx,ty,hi,P){
  const S=W.S,x0=(tx/N-W.ox)*W.K,z0=(ty/N-W.oy)*W.K,own=tx+'/'+ty,jobs=[];
  for(let j=-1;j<2;j++)for(let i=-1;i<2;i++)jobs.push(i||j?vec(tx+i,ty+j).catch(()=>null):vec(tx,ty));
  const all0=Promise.all([fineTerrain(x0-300,z0-300,S+600).catch(()=>elevation(x0-300,z0-300,S+600,1)),ign(tx,ty).catch(()=>null),ortho(tx,ty,hi?17:16,P).catch(()=>null),...jobs]),sharp=Q<=1?sharpPhoto(tx,ty).catch(()=>null):null /* asked last: what the square cannot do without goes first */,[hb,I,photo,...T]=await all0,me=T[4],all=T.filter(Boolean),rand=rng(tx*73856093^ty*19349663);
  const lines=all.flatMap(t=>t.lines.map(l=>({...l})));lifts(lines);
  const inb=(x,z,m=0)=>x>=x0-m&&z>=z0-m&&x<x0+S+m&&z<z0+S+m;

  // roads → smoothed, evenly spaced points with a height
  const roads=[];lines.forEach((l,id)=>{const b=bounds(l.p);if(b[0]>x0+S+40||b[2]<x0-40||b[1]>z0+S+40||b[3]<z0-40)return;
    l.id=id+1;l.w=l.c==='path'?1.5:l.c==='rail'?3:l.ramp?RAMP:ROAD[l.c][0];if(l.one&&!l.ramp&&ROAD[l.c]&&!/motorway|trunk/.test(l.c))l.w*=.72;l.rank=l.c==='path'?-2:l.c==='rail'?-1.5:ROAD[l.c][1]-(l.ramp?.5:0);
    const p=resample(l.p.length>2?chaikin(l.p):l.p,5),L=p[p.length-1][2]||1;
    l.q=p.map(([x,z,d])=>({x,z,d,y:hb(x,z)+liftAt(l,d/L*l.len)}));if(l.br&&l.c==='path'){const a=l.q[0].y,b=l.q[l.q.length-1].y;for(const q of l.q)q.y=Math.max(q.y,mix(a,b,q.d/L))} /* a footbridge goes straight from bank to bank */
    l.q.forEach((q,i)=>{const a=l.q[Math.max(0,i-1)],b=l.q[Math.min(l.q.length-1,i+1)],k=Math.hypot(b.x-a.x,b.z-a.z)||1;q.tx=(b.x-a.x)/k;q.tz=(b.z-a.z)/k});roads.push(l)});

  // surveyed altitude and width of each road, bridges included
  if(I&&I.road&&I.road.length){const hs=new Map(),C=16;for(const f of I.road){const p=f.properties,pos=parseInt(p.position_par_rapport_au_sol)||0;if(pos<0||/Sentier|Escalier/.test(p.nature))continue;for(const l of linesOf(f.geometry))for(let i=1;i<l.length;i++){const a=l[i-1],b=l[i],L=Math.hypot(b[0]-a[0],b[1]-a[1]);if(L<.3||!(a[2]>-60&&b[2]>-60))continue;const e={a,b,L,pos,w:p.largeur_de_chaussee,n:p.nombre_de_voies,ux:(b[0]-a[0])/L,uz:(b[1]-a[1])/L},seen=new Set();for(let d=0;d<=L+7;d+=7){const t=Math.min(1,d/L),k=Math.floor(mix(a[0],b[0],t)/C)+','+Math.floor(mix(a[1],b[1],t)/C);if(!seen.has(k)){seen.add(k);if(!hs.has(k))hs.set(k,[]);hs.get(k).push(e)}}}}
    for(const l of roads){if(l.c==='path'||l.c==='rail')continue;const Y=[],ws=[],ln=[];for(const q of l.q){const cx=Math.floor(q.x/C),cz=Math.floor(q.z/C);let best=null,bs=11;for(let u=-1;u<2;u++)for(let v=-1;v<2;v++)for(const e of hs.get((cx+u)+','+(cz+v))||[]){const c=Math.abs(e.ux*q.tx+e.uz*q.tz);if(c<.72)continue;const t=clamp(((q.x-e.a[0])*e.ux+(q.z-e.a[1])*e.uz)/e.L,0,1),d=Math.hypot(mix(e.a[0],e.b[0],t)-q.x,mix(e.a[1],e.b[1],t)-q.z)+(1-c)*10+((e.pos>0)!==!!l.br?5:0);if(d<bs){bs=d;best=[e,t]}}
        Y.push(best?mix(best[0].a[2],best[0].b[2],best[1]):NaN);if(best&&best[0].w){ws.push(best[0].w);ln.push(best[0].n||0)}}
      if(ws.length>l.q.length*.4){ws.sort((a,b)=>a-b);const w=ws[ws.length>>1];if(l.rank<5)l.w=clamp(w,2.8,14);else if(!l.ramp&&Math.max(...ln)>=3)l.w=14.9}
      const ok=Y.map((y,i)=>y===y?i:-1).filter(i=>i>=0);if(!ok.length)continue;l.z=true;for(let i=0,k=0;i<Y.length;i++){if(Y[i]===Y[i])continue;while(k<ok.length&&ok[k]<i)k++;const a=ok[k-1],b=ok[k];const g=j=>Y[j]-hb(l.q[j].x,l.q[j].z);let o=a==null?g(b)*smooth(1-(b-i)/8):b==null?g(a)*smooth(1-(i-a)/8):mix(g(a),g(b),(i-a)/(b-a));if(Math.abs(o)>12)o=0;Y[i]=hb(l.q[i].x,l.q[i].z)+o}
      for(let k=0;k<3;k++)for(let i=1;i<Y.length-1;i++)Y[i]=(Y[i-1]+2*Y[i]+Y[i+1])/4;l.q.forEach((q,i)=>q.y=Y[i])}I.road=null}

  // Rule: where two roads meet they are at one height. The surveyed altitude of one and the laser ground of the other can be metres apart; the smaller road, a path most of all, bends to the bigger one over 40 m. Bridges and tunnels keep theirs, and so does a gap over 4 m: that is a crossing above, not a junction.
  {const C=4,hs=new Map(),flat=l=>!l.br&&l.c!=='rail';for(const l of roads)if(flat(l))l.q.forEach((q,i)=>{const k=Math.floor(q.x/C)+','+Math.floor(q.z/C);if(!hs.has(k))hs.set(k,[]);hs.get(k).push([l,i])});
   for(let pass=0;pass<4;pass++)for(const l of roads){if(!flat(l))continue;for(let i=0;i<l.q.length;i++){const q=l.q[i],cx=Math.floor(q.x/C),cz=Math.floor(q.z/C);let d=0,n=0;
     for(let u=-1;u<2;u++)for(let v=-1;v<2;v++)for(const[m,j]of hs.get((cx+u)+','+(cz+v))||[]){if(m===l||m.rank<l.rank||m.rank===l.rank&&m.id<l.id)continue;const o=m.q[j];if(Math.hypot(o.x-q.x,o.z-q.z)>3)continue;const e=o.y-q.y;if(Math.abs(e)<4){d+=e;n++}}
     if(n&&Math.abs(d/=n)>.03)for(let j=Math.max(0,i-8);j<=Math.min(l.q.length-1,i+8);j++)l.q[j].y+=d*smooth(1-Math.abs(j-i)/8)}}}

  // terrain grid, shaped to meet the roads
  const n=200,cs=S/n,V=n+1,H=new Float32Array(V*V),near=new Float32Array(V*V).fill(1e9),ry=new Float32Array(V*V);
  for(let j=0;j<V;j++)for(let i=0;i<V;i++)H[j*V+i]=hb(x0+i*cs,z0+j*cs);
  const BL=17;
  for(const l of roads){if(l.c==='path')continue;for(const q of l.q){if(l.br&&l.up>1)continue;const r=l.w/2+8+BL,a=Math.max(0,Math.ceil((q.x-r-x0)/cs)),b=Math.min(n,Math.floor((q.x+r-x0)/cs)),c=Math.max(0,Math.ceil((q.z-r-z0)/cs)),d=Math.min(n,Math.floor((q.z+r-z0)/cs));
    for(let j=c;j<=d;j++)for(let i=a;i<=b;i++){const e=Math.hypot(x0+i*cs-q.x,z0+j*cs-q.z)-l.w/2,k=j*V+i;if(e<near[k]){near[k]=e;ry[k]=q.y}}}}
  for(let k=0;k<H.length;k++)if(near[k]<8+BL)H[k]=mix(ry[k]-.22,H[k],smooth((near[k]-8)/BL));
  const hAt=(x,z)=>{const u=clamp((x-x0)/cs,0,n-1e-3),v=clamp((z-z0)/cs,0,n-1e-3),i=u|0,j=v|0,f=u-i,g=v-j,a=H[j*V+i],b=H[j*V+i+1],c=H[j*V+V+i],d=H[j*V+V+i+1];return f+g<1?a+(b-a)*f+(c-a)*g:d+(c-d)*(1-f)+(b-d)*(1-g)}; // same split as the triangles
  /* The ground's points are 8 m apart, so on a slope or beside a higher road it still cut through a street and hid it. Wherever it stands above a road's surface, its corners there go down by as much. A gap of 4 m or more is a tunnel or a road under a bridge's ramp: left alone. */
  for(let pass=0;pass<4;pass++)for(const l of roads){if(l.rank<-1.5||l.br)continue;const w=l.w/2+.4;for(const q of l.q)for(const s of[-w,0,w]){const x=q.x-q.tz*s,z=q.z+q.tx*s;if(!inb(x,z))continue;const e=hAt(x,z)-(q.y-.12);if(e<=0||e>4)continue;const i=Math.min(n-1,(x-x0)/cs|0),j=Math.min(n-1,(z-z0)/cs|0),k=j*V+i,low=(x-x0)/cs-i+(z-z0)/cs-j<1;H[k+1]-=e;H[k+V]-=e;H[low?k:k+V+1]-=e}}

  /* Rule: water lies flat. The ground's points 8 m apart and the quay roads pulled a river up its banks (the Seine looked like a valley of water): each point in the water takes the lowest water within 64 m, except under a road.
     shortcut: a square looks only at its own water, so a steep river may step a little at a square's edge. */
  {const wet=new Uint8Array(V*V),lv=new Float32Array(V*V).fill(1e9);for(const t of all)for(const f of t.polys)if(f.c==='water')rows(f.r,x0,z0,cs,V,(j,a,b)=>wet.fill(1,j*V+a,j*V+b));
   for(let k=0;k<lv.length;k++)if(wet[k])lv[k]=hb(x0+k%V*cs,z0+(k/V|0)*cs);
   for(const st of[1,V]){const o=lv.slice();for(let j=0;j<V;j++)for(let i=0;i<V;i++){const k=j*V+i,q=st===1?i:j;if(wet[k])for(const g of[-1,1])for(let e=g;Math.abs(e)<9&&q+e>=0&&q+e<=n&&wet[k+e*st];e+=g)if(o[k+e*st]<lv[k])lv[k]=o[k+e*st]}} /* never across dry land: a fountain on a quay sank to the river's level and took the road beside it down */
   for(let j=0;j<V;j++)for(let i=0;i<V;i++){const k=j*V+i;if(near[k]<=(wet[k]?1:cs*1.42))continue;let y=lv[k];if(!wet[k])for(let v=Math.max(0,j-1);v<=Math.min(n,j+1);v++)for(let u=Math.max(0,i-1);u<=Math.min(n,i+1);u++)if(wet[v*V+u]&&lv[v*V+u]<y)y=lv[v*V+u];if(y<H[k])H[k]=y}} // the first points ashore too, so the water's own outline is its edge, not the grid's teeth

  /* Rule: a road rests on its ground. Dug for a lower road beside it, the ground left the higher one in the air by up to a metre or two: that one comes down with it. A bigger gap is a real wall or ramp, and gets a bank. */
  for(const l of roads){if(l.br||l.rank<-1.5)continue;const w=l.w/2+.4,g=l.q.map(q=>{let h=-1e9;for(const s of[-w,0,w]){const x=q.x-q.tz*s,z=q.z+q.tx*s;if(inb(x,z))h=Math.max(h,hAt(x,z))}return h}),D=l.q.map((q,i)=>{const d=q.y-g[i]-.22;return g[i]>-1e8&&d>.05&&d<2?d:0});
    for(let k=0;k<3;k++)for(let i=1;i<D.length-1;i++)D[i]=(D[i-1]+2*D[i]+D[i+1])/4;l.q.forEach((q,i)=>{if(g[i]>-1e8)q.y=Math.max(Math.min(q.y,g[i]+.14),q.y-D[i])})}
  for(const l of roads)if(l.c==='path'&&!l.br)for(const q of l.q)if(inb(q.x,q.z))q.y=hAt(q.x,q.z)+.02; // the ground was dug or raised for the roads after the paths were laid

  // occupancy, 2 m cells: 1 = keep plants off; roadId tells whose surface it is
  const G=2,M=Math.ceil(S/G),occ=new Uint8Array(M*M),rid=new Uint16Array(M*M),verge=new Uint8Array(M*M),front=new Uint8Array(M*M);
  const cells=(x,z,r,f)=>{const a=Math.max(0,Math.floor((x-r-x0)/G)),b=Math.min(M-1,Math.floor((x+r-x0)/G)),c=Math.max(0,Math.floor((z-r-z0)/G)),d=Math.min(M-1,Math.floor((z+r-z0)/G));for(let j=c;j<=d;j++)for(let i=a;i<=b;i++)f(j*M+i)};
  const at=(A,x,z)=>{const i=(x-x0)/G|0,j=(z-z0)/G|0;return x<x0||z<z0||i>=M||j>=M?0:A[j*M+i]};
  for(const l of roads)for(let i=0;i<l.q.length-1;i++){const a=l.q[i],b=l.q[i+1];for(let t=0;t<1;t+=.34){const x=mix(a.x,b.x,t),z=mix(a.z,b.z,t);cells(x,z,l.w/2+(l.rank>4?3.4:1.2),k=>occ[k]=1);if(l.rank>-1&&!l.br)cells(x,z,l.w/2-.6,k=>rid[k]=l.id);if(l.rank>0){cells(x,z,l.rank>4?95:55,k=>{verge[k]=1});cells(x,z,l.w/2+14,k=>{front[k]=1})}}}

  const m=new Mesh(),rm=new Mesh();m.ox=rm.ox=x0;m.oz=rm.oz=z0;const inst=[];let nb=0,nt=0,nf=0;
  const foot=[],bd=[],wl=[],wb=[];
  const miss=(([lo,la])=>lo>-5.3&&lo<9.7&&la>41.2&&la<51.2)(lonlat(x0+S/2,z0+S/2))&&(!photo||!(I&&(I.had||I.bat)));
  let px=null;const PQ=768;if(photo){const o=new OffscreenCanvas(PQ,PQ),c=o.getContext('2d',{willReadFrequently:true});c.drawImage(photo,0,0,PQ,PQ);px=c.getImageData(0,0,PQ,PQ).data;o.width=o.height=1}
  const shot=(x,z)=>{const i=((clamp((z-z0)/S,0,.9999)*PQ|0)*PQ+(clamp((x-x0)/S,0,.9999)*PQ|0))*4;return[px[i],px[i+1],px[i+2]]};
  let blds=me?me.builds:[];
  if(I&&I.bat&&I.bat.length){blds=[];for(const f of I.bat){const p=f.properties,lo=p.altitude_minimale_sol,hmin=+p.hauteur||(p.nombre_d_etages?p.nombre_d_etages*3:0),top=p.altitude_maximale_toit,low=p.altitude_minimale_toit;for(const R of polysOf(f.geometry)){if(R[0].length<4)continue;blds.push({g:p.g||null,r:R,nh:!(hmin>=1.5),h:clamp(hmin||4,2,160),h0:0,ign:{use:p.usage_1||'',use2:p.usage_2||'',fl:+p.nombre_d_etages||0,nat:p.nature||'',light:p.construction_legere,wall:(p.materiaux_des_murs||'')[0],roof:(p.materiaux_de_la_toiture||'')[0],rise:top!=null&&low!=null?clamp(top-low,0,18):null}})}}
    /* Rule: IGN has no height for some buildings (0.1 m for Beauvais cathedral, which came out a metal shed). OpenStreetMap's shapes standing inside take their place, as they do for a church it has drawn in parts to a greater height. With neither, a large church is 15 m. */
    if(me){const K=me.builds.filter(b=>Math.abs(b.h-5)>.01).map(b=>{const q=bounds(b.r[0]);return{b,x:(q[0]+q[2])/2,z:(q[1]+q[3])/2}}),out=[];
      for(const b of blds){const g=b.ign,re=g.use==='Religieux'||/Eglise|Chapelle/.test(g.nat);if(b.g||!b.nh&&!re){out.push(b);continue}
        const q=bounds(b.r[0]),A=Math.abs(area(b.r[0])),k=K.filter(o=>o.x>q[0]&&o.x<q[2]&&o.z>q[1]&&o.z<q[3]&&inside(o.x,o.z,b.r)&&Math.abs(area(o.b.r[0]))<A*1.3).map(o=>o.b),top=k.reduce((t,o)=>Math.max(t,o.h),0);
        if(k.length&&(b.nh||k.length>2&&top>b.h+3)){for(const o of k)out.push({r:o.r,h:o.h,h0:o.h0,ign:{...g,rise:0}});
          if(k.reduce((t,o)=>t+(o.h0?0:Math.abs(area(o.r[0]))),0)<A*.7){b.h=b.nh?Math.min(...k.map(o=>o.h)):b.h;out.push(b)}}
        else{if(b.nh&&re&&A>300)b.h=15;out.push(b)}}
      blds=out}
    I.had=true;I.bat=null;/* Rule: a town block whose roof was not measured (most of Strasbourg) has the pitched roof its recorded tiles or slates need; one with no record goes with most of the square's recorded blocks. It rises as much as the nearest measured block does: neighbours are built alike. */
    let up=0;for(const b of blds)if(b.h>=10&&b.ign.roof>'0')up+=/[12]/.test(b.ign.roof)?1:-1;const rs=blds.filter(b=>b.h>=10&&b.ign.rise>.7&&b.ign.rise<8),mid=b=>{let d=1e9,v=3;for(const q of rs){const e=Math.hypot(q.r[0][0][0]-b.r[0][0][0],q.r[0][0][1]-b.r[0][0][1]);if(e<d){d=e;v=q.ign.rise}}return v};
    for(const b of blds)if(b.ign.rise==null){const g=b.ign;g.rise=b.h>=10&&(/[12]/.test(g.roof)||!(g.roof>'0')&&up>0&&!/Industriel/.test(g.use))?mid(b):b.h<14&&!/Industriel|Commercial/.test(g.use)?2.2:0}}
  /* Rule: a landmark with a model of its own takes the place of the buildings drawn there: those at least half under it. */
  const LM=landmarks(x0,z0,S),under=(x,z)=>LM.some(l=>l.on(x,z));
  if(LM.length)blds=blds.filter(b=>{const q=bounds(b.r[0]);let n=0,c=0;for(let i=0;i<9;i++)for(let j=0;j<9;j++){const x=mix(q[0],q[2],(i+.5)/9),z=mix(q[1],q[3],(j+.5)/9);if(inside(x,z,b.r)){n++;if(under(x,z))c++}}return!n||c<n/2});
  for(const l of LM)for(let j=0;j<l.m.nz;j++)for(let i=0;i<l.m.nx;i++){const x=l.x+l.m.x0+(i+.5)*l.m.c,z=l.z+l.m.z0+(j+.5)*l.m.c;if(l.on(x,z))cells(x,z,1.5,k=>occ[k]=1)}
  /* Rule: the record says what a wall is built of, not what shows. Brick shows in the north of France, round Toulouse and beyond the borders; elsewhere it is nearly always rendered (Strasbourg came out all red, its street photos are cream and pink). brk: how often a wall not on record shows brick. */
  {const[lo,la]=lonlat(x0+S/2,z0+S/2),tc=townColours(lo,la),brk=la>49.2&&lo<4.6?.42:la>42.9&&la<44.3&&lo>.6&&lo<2.2?.35:tc||blds.some(b=>b.ign)?.04:.42 /* a city measured is known to be rendered even when IGN does not answer */;const ind=all.flatMap(t=>t.polys.filter(f=>f.c==='ind'));for(const b of blds){b.brk=brk;b.tc=tc;const e=bounds(b.r[0]),x=(e[0]+e[2])/2,z=(e[1]+e[3])/2;b.ind=ind.some(f=>inside(x,z,f.r))}}
  if(px)for(const b of blds){const o=b.r[0],bb=bounds(o),c=[];for(let i=1;i<5;i++)for(let j=1;j<5;j++){const x=mix(bb[0],bb[2],i/5),z=mix(bb[1],bb[3],j/5);if(inside(x,z,[o]))c.push(shot(x,z))}if(c.length>2){c.sort((a,b)=>a[0]+a[1]+a[2]-b[0]-b[1]-b[2]);const k=c.slice(c.length*.35|0,Math.ceil(c.length*.85)),m=[0,1,2].map(t=>k.reduce((s,q)=>s+q[t],0)/k.length);if(!(m[1]>m[0]*1.08&&m[1]>m[2]*1.1))b.roof=m.map(v=>clamp(v*1.02+4,34,226))}}
  // Rule: houses that touch are one row: the same material and colour, unless measured or seen otherwise.
  {const P=blds.map((_,i)=>i),find=i=>{while(P[i]!==i)i=P[i]=P[P[i]];return i},at0=new Map(),n=blds.map(()=>0);blds.forEach((b,i)=>{for(const v of b.r[0]){const k=Math.round(v[0]*2)+','+Math.round(v[1]*2);if(at0.has(k))P[find(i)]=find(at0.get(k));else at0.set(k,i)}});blds.forEach((b,i)=>n[find(i)]++);blds.forEach((b,i)=>{const f=find(i);if(n[f]>1)b.gs=Math.round(blds[f].r[0][0][0]*7)*92821^Math.round(blds[f].r[0][0][1]*7)*68917|1})}
  for(const b of blds){const v0=m.k,w0=wl.length/8,f=building(m,b,hAt,inb,wl,(x,z)=>at(front,x,z));if(!f)continue;nb++;bd.push(v0,m.k,f.mat,f.cx,f.cz);for(let i=w0;i<wl.length/8;i++)wb.push(bd.length/5-1);foot.push(b.r[0]);const g=f.bb;for(let z=g[1]-1.5;z<=g[3]+2;z+=G)for(let x=g[0]-1.5;x<=g[2]+2;x+=G)cells(x,z,.6,k=>occ[k]=1)}
  // what the laser survey saw standing, where the plots are small: walls, hedges, bushes, and whether a tree is there
  const LZ=I&&I.par&&I.par.length?await fences(I.par,x0,z0,(x,z)=>inb(x,z)&&!under(x,z),(x,z)=>at(front,x,z),7000).catch(()=>null)||{walls:[],sq:[],h:()=>null}:{walls:[],sq:[],h:()=>null};
  /* Rule: by the Mediterranean, below 500 m, conifers are mostly umbrella pines, and one garden tree in five near the shore is a palm. t 4: palm, 5: umbrella pine. */
  const south=(([lo,la])=>la<44.3&&la>30&&(lo>2.6||la<42))(lonlat(x0+S/2,z0+S/2));
  const put=(x,z,t,s)=>{if(south&&t!==3){const y=hAt(x,z),v=rand();if(y<500){if(t===2){if(v<.7){t=5;s=clamp(s,.6,1.3)}}else if(y<90&&v<.2&&built(x,z)){t=4;s=clamp(s,.6,1.2)}else if(v>.8)t=5}}if(t!==3){const h=LZ.h(x,z);if(h!=null&&h<2.5)return}let c=0;if(px){const q=shot(x,z),l=q[0]+q[1]+q[2]||1;c=1+(clamp(q[0]/l*3,.55,1.35)*100|0)*256+(clamp(q[2]/l*3,.35,1.2)*100|0)}inst.push(x-x0,hAt(x,z),z-z0,s,rand(),t,c);nt++}; // t: 0 broadleaf 1 tall 2 conifer 3 bush

  const seen=!GW?[]:SEEN.filter(p=>p[1]>=x0-5&&p[2]>=z0-5&&p[1]<x0+S+5&&p[2]<z0+S+5),seenLamps=seen.filter(p=>p[0]==='lamp');
  // A street lamp at (x, z), its arm reaching (ax, az) over the road.
  /* Rule: never two lamps within 25 m: those seen stand first, the rules' fill in around them. */
  const lamps=seenLamps.map(p=>[p[1],p[2]]),put1=[],lampAt=(x,z,y,ax,az,sure)=>{if(sure){if(put1.some(q=>Math.hypot(q[0]-x,q[1]-z)<15))return;put1.push([x,z])/* one lamp seen in two pictures lands a few metres apart */}else{if(lamps.some(q=>Math.hypot(q[0]-x,q[1]-z)<25))return;lamps.push([x,z])}const c=[96,102,110];m.box(x,z,1,0,.07,.07,y-.4,y+7.6,c);const hx=x+ax*1.5,hz=z+az*1.5;m.box((x+hx)/2,(z+hz)/2,ax,az,.8,.04,y+7.5,y+7.6,c);m.box(hx,hz,ax,az,.38,.14,y+7.38,y+7.5,[255,226,176],8)};
  const builtAt=new Map(),built=(x,z)=>{const k=Math.round(x/20)+','+Math.round(z/20);if(!builtAt.has(k))builtAt.set(k,all.some(t=>t.polys.some(f=>f.c==='res'&&inside(x,z,f.r))));return builtAt.get(k)}; // asked per stretch of wall: one answer per 20 m is enough
  const poleAt=(x,z,y)=>{if(at(occ,x,z))return;m.box(x,z,1,0,.11,.11,y-.4,y+8,[92,78,62]);m.box(x,z,1,0,.6,.04,y+7.5,y+7.6,[92,78,62])},seenPoles=seen.filter(p=>p[0]==='pole'),byId=new Map(roads.map(r=>[r.id,r]));
  /* A patch of white paint lying on a road: centre, the way the road runs, half its length along and half its width across. */
  const paint=(cx,cz,ux,uz,hl,hv,y,w,up=0)=>{const c=[240,240,232],V=(a,b)=>rm.v(cx+ux*a-uz*b,y+a*up,cz+uz*a+ux*b,0,1,0,c,cx+b,cz+a,7,w),A0=V(-hl,-hv),B0=V(-hl,hv),A1=V(hl,-hv),B1=V(hl,hv);rm.i.push(A0,B0,B1,A0,B1,A1)};
  // A sign on its post at (x, z), facing traffic that drives along (ux, uz). STOP: the strokes of its four letters.
  const STOP=[['S',-.23],['T',-.08],['O',.07],['P',.22]].flatMap(([l,x])=>{const L=x-.055,R=x+.055,t=.028,h=t/2,H=y=>[L,y-h,R,y+h],V=(X,a,b)=>[X-h,a,X+h,b];return{S:[H(.1),H(0),H(-.1),V(L+h,0,.1),V(R-h,-.1,0)],T:[H(.1),V(x,-.11,.1)],O:[H(.1),H(-.1),V(L+h,-.1,.1),V(R-h,-.1,.1)],P:[H(.1),H(0),V(L+h,-.11,.1),V(R-h,0,.1)]}[l]});
  const signAt=(x,z,y,ux,uz,kind)=>{m.box(x,z,ux,uz,.04,.04,y-.3,y+2.9,[150,154,158]);const N=[-ux,0,-uz],rx=-uz,rz=ux,cy=y+2.5,
    plate=(P,c,off)=>{const V=P.map(([a,b])=>[x+rx*a-ux*off,cy+b,z+rz*a-uz*off]);const u=V.map(()=>[0,0]);m.face(V,N,c,u,0,0)},
    oct=r=>Array.from({length:8},(_,i)=>{const a=(i+.5)*Math.PI/4;return[Math.cos(a)*r,Math.sin(a)*r]}),tri=r=>[[0,-r],[r*.87,r*.5],[-r*.87,r*.5]];
    plate(kind==='stop'?oct(.44):tri(.56),[140,144,148],.03);if(kind==='stop'){plate(oct(.44),[235,235,232],.05);plate(oct(.4),[178,24,30],.07);for(const[a,b,c,d]of STOP)plate([[a,b],[c,b],[c,d],[a,d]],[240,240,238],.09)}else{plate(tri(.56),[190,28,34],.05);plate(tri(.36),[242,242,238],.07)}};
  /* Rule: a footpath in town is the pavement itself, already there: only one through grass or earth is drawn. The photo tells: neither green nor sandy is paved. */
  const paved=p=>{if(!px)return built(p.x,p.z);const[r,g,b]=shot(p.x,p.z);return!(g>=r&&g>b*1.08)&&r-b<34};
  // road ribbons, bridges, rails
  const GREY=[150,148,142],zebras=[],G5=await sharp;
  /* Zebras and car parks as the sharp photo shows them. Rule: where it shows the road, a crossing the rules expect is drawn only if the photo has at least a hint of it, and there. */
  const zebraOn=(r,e,L,k=0)=>{if(zebras.some(z=>Math.hypot(z[0]-e.x,z[1]-e.z)<5))return;zebras.push([e.x,e.z]);let n=0;for(let i=1;i<r.q.length;i++)if(Math.abs(r.q[i].d-e.d)<Math.abs(r.q[n].d-e.d))n=i;const p=r.q[n],a=r.q[Math.max(0,n-1)],b=r.q[Math.min(r.q.length-1,n+1)],up=b.d>a.d?(b.y-a.y)/(b.d-a.d):0,y=p.y+(e.d-p.d)*up+.03+(r.rank+2)*.014+.02,h=Math.hypot(1,k),ux=(e.tx-e.tz*k)/h,uz=(e.tz+e.tx*k)/h;for(let t=-r.w/2+.5;t<r.w/2-.3;t+=1)paint(e.x-e.tz*t,e.z+e.tx*t,ux,uz,clamp(L,2.5,6)/2,.25,y,r.w/2,up)};
  const hints=new Map(),expected=(r,x,z)=>{if(!G5||G5(x,z)<0)return'ask';if(!hints.has(r))hints.set(r,zebrasOn(r.q,r.w/2,G5,.5));let g=null,bd=10;for(const e of hints.get(r)){const d=Math.hypot(e.x-x,e.z-z);if(d<bd){bd=d;g=e}}if(g)zebraOn(r,g,g.L,g.k);return null};
  if(G5)for(const l of roads)if(l.own===own&&!l.br&&!l.ramp&&l.rank>=1&&l.rank<5)for(const e of zebrasOn(l.q,l.w/2,G5,.8))zebraOn(l,e,e.L,e.k);
  if(G5&&I&&I.park)for(const f of I.park)if(f.properties.nature==='Parking')for(const R of polysOf(f.geometry)){const B=bounds(R[0]);if(B[2]<x0||B[3]<z0||B[0]>x0+S||B[1]>z0+S)continue;for(const b of bays(R[0],(x,z)=>{const v=G5(x,z);return v&1?-1:v},inside)){if(!inb(b.x,b.z,-4)||under(b.x,b.z)||at(rid,b.x,b.z)||blds.some(q=>inside(b.x,b.z,q.r)))continue;const e=2.4,ha=hAt(b.x+b.ux*e,b.z+b.uz*e),hb=hAt(b.x-b.ux*e,b.z-b.uz*e),y=(ha+hb)/2,up=(ha-hb)/2/e;
      for(const g of[-1,1])paint(b.x-b.uz*g*b.p/2,b.z+b.ux*g*b.p/2,b.ux,b.uz,2.5,.05,y+.05,3,up);cells(b.x,b.z,2.2,k=>occ[k]=1);}}
  // Tram tracks: two steel rails let into the street, or into the ground beside it.
  for(const t of all)if(t.tx+'/'+t.ty===own)for(const p0 of t.trams){const q=resample(p0.length>2?chaikin(p0):p0,2);let o=null;for(let i=0;i<q.length;i++){const[x,z]=q[i],a=q[Math.max(0,i-1)],b=q[Math.min(q.length-1,i+1)],k=Math.hypot(b[0]-a[0],b[1]-a[1])||1,tx=(b[0]-a[0])/k,tz=(b[1]-a[1])/k;if(!inb(x,z)){o=null;continue}
    const r=byId.get(at(rid,x,z));let y=hAt(x,z)+.05;if(r){let bd=1e9;for(const e of r.q){const d=(e.x-x)**2+(e.z-z)**2;if(d<bd){bd=d;y=e.y+.03+(r.rank+2)*.014+.015}}}
    const v=[-.76,-.66,.66,.76].map(e=>rm.v(x-tz*e,y,z+tx*e,0,1,0,[74,76,80],0,0,6,1));if(o)for(const j of[0,2])rm.i.push(o[j],o[j+1],v[j+1],o[j],v[j+1],v[j]);o=v}}
  for(const l of roads){if(l.own!==own)continue;if(l.br&&l.z)l.up=Math.max(l.up,1.01*(l.q.some(p=>p.y-hAt(p.x,p.z)>2.4)));const q=l.q,w=l.w/2,type=l.c==='rail'?4:l.c==='path'||l.c==='track'?3:l.ramp?5:l.rank>=5?1:l.one||l.rank<2||l.w<4.5?2:0; /* Rule: no centre line on a road under 4.5 m or a residential street */
    const col=type===3?[150,136,108]:type===4?[128,120,110]:l.rank>=5?[104,104,106]:[112,112,114],lift=.03+Math.max(0,l.rank+2)*.014;
    // Rule: the centre line is solid where one cannot see far enough to overtake: in a bend (under some 150 m of radius), over a crest, by a junction, and 30 m either side.
    let sol=null,warn=null;const town=type===0&&q.filter((_,i)=>i%5===0).reduce((t,p)=>t+(built(p.x,p.z)?1:-1),0)>0;if(type===0){const hit=q.map((p,i)=>{let j=i;while(j<q.length-1&&q[j].d-p.d<30)j++;let a=i,b=i;while(a>0&&p.d-q[a].d<60)a--;while(b<q.length-1&&q[b].d-p.d<60)b++;
        return p.tx*q[j].tx+p.tz*q[j].tz<.98||(a<i&&b>i&&p.y-(q[a].y+q[b].y)/2>.8)||[-1,1].some(g=>{const o=at(rid,p.x-p.tz*g*(w+2),p.z+p.tx*g*(w+2));return o&&o!==l.id})});
      sol=q.map(p=>hit.some((h,j)=>h&&Math.abs(q[j].d-p.d)<30));warn=q.map((p,i)=>!sol[i]&&sol.some((h,j)=>h&&Math.abs(q[j].d-p.d)<50))}
    let pa=-1,pb=-1;for(let i=0;i<q.length;i++){const p=q[i],nx=-p.tz,nz=p.tx,y=p.y+lift,ty=(town?8:type)+(sol&&sol[i]?.4:warn&&warn[i]?.2:0);const a=rm.v(p.x-nx*w,y,p.z-nz*w,0,1,0,col,-w,p.d,ty,w),b=rm.v(p.x+nx*w,y,p.z+nz*w,0,1,0,col,w,p.d,ty,w);if(i&&!(type===4&&(at(rid,p.x,p.z)||at(rid,q[i-1].x,q[i-1].z))) /* a level crossing: the road covers the track */&&!(l.c==='path'&&!l.br&&(paved(p)||at(rid,p.x,p.z)||at(rid,q[i-1].x,q[i-1].z))) /* nor does a footpath lie across a street */)rm.i.push(pa,pb,b,pa,b,a);pa=a;pb=b}
    /* Rule: a footpath that crosses a built-up street does so on a zebra, one every 25 m at most. */
    if(l.c==='path'&&!l.br)for(let i=1;i<q.length;i++){const p=q[i],r=byId.get(at(rid,p.x,p.z));if(!r||at(rid,q[i-1].x,q[i-1].z)||r.rank<1||r.rank>4||r.w<4||!built(p.x,p.z))continue;let g=null,bd=9;for(const e of r.q){const d=Math.hypot(e.x-p.x,e.z-p.z);if(d<bd){bd=d;g=e}}
      if(!g||Math.abs(g.tx*p.tx+g.tz*p.tz)>.6||zebras.some(z=>Math.hypot(z[0]-g.x,z[1]-g.z)<25))continue;if(expected(r,g.x,g.z))zebraOn(r,g,3)}
    /* A road that stands over the ground dug beside it has a bank down to it, no gap to see under. */
    if(l.rank>=0&&!l.br)for(const g of[-1,1]){let o=null;for(const p of q){const x=p.x-p.tz*g*w,z=p.z+p.tx*g*w,h=inb(x,z)?hAt(x,z):p.y,c={x,z,y:p.y+lift,h:h-.3,gap:p.y-h>.45&&p.y-h<4};if(o&&(o.gap||c.gap)&&!(at(rid,x+-p.tz*g*1.5,z+p.tx*g*1.5))){const k=px?shot(x-p.tz*g*2,z+p.tx*g*2).map(v=>Math.min(200,v*1.15)):[150,146,132],v=[[o.x,Math.min(o.h,o.y),o.z],[x,Math.min(c.h,c.y),z],[x,c.y,z],[o.x,o.y,o.z]].map(q=>rm.v(q[0],q[1],q[2],0,1,0,k,0,0,7,w));rm.i.push(v[0],v[1],v[2],v[0],v[2],v[3],v[0],v[2],v[1],v[0],v[3],v[2])}o=c}}
    if(l.rank>=0&&l.rank<5&&!l.br)for(const p of[q[0],q[q.length-1]]){const c=rm.v(p.x,p.y+lift-.012,p.z,0,1,0,col,0,0,6,w);let f=-1,g=-1;for(let k=0;k<=12;k++){const a=k/12*6.2832,v=rm.v(p.x+Math.cos(a)*w,p.y+lift-.012,p.z+Math.sin(a)*w,0,1,0,col,0,0,6,w);if(k)rm.i.push(c,f,v);f=v}}
    // Rules: a smaller road gives way where it meets a bigger one: a broken white line across its own lane, a solid one before a main road; in a built-up street a zebra crossing behind it.
    if(l.rank>=0&&l.rank<5&&!l.br&&type!==3&&type!==4&&q.length>1)for(const e of[0,1]){const p=q[e?q.length-1:0],s=e?1:-1,nx=-p.tz,nz=p.tx;let o=null;for(const[dx,dz]of[[p.tx*s*2,p.tz*s*2],[nx*(w+2),nz*(w+2)],[-nx*(w+2),-nz*(w+2)]]){const r=byId.get(at(rid,p.x+dx,p.z+dz));if(r&&r!==l&&r.rank>l.rank&&r.rank>=2&&!r.br)o=r}
      if(!o||q[q.length-1].d<o.w+8)continue;const D=o.w/2+.5,X=p.x-p.tx*s*D,Z=p.z-p.tz*s*D,y=p.y+lift+.02,a0=l.one?-w:0;
      if(o.rank>=4)paint(X+nx*s*(a0+w)/2,Z+nz*s*(a0+w)/2,p.tx,p.tz,.25,(w-a0)/2-.15,y,w);else for(let t=a0+.4;t<w-.3;t+=1)paint(X+nx*s*t,Z+nz*s*t,p.tx,p.tz,.25,.25,y,w);
      /* Rule: with the line comes its sign, on the right of the lane, facing who arrives: a stop before a main road, else a give way. */
      if(l.rank>0&&(!l.one||e)){const ax=X-p.tx*s*2+nx*s*(w+1.3),az=Z-p.tz*s*2+nz*s*(w+1.3);if(inb(ax,az)&&!at(rid,ax,az))signAt(ax,az,hAt(ax,az),p.tx*s,p.tz*s,o.rank>=4?'stop':'yield')}
      if(l.rank>=1&&l.w>=4&&built(X,Z)){const bx=X-p.tx*s*2.6,bz=Z-p.tz*s*2.6;if(expected(l,bx,bz))for(let t=-w+.5;t<w-.3;t+=1)paint(bx+nx*t,bz+nz*t,p.tx,p.tz,1.5,.25,y,w)}}
    // Rule: in a built-up street the pavement stands a kerb above the road (finest quality only: a stone every few metres adds up).
    if(Q<1&&l.rank>=1&&l.rank<5&&!l.br&&(type===0||type===2))for(let i=1;i<q.length;i++){const a=q[i-1],b=q[i],L=Math.hypot(b.x-a.x,b.z-a.z);if(L<.5)continue;for(const g of[-1,1]){const Nx=-a.tz*g,Nz=a.tx*g,mx=(a.x+b.x)/2,mz=(a.z+b.z)/2,o=at(rid,mx+Nx*(w+1.4),mz+Nz*(w+1.4));if(o&&o!==l.id||!built(mx,mz))continue;{/* the kerb follows the slope in one line: a flat stone per stretch made a staircase on a hill */
        const P=(p,o,h)=>[p.x+Nx*(w+o),p.y+h,p.z+Nz*(w+o)],t=lift+.12,K=[168,166,160],U=[[0,0],[0,0],[0,0],[0,0]];
        m.face(g>0?[P(a,.02,t),P(b,.02,t),P(b,.18,t),P(a,.18,t)]:[P(a,.18,t),P(b,.18,t),P(b,.02,t),P(a,.02,t)],[0,1,0],K,U,0,0);
        m.face(g>0?[P(a,.02,-.3),P(b,.02,-.3),P(b,.02,t),P(a,.02,t)]:[P(a,.02,t),P(b,.02,t),P(b,.02,-.3),P(a,.02,-.3)],[-Nx,0,-Nz],K,U,0,0)}}}
    // Rule: where the survey found a pole by a country road, the line of poles runs on along it, one every 40 m on that side.
    if(!l.br&&l.rank>=1&&!l.ramp&&seenPoles.length){const by=[];for(const s of seenPoles){let bd=1e9,bp=null;for(const p of q){const e=Math.hypot(p.x-s[1],p.z-s[2]);if(e<bd){bd=e;bp=p}}if(bd<w+10)by.push([bp.d,(s[1]-bp.x)*-bp.tz+(s[2]-bp.z)*bp.tx>0?1:-1])}
      if(by.length){const g=by.reduce((a,b)=>a+b[1],0)<0?-1:1;let next=by[0][0]%40;for(const p of q){if(p.d<next)continue;while(next<=p.d)next+=40;const x=p.x-p.tz*g*(w+2),z=p.z+p.tx*g*(w+2);if(inb(x,z)&&!at(rid,x,z)&&!built(x,z)&&!by.some(b=>Math.abs(b[0]-p.d)<15))poleAt(x,z,hAt(x,z))}}}
    if(l.br&&l.up>1){const e=w+.7,span=q[q.length-1].d,np=Math.max(1,Math.round(span/19)-0);
      for(let i=1;i<q.length;i++){const a=q[i-1],b=q[i];for(const g of[-1,1]){const A=[a.x-a.tz*g*e,a.z+a.tx*g*e],B=[b.x-b.tz*g*e,b.z+b.tx*g*e],nn=[-a.tz*g,a.tx*g],y=(a.y+b.y)/2;
          const f=(y0,y1,c)=>m.face([[A[0],a.y+y0,A[1]],[B[0],b.y+y0,B[1]],[B[0],b.y+y1,B[1]],[A[0],a.y+y1,A[1]]],[nn[0],0,nn[1]],c,[[0,0],[0,0],[0,0],[0,0]],0,0);f(-1.25,.28,GREY);f(1.02,1.1,[150,156,162]);f(.62,.67,[150,156,162]);
          const I=[a.x-a.tz*g*w,a.z+a.tx*g*w],J=[b.x-b.tz*g*w,b.z+b.tx*g*w];m.face([[A[0],a.y+.28,A[1]],[B[0],b.y+.28,B[1]],[J[0],b.y+.28,J[1]],[I[0],a.y+.28,I[1]]],[0,1,0],[176,174,168],[[0,0],[0,0],[0,0],[0,0]],0,0);
          m.box(A[0],A[1],a.tx,a.tz,.04,.04,a.y+.28,a.y+1.08,[150,156,162])}
        m.face([[a.x-a.tz*e,a.y-1.25,a.z+a.tx*e],[b.x-b.tz*e,b.y-1.25,b.z+b.tx*e],[b.x+b.tz*e,b.y-1.25,b.z-b.tx*e],[a.x+a.tz*e,a.y-1.25,a.z-a.tx*e]],[0,-1,0],[110,108,104],[[0,0],[0,0],[0,0],[0,0]],0,0)}
      for(let k=0;k<=np;k++){const p=q[Math.round(k/np*(q.length-1))],gy=hAt(p.x,p.z);if(p.y-gy<2.6&&k&&k<np)continue;let onR=0;for(const t of[-w*.6,0,w*.6])onR|=at(rid,p.x-p.tz*t,p.z+p.tx*t);if(k&&k<np){if(!onR)m.box(p.x,p.z,-p.tz,p.tx,w*.75,.45,gy-1,p.y-1.2,GREY)}else m.box(p.x,p.z,-p.tz,p.tx,e,.6,Math.min(gy,p.y-6)-1,p.y-.1,[160,157,150])}}
    if(l.rank>=5&&!l.br&&!l.ramp){for(const g of[-1,1]){const o=w+.75;let prev=null;for(const p of q){const x=p.x-p.tz*g*o,z=p.z+p.tx*g*o,other=at(rid,x,z)||at(rid,x-p.tz*g*1.8,z+p.tx*g*1.8);const c={x,z,y:p.y,other};
          if(prev&&!other&&!prev.other){for(const f of[-1,1])m.face([[prev.x,prev.y+.42,prev.z],[x,p.y+.42,z],[x,p.y+.74,z],[prev.x,prev.y+.74,prev.z]],[-p.tz*f,0,p.tx*f],[176,182,188],[[0,0],[0,0],[0,.3],[0,.3]],0,0);m.box(x,z,p.tx,p.tz,.05,.05,p.y-.3,p.y+.6,[150,156,162])}prev=c}}}
    // planting along the road
    if(!l.br&&l.rank>=1&&!l.ramp){let run=0,on=false;for(let i=0;i<q.length-1;i++){const p=q[i];for(const g of[-1,1]){const o=w+(l.rank>=5?9+rand()*9:3.4+rand()*2.5),x=p.x-p.tz*g*o,z=p.z+p.tx*g*o;if(!inb(x,z)||at(occ,x,z))continue;const v=rand();
          if(px){}else if(l.rank>=5){if(v<.5)put(x,z,v<.3?3:0,.8+rand()*.5)}else if(v<.1)put(x,z,v<.02?2:v<.05?1:0,.7+rand()*.45)}}
      if(l.rank<4)for(const g of[-1,1]){on=false;run=0;for(let i=0;i<q.length-1;i++){if(run--<=0){on=!px&&!(I&&I.veg)&&rand()<.3;run=4+rand()*8|0}if(!on)continue;const a=q[i],b=q[i+1];for(let t=0;t<1;t+=.25){const x=mix(a.x,b.x,t)-a.tz*g*(w+2.3),z=mix(a.z,b.z,t)+a.tx*g*(w+2.3);if(inb(x,z)&&!at(occ,x,z))put(x,z,3,.62+rand()*.12)}}}}
    // Rules: where Gemini saw two lamps or more by this road, the row goes on at their spacing and on their side; else a built-up street gets one every 40 m, on alternate sides when wide.
    if(!l.br&&l.rank>=1&&l.rank<5&&!l.ramp){const by=[];for(const s of seenLamps){let bd=1e9,bp=null;for(const p of q){const e=Math.hypot(p.x-s[1],p.z-s[2]);if(e<bd){bd=e;bp=p}}if(bd<w+8)by.push([bp.d,(s[1]-bp.x)*-bp.tz+(s[2]-bp.z)*bp.tx>0?1:-1])}
      by.sort((a,b)=>a[0]-b[0]);const row=by.length>1,gs=[];for(let i=1;i<by.length;i++)if(by[i][0]-by[i-1][0]>8)gs.push(by[i][0]-by[i-1][0]);gs.sort((a,b)=>a-b);
      const gap=row&&gs.length?clamp(gs[gs.length>>1],25,60):40,sum=by.reduce((a,b)=>a+b[1],0),side=row?(Math.abs(sum)>by.length*.6?Math.sign(sum):0):l.w>8?0:1;
      let next=row?by[0][0]%gap:gap/2,k=0;for(const p of q){if(p.d<next)continue;while(next<=p.d)next+=gap;const g=side||(k++%2?1:-1),x=p.x-p.tz*g*(w+1.1),z=p.z+p.tx*g*(w+1.1);
        if(!inb(x,z)||at(rid,x,z)||by.some(b=>Math.abs(b[0]-p.d)<gap*.4)||!(row&&p.d>by[0][0]-2.5*gap&&p.d<by[by.length-1][0]+2.5*gap)&&!all.some(t=>t.polys.some(f=>f.c==='res'&&inside(x,z,f.r))))continue;lampAt(x,z,p.y,p.tz*g,-p.tx*g)}}}

  // woods, orchards, gardens
  const water=[];for(const t of all)for(const f of t.polys)if(f.c==='water')water.push(f.r);
  for(const w of water)rows(w,x0,z0,G,M,(j,a,b)=>occ.fill(1,j*M+a,j*M+b));
  const zones=[];if(I&&I.veg)for(const f of I.veg){const n=f.properties.nature||'',c=/Haie/.test(n)?'hedge':/conif/i.test(n)?'pine':/mixte/i.test(n)?'mixed':/Peupleraie/.test(n)?'poplar':/Verger|Vigne/.test(n)?'orchard':/ouverte|Lande/.test(n)?'open':'wood';for(const R of polysOf(f.geometry))zones.push({c,r:R})}
  const useIgn=zones.length>0,inZone=new Uint8Array(M*M);
  /* A wood away from the roads is one block of canopy, not its trees one by one: thousands of trees less to draw, and from afar a wood reads as a mass anyway. Trees stay within reach of the roads and on the block's rim, where they hide its sides. */
  const CB=12,CN=Math.ceil(S/CB),can=new Uint8Array(CN*CN),cAt=(i,j)=>i<0||j<0||i>=CN||j>=CN?1:can[j*CN+i],hh=(x,z)=>{const v=Math.sin(x*12.9898+z*78.233)*43758.5453;return v-Math.floor(v)},topY=(x,z,k)=>hAt(Math.min(x,x0+S-.01),Math.min(z,z0+S-.01))+(k===2?15:12)+hh(x,z)*5;
  for(const f of zones){if(f.c!=='wood'&&f.c!=='pine'&&f.c!=='mixed')continue;const b=bounds(f.r[0]);for(let j=Math.max(0,Math.floor((b[1]-z0)/CB));j<Math.min(CN,(b[3]-z0)/CB);j++)for(let i=Math.max(0,Math.floor((b[0]-x0)/CB));i<Math.min(CN,(b[2]-x0)/CB);i++){const x=x0+i*CB,z=z0+j*CB;let ok=1;for(const[dx,dz]of[[.1,.1],[CB-.1,.1],[.1,CB-.1],[CB-.1,CB-.1],[CB/2,CB/2]]){const X=Math.min(x+dx,x0+S-.01),Z=Math.min(z+dz,z0+S-.01);if(at(verge,X,Z)||at(occ,X,Z)||!inside(X,Z,f.r)){ok=0;break}}if(ok)can[j*CN+i]=f.c==='pine'?2:1}}
  for(let j=0;j<CN;j++)for(let i=0;i<CN;i++){const k=can[j*CN+i];if(!k)continue;const x=x0+i*CB,z=z0+j*CB,x1=x+CB,z1=z+CB,v=.85+.3*hh(x+3,z+7),c=(k===2?[100,132,100]:[138,148,98]).map(q=>q*v|0),P=[[x,z],[x1,z],[x1,z1],[x,z1]],T=P.map(q=>[q[0],topY(q[0],q[1],k),q[1]]);
    m.face(T,[0,1,0],c,[[x,z],[x1,z],[x1,z1],[x,z1]],9,0);
    [[0,-1,0,1,0,-1],[1,0,1,2,1,0],[0,1,2,3,0,1],[-1,0,3,0,-1,0]].forEach(([di,dj,a,b,nx,nz])=>{if(cAt(i+di,j+dj))return;const A=T[a],B=T[b];m.face([[A[0],A[1]-11,A[2]],[B[0],B[1]-11,B[2]],B,A],[nx,0,nz],c.map(q=>q*.8|0),[[0,0],[CB,0],[CB,11],[0,11]],9,0)})}
  const deep=(X,Z)=>{const i=Math.floor((X-x0)/CB),j=Math.floor((Z-z0)/CB);return cAt(i,j)&&can[j*CN+i]&&cAt(i-1,j)&&cAt(i+1,j)&&cAt(i,j-1)&&cAt(i,j+1)};
  for(const f of zones){const b=bounds(f.r[0]),st={hedge:2.6,open:10,orchard:7,poplar:6.5}[f.c]||6;for(let z=Math.max(z0,b[1]);z<Math.min(z0+S,b[3]);z+=st)for(let x=Math.max(x0,b[0]);x<Math.min(x0+S,b[2]);x+=st){const X=x+rand()*st,Z=z+rand()*st,v=rand(),u=rand();if(!inb(X,Z)||at(occ,X,Z)||nt>12500)continue;const big=f.c!=='hedge'&&f.c!=='open';if(big&&!at(verge,X,Z)&&v>.42)continue;if(!inside(X,Z,f.r))continue;cells(X,Z,3,k=>inZone[k]=1);if(big&&deep(X,Z))continue;
      if(f.c==='hedge')put(X,Z,u<.72?3:u<.9?0:1,u<.72?.8+u*.5:.45+rand()*.35);else if(f.c==='pine')put(X,Z,2,1+rand()*.7);else if(f.c==='mixed')put(X,Z,u<.4?2:u<.85?0:1,.95+rand()*.6);else if(f.c==='poplar')put(X,Z,1,1.5+rand()*.3);else if(f.c==='orchard')put(X,Z,0,.45);else if(f.c==='open')put(X,Z,u<.5?3:0,.7+rand()*.4);else put(X,Z,u<.66?0:u<.86?1:u<.89?2:3,.95+rand()*.65)}}
  // single trees: dark green crowns seen on the aerial photo
  if(px)for(let z=z0+3;z<z0+S&&nt<13500;z+=5.5)for(let x=x0+3;x<x0+S;x+=5.5){const X=x+(rand()-.5)*3,Z=z+(rand()-.5)*3;if(at(occ,X,Z)||at(inZone,X,Z))continue;let n=0;for(const[a,b]of[[0,0],[1.7,0],[-1.7,0],[0,1.7],[0,-1.7]]){const[R,Gn,B]=shot(X+a,Z+b),l=R*.3+Gn*.59+B*.11;if(l<84&&l>24&&Gn>=R*1.02&&Gn>B*1.07)n++}if(n>=4){const e=[[4,0],[-4,0],[0,4],[0,-4]].reduce((s,[a,b])=>{const q=shot(X+a,Z+b);return s+(q[1]<84&&q[1]>=q[0]?1:0)},0);put(X,Z,e<2?3:rand()<.12?1:0,e<2?.9:.55+e*.11+rand()*.2);cells(X,Z,1.5,k=>inZone[k]=1)}}
  // crops, pasture and grazing animals
  const crop=new Uint8Array(M*M),animals=[];if(I&&I.rpg)for(const f of I.rpg){const p=f.properties,g=+p.code_group,cu=p.code_cultu||'',t=cu.startsWith('MI')&&/MIS|MIE|MID/.test(cu)?2:g===18||g===19?4:g>=1&&g<=4?1:cu==='CZH'||cu==='COL'?3:5;for(const R of polysOf(f.geometry)){const b=bounds(R[0]);for(let z=Math.max(z0,b[1]);z<Math.min(z0+S,b[3]);z+=G)for(let x=Math.max(x0,b[0]);x<Math.min(x0+S,b[2]);x+=G)if(inside(x+1,z+1,R))crop[((z-z0)/G|0)*M+((x-x0)/G|0)]=t;
      if(t===4){const A=Math.abs(area(R[0])),r=rng(Math.round(b[0]*3)^Math.round(b[1]*5));if(A>6000&&r()<.6){const n=4+r()*Math.min(14,A/2500)|0,sheep=r()<.22?1:0;let cx,cz,q=0;do{cx=mix(b[0],b[2],r());cz=mix(b[1],b[3],r())}while(!inside(cx,cz,R)&&++q<30);for(let i=0;i<n;i++){const x=cx+(r()-.5)*46,z=cz+(r()-.5)*46;if(inb(x,z)&&inside(x,z,R)&&!at(occ,x,z))animals.push(x-x0,hAt(x,z),z-z0,r()*6.283,sheep,r())}}}}}
  // landmarks
  const turb=[],lab=[];const STONE=[206,196,174],spire=(x,z,y,h)=>{const w=2.5,t=h*.62;m.box(x,z,1,0,w,w,y-1,y+t,STONE,4);const q=[[-w,-w],[w,-w],[w,w],[-w,w]];q.forEach((a,i)=>{const b=q[(i+1)%4],n=[(a[0]+b[0])/2/w,(a[1]+b[1])/2/w];m.face([[x+a[0]*1.08,y+t,z+a[1]*1.08],[x+b[0]*1.08,y+t,z+b[1]*1.08],[x,y+h,z]],[n[0]*.93,.36,n[1]*.93],[70,76,88],[[0,0],[5,0],[2.5,9]],5,.3)})};
  const beam=(a,b,w,c)=>{const dx=b[0]-a[0],dz=b[2]-a[2],l=Math.hypot(dx,dz)||1,ox=-dz/l*w,oz=dx/l*w;m.face([[a[0]-ox,a[1],a[2]-oz],[b[0]-ox,b[1],b[2]-oz],[b[0]+ox,b[1],b[2]+oz],[a[0]+ox,a[1],a[2]+oz]],[0,1,0],c,[[0,0],[0,0],[0,0],[0,0]],0,0);m.face([[a[0],a[1]-w,a[2]],[b[0],b[1]-w,b[2]],[b[0],b[1]+w,b[2]],[a[0],a[1]+w,a[2]]],[-dz/l,0,dx/l],c,[[0,0],[0,0],[0,0],[0,0]],0,0)};
  if(I&&I.pts)for(const f of I.pts){if(f.geometry.type!=='Point')continue;const[x,z]=toW(f.geometry.coordinates),p=f.properties,h=+p.hauteur;if(!inb(x,z))continue;const y=hAt(x,z),n=p.nature||'';
      if(/olienne/.test(n))turb.push(x-x0,y,z-z0,clamp(h||95,40,180));else if(/Clocher|Minaret/.test(n))spire(x,z,y,clamp(h||25,14,90));else if(/Antenne/.test(n)){const H=clamp(h||30,10,120);for(const[a,b]of[[-.5,-.5],[.5,-.5],[.5,.5],[-.5,.5]])beam([x+a*2,y,z+b*2],[x+a*.6,y+H,z+b*.6],.06,[190,70,60]);for(let k=0;k<H;k+=4)m.box(x,z,1,0,.95-k/H*.65,.95-k/H*.65,y+k,y+k+.12,(k/4&1)?[230,230,226]:[190,70,60])}else if(/Chemin/.test(n))m.box(x,z,1,0,1.1,1.1,y-1,y+clamp(h||28,10,120),[170,104,82],4);else if(/Calvaire|Croix/.test(n)){m.box(x,z,1,0,.7,.7,y-.3,y+.8,STONE,4);m.box(x,z,1,0,.11,.11,y+.8,y+3.1,[90,88,84]);m.box(x,z,1,0,.6,.1,y+2.3,y+2.52,[90,88,84])}else if(/lev/.test(n))m.box(x,z,1,0,.8,.8,y-1,y+clamp(h||20,8,100),[180,180,176])}
  if(I&&I.tank)for(const f of I.tank)if(/eau/.test(f.properties.nature||''))for(const R of polysOf(f.geometry)){const b=bounds(R[0]),x=(b[0]+b[2])/2,z=(b[1]+b[3])/2,w=clamp((b[2]-b[0])/2,2.5,12),h=clamp(+f.properties.hauteur||28,12,70);if(!inb(x,z))continue;const y=hAt(x,z);for(let k=0;k<20;k++){const a=k/20*6.2832,c=(k+1)/20*6.2832,n=[Math.cos((a+c)/2),Math.sin((a+c)/2)],g=(r0,y0,r1,y1,s)=>m.face([[x+Math.cos(a)*r0,y0,z+Math.sin(a)*r0],[x+Math.cos(c)*r0,y0,z+Math.sin(c)*r0],[x+Math.cos(c)*r1,y1,z+Math.sin(c)*r1],[x+Math.cos(a)*r1,y1,z+Math.sin(a)*r1]],[n[0]*(1-Math.abs(s)),s,n[1]*(1-Math.abs(s))],[212,208,198],[[0,0],[1,0],[1,1],[0,1]],4,.4);g(w*.42,y-1,w*.36,y+h*.66,0);g(w*.36,y+h*.66,w,y+h*.8,-.5);g(w,y+h*.8,w,y+h*.96,0);g(w,y+h*.96,.05,y+h,.8)}}
  const pyl=[];if(I&&I.pyl)for(const f of I.pyl){if(f.geometry.type!=='Point')continue;const[x,z]=toW(f.geometry.coordinates);pyl.push([x,z,clamp(+f.properties.hauteur||32,12,80)])}
  const wires=[];if(I&&I.wire)for(const f of I.wire)for(const l of linesOf(f.geometry))for(let i=1;i<l.length;i++)wires.push([l[i-1],l[i]]);
  const topOf=p=>{for(const q of pyl)if(Math.hypot(q[0]-p[0],q[1]-p[1])<12)return q[2]*.86;return 28};
  for(const[x,z,h]of pyl){if(!inb(x,z))continue;const y=hAt(x,z),c=[138,144,148];let u=[1,0];for(const[a,b]of wires)if(Math.hypot(a[0]-x,a[1]-z)<12||Math.hypot(b[0]-x,b[1]-z)<12){const l=Math.hypot(b[0]-a[0],b[1]-a[1])||1;u=[(b[0]-a[0])/l,(b[1]-a[1])/l];break}const w=h*.095,P=(a,b,k)=>{const s=w*(k<.62?1-k*1.25:.225);return[x+u[0]*a*s-u[1]*b*s,y+h*k-.3,z+u[1]*a*s+u[0]*b*s]},C=[[-1,-1],[1,-1],[1,1],[-1,1]];
      for(const[a,b]of C){beam(P(a,b,0),P(a,b,.62),.11,c);beam(P(a,b,.62),P(a,b,1),.09,c)}const L=[0,.2,.37,.5,.62,.74,.86,.97];for(let i=0;i<L.length-1;i++)C.forEach((a,k)=>{const b=C[(k+1)%4];beam(P(...a,L[i]),P(...b,L[i+1]),.055,c);beam(P(...b,L[i]),P(...a,L[i+1]),.055,c)});for(const[k,q]of[[.68,.15],[.8,.19],[.92,.13]])for(const g of[-1,1]){const e=[x-u[1]*g*h*q,y+h*k,z+u[0]*g*h*q];beam(P(0,g,k),e,.08,c);beam(P(0,g,k+.05),e,.06,c)}}
  for(const[a,b]of wires){const mx=(a[0]+b[0])/2,mz=(a[1]+b[1])/2;if(!inb(mx,mz))continue;const L=Math.hypot(b[0]-a[0],b[1]-a[1])||1,u=[(b[0]-a[0])/L,(b[1]-a[1])/L],ya=hb(a[0],a[1])+topOf(a),yb=hb(b[0],b[1])+topOf(b),sag=Math.min(11,L*L/9500);for(const o of[-6,-3.4,3.4,6]){let pr=null;for(let k=0;k<=12;k++){const t=k/12,q=[mix(a[0],b[0],t)-u[1]*o,mix(ya,yb,t)-sag*4*t*(1-t)-(Math.abs(o)>4?3:0),mix(a[1],b[1],t)+u[0]*o];if(pr)beam(pr,q,.035,[52,56,60]);pr=q}}}
  for(const t of all)for(const p of t.poi)if(inb(p[0],p[1])&&!lab.some(q=>q[3]===p[2]&&Math.hypot(q[0]+x0-p[0],q[2]+z0-p[1])<60))lab.push([p[0]-x0,hAt(p[0],p[1]),p[1]-z0,p[2],p[3],p[4]]);
  for(const f of me&&!useIgn?me.polys:me?me.polys.filter(f=>f.c==='res'&&!px):[]){if(!f.r)continue;const st={wood:6.2,orchard:8,res:12,park:15,grass:26,farm:70}[f.c];if(!st)continue;const b=bounds(f.r[0]);
    for(let z=Math.max(z0,b[1]);z<Math.min(z0+S,b[3]);z+=st)for(let x=Math.max(x0,b[0]);x<Math.min(x0+S,b[2]);x+=st){const j=f.c==='orchard'?.12:1,px=x+rand()*st*j,pz=z+rand()*st*j,v=rand();if(!inb(px,pz)||at(occ,px,pz))continue;
      if(f.c==='wood'){if(!at(verge,px,pz)&&v>.4)continue}else if(f.c==='res'){if(v>.42&&LZ.h(px,pz)==null)continue}else if(f.c==='grass'||f.c==='park'){if(v>.5)continue}else if(f.c==='farm'&&v>.05)continue;
      if(nt>11000||!inside(px,pz,f.r))continue;const u=rand();
      if(f.c==='wood')put(px,pz,u<.6?0:u<.86?1:u<.92?2:3,.95+rand()*.6);else if(f.c==='orchard')put(px,pz,0,.45);else if(f.c==='res')put(px,pz,u<.5?3:u<.85?0:u<.93?1:2,.5+rand()*.4);else put(px,pz,u<.3?3:0,.75+rand()*.5)}}

  // garden walls and hedges around the houses: a hedge where the aerial photo is green there, else a wall, of brick, render or stone by the plot
  // The laser measured where something stands and how tall; Gemini saw what it is and its colour. Within 5 m of each other they are one thing.
  // Rule: a wall or hedge runs on along its plot. A gap under 3 m between two stretches in line is closed (a gateway is wider).
  {const G=new Map(),W0=LZ.walls,key=(x,z)=>Math.floor(x/3)+','+Math.floor(z/3),E=[];W0.forEach((s,i)=>{const L=Math.hypot(s[2]-s[0],s[3]-s[1])||1,ux=(s[2]-s[0])/L,uz=(s[3]-s[1])/L;for(const e of[[s[0],s[1],-ux,-uz],[s[2],s[3],ux,uz]]){e.push(i,s[4]);E.push(e);const k=key(e[0],e[1]);G.has(k)?G.get(k).push(e):G.set(k,[e])}});
    for(const e of E)for(let dj=-1;dj<2;dj++)for(let di=-1;di<2;di++)for(const f of G.get(key(e[0]+di*3,e[1]+dj*3))||[]){const dx=f[0]-e[0],dz=f[1]-e[1],d=Math.hypot(dx,dz);if(f[4]<=e[4]||d<.4||d>=3||(dx*e[2]+dz*e[3])/d<.85||e[2]*f[2]+e[3]*f[3]>-.85)continue;W0.push([e[0],e[1],f[0],f[1],(e[5]+f[5])/2])}}
  // A fence is seen through: posts every 2.5 m and wires, not a panel; from height y0 up when it tops a low wall.
  const fence=(cx,cz,ux,uz,hl,y,h,c,y0=0)=>{for(let t=-hl;t<=hl+.01;t+=Math.max(.5,2*hl/Math.max(1,Math.round(2*hl/2.5))))m.box(cx+ux*t,cz+uz*t,ux,uz,.04,.04,y+y0-.3,y+h,c,4);for(let r=y0+(h-y0)/4;r<=h;r+=(h-y0)/4)m.box(cx,cz,ux,uz,hl,.02,y+r-.06,y+r-.03,c,4)};
  // Rules of a built-up street in France: a fence stands on a low wall, and a wall under 0.9 m carries a railing up to 1.5 m.
  const low=[186,180,168],street=(k,cx,cz,ux,uz,hl,y,h,c)=>{if(!built(cx,cz))return k==='fence'?fence(cx,cz,ux,uz,hl,y,h,c||[70,80,72]):m.box(cx,cz,ux,uz,hl,.11,y-.5,y+h,c||[196,188,172],4);
    if(k==='fence'){m.box(cx,cz,ux,uz,hl,.1,y-.5,y+.4,low,4);fence(cx,cz,ux,uz,hl,y,Math.max(h,1.3),c||[70,80,72],.4)}else{m.box(cx,cz,ux,uz,hl,.11,y-.5,y+h,c||[196,188,172],4);if(h<.9)fence(cx,cz,ux,uz,hl,y,1.5,[60,64,62],h)}};
  const runs=seen.filter(p=>p[4]>.5&&(p[0]==='wall'||p[0]==='fence'||p[0]==='hedge')),by=(x,z,L)=>L.find(p=>Math.abs(p[1]-x)<5&&Math.abs(p[2]-z)<5),rgb=c=>[c>>16&255,c>>8&255,c&255],
  /* Rule: a street is fenced alike. A fence or wall nobody saw takes the colour of the nearest one of its kind that was seen with its colour, within 60 m. */
  tinted=runs.filter(p=>p[5]),tint=(x,z,k)=>{let b=0,d=60;for(const p of tinted)if(p[0]===k){const e=Math.hypot(p[1]-x,p[2]-z);if(e<d){d=e;b=p[5]}}return b&&rgb(b)},mids=LZ.walls.map(w=>[0,(w[0]+w[2])/2,(w[1]+w[3])/2]);
  for(const[ax,az,bx,bz,h]of LZ.walls){const cx=(ax+bx)/2,cz=(az+bz)/2;if(at(rid,cx,cz))continue; // a plot's edge that crosses a road: a hedge there would stand in the car's way and over the camera
   const L=Math.hypot(bx-ax,bz-az),y=hAt(cx,cz),q=px?shot(cx,cz):[0,0,0],k=Math.abs(Math.round(ax/9)*31+Math.round(az/9)*17)%5;
    // Taller than a garden wall is built: a tall hedge if the photo is green or in its own shade, else something unknown, left out.
    const ux0=(bx-ax)/L,uz0=(bz-az)/L,g=by(cx,cz,runs)||tinted.find(p=>{const dx=cx-p[1],dz=cz-p[2],sx=Math.sin(p[3]*Math.PI/180),sz=-Math.cos(p[3]*Math.PI/180);return dx*dx+dz*dz<625&&Math.abs(sx*ux0+sz*uz0)>.94&&Math.abs(dz*sx-dx*sz)<2}); /* Rule: one frontage, one fence: what was seen of a stretch holds for the rest of its line, 25 m either way */if(g&&h<=2.6&&(g[0]!=='wall'||g[5])){ /* a wall seen without its colour says no more than the laser does */if(g[0]==='hedge')m.box(cx,cz,(bx-ax)/L,(bz-az)/L,L/2+.2,.45,y-.5,y+h,g[5]?rgb(g[5]):[q[0]*.55+18,q[1]*.5+30,q[2]*.5+12],7);else street(g[0],cx,cz,(bx-ax)/L,(bz-az)/L,L/2,y,h,g[5]?rgb(g[5]):0);nf++;continue}
    const tall=h>2.6;if(tall&&!(q[1]>=q[0]&&q[0]+q[1]+q[2]<420))continue;
    /* Rule: a hedge is thick and a wall is thin. The laser's 1 m squares beside the line are still high for a hedge, down at the ground for a wall; with that, green or the dark of its own shade in the photo is enough. */
    let thick=0;for(const t of[.25,.5,.75]){const x=ax+(bx-ax)*t,z=az+(bz-az)*t,nx=-(bz-az)/L,nz=(bx-ax)/L;if(Math.max(LZ.h(x+nx,z+nz)||0,LZ.h(x-nx,z-nz)||0)>h*.6)thick++}
    const plant=q[1]>q[0]*1.06&&q[1]>q[2]*1.1||thick>1&&q[1]>=q[0]*.97&&(q[1]>=q[2]||q[0]+q[1]+q[2]<240);
    if(tall||plant)m.box(cx,cz,(bx-ax)/L,(bz-az)/L,L/2+.2,tall?.7:.45,y-.5,y+Math.min(h,3.2) /* taller is the trees behind it */,[q[0]*.55+30,q[1]*.5+44,q[2]*.5+20],7);
    /* Rule: in a built-up street what the laser finds under 1.4 m is a low wall with wire or white rails over it; a full wall is taller. */
    else if(h<1.4&&built(cx,cz))street('fence',cx,cz,(bx-ax)/L,(bz-az)/L,L/2,y,h,tint(cx,cz,'fence')||(k<3?[62,86,66]:[226,226,220]));
    else m.box(cx,cz,(bx-ax)/L,(bz-az)/L,L/2,.11,y-.5,y+h,tint(cx,cz,'wall')||(k<2?[222,214,196]:k<4?[206,198,182]:[150,146,138]),4);nf++} // rendered or bare concrete: three drives through a brick village showed no brick garden wall
  // Gemini's own where the laser has nothing near (outside France, or a fence too thin for it): a usual height then. Its lamps, which nothing else knows of.
  for(const p of seen){const[k,x,z,t,l,c]=p;if(x<x0||z<z0||x>=x0+S||z>=z0+S||at(rid,x,z))continue;const y=hAt(x,z);
    if(k==='lamp'){lampAt(x,z,y,Math.sin(t*Math.PI/180),-Math.cos(t*Math.PI/180),1);continue}
    if(k==='pole'){poleAt(x,z,y);continue} /* a wooden power or phone pole the phone found in the laser survey, its crossarm on top; not one that falls on a house */
    if(!runs.includes(p)||by(x,z,mids))continue;const lh=LZ.h(x,z),h=lh>=.5&&lh<=3?lh:k==='wall'?1.2:k==='fence'?1.2:1.4,ux=Math.sin(t*Math.PI/180),uz=-Math.cos(t*Math.PI/180);
    // The phone places these to a few metres: one that would stand on the road or its edge, or a short one all alone, is a misplaced one, left out.
    let bad=l<5&&!runs.some(o=>o!==p&&Math.hypot(o[1]-x,o[2]-z)<l/2+6)&&!LZ.walls.some(w=>Math.hypot((w[0]+w[2])/2-x,(w[1]+w[3])/2-z)<l/2+6);for(let a=-1;a<=1&&!bad;a+=.5)for(const o of[-1.5,0,1.5])if(at(rid,x+ux*a*l/2-uz*o,z+uz*a*l/2+ux*o)){bad=true;break}if(bad)continue;
    if(k==='hedge')m.box(x,z,ux,uz,l/2+.2,.45,y-.5,y+h,c?rgb(c):[52,84,40],7);else street(k,x,z,ux,uz,l/2,y,h,c?rgb(c):0);nf++}
  // the gardens' bushes and trees: something green, 0.6 to 2.5 m tall, or over 4 m and green or in its own shade, off the roads and the houses
  if(px){let n=0,nb2=0;for(const q of LZ.sq)for(let j=3;j<q.n;j+=4)for(let i=3;i<q.n;i+=4){const h=q.g[j*q.n+i],x=q.x+i+.5,z=q.z+j+.5,tree=h>=4&&(i-3)%8==0&&(j-3)%8==0;if(h<.6||h>2.5&&!tree||(tree?n>2500:nb2>1500)||!inb(x,z)||at(occ,x,z)||!at(verge,x,z)||nt>13000)continue;if(tree&&(at(rid,x+3,z)||at(rid,x-3,z)||at(rid,x,z+3)||at(rid,x,z-3)))continue;/* its crown would hang over the road and hide the car */const c=shot(x,z);if(tree?c[1]>=c[0]&&c[0]+c[1]+c[2]<420:c[1]>c[0]*1.06&&c[1]>c[2]*1.1){if(tree){put(x,z,h>16?1:0,clamp(h/10,.45,1.9));n++}else{put(x,z,3,clamp(h/1.7,.45,1.4));nb2++}}}}

  // ground picture
  const cv=new OffscreenCanvas(P,P),c=cv.getContext('2d'),k=P/S;c.setTransform(k,0,0,k,-x0*k,-z0*k);
  const COL={res:'#7d8f58',ind:'#8d8c82',farm:'#a29a62',wood:'#4c5b2f',orchard:'#76894a',grass:'#7b964b',park:'#719145',pitch:'#69a04c',sand:'#cbbb8c',water:'#46647a'};
  if(photo){c.filter='brightness(1.12) saturate(1.18)';c.imageSmoothingQuality='high';c.drawImage(photo,x0,z0,S,S);c.filter='none';photo.width=photo.height=1}else{c.fillStyle='#87964f';c.fillRect(x0,z0,S,S)}
  const polys=photo?[]:me?me.polys:[];
  const path=rs=>{c.beginPath();for(const r of rs){r.forEach((p,i)=>i?c.lineTo(p[0],p[1]):c.moveTo(p[0],p[1]));c.closePath()}};
  // patchwork of crops over farmland, anchored to the world so neighbours agree
  const crops=['#a89c60','#93974f','#8a9c4b','#b3a56c','#7f9446','#9c8a5c','#a6a258'];
  const field=()=>{const a=.42,ca=Math.cos(a),sa=Math.sin(a),D=310,E=190;const u0=(x0*ca+z0*sa),v0=(-x0*sa+z0*ca);for(let j=Math.floor((v0-S)/E)-1;j<(v0+S*1.5)/E+1;j++)for(let i=Math.floor((u0-S)/D)-1;i<(u0+S*1.5)/D+1;i++){const r=rng(i*7919^j*104729),o=(j&1)*D*.5,u=i*D+o,v=j*E,q=[[u,v],[u+D,v],[u+D,v+E],[u,v+E]].map(([s,t])=>[s*ca-t*sa,s*sa+t*ca]);const b=bounds(q);if(b[0]>x0+S||b[2]<x0||b[1]>z0+S||b[3]<z0)continue;path([q]);c.fillStyle=crops[r()*crops.length|0];c.fill('evenodd');c.lineWidth=2.2;c.strokeStyle='#76874a';c.stroke();
      c.save();c.clip();c.lineWidth=.9;c.strokeStyle='rgba(60,60,20,.13)';c.beginPath();const rows=r()<.5;for(let s=0;s<(rows?D:E);s+=6){const A=rows?[u+s,v]:[u,v+s],B=rows?[u+s,v+E]:[u+D,v+s];c.moveTo(A[0]*ca-A[1]*sa,A[0]*sa+A[1]*ca);c.lineTo(B[0]*ca-B[1]*sa,B[0]*sa+B[1]*ca)}c.stroke();c.restore()}};
  for(const f of polys)if(f.c==='farm'){c.save();path(f.r);c.clip('evenodd');field();c.restore()}
  const ord=['res','ind','grass','park','orchard','wood','sand','pitch','water'];
  for(const o of ord)for(const f of polys)if(f.c===o){path(f.r);c.fillStyle=COL[o];c.fill('evenodd')}
  for(const f of polys)if(f.c==='stream'){c.beginPath();f.l.forEach((p,i)=>i?c.lineTo(p[0],p[1]):c.moveTo(p[0],p[1]));c.lineWidth=f.w;c.strokeStyle=COL.water;c.stroke()}
  /* Water is painted in one blue nothing else has, which the ground's shader turns into water (groundM): from the photo a river looks like a lawn. */
  for(const w of water){path(w);c.fillStyle='#0a3ca0';c.fill('evenodd')}
  c.lineJoin=c.lineCap='round';
  const line=(l,w,s)=>{c.beginPath();l.q.forEach((p,i)=>i?c.lineTo(p.x,p.z):c.moveTo(p.x,p.z));c.lineWidth=w;c.strokeStyle=s;c.stroke()};
  for(const l of roads)if(!l.br&&l.rank>=0){if(photo){line(l,l.w+2.4,'rgba(128,124,96,.5)')}else{line(l,l.w+5,'rgba(126,134,78,.55)');line(l,l.w+2.2,l.rank>=5?'#9a9482':'#a2946f')}}
  // paved kerbs in towns
  c.save();c.beginPath();for(const f of polys)if(f.c==='res'||f.c==='ind')for(const r of f.r){r.forEach((p,i)=>i?c.lineTo(p[0],p[1]):c.moveTo(p[0],p[1]));c.closePath()}c.clip('evenodd');for(const l of roads)if(!l.br&&l.rank>=1&&l.rank<5)line(l,l.w+3.4,'#a8a59c');c.restore();
  for(const l of roads)if(!l.br&&(l.rank>=0||!photo))line(l,l.w,l.rank<0?'#a08f6a':'#6d6c6a');
{const Q=320,o=new OffscreenCanvas(Q,Q),d=o.getContext('2d'),f=Q/S;d.setTransform(f,0,0,f,-x0*f,-z0*f);d.fillStyle='rgba(38,38,28,.5)';d.beginPath();for(const r of foot){r.forEach((p,i)=>i?d.lineTo(p[0],p[1]):d.moveTo(p[0],p[1]));d.closePath()}d.fill();d.lineWidth=2.5;d.strokeStyle='rgba(38,38,28,.22)';d.stroke();c.imageSmoothingQuality='medium';c.drawImage(o,x0,z0,S,S);o.width=o.height=1}
  const bmp=cv.transferToImageBitmap();

  // terrain normals
  const nr=new Int8Array(V*V*4);for(let j=0;j<V;j++)for(let i=0;i<V;i++){const g=(a,b)=>a<0||b<0||a>n||b>n?hb(x0+a*cs,z0+b*cs):H[b*V+a];let dx=(i&&i<n)?H[j*V+i+1]-H[j*V+i-1]:g(i+1,j)-g(i-1,j),dz=(j&&j<n)?H[j*V+V+i]-H[j*V-V+i]:g(i,j+1)-g(i,j-1);const L=Math.hypot(dx,2*cs,dz);nr.set([-dx/L*127,2*cs/L*127,-dz/L*127,0],(j*V+i)*4)}

  // heights and speeds along the driven route
  const Rt=W.route,idx=[],ys=[],rk=[],ro=[];const hash=new Map();
  for(const l of roads)if(l.rank>=0)for(const q of l.q){const k=(q.x/12|0)+','+(q.z/12|0);if(!hash.has(k))hash.set(k,[]);hash.get(k).push([q,l])}
  for(let i=0;i<Rt.x.length;i++){const x=Rt.x[i],z=Rt.z[i];if(!inb(x,z))continue;let best=null,bs=1e9;const a=x/12|0,b=z/12|0;for(let u=-1;u<2;u++)for(let v=-1;v<2;v++)for(const[q,l]of hash.get((a+u)+','+(b+v))||[]){const s=Math.hypot(q.x-x,q.z-z)+(1-Math.abs(q.tx*Rt.dx[i]+q.tz*Rt.dz[i]))*26;if(s<bs){bs=s;best=[q,l]}}
    idx.push(i);ys.push(best&&bs<16?best[0].y+.12:hAt(x,z)+.2);rk.push(best&&bs<16?best[1].rank:1);{const b=best&&bs<16?best[1]:null,w=b?b.w/2:2.5;ro.push(!b?1.2:b.rank>=5?-w+1.05+3.5*(Math.floor((2*w-3.3)/3.5+.001)-.5):b.ramp?0:b.one?w*.3:Math.min(1.9,w*.48))}}
  const rp=[];for(const l of roads)if(l.rank>=0){const w=l.w/2,o=l.rank>=5?-w+1.05+3.5*(Math.floor((2*w-3.3)/3.5+.001)-.5):l.ramp?0:l.one?w*.3:Math.min(1.9,w*.48);for(const q of l.q)if(inb(q.x,q.z,12))rp.push(q.x-x0,q.y+.12,q.z-z0,q.tx,q.tz,o,l.rank,l.one||l.rank>=5||l.ramp?1:0)}
  /* How built-up the ground is, 255 at a building down to 0 at 45 m from any: ground that is not green is a yard or a pavement there, and a field elsewhere. shortcut: a neighbour square's buildings are not counted, a line of 45 m at most may show at a square's edge. */
  const tw=new Uint8Array(V*V);for(const b of blds){const e=bounds(b.r[0]),i0=Math.max(0,Math.ceil((e[0]-45-x0)/cs)),i1=Math.min(n,Math.floor((e[2]+45-x0)/cs)),j0=Math.max(0,Math.ceil((e[1]-45-z0)/cs)),j1=Math.min(n,Math.floor((e[3]+45-z0)/cs));for(let j=j0;j<=j1;j++)for(let i=i0;i<=i1;i++){const x=x0+i*cs,z=z0+j*cs,d=Math.hypot(Math.max(e[0]-x,0,x-e[2]),Math.max(e[1]-z,0,z-e[3])),t=255*Math.max(0,1-d/45);if(t>tw[j*V+i])tw[j*V+i]=t}}
  /* The ball round each mesh, and the ground's own points: here, where nobody waits for them; on the page they stopped the picture for a tenth of a second and more. */
  const ball=p=>{const a=[1e9,1e9,1e9],b=[-1e9,-1e9,-1e9];for(let i=0;i<p.length;i+=3)for(let k=0;k<3;k++){const v=p[i+k];if(v<a[k])a[k]=v;if(v>b[k])b[k]=v}return p.length?[(a[0]+b[0])/2,(a[1]+b[1])/2,(a[2]+b[2])/2,Math.hypot(b[0]-a[0],b[1]-a[1],b[2]-a[2])/2]:[0,0,0,0]};
  const gp=new Float32Array(V*V*3),mesh=m.out(),road=rm.out();for(let j=0;j<V;j++)for(let i=0;i<V;i++){const k=j*V+i;gp[k*3]=i*cs;gp[k*3+1]=H[k];gp[k*3+2]=j*cs}
  return{gp,balls:[gp,road.p,mesh.p].map(ball),lo:H.reduce((a,b)=>Math.min(a,b),1e9)-5,lm:LM.filter(l=>inb(l.x,l.z)).map(l=>[l.id,l.x,hAt(l.x,l.z),l.z]),x0,z0,S,H,nr,tw,bmp,occ,crop,M,rp:new Float32Array(rp),animals:new Float32Array(animals),turb:new Float32Array(turb),lab,src:{ign:!!(I&&I.had),photo:!!photo,miss},ro:new Float32Array(ro),mesh,road,inst:new Float32Array(inst),nb,nt,nf,bd:new Float64Array(bd),wl:new Float32Array(wl),wb:new Uint32Array(wb),ri:new Uint32Array(idx),ry:new Float32Array(ys),rk:new Float32Array(rk)}}

async function far(cx,cz){const R=9600,n=96,cs=R*2/n,V=n+1,h=await elevation(cx-R,cz-R,R*2,4),H=new Float32Array(V*V);for(let j=0;j<V;j++)for(let i=0;i<V;i++)H[j*V+i]=h(cx-R+i*cs,cz-R+j*cs);return{H,cx,cz,R,n}}

self.onmessage=async({data:d})=>{
  if(d.init){W=d.init;W.S=W.K/N;cache.clear();dems.clear();return}
  if(d.seen){SEEN=d.seen;return}
  const run=W;
  try{if(!d.far){Q=d.lv??1;GW=d.gw!==false} /* the country far off comes while a square is being built: it must not change that square's level */const o=d.far?await far(...d.far):await build(d.x,d.y,d.hi,d.hi?2048:1024);if(run!==W)return;
    const t=[];for(const v of[o.gp,o.wl,o.wb,o.bd,o.H,o.nr,o.tw,o.occ,o.inst,o.ri,o.ry,o.rk,o.ro,o.rp,o.crop,o.animals,o.turb])if(v)t.push(v.buffer);if(o.bmp)t.push(o.bmp);for(const g of[o.mesh,o.road])if(g)for(const v of Object.values(g))t.push(v.buffer);
    self.postMessage({key:d.key,far:!!d.far,run:W.run,...o},t)}
  catch(e){self.postMessage({key:d.key,run:run.run,error:String(e&&e.stack||e)})}};
