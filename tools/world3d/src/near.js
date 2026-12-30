// A sharp aerial photo of the few hundred metres around the car, laid on the ground and on the roofs.
import * as T from 'three';
const IGN=(z,x,y)=>`https://data.geopf.fr/wmts?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0&LAYER=ORTHOIMAGERY.ORTHOPHOTOS&STYLE=normal&FORMAT=image/jpeg&TILEMATRIXSET=PM&TILEMATRIX=${z}&TILEROW=${y}&TILECOL=${x}`;
const MODES=[{z:19,n:8},{z:19,n:6},{z:18,n:4},{z:18,n:4}]; // 19 is the sharpest the photo comes in: 20 cm a pixel
export function nearPhoto(renderer){
  const u={uNear:{value:null},uNr:{value:new T.Vector4(0,0,1,0)},uNo:{value:new T.Vector2()}},tiles=new Map();let cur=null,want=null,busy=0,miss=0,shown=null,tex=null,size=0,queue=null,fade=0;
  const gl=renderer.getContext(),slots=new Map();
  const load=(z,x,y)=>{const k=z+'/'+x+'/'+y;let t=tiles.get(k);if(t){tiles.delete(k);tiles.set(k,t);return t}t={b:null,done:false};tiles.set(k,t);busy++;
    fetch(IGN(z,x,y)).then(r=>{if(!r.ok)throw 0;return r.blob()}).then(createImageBitmap).then(b=>{t.b=b}).catch(()=>{miss++}).finally(()=>{t.done=true;busy--;draw()});
    for(const[q,o]of tiles){if(tiles.size<=150)break;if(o.done){o.b?.close();tiles.delete(q)}}return t};
  /* The photo is a ring: tile (x, y) always sits at (x mod n, y mod n), and the shader reads it wrapped. So when the car moves on, only the new row of tiles is sent to the graphics chip, two a frame, instead of the whole 2048 px picture at once, which froze the view for a few frames every couple of seconds. */
  function draw(){if(!want||want===shown||queue)return;const{z,n,x,y}=want,L=[];for(let j=0;j<n;j++)for(let i=0;i<n;i++){const t=tiles.get(z+'/'+(x+i)+'/'+(y+j));if(!t||!t.done)return;L.push([t,x+i,y+j])}
    if(L.filter(q=>q[0].b).length<L.length*.9){shown=want;u.uNr.value.w=0;return}
    const P=n*256;if(size!==P||!tex){size=P;tex?.dispose();slots.clear();cur=null;u.uNr.value.w=0;tex=new T.DataTexture(new Uint8Array(P*P*4),P,P);tex.colorSpace=T.SRGBColorSpace;tex.wrapS=tex.wrapT=T.RepeatWrapping;tex.anisotropy=Math.min(8,renderer.capabilities.getMaxAnisotropy());tex.generateMipmaps=true;tex.minFilter=T.LinearMipmapLinearFilter;tex.magFilter=T.LinearFilter;tex.needsUpdate=true;renderer.initTexture(tex);tex.image.data=null;u.uNear.value=tex}
    queue=L.filter(([t,X,Y])=>t.b&&slots.get((X%n)+','+(Y%n))!==z+'/'+X+'/'+Y);queue.w=want}
  function pump(){if(!queue)return;const w=queue.w,n=w.n;if(queue.length){renderer.state.bindTexture(gl.TEXTURE_2D,renderer.properties.get(tex).__webglTexture);gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL,false);gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL,false);
      for(let k=0;k<2&&queue.length;k++){const[t,X,Y]=queue.pop();if(!t.b)continue;try{gl.texSubImage2D(gl.TEXTURE_2D,0,(X%n)*256,(Y%n)*256,gl.RGBA,gl.UNSIGNED_BYTE,t.b);slots.set((X%n)+','+(Y%n),w.z+'/'+X+'/'+Y)}catch(e){}} /* a tile closed meanwhile: its place keeps what it had */
      if(!queue.length)gl.generateMipmap(gl.TEXTURE_2D);return}
    queue=null;if(!cur)fade=0;cur=shown=w;u.uNo.value.set((w.x%n)/n,(w.y%n)/n);draw()}
  return{u,reset(){cur=want=shown=queue=null;slots.clear();u.uNr.value.w=0},
    follow(W,x,z,hd,lv,on){if(!on||miss>60){u.uNr.value.w=0;return}const m=MODES[lv],N=2**m.z,s=W.K/N,ah=m.n*s*.2,cx=(x+Math.sin(hd)*ah)/s+W.ox*N,cy=(z-Math.cos(hd)*ah)/s+W.oy*N,X=Math.round(cx-m.n/2),Y=Math.round(cy-m.n/2);
      if((!want||want.z!==m.z||want.n!==m.n||Math.abs(want.x+m.n/2-cx)>.8||Math.abs(want.y+m.n/2-cy)>.8)&&busy<40){want={z:m.z,n:m.n,x:X,y:Y};for(let j=0;j<m.n;j++)for(let i=0;i<m.n;i++)load(m.z,X+i,Y+j);draw()}
      },
    place(W,x,z){pump();if(!cur)return;fade=Math.min(1,fade+.012);const N=2**cur.z,s=W.K/N;u.uNr.value.set((cur.x-W.ox*N)*s-x,(cur.y-W.oy*N)*s-z,cur.n*s,fade)}}} /* the sharp photo comes in over a second and a half, never at once */
