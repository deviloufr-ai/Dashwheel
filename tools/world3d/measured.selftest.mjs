// A made-up church through measured() in src/worker.js: its two roofs, its spire, and what it costs. node measured.selftest.mjs
import fs from'fs';let s=fs.readFileSync(new URL('src/worker.js',import.meta.url),'latin1');
const cut=(a,b)=>{const i=s.indexOf(a),j=s.indexOf(b,i);if(i<0||j<0)throw Error(a);return s.slice(i,j)};
const src=`const clamp=(v,a,b)=>Math.min(b,Math.max(a,v)),mix=(a,b,t)=>a+(b-a)*t;`+cut('class Mesh','const area=')+cut('const area=','const lenOf')+cut('/** A building in the shape','function building(');
const inside=(x,z,R)=>{let c=false;for(const r of R)for(let i=0,j=r.length-1;i<r.length;j=i++){const a=r[i],b=r[j];if((a[1]>z)!==(b[1]>z)&&x<(b[0]-a[0])*(z-a[1])/(b[1]-a[1])+a[0])c=!c}return c};
const f=new Function('inside','obb',src+';return{Mesh,measured}')(inside,null);
// a nave 60 by 24 m turned 20 degrees, side roofs 12 m, ridge 30 m
const t=20*Math.PI/180,X=(u,v)=>[u*Math.cos(t)-v*Math.sin(t)+50,u*Math.sin(t)+v*Math.cos(t)+50],o=[[-30,-12],[30,-12],[30,12],[-30,12],[-30,-12]].map(p=>X(...p)),w=110,g=new Float32Array(w*w);
for(let j=0;j<w;j++)for(let i=0;i<w;i++){const x=i+.5-50,z=j+.5-50,u=x*Math.cos(t)+z*Math.sin(t),v=-x*Math.sin(t)+z*Math.cos(t);g[j*w+i]=Math.abs(u)>30||Math.abs(v)>12?0:Math.hypot(u-22,v)<3.2?80-Math.hypot(u-22,v)*9:Math.abs(v)<6?30-Math.abs(v)*1.2:12}
const m=new f.Mesh();m.ox=m.oz=0;const t0=performance.now();f.measured(m,{r:[o],g:{g,x:0,z:0,w,h:w},lancets:true},()=>0,50,50,[200,190,170]);const ms=performance.now()-t0;
let top=0,bad=0;for(let i=0;i<m.k;i++){const y=m.P[i*3+1];top=Math.max(top,y);if(!Number.isFinite(y)||y>82||y<-1)bad++}
if(bad||top<60||top>82)throw Error('shape '+top+' '+bad);let roofs=new Set();for(let i=0;i<m.k;i++)if(m.A[i*4+2]===5)roofs.add(Math.round(m.P[i*3+1]));if(![...roofs].some(v=>v===12)||![...roofs].some(v=>v>27))throw Error('two roofs');
console.log('measured ok, ridge',top.toFixed(1),'corners',m.k,'triangles',m.q/3,ms.toFixed(0)+' ms')
