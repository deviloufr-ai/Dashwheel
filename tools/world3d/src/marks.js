// What the sharp aerial photo (20 cm a pixel) says of the ground: zebra crossings. Numbers in, numbers out, so it can be tried without a browser.
/* A zebra is stripes that run along the road, one every 1 to 1.4 m across it. So the brightness across the road, averaged over 2.5 m along the stripes (cars and shadows wash out, stripes add up), must swing at that pace; stripes may lie up to 25 degrees askew.
   q: the road's points {x,z,tx,tz,d}; w: half its width; g(x,z): brightness 0 to 255, or -1 where there is no photo.
   Gives [{d,x,z,tx,tz,k,L,s}]: where, the way the stripes run, how long they are, and how sure (0 to 1). `seen`, if given, gets the distances that had a photo. */
const PACE=[1,1.1,1.2,1.3,1.4],SKEW=[0,-.18,.18,-.4,.4],ST=.5,PX=.2;
export function zebras(q,w,g,min=.6,seen){
  const out=[],D=q[q.length-1].d,row=[],pad=5,n=Math.round(2*w/PX)+1,N=n+2*pad;let i=0;if(w<1.7)return out;
  for(let d=0;d<=D;d+=ST){while(i<q.length-2&&q[i+1].d<d)i++;const a=q[i],b=q[i+1],t=b.d>a.d?(d-a.d)/(b.d-a.d):0,x=a.x+(b.x-a.x)*t,z=a.z+(b.z-a.z)*t,L=Math.hypot(b.x-a.x,b.z-a.z)||1,tx=(b.x-a.x)/L,tz=(b.z-a.z)/L,v=new Float32Array(N);let ok=true;
    for(let k=0;k<N&&ok;k++){const o=(k-pad)*PX-w,p=g(x-tz*o,z+tx*o);if(p<0)ok=false;v[k]=p}
    if(ok){let m=0;const f=new Float32Array(N);for(let k=0;k<N;k++)m+=v[k]/N;for(let k=0;k<N;k++){let s=0,u=0;for(let e=-3;e<=3;e++)if(k+e>=0&&k+e<N){s+=v[k+e];u++}f[k]=(v[k]-s/u)/(m+12)}row.push({d,x,z,tx,tz,f});seen?.push(d)}else row.push(null)} // as a share of the tarmac's own brightness: a zebra in the shade counts too
  const H=Math.min(n,18),cs=PACE.map(p=>Float32Array.from({length:2*H},(_,k)=>k<H?Math.cos(k*PX*2*Math.PI/p):Math.sin((k-H)*PX*2*Math.PI/p)));
  const at=j=>{let best=[0,0,0];if(!row[j])return best;for(const k of SKEW){const m=new Float32Array(n);let c=0,tot=0;for(let e=-2;e<=2;e++){const o=row[j+e];if(!o)continue;c++;const sh=pad+Math.max(-pad,Math.min(pad,Math.round(e*ST*k/PX)));for(let u=0;u<n;u++){const v=o.f[u+sh];m[u]+=v}}if(c<4)continue;
      // every 3.6 m of the width by itself: the rest may be under a tree or a bus. The road's score is its best part, with a little for how much of the road agrees
      let sum=0,W=0,top=0,amp=0;for(let a=0;a+H<=n;a+=Math.max(1,Math.min(6,n-H||1))){let e=0,b=0;for(let u=0;u<H;u++)e+=m[a+u]*m[a+u];for(const s of cs){let x=0,y=0;for(let u=0;u<H;u++){x+=m[a+u]*s[u];y+=m[a+u]*s[H+u]}b=Math.max(b,x*x+y*y)}const A=2*Math.sqrt(b)/H/c,r=e>0?2*b/(H*e):0;tot++;const S=r*Math.min(1,A/.05);sum+=S;if(S>top){top=S;amp=A}}
      const S=.6*top+.4*sum/(tot||1);if(S>best[0])best=[S,k,amp]}return best};
  const sc=row.map((_,j)=>at(j));
  for(let j=0;j<sc.length;){if(sc[j][0]<min){j++;continue}let e=j,gap=0,pk=j,am=0;for(let k=j;k<sc.length&&gap<2;k++)if(sc[k][0]>=min){e=k;gap=0;am=Math.max(am,sc[k][2]);if(sc[k][0]>sc[pk][0])pk=k}else gap++;
    // it stops: a gutter, a wall or paving goes on. More than half its swing must be gone 3 m past each end that has a photo
    const L=(e-j)*ST+1.5,end=k=>!sc[k]||!row[k]||sc[k][2]<am*.6,r=row[(j+e)>>1];if(L>=2&&L<=9&&r&&end(j-6)&&end(e+6))out.push({d:r.d,x:r.x,z:r.z,tx:r.tx,tz:r.tz,k:sc[pk][1],L,s:sc[pk][0]});j=e+1}
  return out}

/* A car park's bays. R: its outline [[x,z],...]; g as above; inside(x,z,rings). The lines between bays and the sides of parked cars all run one way: brightness averaged over a bay's depth (5 m) that way, then followed along the row, jumps where there is a row and stays calm in an aisle. The way that jumps most, square to the row or slanted by 30 or 45 degrees, is the bays'; rows are taken best first, back to back or an aisle apart.
   Gives [{x,z,ux,uz,p}]: a bay's middle, the way a car stands in it, and its width. */
const DEEP=5,E=.25;
export function bays(R,g,inside){
  let A=0;for(let i=1;i<R.length;i++)A+=R[i-1][0]*R[i][1]-R[i][0]*R[i-1][1];if(Math.abs(A)<400)return[]; // under 200 m2 it is a symbol for one underground
  const cx=R.reduce((t,p)=>t+p[0],0)/R.length,cz=R.reduce((t,p)=>t+p[1],0)/R.length,ways=new Set();
  for(let i=1;i<R.length;i++){const a=R[i-1],b=R[i];if(Math.hypot(b[0]-a[0],b[1]-a[1])>12)ways.add(Math.round(((Math.atan2(b[1]-a[1],b[0]-a[0])*180/Math.PI+360)%90)/3)*3%90)} // rows follow a side of their car park, or cross it
  let best=null;const h=DEEP/E;
  // the photo inside the outline, read once: every way tried below only looks it up
  const X0=Math.min(...R.map(p=>p[0])),Z0=Math.min(...R.map(p=>p[1])),bw=Math.ceil((Math.max(...R.map(p=>p[0]))-X0)/E)+1,bh=Math.ceil((Math.max(...R.map(p=>p[1]))-Z0)/E)+1;if(bw*bh>2.5e6)return[]; // shortcut: over some 390 m a side, no bays; read it in parts if such a one matters
  let has=0;for(let j=0;j<bh;j+=16)for(let i=0;i<bw;i+=16)if(g(X0+i*E,Z0+j*E)>=0&&inside(X0+i*E,Z0+j*E,[R]))has++;if(has<7)return[]; // a point every 4 m: about 100 m2 of it on the photo, or nothing to see
  const I=new Int16Array(bw*bh).fill(-1);for(let j=0;j<bh;j++)for(let i=0;i<bw;i++){const v=g(X0+i*E,Z0+j*E);if(v>=0&&inside(X0+i*E,Z0+j*E,[R]))I[j*bw+i]=v}
  for(const deg of ways)for(const q of[0,90])for(const sk of[0,.58,-.58,1,-1]){const a=(deg+q)*Math.PI/180,c=Math.cos(a),s=Math.sin(a),P=R.map(p=>{const v=-(p[0]-cx)*s+(p[1]-cz)*c;return[(p[0]-cx)*c+(p[1]-cz)*s-v*sk,v]}),u0=Math.min(...P.map(p=>p[0])),u1=Math.max(...P.map(p=>p[0])),v0=Math.min(...P.map(p=>p[1])),v1=Math.max(...P.map(p=>p[1])),nu=Math.ceil((u1-u0)/E),nv=Math.ceil((v1-v0)/E);if(nu*nv>3e5||nv<h||nu<30)continue;
    const G=new Float32Array(nu*nv).fill(-1);for(let j=0;j<nv;j++){const v=v0+j*E;for(let i=0;i<nu;i++){const u=u0+i*E+v*sk,x=Math.round((cx+u*c-v*s-X0)/E),z=Math.round((cz+u*s+v*c-Z0)/E);if(x>=0&&z>=0&&x<bw&&z<bh)G[j*nu+i]=I[z*bw+x]}}
    const rows=[];for(let j=0;j+h<=nv;j+=2){const m=new Float32Array(nu).fill(-1);for(let i=0;i<nu;i++){let t=0,k=0;for(let y=2;y<h-2;y++){const o=G[(j+y)*nu+i];if(o>=0){t+=o;k++}}if(k>=h*.6)m[i]=t/k}
      let t=0,k=0;for(let i=2;i<nu;i++)if(m[i]>=0&&m[i-2]>=0){t+=Math.abs(m[i]-m[i-2]);k++}rows.push({j,m,b:k>30?t/k:0,k})}
    const top=rows.map(r=>r.b).sort((a,b)=>b-a).slice(0,4).reduce((a,b)=>a+b/4,0)*(sk?.88:1);if(!best||top>best.top)best={top,rows,c,s,sk,u0,v0,nu,G}} // slanted must be clearly better
  if(!best||best.top<4)return[];const{rows,c,s,sk,u0,v0,nu,G}=best,took=[],out=[],lim=Math.max(4,best.top*.5),l=Math.hypot(sk,1),fx=(sk*c-s)/l,fz=(sk*s+c)/l;
  for(const r of rows.slice().sort((a,b)=>b.b-a.b)){if(r.b<lim)break;const next=(a,b)=>{const d=Math.abs(a.j-b.j)*E;return d>=DEEP-.6&&d<=DEEP+1.2};if(took.every(t=>next(t,r)||Math.abs(t.j-r.j)*E>=2*DEEP-.6)&&!took.some(t=>next(t,r)&&took.some(o=>o!==t&&next(o,t))))took.push(r)} // two rows back to back have an aisle on their other sides
  // the pace and the start of the bays, over one row or several at once
  const fit=L=>{let P=0,F=0,bs=-1,all=0,na=0;for(let w=2.3;w<2.71;w+=.05){const p=w*l;for(let f=0;f<p;f+=E/2){let t=0,k=0;for(const r of L)for(let u=f;u<nu*E-E;u+=p){const i=Math.round(u/E);if(i>1&&i<nu-2&&r.m[i-2]>=0&&r.m[i+2]>=0){t+=Math.abs(r.m[i]-(r.m[i-2]+r.m[i+2])/2);k++}}if(k>2){all+=t/k;na++;if(t/k>bs){bs=t/k;P=p;F=f}}}}return na&&bs>=1.45*all/na?[P,F]:null}; // null: no steady pace, trees or cars left anyhow
  const good=took.filter(r=>fit([r])),near=(a,b)=>Math.abs(a.j-b.j)*E<=DEEP+1.2;
  /* Rule: two rows back to back share the line between them, and their bays' lines run on from one into the other. */
  for(const r of good){const o=good.find(q=>q!==r&&near(q,r)),[P,F]=o&&fit([r,o])||fit([o&&o.b>r.b?o:r]),at=o?(r.j+o.j)/2+Math.sign(r.j-o.j)*h/2:r.j;
    for(let u=F+P/2;u<nu*E;u+=P){const i=Math.round(u/E),w=Math.round(P*.24/E);let bad=0,k=0;for(let a=-w;a<=w;a++)for(let y=4;y<h-4;y+=2){const o=i+a<0||i+a>=nu?-1:G[(r.j+y)*nu+i+a];if(!(o>=0)){bad++;continue}k++}if(bad>k*.15||!k)continue;const vv=v0+at*E+DEEP/2,uu=u0+u+vv*sk;out.push({x:cx+uu*c-vv*s,z:cz+uu*s+vv*c,ux:fx,uz:fz,p:P/l})}}
  return out}
