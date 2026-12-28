// Walls out of a Road watch clip: clip.mp4 with road.jsonl (what stood where, five times a second) and clip.json (the GPS).
import {rectify} from './pack.js';
import {worth,held,add,judge,SIZE} from './walls.js';
const CAM_H=1.3,TOP=9,NEAR=7,EDGE=.012,rad=Math.PI/180,R=6378137*rad;
/** Every wall the camera sees whole: its corners in the picture, its place and size. As WallPhoto.kt finds the widest. */
export function sights(line,aspect){const s=line.sketch?.picture?.around;if(!s||!s.buildings)return[];const half=Math.tan(line.hfov/2*rad),U=(x,z)=>line.carX+x/(z*2*half),V=(y,z)=>line.horizonY-(y-CAM_H)/(z*2*half)/aspect,out=[];
  const cars=(line.sketch.picture.things||[]).filter(t=>/car|truck|bus|van|motor|vehicle/i.test(t.kind)&&t.z>2).map(t=>({z:t.z,l:U(t.x-1.2,t.z),r:U(t.x+1.2,t.z)}));
  const edges=[];s.buildings.forEach((b,k)=>{const r=b.ring;for(let i=0;i<r.length;i+=2){const j=(i+2)%r.length;edges.push([r[i],r[i+1],r[j],r[j+1],k,i/2])}});
  // another wall between the camera and this place on the wall
  const behind=(x,z,k,i)=>edges.some(e=>{if(e[4]===k&&e[5]===i)return false;const dx=e[2]-e[0],dz=e[3]-e[1],q=x*dz-z*dx;if(Math.abs(q)<1e-6)return false;const t=(e[0]*dz-e[1]*dx)/q,u=(e[0]*z-e[1]*x)/q;return t>.02&&t<.985&&u>0&&u<1});
  for(const[bk,b]of s.buildings.entries()){const r=b.ring,n=r.length/2;if(n<3)continue;let ar=0;for(let i=0;i<n;i++){const j=(i+1)%n;ar+=r[i*2]*r[j*2+1]-r[j*2]*r[i*2+1]}const turn=ar>0?1:-1,top=Math.min(b.height||5,TOP);
    for(let i=0;i<n;i++){const j=(i+1)%n,ax=r[i*2],az=r[i*2+1],bx=r[j*2],bz=r[j*2+1];if(az<NEAR||bz<NEAR)continue;const w=Math.hypot(bx-ax,bz-az);if(w<3||w>40)continue;const nx=(bz-az)/w*turn,nz=-(bx-ax)/w*turn,mx=(ax+bx)/2,mz=(az+bz)/2,d=Math.hypot(mx,mz),face=-(nx*mx+nz*mz)/d;if(face<.16)continue;
      const la=U(ax,az)<U(bx,bz),p=la?[ax,az,bx,bz]:[bx,bz,ax,az],q=[[U(p[0],p[1]),V(top,p[1])],[U(p[2],p[3]),V(top,p[3])],[U(p[2],p[3]),V(0,p[3])],[U(p[0],p[1]),V(0,p[1])]];const l=q[0][0],g=q[1][0];if(l<EDGE||g>1-EDGE||Math.min(q[0][1],q[1][1])<EDGE||Math.max(q[2][1],q[3][1])>1.02)continue;if(cars.some(c=>c.z<d&&c.r>l&&c.l<g))continue;
      if([.04,.27,.5,.73,.96].some(t=>behind(ax+(bx-ax)*t,az+(bz-az)*t,bk,i)))continue;
      out.push({q,w,h:top,mx,mz,nx,nz,wide:g-l,face,key:(b.id||0)+'/'+i+'/'+Math.round(w*2)})}}return out}
function poses(notes){const s=(notes?.samples||[]).filter(p=>p.lat!=null&&p.lng!=null);if(s.length<2)return()=>null;return t=>{let i=0;while(i<s.length-2&&s[i+1].offsetMs<t)i++;const a=s[i],b=s[i+1],f=Math.max(-.5,Math.min(1.5,(t-a.offsetMs)/((b.offsetMs-a.offsetMs)||1))),lat=a.lat+(b.lat-a.lat)*f,lon=a.lng+(b.lng-a.lng)*f;
    let p=i,q=i+1;const far=()=>Math.hypot((s[q].lng-s[p].lng)*R*Math.cos(lat*rad),(s[q].lat-s[p].lat)*R);while(far()<7&&(p>0||q<s.length-1)){if(p>0)p--;if(q<s.length-1)q++}if(far()<4)return null;return{lat,lon,deg:Math.atan2((s[q].lng-s[p].lng)*Math.cos(lat*rad),s[q].lat-s[p].lat)/rad}}}
export async function fromClip(files,say){files=[...files];const video=files.find(f=>/^video\//.test(f.type)||/\.mp4$/i.test(f.name)),road=files.find(f=>/\.jsonl/i.test(f.name)),note=files.find(f=>f!==road&&/\.json$/i.test(f.name));
  if(!video||!road||!note)return{error:'A clip is three files: clip.mp4, road.jsonl and clip.json. Select them together.'};
  say('Reading what the camera saw…');const lines=(await road.text()).split('\n').filter(Boolean).map(l=>{try{return JSON.parse(l)}catch{return null}}).filter(Boolean),at=poses(JSON.parse(await note.text()));
  const el=document.createElement('video');el.muted=true;el.playsInline=true;el.preload='auto';el.src=URL.createObjectURL(video);try{await new Promise((ok,no)=>{el.onloadeddata=ok;el.onerror=()=>no(0)})}catch{return{error:'This browser cannot play that video.'}}
  const W=el.videoWidth,H=el.videoHeight,best=new Map();
  // the whole clip is judged on its notes alone; the video is opened only at the frames worth it
  for(const l of lines){const p=l.lat!=null?{lat:l.lat,lon:l.lon,deg:l.deg}:at(l.offsetMs);if(!p)continue;const c=Math.cos(p.deg*rad),s=Math.sin(p.deg*rad);
    for(const w of sights(l,H/W)){const q=w.wide*W*(.55+.45*w.face);if(w.wide*W<70)continue;const e=w.mx*c+w.mz*s,n=w.mz*c-w.mx*s,m={t:l.offsetMs/1e3,c:w.q.map(k=>[k[0]*W,k[1]*H]),lat:p.lat+n/R,lon:p.lon+e/(R*Math.cos(p.lat*rad)),hd:(Math.atan2(w.nx*c+w.nz*s,w.nz*c-w.nx*s)/rad+360)%360,w:w.w,h:w.h,q};
      const a=best.get(w.key)||[];a.push(m);a.sort((x,y)=>y.q-x.q);a.length=Math.min(a.length,3);best.set(w.key,a)}}
  const R1={added:0,better:0,had:0,poor:0,frames:0,walls:best.size},jobs=[];for(const a of best.values()){if(!worth(a[0],true)){R1.had++;continue}jobs.push(a)}
  jobs.sort((a,b)=>a[0].t-b[0].t);const cv=document.createElement('canvas');cv.width=W;cv.height=H;const g=cv.getContext('2d',{willReadFrequently:true});let last=-1;
  const seek=async t=>{if(Math.abs(t-last)<.02)return;last=t;await new Promise((ok,no)=>{const k=setTimeout(ok,4000);el.onseeked=()=>{clearTimeout(k);ok()};el.currentTime=Math.min(t,el.duration-.05)});g.drawImage(el,0,0,W,H);R1.frames++};
  const tryAll=async(js,rank)=>{const again=[];let i=0;for(const a of js){say(`Wall ${++i} of ${js.length}…`);const m=a[rank];if(!m)continue;await seek(m.t);const c=rectify(cv,m.c,true,SIZE),px=c.getContext('2d').getImageData(0,0,SIZE,SIZE).data,k=judge(px,SIZE);if(!k){a[rank+1]?again.push(a):R1.poor++;continue}
      m.raw=Math.round(m.q);m.q=Math.round(m.q*k);if(m.q<60){R1.poor++;continue}if(!worth(m)){R1.had++;continue}const blob=await new Promise(o=>c.toBlob(o,'image/jpeg',.86)),old=await add({id:Date.now().toString(36)+Math.random().toString(36).slice(2,7),lat:m.lat,lon:m.lon,hd:m.hd,w:m.w,h:m.h,q:m.q,raw:m.raw,blob,at:Date.now()});old?R1.better++:R1.added++}return again};
  let left=await tryAll(jobs,0);left.sort((a,b)=>a[1].t-b[1].t);left=await tryAll(left,1);URL.revokeObjectURL(el.src);el.removeAttribute('src');el.load();cv.width=cv.height=1;return R1}
