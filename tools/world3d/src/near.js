// A sharp aerial photo of the few hundred metres around the car, laid on the ground and on the roofs.
import * as T from 'three';
const IGN=(z,x,y)=>`https://data.geopf.fr/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=ORTHOIMAGERY.ORTHOPHOTOS&STYLE=normal&FORMAT=image/jpeg&TILEMATRIXSET=PM&TILEMATRIX=${z}&TILEROW=${y}&TILECOL=${x}`;
const MODES=[{z:19,n:8},{z:19,n:6},{z:18,n:4},{z:18,n:4}]; // 19 is the sharpest the photo comes in: 20 cm a pixel
export function nearPhoto(renderer){
  const u={uNear:{value:null},uNr:{value:new T.Vector4(0,0,1,0)}},tiles=new Map();let cur=null,want=null,busy=0,miss=0,shown=null;
  const cv=document.createElement('canvas');const g=cv.getContext('2d');let tex=null;
  const load=(z,x,y)=>{const k=z+'/'+x+'/'+y;let t=tiles.get(k);if(t){tiles.delete(k);tiles.set(k,t);return t}t={b:null,done:false};tiles.set(k,t);busy++;
    fetch(IGN(z,x,y)).then(r=>{if(!r.ok)throw 0;return r.blob()}).then(createImageBitmap).then(b=>{t.b=b}).catch(()=>{miss++}).finally(()=>{t.done=true;busy--;draw()});
    for(const[q,o]of tiles){if(tiles.size<=150)break;if(o.done){o.b?.close();tiles.delete(q)}}return t};
  function draw(){if(!want||want===shown)return;const{z,n,x,y}=want,L=[];for(let j=0;j<n;j++)for(let i=0;i<n;i++){const t=tiles.get(z+'/'+(x+i)+'/'+(y+j));if(!t||!t.done)return;L.push([t,i,j])}
    if(L.filter(q=>q[0].b).length<L.length*.9){shown=want;u.uNr.value.w=0;return}
    const P=n*256;if(cv.width!==P||!tex){cv.width=cv.height=P;tex?.dispose();tex=new T.CanvasTexture(cv);tex.flipY=false;tex.colorSpace=T.SRGBColorSpace;tex.anisotropy=Math.min(8,renderer.capabilities.getMaxAnisotropy());tex.generateMipmaps=true;tex.minFilter=T.LinearMipmapLinearFilter;u.uNear.value=tex}
    g.filter='brightness(1.12) saturate(1.18)';for(const[t,i,j]of L)if(t.b)g.drawImage(t.b,i*256,j*256);g.filter='none';tex.needsUpdate=true;cur=shown=want;}
  return{u,reset(){cur=want=shown=null;u.uNr.value.w=0},
    follow(W,x,z,hd,lv,on){if(!on||miss>60){u.uNr.value.w=0;return}const m=MODES[lv],N=2**m.z,s=W.K/N,ah=m.n*s*.2,cx=(x+Math.sin(hd)*ah)/s+W.ox*N,cy=(z-Math.cos(hd)*ah)/s+W.oy*N,X=Math.round(cx-m.n/2),Y=Math.round(cy-m.n/2);
      if((!want||want.z!==m.z||want.n!==m.n||Math.abs(want.x+m.n/2-cx)>.8||Math.abs(want.y+m.n/2-cy)>.8)&&busy<40){want={z:m.z,n:m.n,x:X,y:Y};for(let j=0;j<m.n;j++)for(let i=0;i<m.n;i++)load(m.z,X+i,Y+j);draw()}
      },
    place(W,x,z){if(!cur)return;const N=2**cur.z,s=W.K/N;u.uNr.value.set((cur.x-W.ox*N)*s-x,(cur.y-W.oy*N)*s-z,cur.n*s,1)}}}
