// The real street beside ours: node street-compare.mjs <out folder> <lat,lon> <lat,lon> [metres along the route…]
// Pictures come from Panoramax (open street photos, licence with each one), never from Google Street View, whose terms forbid it.
// Only for public places picked for a test: the positions go to Panoramax and to the OSRM route server. Never a driver's own places.
// Needs Playwright's CLI (npm i -g @playwright/cli) and CHROME, the path of a Chromium. PAGE: another built page than the app's, to try a change.
import{createRequire}from'node:module';import{execSync}from'node:child_process';import fs from'node:fs';import http from'node:http';import path from'node:path';
const require=createRequire(execSync('npm root -g').toString().trim()+'/@playwright/cli/'),{chromium}=require('playwright-core');
const[out,A,B,...ds]=process.argv.slice(2);if(!B)throw Error('usage: node street-compare.mjs <out> <lat,lon> <lat,lon> [metres…]');fs.mkdirSync(out,{recursive:true});
const swap=p=>p.split(',').reverse().join(','),j=async u=>{const r=await fetch(u,{signal:AbortSignal.timeout(20000)});if(!r.ok)throw Error(r.status+' '+u.slice(0,60));return r.json()};
const R=(await j(`https://router.project-osrm.org/route/v1/driving/${swap(A)};${swap(B)}?overview=full&geometries=geojson&steps=true`)).routes[0],P=R.geometry.coordinates,M=111320,kx=M*Math.cos(P[0][1]*Math.PI/180);
const cum=[0];for(let i=1;i<P.length;i++)cum[i]=cum[i-1]+Math.hypot((P[i][0]-P[i-1][0])*kx,(P[i][1]-P[i-1][1])*M);
const at=d=>{let i=1;while(i<P.length-1&&cum[i]<d)i++;const t=(d-cum[i-1])/((cum[i]-cum[i-1])||1),a=P[i-1],b=P[i];return{lon:a[0]+(b[0]-a[0])*t,lat:a[1]+(b[1]-a[1])*t,hd:(Math.atan2((b[0]-a[0])*kx,(b[1]-a[1])*M)*180/Math.PI+360)%360}};
const want=ds.length?ds.map(Number):Array.from({length:6},(_,i)=>cum.at(-1)*(i+.7)/6.5);
// The nearest 360 degree photo within 10 m of each spot: a flat one may look anywhere.
const spots=(await Promise.all(want.map(async d=>{const s=at(d),e=.00016,f=(await j(`https://api.panoramax.xyz/api/search?bbox=${(s.lon-e).toFixed(6)},${(s.lat-e).toFixed(6)},${(s.lon+e).toFixed(6)},${(s.lat+e).toFixed(6)}&limit=60`)).features||[];
  const n=f.filter(q=>q.properties.exif?.['Xmp.GPano.ProjectionType']==='equirectangular'&&q.properties['view:azimuth']!=null).map(q=>({q,m:Math.hypot((q.geometry.coordinates[0]-s.lon)*kx,(q.geometry.coordinates[1]-s.lat)*M)})).sort((a,b)=>a.m-b.m)[0];return n&&n.m<10?{d:Math.round(d),...s,lon:n.q.geometry.coordinates[0],lat:n.q.geometry.coordinates[1],p:n.q}:(console.log(Math.round(d)+' m: no open 360 photo'),null)}))).filter(Boolean);
if(!spots.length){console.log('nothing to compare on this route');process.exit()}
const html=fs.readFileSync(process.env.PAGE||new URL('../../app/src/main/assets/world3d/index.html',import.meta.url)),srv=http.createServer((q,r)=>q.url.startsWith('/index.html')?r.end(html):(r.statusCode=404,r.end())).listen(0,'127.0.0.1');await new Promise(r=>srv.on('listening',r));
const br=await chromium.launch({executablePath:process.env.CHROME,args:['--use-angle=d3d11','--enable-gpu','--ignore-gpu-blocklist']}),W=720,H=460,pg=await br.newPage({viewport:{width:W,height:H}}),cv=await br.newPage();pg.on('pageerror',e=>console.log('page error',e.message.slice(0,200)));
await pg.goto(`http://127.0.0.1:${srv.address().port}/index.html#live`);await pg.waitForFunction(()=>window.__app);await pg.addStyleTag({content:'#lcred{display:none!important}'});
for(const s of spots){for(let k=0;k<3;k++){await pg.evaluate(([a,b,h])=>dashwheel.fix(a,b,h,0),[s.lat,s.lon,s.hd]);await pg.waitForTimeout(300)}
  await pg.waitForFunction(()=>{const p=__app.pose;return[...__app.chunks.values()].some(c=>c.g&&p.x>=c.x0&&p.x<c.x0+c.S&&p.z>=c.z0&&p.z<c.z0+c.S)},null,{timeout:40000}).catch(()=>console.log(s.d+' m: our square did not come'));await pg.waitForTimeout(4000);
  const a=s.p.assets||{},url=(a.sd||a.hd||{}).href;if(!url)continue;const img=Buffer.from(await(await fetch(url,{signal:AbortSignal.timeout(20000)})).arrayBuffer()).toString('base64'),our=(await pg.screenshot()).toString('base64');
  const jpg=await cv.evaluate(async([img,our,W,H,yaw])=>{const load=async b=>{const i=new Image();i.src=b;await i.decode();return i},i=await load('data:image/jpeg;base64,'+img),o=await load('data:image/png;base64,'+our),c=document.createElement('canvas');c.width=i.width;c.height=i.height;const g=c.getContext('2d');g.drawImage(i,0,0);const S=g.getImageData(0,0,c.width,c.height),D=new ImageData(W,H),f=H/2/Math.tan(27*Math.PI/180);
    for(let y=0;y<H;y++)for(let x=0;x<W;x++){const u=x-W/2,v=y-H/2,lo=Math.atan2(u,f)+yaw*Math.PI/180,la=Math.atan2(v,Math.hypot(u,f)),X=(Math.round((lo/(2*Math.PI)+.5)*c.width)%c.width+c.width)%c.width,Y=Math.min(c.height-1,Math.round((la/Math.PI+.5)*c.height)),k=(Y*c.width+X)*4,q=(y*W+x)*4;for(let n=0;n<4;n++)D.data[q+n]=S.data[k+n]}
    const t=document.createElement('canvas');t.width=W*2;t.height=H;const h=t.getContext('2d');h.putImageData(D,0,0);h.drawImage(o,W,0);return t.toDataURL('image/jpeg',.86).split(',')[1]},[img,our,W,H,s.hd-s.p.properties['view:azimuth']]);
  const f=path.join(out,`street-${s.d}.jpg`);fs.writeFileSync(f,Buffer.from(jpg,'base64'));console.log(`${s.d} m: ${f} (photo ${s.p.properties['geovisio:producer']||'unknown'}, ${s.p.properties.license}, ${(s.p.properties.datetime||'').slice(0,10)})`)}
await br.close();srv.close();
