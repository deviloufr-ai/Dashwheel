// Beauvais cathedral, drawn by hand on the heights of France's laser survey (IGN LiDAR HD, Licence Ouverte 2.0): no open model of it exists.
// node beauvais.mjs <folder>  writes 900001.glb and beauvais.json there, for make_models.mjs.
// u runs along the choir to the east, v to the south, from the crossing. The south arm was under a site roof when it was surveyed: it is the north one, mirrored.
import fs from'node:fs';
const P=[],N=[],C=[],STONE=[206,197,177],PALE=[222,214,196],DARK=[150,141,124],SLATE=[112,115,118],GLASS=[74,88,112],DOOR=[84,58,40];
const sub=(a,b)=>a.map((v,i)=>v-b[i]),cross=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]];
/* a flat face, its front on the side of `out` */
const face=(p,c,out)=>{let n=cross(sub(p[1],p[0]),sub(p[2],p[0]));if(Math.hypot(...n)<1e-6&&p[3])n=cross(sub(p[2],p[0]),sub(p[3],p[0]));const L=Math.hypot(...n);if(L<1e-9)return;n=n.map(v=>v/L);if(n[0]*out[0]+n[1]*out[1]+n[2]*out[2]<0){p=p.slice().reverse();n=n.map(v=>-v)}
  for(let i=2;i<p.length;i++)for(const q of[p[0],p[i-1],p[i]]){P.push(q);N.push(n);C.push(c.map(v=>v*(.8+.2*Math.min(1,q[1]/25))))}}; // stone is darker near the street
const mid=r=>r.reduce((a,p)=>[a[0]+p[0]/r.length,a[1]+p[1]/r.length],[0,0]);
/* walls round a plan [u,v], with a flat top or, given a point and a height, a pointed one */
const block=(r,y0,y1,c,tip,tc=c)=>{const m=mid(r);r.forEach((a,i)=>{const b=r[(i+1)%r.length],o=[(a[0]+b[0])/2-m[0],0,(a[1]+b[1])/2-m[1]];face([[a[0],y0,a[1]],[b[0],y0,b[1]],[b[0],y1,b[1]],[a[0],y1,a[1]]],c,o);if(tip)face([[a[0],y1,a[1]],[b[0],y1,b[1]],[m[0],tip,m[1]]],tc,[o[0],1,o[2]])});if(!tip)face(r.map(p=>[p[0],y1,p[1]]),c,[0,1,0])};
const rect=(u0,u1,v0,v1)=>[[u0,v0],[u1,v0],[u1,v1],[u0,v1]],ring=(u,v,r,n,t=0)=>Array.from({length:n},(_,i)=>{const a=(i+t)*2*Math.PI/n;return[u+Math.cos(a)*r,v+Math.sin(a)*r]});
/* on a wall: at = its middle at ground level, (nu,nv) = the way it looks; x along it, y up, d out of it */
const wall=(at,nu,nv)=>{const pt=(x,y,d)=>[at[0]-nv*x+nu*d,y,at[1]+nu*x+nv*d];return{pt,flat:(s,d,c)=>face(s.map(([x,y])=>pt(x,y,d)),c,[nu,0,nv]),
  bar(x0,y0,x1,y1,w,d,c){const L=Math.hypot(x1-x0,y1-y0),a=-(y1-y0)/L*w/2,b=(x1-x0)/L*w/2;this.flat([[x0+a,y0+b],[x1+a,y1+b],[x1-a,y1-b],[x0-a,y0-b]],d,c)}}};
const arch=(x,w,y0,y1,k=5)=>{const h=w/2,s=y1-w*.87,o=[[x-h,y0],[x+h,y0]];for(let i=0;i<=k;i++){const a=i/k*Math.PI/3;o.push([x-h+Math.cos(a)*w,s+Math.sin(a)*w])}for(let i=k-1;i>=0;i--){const a=i/k*Math.PI/3;o.push([x+h-Math.cos(a)*w,s+Math.sin(a)*w])}return o};
/* a gothic window: pale frame, glass, mullions and a small rose in its head */
const lancet=(W,x,w,y0,y1,m=1)=>{W.flat(arch(x,w+.7,y0-.3,y1+.6),.06,PALE);W.flat(arch(x,w,y0,y1),.14,GLASS);const s=y1-w*.87;for(let i=1;i<=m;i++)W.bar(x-w/2+w*i/(m+1),y0,x-w/2+w*i/(m+1),s+w*.1,.22,.22,PALE);if(w>2){const r=ring(x,s+w*.34,w*.24,8),q=ring(x,s+w*.34,w*.15,8);W.flat(r,.22,PALE);W.flat(q,.27,GLASS)}};
const rose=(W,y,r)=>{W.flat(ring(0,y,r+.8,24),.1,PALE);W.flat(ring(0,y,r,24),.2,GLASS);for(let i=0;i<16;i++){const a=i*Math.PI/8,c=Math.cos(a),s=Math.sin(a);W.bar(c*r*.2,y+s*r*.2,c*r,y+s*r,.2,.28,PALE)}for(const k of[.55,.2])for(let i=0;i<16;i++){const a=i*Math.PI/8,b=a+Math.PI/8;W.bar(Math.cos(a)*r*k,y+Math.sin(a)*r*k,Math.cos(b)*r*k,y+Math.sin(b)*r*k,.24,.3,PALE)}};
/* a pier, its pinnacle, and the arches that carry the vault's push down to it: from (u,v) towards the wall, d metres away */
const pier=(u,v,du,dv,top,L=1.5,w=.65)=>{const r=(s,k)=>[[u+du*s-dv*w*k,v+dv*s+du*w*k],[u-du*s-dv*w*k,v-dv*s+du*w*k],[u-du*s+dv*w*k,v-dv*s-du*w*k],[u+du*s+dv*w*k,v+dv*s-du*w*k]];block(r(L,1.15),0,top*.55,STONE);block(r(L*.8,1),top*.55,top,STONE);block(r(L*.95,1.25),top,top+.6,PALE);block(r(L*.5,.8),top+.6,top+2.2,STONE,top+6.5,PALE)};
const flyer=(u,v,du,dv,d,y0,y1,w=.4)=>{const n=6,pt=(t,y,s)=>[u+du*t*d-dv*w*s,y,v+dv*t*d+du*w*s],hi=t=>y0+(y1-y0)*t,lo=t=>hi(t)-1-2.6*(1-Math.sqrt(1-(1-t)*(1-t)*.98)>1?1:1-Math.sqrt(1-(1-t)*(1-t)*.98));for(let i=0;i<n;i++){const a=i/n,b=(i+1)/n;for(const s of[-1,1])face([pt(a,lo(a),s),pt(b,lo(b),s),pt(b,hi(b),s),pt(a,hi(a),s)],STONE,[-dv*s,0,du*s]);face([pt(a,hi(a),-1),pt(b,hi(b),-1),pt(b,hi(b),1),pt(a,hi(a),1)],PALE,[0,1,0]);face([pt(a,lo(a),-1),pt(b,lo(b),-1),pt(b,lo(b),1),pt(a,lo(a),1)],DARK,[0,-1,0])}};
/* a pierced parapet along a wall top */
const rail=(a,b,y,nu,nv)=>{const L=Math.hypot(b[0]-a[0],b[1]-a[1]),W=wall([(a[0]+b[0])/2,(a[1]+b[1])/2],nu,nv);W.bar(-L/2,y-.2,L/2,y-.2,.7,.3,PALE);W.bar(-L/2,y+1.2,L/2,y+1.2,.25,.3,PALE);for(let x=-L/2+.4;x<L/2;x+=1.5)W.bar(x,y,x,y+1.2,.2,.3,PALE)};

const E=50,R=60.3,H=7.5,U=1,T=32,A=36; // eaves, ridge, half a vessel's width, the transept's axis, its length, the apse's centre
// the high vessels: transept, choir and the one bay of the nave
block(rect(U-8,U+8,-T,T),0,E,STONE);block(rect(-15,A,-H,H),0,E,STONE);
for(const s of[-1,1]){face([[U+s*8.4,E,-T],[U+s*8.4,E,T],[U,R,T],[U,R,-T]],SLATE,[s,1,0]);face([[-15,E,s*(H+.4)],[A,E,s*(H+.4)],[A,R,0],[-15,R,0]],SLATE,[0,1,s])}
const seg=7,ap=i=>{const a=-Math.PI/2+Math.PI*i/seg;return[Math.cos(a),Math.sin(a)]};
for(let i=0;i<seg;i++){const a=ap(i),b=ap(i+1),p=(q,r,y)=>[A+q[0]*r,y,q[1]*r],m=[(a[0]+b[0])/2,(a[1]+b[1])/2],k=Math.hypot(...m),nu=m[0]/k,nv=m[1]/k;
  face([p(a,H,0),p(b,H,0),p(b,H,E),p(a,H,E)],STONE,[nu,0,nv]);face([p(a,H+.4,E),p(b,H+.4,E),[A,R,0]],SLATE,[nu,1,nv]);lancet(wall([A+m[0]*H,m[1]*H],nu,nv),0,2.3,28,47,1);rail([A+a[0]*H,a[1]*H],[A+b[0]*H,b[1]*H],E,nu,nv);
  // ambulatory, then a chapel of three sides
  face([p(a,16,0),p(b,16,0),p(b,16,23.5),p(a,16,23.5)],STONE,[nu,0,nv]);face([p(a,16,23.5),p(b,16,23.5),p(b,H,26.5),p(a,H,26.5)],SLATE,[nu,1,nv]);lancet(wall([A+m[0]*16,m[1]*16],nu,nv),0,3.2,17.3,22.6,2);
  const c=[p(a,16.2,0),p(a,20,0),p([a[0]*.72+b[0]*.28,a[1]*.72+b[1]*.28],22.3,0),p([a[0]*.28+b[0]*.72,a[1]*.28+b[1]*.72],22.3,0),p(b,20,0),p(b,16.2,0)].map(q=>[q[0],q[2]]);
  for(let j=0;j<5;j++){const g=c[j],h=c[j+1],w=[(g[0]+h[0])/2-A-m[0]*17,(g[1]+h[1])/2-m[1]*17],l=Math.hypot(...w);face([[g[0],0,g[1]],[h[0],0,h[1]],[h[0],14.2,h[1]],[g[0],14.2,g[1]]],STONE,[w[0],0,w[1]]);if(j>0&&j<4)lancet(wall([(g[0]+h[0])/2,(g[1]+h[1])/2],w[0]/l,w[1]/l),0,1.9,4,12.6,1);face([[g[0],14.2,g[1]],[h[0],14.2,h[1]],p(m,16.2,17)],SLATE,[w[0],3,w[1]])}
  if(i){const q=a;pier(A+q[0]*20.6,q[1]*20.6,-q[0],-q[1],32,1.3);pier(A+q[0]*15,q[1]*15,-q[0],-q[1],38,.9);flyer(A+q[0]*20,q[1]*20,-q[0],-q[1],5,27,33);flyer(A+q[0]*14.6,q[1]*14.6,-q[0],-q[1],7.2,33,37);flyer(A+q[0]*14.6,q[1]*14.6,-q[0],-q[1],7.2,40,44)}}
for(const s of[-1,1]){
  // the choir's side: aisle 24 m, chapels 15 m, six tall windows
  block(rect(17,A,s<0?-16:H,s<0?-H:16),0,23.5,STONE);block(rect(17,A,s<0?-22:16,s<0?-16:22),0,14.2,STONE);
  face([[17,23.5,s*16],[A,23.5,s*16],[A,26.5,s*H],[17,26.5,s*H]],SLATE,[0,1,s]);face([[17,14.2,s*22.2],[A,14.2,s*22.2],[A,16.6,s*16],[17,16.6,s*16]],SLATE,[0,1,s]);
  const W=u=>wall([u,s*H],0,s);for(let i=0;i<6;i++)lancet(W(11.3+i*4.5),0,3.2,29,47.5,2);rail([9,s*H],[A,s*H],E,0,s);
  for(let i=0;i<4;i++){lancet(wall([19.4+i*4.7,s*16],0,s),0,3,17.4,22.6,2);lancet(wall([19.4+i*4.7,s*22],0,s),0,3,4,12.6,2)}
  for(const u of[17.6,27,A]){pier(u,s*22.6,0,-s,u<18?46:40,1.7);pier(u,s*15.2,0,-s,44,1.1);flyer(u,s*22,0,-s,6.4,30,36);flyer(u,s*14.6,0,-s,7.2,35,39);flyer(u,s*14.6,0,-s,7.2,42,46)}
  // the transept arm: its two aisles, their windows and arches
  for(const[g,h]of[[-1,22],[1,27]]){const x0=U+g*8,x1=U+g*16;block(rect(Math.min(x0,x1),Math.max(x0,x1),s<0?-T+1:H,s<0?-H:T-1),0,h-2,STONE);face([[x1+g*.3,h-2,s*H],[x1+g*.3,h-2,s*(T-1)],[x0,h+1,s*(T-1)],[x0,h+1,s*H]],SLATE,[g,1,0]);
    for(const v of[11.5,17.5,24.5]){lancet(wall([x0,s*v],g,0),0,3.6,h+3,47.5,3);if(g<0||v>22)lancet(wall([x1,s*v],g,0),0,3.4,5,h-4,3)}
    for(const v of[14.3,21,28.2]){pier(x1,s*v,-g,0,g<0?47:43,1.3);flyer(x1-g*.8,s*v,-g,0,7,32,36);flyer(x1-g*.8,s*v,-g,0,7,40,45)}rail([x0,s*H],[x0,s*(T-1)],E,g,0)}
  // its front: portal, gallery, rose and gable between two stair towers
  const F=wall([U,s*T],0,s);F.flat([[-8,E],[8,E],[0,R+1.5]],.02,STONE);F.bar(-8.4,E-.3,.1,R+1.9,.8,.3,PALE);F.bar(8.4,E-.3,-.1,R+1.9,.8,.3,PALE);
  for(let i=0;i<5;i++)F.flat(arch(0,10.4-i*1.15,0,15.5-i*1.15),.12+i*.07,i%2?STONE:PALE);F.flat(arch(0,4.9,5.5,9.7),.5,DARK);for(const x of[-1.25,1.25])F.flat([[x-1.1,0],[x+1.1,0],[x+1.1,5.2],[x-1.1,5.2]],.52,DOOR);
  F.bar(-6.2,12.5,0,20.5,.5,.6,PALE);F.bar(6.2,12.5,0,20.5,.5,.6,PALE);
  for(let i=0;i<8;i++)lancet(F,-6.1+i*1.75,1.3,21.5,28.3,0);F.bar(-7,29.3,7,29.3,.5,.3,PALE);F.bar(-7,20.9,7,20.9,.5,.3,PALE);rose(F,37.2,6.3);rail([U-7,s*T],[U+7,s*T],46,0,s);for(const x of[-2.2,0,2.2])lancet(F,x,1.3,E+.5,x?54:56,0);
  for(const g of[-1,1]){const x=U+g*9.6,v=s*(T-.6);block(ring(x,v,2.7,8,.5),0,30,STONE);block(ring(x,v,2.45,8,.5),30,52,STONE);block(ring(x,v,2.9,8,.5),52,52.8,PALE);block(ring(x,v,1.7,8,.5),52.8,56,STONE,59.5,SLATE);for(const y of[12,21,30,41])block(ring(x,v,2.85,8,.5),y,y+.6,PALE);
    for(let i=0;i<8;i++){const a=(i+1)*Math.PI/4,c=Math.cos(a),d=Math.sin(a);if(d*s<-.1)continue;for(const[y0,y1,r]of[[3,11,2.49],[13.5,20,2.49],[22.5,29,2.49],[32,40,2.26],[42.5,51,2.26]]){const w=wall([x+c*r,v+d*r],c,d);w.flat(arch(0,1.1,y0,y1,3),.05,PALE);w.flat(arch(0,.75,y0+.3,y1-.3,3),.09,DARK)}}}}
// the unfinished west side: the wall that closed the nave for good, its low porch; a lantern over the crossing
{const W=wall([-15,0],-1,0);W.flat([[-H,E],[H,E],[0,R]],.02,SLATE);block(rect(-20,-15,-7,6.5),0,28,STONE);lancet(W,0,5,31,46,3);for(const s of[-1,1])block(rect(-17,-15,s<0?-9.5:7,s<0?-7:9.5),0,46,STONE,50,PALE)}
block(ring(U,0,1.6,8),58,63,SLATE,67,SLATE);

const t=13.9*Math.PI/180,c=Math.cos(t),s=Math.sin(t),turn=p=>[p[0]*c-p[2]*s,p[1],p[0]*s+p[2]*c],n=P.length,b=Buffer.alloc(n*28);let lo=[1e9,1e9,1e9],hi=[-1e9,-1e9,-1e9];
P.forEach((q,i)=>{const p=turn(q),m=turn(N[i]);for(let k=0;k<3;k++){b.writeFloatLE(p[k],i*12+k*4);b.writeFloatLE(m[k],n*12+i*12+k*4);lo[k]=Math.min(lo[k],Math.fround(p[k]));hi[k]=Math.max(hi[k],Math.fround(p[k]));b[n*24+i*4+k]=255*(C[i][k]/255)**2.2}b[n*24+i*4+3]=255}); // colours are linear in a .glb
const j={asset:{version:'2.0'},scene:0,scenes:[{nodes:[0]}],nodes:[{mesh:0}],materials:[{pbrMetallicRoughness:{metallicFactor:0}}],meshes:[{primitives:[{attributes:{POSITION:0,NORMAL:1,COLOR_0:2},material:0}]}],buffers:[{byteLength:b.length}],bufferViews:[{buffer:0,byteOffset:0,byteLength:n*12},{buffer:0,byteOffset:n*12,byteLength:n*12},{buffer:0,byteOffset:n*24,byteLength:n*4}],accessors:[{bufferView:0,componentType:5126,count:n,type:'VEC3',min:lo,max:hi},{bufferView:1,componentType:5126,count:n,type:'VEC3'},{bufferView:2,componentType:5121,normalized:true,count:n,type:'VEC4'}]};
let J=Buffer.from(JSON.stringify(j));J=Buffer.concat([J,Buffer.alloc((4-J.length%4)%4,32)]);const h=Buffer.alloc(20),k=Buffer.alloc(8);h.write('glTF');h.writeUInt32LE(2,4);h.writeUInt32LE(28+J.length+b.length,8);h.writeUInt32LE(J.length,12);h.write('JSON',16);k.writeUInt32LE(b.length,0);k.write('BIN\0',4);
const o=process.argv[2];fs.writeFileSync(o+'/900001.glb',Buffer.concat([h,J,k,b]));const la=49.43255,m=6378137*Math.PI/180;fs.writeFileSync(o+'/beauvais.json',JSON.stringify([{id:900001,name:'Cathédrale Saint-Pierre de Beauvais',info:{lat:la+6.2/m,lon:2.08145-9.8/m/Math.cos(la*Math.PI/180),license:0}}]));console.log(n/3,'triangles',lo.map(v=>v|0),hi.map(v=>v|0));
