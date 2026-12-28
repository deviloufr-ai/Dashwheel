// Photo → straightened texture → local database → buildings.
const $=i=>document.getElementById(i),N0=512,DB='facade-pack';
export const KINDS={brick:'Brick wall',plaster:'Plaster wall',roof:'Roof',field:'Field'};
const SIZE={brick:[8,5.5],plaster:[8,5.5],roof:[4,4],field:[6,6]};
let db=null;export const items=[];
const open=()=>new Promise((ok,no)=>{const r=indexedDB.open(DB,1);r.onupgradeneeded=()=>r.result.createObjectStore('t',{keyPath:'id'});r.onsuccess=()=>ok(r.result);r.onerror=()=>no(r.error)});
const tx=(m,f)=>new Promise((ok,no)=>{if(!db)return ok();const t=db.transaction('t',m),q=f(t.objectStore('t'));t.oncomplete=()=>ok(q&&q.result);t.onerror=()=>no(t.error)});
const decode=async u=>{const i=new Image();i.src=u;await i.decode();const c=document.createElement('canvas');c.width=c.height=N0;const g=c.getContext('2d',{willReadFrequently:true});g.drawImage(i,0,0,N0,N0);return new Uint8Array(g.getImageData(0,0,N0,N0).data.buffer)};

export function exif(ab){ // GPS position and compass direction, when the phone kept them
  const v=new DataView(ab);if(v.byteLength<4||v.getUint16(0)!==0xFFD8)return null;let o=2;
  while(o+4<v.byteLength){const m=v.getUint16(o),l=v.getUint16(o+2);if((m&0xFF00)!==0xFF00)break;
    if(m===0xFFE1&&v.getUint32(o+4)===0x45786966){const b=o+10,le=v.getUint16(b)===0x4949,u2=p=>v.getUint16(b+p,le),u4=p=>v.getUint32(b+p,le);
      const dir=p=>{const e={},n=u2(p);for(let i=0;i<n;i++){const q=p+2+i*12;e[u2(q)]=q+8}return e},rat=p=>u4(p)/(u4(p+4)||1);
      try{const d=dir(u4(4)),g=d[0x8825]&&dir(u4(d[0x8825]));if(!g||!g[2]||!g[4])return null;const deg=q=>{const p=u4(q);return rat(p)+rat(p+8)/60+rat(p+16)/3600};
        const lat=deg(g[2])*(v.getUint8(b+g[1])===83?-1:1),lon=deg(g[4])*(v.getUint8(b+g[3])===87?-1:1);if(!lat&&!lon||!isFinite(lat+lon))return null;return{lat,lon,hd:g[17]?rat(u4(g[17])):null,src:'photo'}}catch{return null}}
    if(m===0xFFDA)break;o+=2+l}return null}

function homography(q){ // unit square → four corners
  const[a,b,c,d]=q,sx=a[0]-b[0]+c[0]-d[0],sy=a[1]-b[1]+c[1]-d[1],x1=b[0]-c[0],x2=d[0]-c[0],y1=b[1]-c[1],y2=d[1]-c[1],D=x1*y2-x2*y1,g=(sx*y2-x2*sy)/D,h=(x1*sy-sx*y1)/D;
  return(u,v)=>{const w=g*u+h*v+1;return[((b[0]-a[0]+g*b[0])*u+(d[0]-a[0]+h*d[0])*v+a[0])/w,((b[1]-a[1]+g*b[1])*u+(d[1]-a[1]+h*d[1])*v+a[1])/w]}}
export function rectify(src,q,even,N=512){
  const W=src.width,H=src.height,bx=Math.max(0,Math.floor(Math.min(...q.map(p=>p[0])))-2),by=Math.max(0,Math.floor(Math.min(...q.map(p=>p[1])))-2),bw=Math.max(4,Math.min(W,Math.ceil(Math.max(...q.map(p=>p[0])))+3)-bx),bh=Math.max(4,Math.min(H,Math.ceil(Math.max(...q.map(p=>p[1])))+3)-by),s=src.getContext('2d',{willReadFrequently:true}).getImageData(bx,by,bw,bh).data,c=document.createElement('canvas');c.width=c.height=N;const g=c.getContext('2d'),o=g.createImageData(N,N),f=homography(q);
  for(let j=0;j<N;j++)for(let i=0;i<N;i++){const[x,y]=f((i+.5)/N,(j+.5)/N),X=Math.max(0,Math.min(bw-2,x-bx-.5)),Y=Math.max(0,Math.min(bh-2,y-by-.5)),a=X|0,b=Y|0,u=X-a,v=Y-b,p=(b*bw+a)*4,k=(j*N+i)*4;
    for(let t=0;t<3;t++)o.data[k+t]=(s[p+t]*(1-u)+s[p+4+t]*u)*(1-v)+(s[p+bw*4+t]*(1-u)+s[p+bw*4+4+t]*u)*v;o.data[k+3]=255}
  if(even){ // remove big shadows and light falloff so repeats do not show
    const B=8,m=new Float32Array(B*B),z=N/B;for(let j=0;j<N;j+=4)for(let i=0;i<N;i+=4){const k=(j*N+i)*4;m[(j/z|0)*B+(i/z|0)]+=o.data[k]*.3+o.data[k+1]*.6+o.data[k+2]*.1}
    const n=(z/4)**2;let all=0;for(let i=0;i<B*B;i++){m[i]/=n;all+=m[i]/B/B}
    for(let j=0;j<N;j++)for(let i=0;i<N;i++){const X=Math.max(0,Math.min(B-1.01,i/z-.5)),Y=Math.max(0,Math.min(B-1.01,j/z-.5)),a=X|0,b=Y|0,u=X-a,v=Y-b,l=(m[b*B+a]*(1-u)+m[b*B+a+1]*u)*(1-v)+(m[b*B+B+a]*(1-u)+m[b*B+B+a+1]*u)*v,e=Math.min(1.8,Math.max(.55,all/(l||1))),k=(j*N+i)*4;for(let t=0;t<3;t++)o.data[k+t]*=1+(e-1)*.8}}
  g.putImageData(o,0,0);return c}

export async function init(api){
  let img=null,q=null,loc=null,kind='brick',drag=-1,shown=null;const cv=$('crop'),g=cv.getContext('2d');
  try{db=await open();for(const t of await tx('readonly',s=>s.getAll())||[])items.push(t)}catch(e){console.warn('Texture storage is off',e)}
  for(const t of items)t.px=await decode(t.img);api.changed(items);
  const status=t=>$('pstat').textContent=t;
  function list(){const L=$('plist');L.textContent='';for(const t of items){const d=document.createElement('div');d.className='tex';const i=new Image();i.src=t.img;i.alt='';const p=document.createElement('p');p.textContent=KINDS[t.kind]+(t.lat?` · ${t.lat.toFixed(4)}, ${t.lon.toFixed(4)}`:' · no position');
      const a=document.createElement('button');a.textContent='Visit';a.hidden=!t.lat;a.onclick=()=>{api.visit(t);$('studio').hidden=true};const x=document.createElement('button');x.textContent='Delete';x.onclick=async()=>{if(x.dataset.ask){items.splice(items.indexOf(t),1);await tx('readwrite',s=>s.delete(t.id));api.changed(items);list()}else{x.dataset.ask=1;x.textContent='Sure?'}};d.append(i,p,a,x);L.append(d)}
    $('pempty').hidden=!!items.length;$('pexport').disabled=!items.length}
  const label=()=>{for(const b of document.querySelectorAll('[data-k]'))b.setAttribute('aria-pressed',b.dataset.k===kind);[$('pw').value,$('ph').value]=SIZE[kind];$('pwl').textContent=kind==='brick'||kind==='plaster'?'Wall width in frame (m)':'Width in frame (m)'};
  document.querySelectorAll('[data-k]').forEach(b=>b.onclick=()=>{kind=b.dataset.k;label()});
  function paint(){if(!img)return;g.drawImage(img,0,0);const r=img.width/cv.clientWidth||1;g.fillStyle='#0008';g.beginPath();g.rect(0,0,cv.width,cv.height);q.forEach((p,i)=>i?g.lineTo(...p):g.moveTo(...p));g.closePath();g.fill('evenodd');
    g.strokeStyle='#ffd21f';g.lineWidth=2.5*r;g.beginPath();q.forEach((p,i)=>i?g.lineTo(...p):g.moveTo(...p));g.closePath();g.stroke();const f=homography(q);g.lineWidth=r;g.globalAlpha=.6;g.beginPath();for(const t of[.25,.5,.75]){g.moveTo(...f(t,0));g.lineTo(...f(t,1));g.moveTo(...f(0,t));g.lineTo(...f(1,t))}g.stroke();g.globalAlpha=1;
    for(const p of q){g.beginPath();g.arc(p[0],p[1],11*r,0,7);g.fillStyle='#ffd21f';g.fill();g.strokeStyle='#222';g.stroke()}}
  const pt=e=>{const b=cv.getBoundingClientRect();return[(e.clientX-b.left)*cv.width/b.width,(e.clientY-b.top)*cv.height/b.height]};
  cv.onpointerdown=e=>{const p=pt(e);let m=1e9;q.forEach((c,i)=>{const d=Math.hypot(c[0]-p[0],c[1]-p[1]);if(d<m){m=d;drag=i}});if(m>cv.width*.2)drag=-1;else cv.setPointerCapture(e.pointerId);e.preventDefault()};
  cv.onpointermove=e=>{if(drag<0)return;const p=pt(e);q[drag]=[Math.max(0,Math.min(cv.width,p[0])),Math.max(0,Math.min(cv.height,p[1]))];paint()};cv.onpointerup=cv.onpointercancel=()=>drag=-1;
  const where=()=>{$('ploc').textContent=loc?`Position: ${loc.lat.toFixed(5)}, ${loc.lon.toFixed(5)} (${{photo:'from the photo',phone:'from this phone',car:'from the 3D car'}[loc.src]})${loc.hd!=null?`, facing ${Math.round(loc.hd)}°`:''}`:'Position: not found in the photo';$('puse').hidden=loc?.src==='photo'};
  async function load(file,live){if(!file)return;status('');loc=null;
    try{const ab=await file.arrayBuffer();loc=exif(ab);const b=await createImageBitmap(file,{imageOrientation:'from-image'}),k=Math.min(1,1400/Math.max(b.width,b.height));img=document.createElement('canvas');img.width=cv.width=Math.round(b.width*k);img.height=cv.height=Math.round(b.height*k);img.getContext('2d').drawImage(b,0,0,img.width,img.height)}catch{status('That picture could not be opened. Use a JPEG, PNG or WebP photo.');return}
    const w=img.width,h=img.height;q=[[w*.12,h*.15],[w*.88,h*.15],[w*.88,h*.85],[w*.12,h*.85]];$('pedit').hidden=false;$('pstart').hidden=true;paint();requestAnimationFrame(paint);where();
    if(!loc&&live)phone()}
  const phone=()=>{if(!navigator.geolocation)return where();$('ploc').textContent='Position: asking this phone…';navigator.geolocation.getCurrentPosition(p=>{loc={lat:p.coords.latitude,lon:p.coords.longitude,hd:null,src:'phone'};where()},()=>{where();status('This phone did not share its position. You can use the 3D car’s position instead.')},{enableHighAccuracy:true,timeout:9000})};
  $('pcam').onchange=e=>{load(e.target.files[0],true);e.target.value=''};$('pgal').onchange=e=>{load(e.target.files[0],false);e.target.value=''};
  $('pphone').onclick=phone;$('pcar').onclick=()=>{loc={...api.car(),src:'car'};where()};
  const reset=()=>{img=null;$('pedit').hidden=true;$('pstart').hidden=false};$('pcancel').onclick=reset;
  $('psave').onclick=async()=>{const w=parseFloat($('pw').value),h=parseFloat($('ph').value);if(!(w>=.5&&w<=60&&h>=.5&&h<=60)){status('Width and height must be between 0.5 and 60 m.');return}if(items.length>=24){status('The pack holds 24 textures. Delete one first.');return}
    const c=rectify(img,q,$('peven').checked),t={id:Date.now().toString(36)+Math.random().toString(36).slice(2,6),kind,w,h,lat:loc?.lat??null,lon:loc?.lon??null,hd:loc?.hd??null,at:new Date().toISOString(),img:c.toDataURL('image/jpeg',.86)};
    const twin=t.lat!=null&&items.find(o=>o.kind===t.kind&&o.lat!=null&&Math.hypot((o.lat-t.lat)*111320,(o.lon-t.lon)*111320*Math.cos(t.lat*Math.PI/180))<6&&(o.hd==null||t.hd==null||Math.abs(((o.hd-t.hd+540)%360+360)%360-180)<40));if(twin){items.splice(items.indexOf(twin),1);await tx('readwrite',s=>s.delete(twin.id)).catch(()=>{})}
    t.px=await decode(t.img);items.push(t);let kept=!!db;try{const{px,...rest}=t;await tx('readwrite',s=>s.put(rest))}catch{kept=false}
    const r=api.changed(items,t);reset();list();status((r||'Saved to the pack.')+(kept?'':' This browser will not keep it after closing, so export the pack.'))};
  $('pexport').onclick=()=>{const b=new Blob([JSON.stringify({format:'facade-pack',version:1,textures:items.map(({px,...t})=>t)})],{type:'application/json'}),a=document.createElement('a');a.href=URL.createObjectURL(b);a.download='facade-pack.json';a.click();setTimeout(()=>URL.revokeObjectURL(a.href),5e3)};
  $('pimport').onchange=async e=>{try{const j=JSON.parse(await e.target.files[0].text());if(j.format!=='facade-pack')throw 0;let n=0;for(const t of j.textures){if(items.length>=24||items.some(i=>i.id===t.id)||!KINDS[t.kind]||!/^data:image\/(jpeg|png|webp);base64,/.test(t.img)||!(t.w>0&&t.h>0))continue;const c={id:String(t.id),kind:t.kind,w:+t.w,h:+t.h,lat:isFinite(t.lat)&&t.lat!==null?+t.lat:null,lon:isFinite(t.lon)&&t.lon!==null?+t.lon:null,hd:t.hd==null?null:+t.hd,at:String(t.at||''),img:t.img};await tx('readwrite',s=>s.put(c)).catch(()=>{});c.px=await decode(c.img);items.push(c);n++}api.changed(items);list();status(`${n} texture${n===1?'':'s'} imported.`)}catch{status('That is not a texture pack file.')}e.target.value=''};
  $('tex').onclick=()=>{$('studio').hidden=false;list();label()};$('pclose').onclick=()=>$('studio').hidden=true;$('pclip').onchange=async e=>{const f=[...e.target.files];e.target.value='';if(f.length)status(await api.clip(f,status))};label();list();window.__pack={items,rectify,exif,load}}
