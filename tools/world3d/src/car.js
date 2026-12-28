import * as T from 'three';
const lerp=(a,b,t)=>a+(b-a)*t;
function loft(st,sec,cap=true){ // st: stations along z; sec(station)-> ring of [x,y]
  const p=[],ix=[],n=sec(st[0]).length;st.forEach(s=>sec(s).forEach(q=>p.push(q[0],q[1],s[0])));
  for(let i=0;i<st.length-1;i++)for(let j=0;j<n-1;j++){const a=i*n+j,b=a+1,c=a+n,d=c+1;ix.push(a,b,c,b,d,c)}
  if(cap)for(const e of[0,st.length-1]){const b=e*n;for(let j=1;j<n-1;j++)e?ix.push(b,b+j,b+j+1):ix.push(b,b+j+1,b+j)}
  const g=new T.BufferGeometry();g.setAttribute('position',new T.Float32BufferAttribute(p,3));g.setIndex(ix);g.computeVertexNormals();return g}
function interp(keys,n){const o=[];for(let i=0;i<=n;i++){const z=lerp(keys[0][0],keys[keys.length-1][0],i/n);let k=0;while(k<keys.length-2&&keys[k+1][0]<z)k++;const a=keys[k],b=keys[k+1];let t=(z-a[0])/(b[0]-a[0]);t=t*t*(3-2*t)*.5+t*.5;o.push(a.map((v,m)=>m?lerp(v,b[m],t):z))}return o}
export function makeCar(env){ // front points to -z
  const g=new T.Group(),paint=new T.MeshPhysicalMaterial({color:0x1746a8,metalness:.55,roughness:.32,clearcoat:1,clearcoatRoughness:.06,envMap:env,envMapIntensity:1.1,side:T.DoubleSide}),glass=new T.MeshStandardMaterial({color:0x0b1016,metalness:.5,roughness:.07,envMap:env,envMapIntensity:1.5,side:T.DoubleSide}),dark=new T.MeshStandardMaterial({color:0x101214,roughness:.75}),chrome=new T.MeshStandardMaterial({color:0xb9c0c8,metalness:1,roughness:.25,envMap:env}),tyre=new T.MeshStandardMaterial({color:0x17181a,roughness:.95});
  const add=(q,m,s=true)=>{const o=new T.Mesh(q,m);o.castShadow=s;g.add(o);return o};
  // z, half width, floor, belt height, crown
  const body=interp([[-2.2,.62,.34,.58,.02],[-2.08,.8,.26,.7,.03],[-1.6,.89,.2,.83,.05],[-.9,.91,.19,.93,.05],[0,.92,.19,.96,.03],[1,.93,.19,1,.03],[1.7,.92,.22,1.03,.03],[2.05,.86,.3,1.03,.02],[2.2,.78,.38,.98,.01]],34);
  const ring=([,w,f,b,c])=>{const h=b-f,o=[];for(const[x,y]of[[0,0],[.8,0],[.95,.06],[.995,.2],[1,.42],[.985,.62],[.985,.68],[.95,.84],[.86,.96],[.7,1],[.35,1]])o.push([x*w,f+h*y+(y===1?c*(1-x*x):0)]);o.push([0,b+c]);const m=o.slice(1,-1).reverse().map(([x,y])=>[-x,y]);return[...o,...m,o[0]]};
  add(loft(body,ring),paint);
  // cabin: z, half width at belt, half width at roof, belt, roof
  const cab=interp([[-1.02,.74,.7,.93,.95],[-.72,.78,.66,.95,1.13],[-.2,.8,.62,.96,1.4],[.35,.81,.62,.97,1.47],[1,.81,.6,.99,1.44],[1.55,.78,.58,1,1.28],[2.02,.74,.62,1.01,1.06]],24);
  add(loft(cab,([,w,r,b,t])=>{const h=t-b,o=[[w,b-.05],[lerp(w,r,.5),b+h*.55],[r+.03,b+h*.86],[r-.06,b+h*.97],[r*.5,b+h+.012],[0,b+h+.02]];return[...o,...o.slice(0,-1).reverse().map(([x,y])=>[-x,y])]},false),glass);
  const roof=cab.filter(s=>s[0]>-.12&&s[0]<1.25);add(loft(roof,([,w,r,b,t])=>{const h=t-b,o=[[r+.045,b+h*.86],[r-.05,b+h*.985],[r*.5,b+h+.025],[0,b+h+.034]];return[...o,...o.slice(0,-1).reverse().map(([x,y])=>[-x,y])]},false),paint);
  const box=(w,h,d,x,y,z,m,s=false)=>{const o=add(new T.BoxGeometry(w,h,d),m,s);o.position.set(x,y,z);return o};
  const pill=(k)=>{for(const s of[-1,1])for(const[z0,z1]of k){const L=Math.hypot(1,0);box(.035,.03,z1-z0,s*.905,.985,(z0+z1)/2,chrome)}};
  for(const s of[-1,1]){ // B and C pillars, mirrors
    const p=box(.03,.46,.07,s*.72,1.2,.42,dark);p.rotation.z=s*.42;const c=box(.04,.36,.3,s*.7,1.15,1.52,paint);c.rotation.z=s*.42;c.rotation.x=-.45;
    const m=add(new T.SphereGeometry(.11,12,8),paint);m.scale.set(1.1,.7,.75);m.position.set(s*1.0,1.0,-.52)}
  box(1.5,.2,.1,0,.4,2.17,dark);box(1.2,.13,.08,0,.34,-2.15,dark);for(const s of[-1,1]){const e=add(new T.CylinderGeometry(.045,.045,.12,14),chrome);e.rotation.x=Math.PI/2;e.position.set(s*.52,.33,2.22)}
  const red=new T.MeshStandardMaterial({color:0x8a0a0c,emissive:0xff1508,emissiveIntensity:.5,roughness:.2}),lamp=new T.MeshStandardMaterial({color:0xf3f6ff,emissive:0xdfe8ff,emissiveIntensity:.5,roughness:.15});
  const bar=add(new T.CapsuleGeometry(.032,1.3,6,10),red,false);bar.rotation.z=Math.PI/2;bar.position.set(0,.85,2.185);
  for(const s of[-1,1]){const o=add(new T.CapsuleGeometry(.055,.2,6,10),red,false);o.rotation.z=Math.PI/2;o.position.set(s*.64,.83,2.14);const h=add(new T.CapsuleGeometry(.06,.22,6,10),lamp,false);h.rotation.set(0,s*.5,Math.PI/2);h.position.set(s*.62,.66,-2.08)}
  const pc=document.createElement('canvas');pc.width=256;pc.height=56;const x=pc.getContext('2d');x.fillStyle='#f4f4ee';x.fillRect(0,0,256,56);x.fillStyle='#1b3f94';x.fillRect(0,0,24,56);x.fillRect(232,0,24,56);x.fillStyle='#111';x.font='bold 42px sans-serif';x.textAlign='center';x.fillText('DW-3D-60',128,43);
  const pt=new T.CanvasTexture(pc);pt.colorSpace=T.SRGBColorSpace;const plate=add(new T.PlaneGeometry(.52,.115),new T.MeshStandardMaterial({map:pt,roughness:.5}),false);plate.position.set(0,.62,2.215);plate.name='plate';
  const wheels=[];const tg=new T.CylinderGeometry(.335,.335,.225,28),rg=new T.CylinderGeometry(.235,.235,.235,24);
  for(const s of[-1,1])for(const z of[-1.36,1.36]){const w=new T.Group(),a=new T.Mesh(tg,tyre),r=new T.Mesh(rg,dark);a.rotation.z=r.rotation.z=Math.PI/2;a.castShadow=true;w.add(a,r);for(let i=0;i<5;i++){const k=new T.Mesh(new T.BoxGeometry(.245,.2,.052),chrome);k.position.set(0,Math.cos(i*1.2566)*.115,Math.sin(i*1.2566)*.115);k.rotation.x=i*1.2566;w.add(k)}
    w.position.set(s*.8,.335,z);g.add(w);wheels.push(w);const ar=add(new T.TorusGeometry(.365,.035,8,22,Math.PI),dark,false);ar.rotation.y=Math.PI/2;ar.position.set(s*.905,.345,z);const cv=add(new T.CylinderGeometry(.37,.37,.04,24),dark,false);cv.rotation.z=Math.PI/2;cv.position.set(s*.885,.36,z)}
  g.userData={wheels,red,lamp,paint};return g}
