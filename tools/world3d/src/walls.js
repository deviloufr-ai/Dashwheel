// Photos of real walls, one a wall: where each stands, how good it is, and what each says of its building's material and colour.
import * as T from 'three';
export const SIZE=256,SLOTS=256;
const R=6378137*Math.PI/180,rad=Math.PI/180;
const ang=(a,b)=>Math.abs(((a-b+540)%360+360)%360-180);
export const list=[];let db=null;
/** What streets look like, as the phone had them described: each a place and a [look] of its houses (walls, roof, brick or not, metres between windows). */
export const spots=[];
const hex=h=>[1,3,5].map(i=>parseInt(h.slice(i,i+2),16));
/** The car's list of them, each [lat, lon, walls, roof, material, spacing]. */
export const setSpots=j=>{spots.length=0;for(const[lat,lon,c,r,m,bay,floors]of j)spots.push({lat,lon,look:{rgb:m==='brick'?dull(hex(c)):hex(c),roof:hex(r),brick:m==='brick',bay,floors:floors||0}})};
const NEAR=45; // a street's look reaches this far, as on the phone
const tx=(m,f)=>new Promise((ok,no)=>{if(!db)return ok();const t=db.transaction('w',m),q=f(t.objectStore('w'));t.oncomplete=()=>ok(q&&q.result);t.onerror=()=>no(t.error)});
export const apart=(a,b)=>Math.hypot((a.lon-b.lon)*R*Math.cos(a.lat*rad),(a.lat-b.lat)*R);
/** The photo already held of the wall [m] shows, if any: the same place, facing the same way, about as wide. */
export const held=m=>list.find(o=>ang(o.hd,m.hd)<28&&o.w/m.w<1.3&&m.w/o.w<1.3&&apart(o,m)<4.5);
/** Worth taking only where there is none yet, or when a fifth sharper than the one held: nothing is made twice. */
export const worth=(m,raw)=>{const o=held(m);return!o||m.q>(raw&&o.raw||o.q)*1.2};
export async function open(){try{db=await new Promise((ok,no)=>{const r=indexedDB.open('wall-photos',1);r.onupgradeneeded=()=>r.result.createObjectStore('w',{keyPath:'id'});r.onsuccess=()=>ok(r.result);r.onerror=()=>no(r.error)});for(const w of await tx('readonly',s=>s.getAll())||[])list.push(w)}catch(e){console.warn('Wall photos are not kept',e)}}
export async function add(m){const o=held(m);if(o){list.splice(list.indexOf(o),1);await tx('readwrite',s=>s.delete(o.id)).catch(()=>{})}list.push(m);await tx('readwrite',s=>s.put(m)).catch(()=>{});return!!o}
export const clear=async()=>{list.length=0;await tx('readwrite',s=>s.clear())};

/** Sharp and mostly wall? Returns 0 for a blur, a hedge or a dark frame, else how good (about 1). */
export function judge(px,n){let sum=0,s2=0,green=0,lum=0,c=0;const L=(i)=>px[i]*.3+px[i+1]*.59+px[i+2]*.11;
  for(let y=2;y<n-2;y+=2)for(let x=2;x<n-2;x+=2){const i=(y*n+x)*4,l=L(i),e=4*l-L(i-8)-L(i+8)-L(i-n*8)-L(i+n*8);sum+=e;s2+=e*e;lum+=l;if(px[i+1]>px[i]*1.09&&px[i+1]>px[i+2]*1.12)green++;c++}
  const v=s2/c-(sum/c)**2,g=green/c,m=lum/c;if(m<32||m>236||g>.42||v<14)return 0;return Math.min(1.25,.6+Math.sqrt(v)/60)*(1-g*.8)}

/**
 * What a wall's photo says of the wall: its colour and whether it is brick, or null when it shows too little wall.
 * The photo itself is never drawn: it is metres off, half roof, hedge and parked cars (looked at on 287 of them,
 * 2026-12-29), so it only picks the drawn material and its colour. The colour is the commonest one in the middle
 * of the photo, not the mean: the mean of a brick wall and a white van is pink.
 */
/* Brick said as a hex colour comes out pillar-box red under the 3D sun: pulled a third of the way to its grey. */
const dull=c=>{const l=c[0]*.3+c[1]*.59+c[2]*.11;return c.map(v=>Math.round(v*.62+l*.3))};
export function look(px,n){const bins=new Map();let all=0;
  for(let y=n*.3|0;y<n*.92;y+=2)for(let x=n*.08|0;x<n*.92;x+=2){const i=(y*n+x)*4,r=px[i],g=px[i+1],b=px[i+2],hi=Math.max(r,g,b),lo=Math.min(r,g,b);all++;
    if(hi<62||(hi<125&&hi-lo<14)||(hi>205&&hi-lo<26&&b>=r-6)||(g>r*1.06&&g>b*1.08))continue; // shade, slate and tarmac, sky, leaves
    const k=(r>>4)<<8|(g>>4)<<4|b>>4,q=bins.get(k);if(q){q[0]++;q[1]+=r;q[2]+=g;q[3]+=b}else bins.set(k,[1,r,g,b])}
  let best=null,top=0;for(const[k,q]of bins){let c=0;for(const d of[0,-256,256,-16,16,-1,1])c+=bins.get(k+d)?.[0]||0;if(c>top){top=c;best=k}}
  if(best==null||top<all*.16)return null;let c=0,r=0,g=0,b=0;for(const d of[0,-256,256,-16,16,-1,1]){const q=bins.get(best+d);if(q){c+=q[0];r+=q[1];g+=q[2];b+=q[3]}}r/=c;g/=c;b/=c;
  const brick=r>g*1.13&&r-b>r*.2&&r<205,k=Math.min(brick?1.3:1.7,Math.max(1,(brick?135:185)/(r*.3+g*.59+b*.11))); // lifted a little: the camera sees walls under cloud and in shade, the 3D sun lights them itself
  return{rgb:[r,g,b].map(v=>Math.min(255,Math.round(v*k))),brick,lum:r*.3+g*.59+b*.11}}

export function layer(renderer){
  const data=new T.DataTexture(new Uint8Array(SLOTS*8),SLOTS,2);data.colorSpace=T.SRGBColorSpace;data.needsUpdate=true;
  const u={uW:{value:data}},slots=Array(SLOTS).fill(null),cv=document.createElement('canvas');cv.width=cv.height=SIZE;const g=cv.getContext('2d',{willReadFrequently:true});let loading=0;
  /** Read once a photo: [look] of it is kept on the wall, false when it says nothing. */
  const read=async m=>{if(m.look===undefined){const b=m.blob||await(await fetch(m.src)).blob(),i=await createImageBitmap(b);g.drawImage(i,0,0,SIZE,SIZE);i.close();m.look=look(g.getImageData(0,0,SIZE,SIZE).data,SIZE)||false}return m.look};
  /** A slot's two colours: the walls' and whether brick, then the roof's (black: its own) and the windows' spacing, 32 to a metre. */
  function push(at,k){data.image.data.set([...k.rgb,(k.brick?128:0)+Math.round((k.fh||0)*20)],at*4);data.image.data.set([...(k.roof||[0,0,0]),Math.min(255,Math.round((k.bay||0)*32))],(SLOTS+at)*4);data.needsUpdate=true}
  /** The walls of chunk [c] that [list] has photos of. */
  function match(c,toWorld){c.wm=[];c.ws=[];c.st=-1;if(!c.wl)return;for(const s of spots){const[x,z]=toWorld(s);if(x>c.x0-NEAR&&z>c.z0-NEAR&&x<c.x0+c.S+NEAR&&z<c.z0+c.S+NEAR)c.ws.push({x,z,s})}
   const n=c.wl.length/8,taken=new Set();
    for(const m of list){const[x,z]=toWorld(m),lx=x-c.x0,lz=z-c.z0;if(lx<-6||lz<-6||lx>c.S+6||lz>c.S+6)continue;const fx=Math.sin(m.hd*rad),fz=-Math.cos(m.hd*rad);let b=-1,bs=13;
      for(let i=0;i<n;i++){const k=i*8,dx=c.wl[k+1]-lx,dz=c.wl[k+2]-lz;if(dx>13||dx<-13||dz>13||dz<-13||taken.has(i))continue;const dot=c.wl[k+3]*fx+c.wl[k+4]*fz;if(dot<.8)continue;const s=Math.hypot(dx,dz)+Math.abs(Math.log(c.wl[k+5]/m.w))*12+(1-dot)*20;if(s<bs){bs=s;b=i}}
      if(b>=0){taken.add(b);c.wm.push({i:b,m,b:c.wb[b]})}}}
  function dressHouse(c,bi,slot,m){const A=c.bl.geometry.attributes,a=c.bd[bi*5],e=c.bd[bi*5+1],X=A.aux.array;c.was??=new Map();if(!c.was.has(bi))c.was.set(bi,A.lay.array.slice(a,e));
    for(let i=a;i<e;i++){const t=X[i*4+2];if(t===1||t===2||t===3||t===6||t===7)A.lay.array[i]=100+slot}A.lay.addUpdateRange(a,e-a);A.lay.needsUpdate=true;c.dressed.set(bi,m)}
  function undress(c,bi){const A=c.bl.geometry.attributes,a=c.bd[bi*5],e=c.bd[bi*5+1];A.lay.array.set(c.was.get(bi),a);A.lay.addUpdateRange(a,e-a);A.lay.needsUpdate=true;c.dressed.delete(bi)}
  /* The street look described nearest building b of square c, within NEAR, and the floor height it gives that building: the floors Gemini counted share the height the survey measured. */
  const spotOf=(c,b)=>{let best=null,d=NEAR;for(const q of c.ws||[]){const e=Math.hypot(q.x-c.bd[b*5+3],q.z-c.bd[b*5+4]);if(e<d){d=e;best=q.s}}return best},fhOf=(c,b,n)=>n?Math.min(4.5,Math.max(2.3,c.wl[c.wi.get(b)[0]*8+6]/n)):0;
  let shown=0;
  return{u,match,get shown(){return shown},
    forget(){for(let i=0;i<SLOTS;i++)slots[i]=null},
    /** The nearest photographed buildings are drawn in the material and colour of their photos; their like nearby borrow them. */
    async wear(chunks,x,z){if(loading)return;chunks=[...chunks];/* gone over several times: an iterator would be spent after the first */const near=[];for(const c of chunks){if(!c.g||!c.wm||!c.wl)continue;if(!c.wi){c.wi=new Map();c.dressed=new Map();c.wb.forEach((b,i)=>{if(!c.wi.has(b))c.wi.set(b,[]);c.wi.get(b).push(i)})}for(const w of c.wm){const k=w.i*8;near.push([Math.hypot(c.x0+c.wl[k+1]-x,c.z0+c.wl[k+2]-z),c,w])}}
      near.sort((a,b)=>a[0]-b[0]);const pick=near.slice(0,SLOTS).filter(q=>q[0]<700),use=new Set(pick.map(q=>q[2].m));for(const c of chunks)if(c.g&&c.ws)for(const q of c.ws)use.add(q.s);loading=1;let n=0;
      try{for(let i=0;i<SLOTS;i++)if(slots[i]&&!use.has(slots[i])){const m=slots[i];for(const c of chunks)if(c.dressed)for(const[b,q]of[...c.dressed])if(q===m)undress(c,b);slots[i]=null}
        for(const[,c,w]of pick){let s=slots.indexOf(w.m);if(s<0){if(w.m.look===undefined&&n++>=6)break;s=slots.indexOf(null);if(s<0)break;const k=await read(w.m).catch(()=>false);if(!k){c.wm.splice(c.wm.indexOf(w),1);continue}slots[s]=w.m;/* what was said of the street wins over the photo: under cloud or at dusk the camera sees a cream wall grey or brown (32 of 35 photos, two drives, 2026-12-30) */const d=spotOf(c,w.b),fh=d&&fhOf(c,w.b,d.look.floors);/* but a photo of a plainly light wall is not the brick house across the street */push(s,!d?k:d.look.brick&&!k.brick&&k.lum>150?{...k,bay:d.look.bay,fh}:{...d.look,fh})}
          if(c.dressed.get(w.b)!==w.m&&!(c.dressed.has(w.b)&&c.wm.some(q=>q.b===w.b&&q.m===c.dressed.get(w.b)))){if(c.dressed.has(w.b))undress(c,w.b);dressHouse(c,w.b,s,w.m)}}
        // a house nobody photographed borrows the walls of one like it within the same square
        for(const c of chunks){if(!c.dressed||!c.wm?.length)continue;const src=c.wm.filter(q=>slots.includes(q.m));if(!src.length||c.lent===src.length)continue;c.lent=src.length;const A=c.bl.geometry.attributes.aux.array;
          for(const[b,W]of c.wi){if(c.dressed.has(b)||c.wm.some(q=>q.b===b))continue;const mt=c.bd[b*5+2];if(mt!==1&&mt!==2)continue;const sd=A[c.bd[b*5]*4+3],h=c.wl[W[0]*8+6],big=Math.max(...W.map(i=>c.wl[i*8+5]));const f=src.filter(q=>Math.abs(q.h??c.wl[q.i*8+6]-h)<1.3&&big/q.m.w<1.35&&q.m.w/big<1.35);if(!f.length||sd*7.7%1>.6)continue;const q=f[Math.floor(sd*977%1*f.length)];dressHouse(c,b,slots.indexOf(q.m),q.m)}}
        // a house with no photo of its own or of its like is drawn as its street was described
        for(const c of chunks){if(!c.dressed||!c.ws?.length||c.st===c.ws.length)continue;c.st=c.ws.length;
          for(const b of c.wi.keys()){if(c.dressed.has(b)||c.wm.some(q=>q.b===b))continue;const best=spotOf(c,b);if(!best)continue;
            let s=slots.indexOf(best);if(s<0){s=slots.indexOf(null);if(s<0)break;slots[s]=best;best.look.fh=fhOf(c,b,best.look.floors);push(s,best.look)}dressHouse(c,b,s,best)}}
        shown=slots.filter(Boolean).length}finally{loading=0}}}}
