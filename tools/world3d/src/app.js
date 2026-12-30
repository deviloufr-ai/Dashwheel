import LOGOS from './logos.json';
import {brandIn} from './brands.js';
import * as T from 'three';
import texGrass from './tex/grass.jpg';import texGravel from './tex/gravel.jpg';import texAsphalt from './tex/asphalt.jpg';import texPlaster from './tex/plaster.jpg';import texBrick from './tex/brick.jpg';import texSoil from './tex/soil.jpg';import texSlabs from './tex/slabs.jpg';
import demo from './route.json';
import {makeCar} from './car.js';
import {GLTFLoader} from 'three/examples/jsm/loaders/GLTFLoader.js';
import * as Pack from './pack.js';
import * as Walls from './walls.js';
import {nearPhoto} from './near.js';
import {fromClip} from './clip.js';
import {flatMap} from './map.js';
/* global WORKER_SRC, BUILD_AT */
const $=i=>document.getElementById(i),rad=Math.PI/180,clamp=(v,a,b)=>Math.max(a,Math.min(b,v)),mix=(a,b,t)=>a+(b-a)*t,C=40075016.686;
const TILEJSON='https://tiles.openfreemap.org/planet',DEM='https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png',OSRM='https://router.project-osrm.org/route/v1/driving/',GEO='https://data.geopf.fr/geocodage/search';
const merc=(lon,lat)=>[(lon+180)/360,(1-Math.log(Math.tan(lat*rad)+1/Math.cos(lat*rad))/Math.PI)/2];
const LIVE=location.hash==='#live';
const TEST=/test/.test(location.hash);

/* ---------- renderer and quality ---------- */
const LV=[{n:'High',pr:1.6,sh:2048,near:170,far:1350,grass:0},{n:'Medium',pr:1.15,sh:1024,near:95,far:1000,grass:0},{n:'Low',pr:.8,sh:0,near:55,far:750,grass:0},
 // The last step down for a screen that still struggles: coarser, a shorter view, no sharp photo by the car, the country less far ahead.
 {n:'Lowest',pr:.55,sh:0,near:35,far:520,grass:0}];
let lv=0,auto=true;
// What the driver switched off to lighten the page (dashwheel.options): garden walls and hedges, the sharp photo by the car, shadows, the own car.
const OPT={walls:true,sharp:true,shadows:true,car:true};
const R=new T.WebGLRenderer({canvas:$('view'),antialias:true,powerPreference:'high-performance'});R.outputColorSpace=T.SRGBColorSpace;R.toneMapping=T.ACESFilmicToneMapping;R.shadowMap.enabled=true;R.shadowMap.type=T.PCFSoftShadowMap;
const scene=new T.Scene(),cam=new T.PerspectiveCamera(58,1,.4,14000);
const sun=new T.DirectionalLight(0xffffff,3),hemi=new T.HemisphereLight(0xffffff,0x556633,1);sun.castShadow=true;scene.add(sun,sun.target,hemi);
sun.shadow.camera.near=1;sun.shadow.camera.far=420;sun.shadow.bias=-.0004;sun.shadow.normalBias=.35;
scene.fog=new T.FogExp2(0xcfdde6,.0007);

/* ---------- time and weather ---------- */
const SKIES={Day:{top:'#3f7fc4',hor:'#cfdfe8',sun:'#fff1da',si:3.5,az:215,el:44,sky:'#cfe0f4',gr:'#8a8672',hi:2.5,fog:.00055,cloud:.42,exp:.98,n:0,wet:0},
 Sunset:{top:'#4a6296',hor:'#f0b98c',sun:'#ffb070',si:2.9,az:262,el:11,sky:'#c3b4cf',gr:'#6b5a48',hi:1.05,fog:.0008,cloud:.55,exp:.92,n:.35,wet:0},
 Rain:{top:'#7c8790',hor:'#a9b2b8',sun:'#dfe6ec',si:.7,az:215,el:48,sky:'#c4ced6',gr:'#5d6150',hi:1.9,fog:.0015,cloud:1,exp:.84,n:.15,wet:1},
 Night:{top:'#060b18',hor:'#1c2740',sun:'#9db7ff',si:.55,az:150,el:46,sky:'#33476e',gr:'#141a20',hi:.75,fog:.001,cloud:.3,exp:1,n:1,wet:0}};
const NOISE=`uniform sampler2D uNz,uFb;float h21(vec2 p){p=fract(p*vec2(123.34,456.21));p+=dot(p,p+45.32);return fract(p.x*p.y);}
float vn(vec2 p){vec2 i=floor(p),f=fract(p);return textureLod(uNz,(i+f*f*(3.-2.*f)+.5)/256.,0.).r;}
float fbm(vec2 p){return textureLod(uFb,p/64.,0.).r;}`;
/* The noise behind every drawn ground, road and wall, made once: worked out for each pixel of each frame it was most of what those cost. uNz: a value for each of 256 x 256 points; uFb: four sizes of it added up, 64 x 64 of the largest. */
const NZ=(()=>{let k=7;const N=256,v=Float32Array.from({length:N*N},()=>(k=k*16807%2147483647)/2147483647),at=(x,y,m)=>{const i=Math.floor(x),j=Math.floor(y),e=(a,b)=>v[(b%m)*N+a%m],u=x-i,w=y-j,f=u*u*(3-2*u),g=w*w*(3-2*w);return mix(mix(e(i,j),e(i+1,j),f),mix(e(i,j+1),e(i+1,j+1),f),g)};
 const F=512,b=new Uint8Array(F*F);for(let y=0;y<F;y++)for(let x=0;x<F;x++){const X=x/8,Y=y/8;b[y*F+x]=255*(at(X,Y,64)*.5+at(X*2+7,Y*2+7,128)*.27+at(X*4+3,Y*4+3,256)*.15+at(X*8,Y*8,256)*.08)}
 const t=(d,n)=>{const a=new T.DataTexture(d,n,n,T.RedFormat);a.wrapS=a.wrapT=T.RepeatWrapping;a.minFilter=a.magFilter=T.LinearFilter;a.unpackAlignment=1;a.needsUpdate=true;return{value:a}};return{uNz:t(Uint8Array.from(v,x=>x*255),N),uFb:t(b,F)}})();
let sk='Day',booted=false;const U={...NZ,uSharp:{value:1},uPhoto:{value:0},uCel:{value:0},uD:{value:null},uN:{value:0},uT:{value:0},uWet:{value:0},uSky:{value:new T.Color()},uSun:{value:new T.Vector3()},uLeaf:{value:new T.Vector3(1,1,1)},uNew:{value:new T.Vector4(0,0,0,0)}}; // uNew: the square coming up, its corner, its side and how deep it still is
const skyM=new T.ShaderMaterial({side:T.BackSide,depthWrite:false,fog:false,toneMapped:false,uniforms:{a:{value:new T.Color()},b:{value:new T.Color()},c:{value:new T.Color()},s:U.uSun,k:{value:.4},t:U.uT,n:U.uN,...NZ},
 vertexShader:'varying vec3 d;void main(){d=position;vec4 p=projectionMatrix*mat4(mat3(modelViewMatrix))*vec4(position,1.);gl_Position=p.xyww;}',
 fragmentShader:NOISE+`varying vec3 d;uniform vec3 a,b,c,s;uniform float k,t,n;void main(){vec3 v=normalize(d);float h=max(v.y,0.);vec3 o=mix(b,a,pow(smoothstep(0.,.62,h),.62));float m=max(dot(v,s),0.);
 o+=c*(pow(m,900.)*1.2+pow(m,24.)*.16+pow(m,5.)*.09)*(1.-k*.7);
 if(h>.015){vec2 q=v.xz/(h+.13)*1.15+t*.004;float f=fbm(q),g=fbm(q+s.xz*.13);float w=smoothstep(.62-k*.38,.86-k*.3,f)*smoothstep(.015,.2,h);vec3 cl=mix(mix(b,vec3(1),.55),b*.62,clamp((g-.35)*1.5,0.,1.));cl=mix(cl,b*.9,n*.85);o=mix(o,cl,w*.88);}
 if(n>.8&&h>.02){vec2 q=floor(v.xz/(v.y+.4)*190.);o+=step(.9975,h21(q))*(1.-k)*h;}
 gl_FragColor=vec4(o,1.);}`});
const sky=new T.Mesh(new T.SphereGeometry(100,32,20),skyM);sky.frustumCulled=false;sky.renderOrder=-10;scene.add(sky);
const raw=(c,h)=>{const n=parseInt(h.slice(1),16);c.setRGB((n>>16)/255,(n>>8&255)/255,(n&255)/255,T.LinearSRGBColorSpace)};
const pm=new T.PMREMGenerator(R),envS=new T.Scene();let env=null,car=null,rain=null,mine=null;
// The driver's own car lights its lamps at night and in the wet.
const glow=()=>{const s=SKIES[sk],k=s.n>.3||s.wet?2.2:0;mine?.userData.lamps.forEach(m=>{m.emissiveIntensity=k})};
function setSky(n){sk=n;const s=SKIES[n];if(typeof flat!=='undefined'&&booted)flat.look(s.n>.5);raw(skyM.uniforms.a.value,s.top);raw(skyM.uniforms.b.value,s.hor);raw(skyM.uniforms.c.value,s.sun);skyM.uniforms.k.value=s.cloud;scene.fog.color.set(s.hor);scene.fog.density=s.fog;
 sun.color.set(s.sun);sun.intensity=s.si;hemi.color.set(s.sky);hemi.groundColor.set(s.gr);hemi.intensity=s.hi;R.toneMappingExposure=s.exp;U.uN.value=s.n;U.uWet.value=s.wet;U.uSky.value.set(s.hor);
 U.uSun.value.set(Math.sin(s.az*rad)*Math.cos(s.el*rad),Math.sin(s.el*rad),-Math.cos(s.az*rad)*Math.cos(s.el*rad));
 envS.add(sky);const e=pm.fromScene(envS,0,.1,200).texture;scene.add(sky);if(car){for(const o of[car])o.traverse(m=>{if(m.material&&m.material.envMap)m.material.envMap=e});car.userData.red.emissiveIntensity=s.n>.3||s.wet?2.2:.5;car.userData.lamp.emissiveIntensity=s.n>.3||s.wet?3:.5;glow()}if(env)env.dispose();env=e;
 if(rain)rain.visible=!!s.wet;head.intensity=s.n>.3?s.n*260:0;$('sky').textContent=n}

/* ---------- materials ---------- */
const near0=nearPhoto(R),wallPics=Walls.layer(R);
const NEAR='uniform sampler2D uNear;uniform vec4 uNr;uniform vec2 uNo;vec4 nearAt(vec2 p){vec2 n=(p-uNr.xy)/uNr.z;vec2 e=min(n,1.-n);float a=uNr.w*smoothstep(0.,.05,min(e.x,e.y));vec3 c=textureGrad(uNear,n+uNo,dFdx(n),dFdy(n)).rgb;c=mix(vec3(dot(c,vec3(.3,.59,.11))),c,1.18)*1.28;return vec4(c,a)*step(.0001,a);}\n';
const ML=24,layers=new T.DataArrayTexture(new Uint8Array(4*ML),1,1,ML);layers.needsUpdate=true;
const pk={uL:{value:layers},uLs:{value:Array.from({length:ML},()=>new T.Vector4(8,5,1,1))},uField:{value:-1}};
/* Free photographed materials (ambientCG, CC0), each brought to a mean of 128 so that it only adds its grain to whatever colour is under it: 0 grass, 1 gravel, 2 tarmac, 3 render, 4 brick; and two of our own (make_ground.py): 5 worked soil, 6 paving slabs. Grey until they are read. */
{const n=512,srcs=[texGrass,texGravel,texAsphalt,texPlaster,texBrick,texSoil,texSlabs],mk=(d,w)=>{const a=new T.DataArrayTexture(d,w,w,srcs.length);a.wrapS=a.wrapT=T.RepeatWrapping;a.generateMipmaps=true;a.minFilter=T.LinearMipmapLinearFilter;a.magFilter=T.LinearFilter;a.anisotropy=4;a.needsUpdate=true;return a};U.uD.value=mk(new Uint8Array(4*srcs.length).fill(128),1);
 Promise.all(srcs.map(async u=>{const i=new Image();i.src=u;await i.decode();return i})).then(im=>{const c=document.createElement('canvas');c.width=c.height=n;const g=c.getContext('2d',{willReadFrequently:true}),d=new Uint8Array(n*n*4*im.length);im.forEach((i,k)=>{g.drawImage(i,0,0,n,n);d.set(g.getImageData(0,0,n,n).data,k*n*n*4)});const old=U.uD.value;U.uD.value=mk(d,n);old.dispose()}).catch(e=>console.warn('materials',e))}
const DET='precision highp sampler2DArray;uniform sampler2DArray uD;vec3 det(vec2 p,float l){return mix(pow(textureGrad(uD,vec3(p,l),dFdx(p),dFdy(p)).rgb*2.,vec3(2.2)),vec3(1.),step(.5,uCel));}\n'; /* no ?: in det: Windows' shader translator refuses a texture lookup inside one, without a word */
/* The cartoon style, on every drawn thing but the sky and the car: the grain of the drawn materials goes flat, the light falls in five steps and the colours are a little stronger. */
const CEL='if(uCel>.5){vec3 k=gl_FragColor.rgb;float l=max(k.r,max(k.g,k.b))+1e-4,b=(floor(sqrt(min(l,1.))*5.)+.5)/5.;k*=b*b/l;gl_FragColor.rgb=mix(vec3(dot(k,vec3(.3,.59,.11))),k,1.3);}\n#include <tonemapping_fragment>';
const patch=(m,v,f,extra={})=>{m.onBeforeCompile=s=>{Object.assign(s.uniforms,U,near0.u,wallPics.u,extra);s.vertexShader=v(s.vertexShader);s.fragmentShader=f(s.fragmentShader).replace('#include <common>','#include <common>\nuniform float uCel;').replace(/float (h21|vn|fbm)\(vec2 p\)\{/g,'$&if(uCel>.5)return .5;').replace('#include <tonemapping_fragment>',CEL)};return m};
/* The miniature style is laid over the picture by the page itself: the top and bottom of the view go soft and the colours strong, which is what makes a landscape read as a table-top model. No second drawing pass. */
const setStyle=i=>{U.uCel.value=i===1?1:0;document.body.classList.toggle('toy',i===2)};
const rep=(s,...k)=>{for(let i=0;i<k.length;i+=2){if(!s.includes(k[i]))throw Error('shader part missing: '+k[i]);s=s.replace(k[i],k[i+1])}return s};

const wallM=patch(new T.MeshLambertMaterial({vertexColors:true,side:T.DoubleSide}),
 s=>rep(s,'#include <common>','#include <common>\nattribute vec4 aux;attribute float lay;varying vec4 vA;varying float vLay;varying vec3 vV;varying vec3 vNw;','#include <project_vertex>','#include <project_vertex>\nvA=aux;vLay=lay;vV=(modelMatrix*vec4(position,1.)).xyz-cameraPosition;vNw=normal;'),
 s=>rep(s,'#include <common>','#include <common>\nprecision highp sampler2DArray;varying vec4 vA;varying float vLay;varying vec3 vV;varying vec3 vNw;uniform float uN,uWet;uniform vec3 uSky;uniform sampler2DArray uL;uniform vec4 uLs[24];uniform sampler2D uW;uniform vec3 uLeaf;vec3 gGlow;\n'+NEAR+NOISE+DET+`
 float bx(vec2 p,vec2 a,vec2 b,vec2 w){vec2 l=smoothstep(a-w,a+w,p)*(1.-smoothstep(b-w,b+w,p));return l.x*l.y;}`,
 '#include <color_fragment>',`#include <color_fragment>
 gGlow=vec3(0.);diffuseColor.rgb=pow(diffuseColor.rgb,vec3(2.1));float M=floor(vA.z+.5),sd=fract(vA.w),fhs=mod(floor(vA.w),100.)/10.,blk=floor(vA.w/100.);vec2 q=vA.xy;vec2 w=fwidth(q)*.7+.004;float lod=clamp(1.2-max(w.x,w.y)*2.6,0.,1.);
 float L=floor(vLay+.5);
 float kb=-1.,bay=0.,fh=0.;if(L>=100.){int sl=int(L-100.);vec4 k=texelFetch(uW,ivec2(sl,0),0),k2=texelFetch(uW,ivec2(sl,1),0);if(M==3.){if(k2.r+k2.g+k2.b>0.)diffuseColor.rgb=k2.rgb;}else{diffuseColor.rgb=k.rgb;float ka=floor(k.a*255.+.5);kb=step(128.,ka);fh=mod(ka,128.)/20.;bay=k2.a*255./32.;}L=-1.;} /* a photographed house: its photo's colour, brick or not */
 /* A pitched roof: tiles drawn one by one in the colour the aerial photo gave the roof (clay where it is red, slate otherwise), not the blurred photo itself. */
 if(M==5.&&L<0.){vec3 rc=diffuseColor.rgb;float clay=smoothstep(1.12,1.3,rc.r/max(rc.b,.02));vec2 b=q/mix(vec2(.22,.3),vec2(.24,.34),clay);b.x+=.5*mod(floor(b.y),2.);vec2 id=floor(b),f=fract(b);float nr=clamp(1.-max(fwidth(b.x),fwidth(b.y))*2.,0.,1.),rnd=h21(id+sd);
   vec3 c=rc*(.88+.24*fbm(q*.35+sd*9.));c*=1.+nr*(rnd-.5)*mix(.2,.3,clay);c=mix(c,c*vec3(1.1,.95,.88),nr*clay*step(.82,rnd));
   c*=1.-nr*.3*smoothstep(.78,1.,1.-f.y);c*=1.-nr*.16*(1.-smoothstep(0.,.07,min(f.x,1.-f.x)));c*=1.-nr*clay*.13*cos(f.x*6.2832);
   c*=1.-.1*smoothstep(.55,.9,vn(vec2(q.x*1.7,q.y*.18)+sd*3.));diffuseColor.rgb=c;}
 /* A flat roof: half the photo, over gravel. */
 if(M==10.&&L<0.){vec3 rc=diffuseColor.rgb*(.86+.26*fbm(q*.6+sd*9.))*(.94+.12*vn(q*11.));if(uNr.w>0.){vec4 a=nearAt(vV.xz+cameraPosition.xz);rc=mix(rc,a.rgb*(.94+.12*vn(q*11.)),a.a*.5);}diffuseColor.rgb=rc;}
 else
 if(L>=0.&&(M==1.||M==2.||M==5.)){vec4 z=uLs[int(L)];vec2 t=q/z.xy;t.x=abs(fract(t.x*.5)*2.-1.);if(M==5.)t.y=abs(fract(t.y*.5)*2.-1.);else t.y=1.-fract(max(t.y,0.));
   vec2 dx=dFdx(q)/z.xy,dy=dFdy(q)/z.xy;vec3 tx=textureGrad(uL,vec3(t,L),dx,dy).rgb;diffuseColor.rgb=tx;if(uN>.3&&M!=5.)gGlow+=vec3(1.,.72,.4)*.06*uN;}
 else if(M==1.||M==2.||M==4.||M==6.||M==7.){
   float br=kb<0.?(M==1.||M==6.?1.:0.):step(.5,kb);float n=fbm(q*1.3+sd*40.);diffuseColor.rgb*=.86+.26*n;
   if(uCel<.5){diffuseColor.rgb*=br>.5?det(q/vec2(2.8,1.05)+floor(sd*7.)*.37,4.):det(q/3.+sd*5.,3.);}
   else if(br>.5){vec2 b=q/vec2(.23,.075);b.x+=.5*mod(floor(b.y),2.);vec2 bf=fract(b);float mt=1.-step(.07,bf.x)*step(.14,bf.y);float nr=clamp(1.-max(w.x,w.y)*22.,0.,1.);diffuseColor.rgb=mix(diffuseColor.rgb,vec3(.62,.56,.5),mt*nr*.6);}
   if(M<3.){
     diffuseColor.rgb*=1.-.22*(1.-smoothstep(0.,.55,q.y+vn(q*3.)*.25));
     float gx=bay>0.?clamp(bay,1.6,6.):3.+fract(sd*7.3),fl=fh>0.?fh:fhs>0.?fhs:2.75,ix=floor(q.x/gx),iy=floor((q.y)/fl);vec2 c=vec2(q.x-ix*gx-gx*.5,q.y-iy*fl);float r=h21(vec2(ix,iy)+floor(sd*91.));
     bool door=iy<.5&&h21(vec2(ix,3.)+floor(sd*57.))<.2;bool on=q.y>-.1&&(r>.3||blk>.5);
     /* A town block's ground floor: shop windows under a coloured board, one a bay and two of a colour, or a stone base. Then a band of stone. */
     if(blk>.5&&q.y<fl+.16){float hb=gx*.5,g0=smoothstep(fl-.12-w.y,fl-.12+w.y,q.y);
       if(blk>1.5){float s1=h21(vec2(floor(ix*.5),7.)+floor(sd*71.));vec3 pc=s1<.25?vec3(.05,.06,.07):s1<.45?vec3(.03,.09,.07):s1<.62?vec3(.1,.028,.026):s1<.8?vec3(.5,.46,.38):vec3(.035,.055,.095);
         float pn=bx(c,vec2(-hb+.2,-1.),vec2(hb-.2,fl-.3),w),gs=bx(c,vec2(-hb+.34,.45),vec2(hb-.34,fl-.95),w)*(1.-bx(c,vec2(-.04,0.),vec2(.04,fl),w)*lod);
         vec3 V=normalize(vV);float F=pow(1.-abs(dot(V,normalize(vNw))),3.);vec3 gl=mix(vec3(.05,.055,.06),uSky*.5,.2+.6*F)*(1.-uN*.6);gl+=vec3(.16,.13,.09)*(vn(c*vec2(2.4,3.1)+r*40.)*smoothstep(1.9,.5,c.y))*(1.-uN);
         diffuseColor.rgb=mix(mix(diffuseColor.rgb*.8,pc*(.85+.3*sd),pn),gl,gs);gGlow+=vec3(1.,.74,.42)*gs*uN*step(.35,s1);on=on&&q.y>fl;}
       else{diffuseColor.rgb*=.74-.12*lod*smoothstep(.93,.97,fract(q.y/.42));}
       diffuseColor.rgb=mix(diffuseColor.rgb,vec3(.6,.56,.48),g0);}
     vec2 a=door?vec2(-.48,.02):vec2(-.5,.95),b=door?vec2(.48,2.12):vec2(.5,2.3);
     if(on){vec3 trim=br>.5?vec3(.80,.76,.68):vec3(.88,.86,.80);float o=bx(c,a-.14,b+.14,w);diffuseColor.rgb=mix(diffuseColor.rgb,trim*(.8+.2*sd),o*.8*lod);
       if(!door&&fract(sd*13.7)<.62){vec3 sc=fract(sd*5.1)<.3?vec3(.42,.50,.56):fract(sd*5.1)<.55?vec3(.86,.86,.82):fract(sd*5.1)<.8?vec3(.38,.46,.38):vec3(.45,.28,.2);float sh=bx(vec2(abs(c.x),c.y),vec2(.54,.95),vec2(1.0,2.3),w);sh*=step(1.05,gx*.5);diffuseColor.rgb=mix(diffuseColor.rgb,sc*sc*(.82+.18*step(.5,fract(c.y*9.))),sh*mix(.55,1.,lod));}
       float f=bx(c,a,b,w);
       if(door){vec3 dc=fract(sd*3.3)<.4?vec3(.16,.22,.3):vec3(.3,.17,.1);diffuseColor.rgb=mix(diffuseColor.rgb,dc,f);}
       else{vec2 e=vec2(abs(c.x),c.y);float fr=1.-bx(e,vec2(.05,1.01),vec2(.44,2.24),w)*(1.-bx(vec2(c.y,0.),vec2(1.8,-1.),vec2(1.86,1.),w)*lod);vec3 V=normalize(vV);float F=pow(1.-abs(dot(V,normalize(vNw))),3.);vec3 gl=mix(vec3(.035,.05,.06),uSky*.55,.28+.6*F)*(1.-uN*.8);gl*=.8+.4*smoothstep(1.,2.3,c.y);
         diffuseColor.rgb=mix(diffuseColor.rgb,mix(gl,vec3(.82),fr*max(lod,.25)),f);float lit=step(.52,h21(vec2(ix*3.+1.,iy+9.)+floor(sd*33.)));gGlow+=vec3(1.,.66,.3)*f*(1.-fr)*lit*smoothstep(.2,.8,uN)*(.7+.5*r);}}
   }}
 else if(M==3.){float rb=.5+.5*sin(q.x*21.);diffuseColor.rgb*=mix(.93,.82+.24*rb,lod);diffuseColor.rgb*=1.-.16*(1.-smoothstep(0.,1.,q.y));}
 else if(M==5.){vec2 b=q/vec2(.24,.3);b.x+=.5*mod(floor(b.y),2.);vec2 f=fract(b);float nr=clamp(1.-max(w.x,w.y)*6.,0.,1.);diffuseColor.rgb*=1.+nr*((h21(floor(b)+sd)-.5)*.3-.35*smoothstep(.8,1.,1.-f.y)-.14*step(f.x,.07));diffuseColor.rgb*=.86+.26*fbm(q*.6+sd*9.);}
 if(M==9.)diffuseColor.rgb*=uLeaf*(.5+.75*fbm(q*.45)+.35*vn(q*2.7)); /* a wood's canopy: the season's leaves, in clumps */
 if(M==8.)gGlow=vec3(1.,.8,.5)*(.1+3.*uN);
 diffuseColor.rgb*=1.-.28*uWet;
 if(M==1.||M==2.||M==6.||M==7.)gGlow+=diffuseColor.rgb*((kb<0.?(M==1.||M==6.?1.:0.):step(.5,kb))>.5?vec3(.07):vec3(.2,.165,.125))*(1.-uN); /* light thrown back by the ground: a wall in shade keeps its colour instead of going grey-blue */`,
 '#include <emissivemap_fragment>','#include <emissivemap_fragment>\ntotalEmissiveRadiance+=gGlow;'),pk);

const roadM=patch(new T.MeshLambertMaterial({vertexColors:true,polygonOffset:true,polygonOffsetFactor:-2,polygonOffsetUnits:-4}),
 s=>rep(s,'#include <common>','#include <common>\nattribute vec4 aux;varying vec4 vA;varying vec3 vV;','#include <project_vertex>','#include <project_vertex>\nvA=aux;vV=(modelMatrix*vec4(position,1.)).xyz-cameraPosition;'),
 s=>rep(s,'#include <common>','#include <common>\nvarying vec4 vA;varying vec3 vV;uniform float uN,uWet,uT;uniform vec3 uSky;vec3 gGlow;\n'+NOISE+DET+'float ln(float x,float c,float h,float w){float v=max(h,w*.6);return (1.-smoothstep(v-w,v+w,abs(x-c)))*min(1.,h/v*1.15);}',
 '#include <color_fragment>',`#include <color_fragment>
 gGlow=vec3(0.);diffuseColor.rgb=pow(diffuseColor.rgb,vec3(1.75));float M=floor(vA.z+.5),hw=vA.w;vec2 q=vA.xy;float wx=fwidth(q.x)*.75+.002,wy=fwidth(q.y)+.01;vec3 c=diffuseColor.rgb;
 vec2 qn=vec2(q.x,mod(q.y,64.)); /* the noise loses its grain into streaks a kilometre along a road: started again every 64 m */
 float g=vn(qn*9.),n=fbm(qn*.3+3.);float nr=clamp(1.-wy*3.,0.,1.);
 c*=.7+.22*n;c*=det(q/3.,2.);c*=1.+(g-.5)*.08; /* tarmac: dark, in soft blotches with its grit, not in streaks */
 if(M<3.||M==5.||M==8.){
   /* a road that has lived: a darker patch of new tarmac now and then, and a crack sealed with tar wandering along it */
   vec2 pc=mod(floor(vec2((q.x+hw)/2.7,q.y/9.)),89.),pf=fract(vec2((q.x+hw)/2.7,q.y/9.));float pl=.3+.6*h21(pc+3.);c*=1.-.17*nr*step(.84,h21(pc+7.))*step(.07,pf.x)*step(pf.x,.93)*step(.06,pf.y)*step(pf.y,pl);
   float cs=mod(floor(q.y/37.),50.),cr=abs(q.x-(h21(vec2(cs,1.))-.5)*hw*1.3-(vn(vec2(mod(q.y,592.)*.15,cs))-.5)*.5);c*=1.-.3*nr*step(.6,h21(vec2(cs,5.)))*(1.-smoothstep(.01,.03+wx,cr));float lane=M==1.?abs(abs(q.x+.35)-1.8):abs(abs(q.x)-hw*.5);c*=1.-.1*(1.-smoothstep(.25,.95,abs(lane-.75)));
   float edge=0.;
   if(M==1.){float le=-hw+1.05,nl=floor((2.*hw-3.3)/3.5+.001);edge=ln(q.x,le,.11,wx);float d=fract(q.y/13.),e=wy/13.;for(float k=1.;k<nl;k+=1.)edge+=ln(q.x,le+3.5*k,.075,wx)*mix(smoothstep(0.,e,d)*(1.-smoothstep(3./13.,3./13.+e,d)),3./13.,clamp(e*4.-.4,0.,1.));float r=fract(q.y/52.);edge+=ln(q.x,le+3.5*nl,.12,wx)*step(r,39./52.);}
   else if(M==0.||M==8.){ /* 3 m strokes: 10 m apart in the middle, 1.33 m apart to warn of a solid line, 3.5 m apart at the edges, which a street in town does not have */
     float f=vA.z-M,P=f>.1?4.33:13.,d=fract(q.y/P),e=wy/P,k=3./P;edge=ln(q.x,0.,.06,wx)*max(step(.3,f),mix(smoothstep(0.,e,d)*(1.-smoothstep(k,k+e,d)),k,clamp(e*4.-.4,0.,1.)));if(M==0.)edge+=ln(abs(q.x),hw-.22,.08,wx)*step(fract(q.y/6.5),3./6.5);}
   else if(M==5.){edge=ln(abs(q.x),hw-.45,.08,wx);}
   c=mix(c,vec3(.86,.85,.80),clamp(edge,0.,1.)*(.72+.28*vn(q*5.)));
   c*=1.-.25*smoothstep(hw-.35,hw,abs(q.x))*vn(q*3.);}
 else if(M==3.){c*=.8+.4*fbm(q*2.);c=mix(c,vec3(.2,.27,.1),.55*(1.-smoothstep(.15,.45,abs(q.x)))*step(1.,hw));}
 else if(M==4.){c*=.5+.22*h21(floor(q*15.));float t=step(fract(q.y/.6),.38)*step(abs(q.x),1.25);c=mix(c,vec3(.34,.31,.28),t*nr);c=mix(c,vec3(.5,.47,.45),ln(abs(q.x),.72,.05,wx));}
 if(uWet>.5){float p=smoothstep(.42,.7,fbm(q*vec2(.5,.22)+9.));vec3 V=normalize(vV);float F=pow(1.-clamp(-V.y,0.,1.),4.);c*=.62-.12*p;gGlow+=uSky*uSky*(.08+.75*F)*(.35+.65*p);float rp=fract(uT*1.6+h21(floor(q*5.)));vec2 rc=fract(q*5.)-.5;gGlow+=vec3(.1)*nr*p*(1.-smoothstep(.0,.06,abs(length(rc)-rp*.45)))*(1.-rp);}
 diffuseColor.rgb=c;`,
 '#include <emissivemap_fragment>','#include <emissivemap_fragment>\ntotalEmissiveRadiance+=gGlow;'));

const groundM=(map,photo)=>patch(new T.MeshLambertMaterial({map}),
 s=>rep(s,'#include <common>','#include <common>\nattribute float town;varying float vTw;varying vec3 vP;varying float vD;varying vec2 vS;','#include <project_vertex>','#include <project_vertex>\nvTw=town;vP=position;vS=(modelMatrix*vec4(position,1.)).xz;vD=-mvPosition.z;'),
 s=>rep(s,'#include <common>','#include <common>\nprecision highp sampler2DArray;varying float vTw;varying vec3 vP;varying float vD;varying vec2 vS;uniform float uN,uWet,uSharp,uPhoto,uT;uniform float uPh;uniform sampler2DArray uL;uniform vec4 uLs[24];uniform float uField;\n'+NEAR+NOISE+DET,
 '#include <color_fragment>',`#include <color_fragment>
 vec2 q=vP.xz;float n=1.-smoothstep(30.,150.,vD),n2=1.-smoothstep(150.,900.,vD);float big=fbm(q*.021),mid=fbm(q*.19);vec3 c=diffuseColor.rgb;float ph=uPh,raw=uPhoto*uPh;if(raw>.5&&uNr.w>0.){vec4 nr=nearAt(vS);c=mix(c,nr.rgb,nr.a);} /* raw: the driver chose the aerial photo itself as the ground */
 float hue=smoothstep(.98,1.1,c.r/max(c.g,.001)); // dry crops and earth
 c*=mix(.78+.44*big,1.,ph);c*=1.+(mid-.5)*mix(.5,.12,ph)*n2;c*=1.+(vn(q*3.1)-.5)*mix(.5,.2,ph)*n;c*=1.+(vn(q*vec2(17.,13.))-.5)*mix(.55,.34,ph)*n*n;float lv=dot(c,vec3(.3,.59,.11));c=mix(c,max(c,vec3(.02))*mix(1.,.05/max(lv,.012),.45),ph*(1.-smoothstep(.0,.05,lv)));
 c=mix(c,c*vec3(.86,1.08,.8),smoothstep(.5,.75,mid)*.5*(1.-hue)*(1.-ph));
 {float l2=dot(c,vec3(.3,.59,.11));vec3 t=c*vec3(1.35,1.02,.74);t.b=min(t.b,t.g);t.r=min(t.r,t.g*1.05);t*=mix(1.,.22/max(l2,.04),.5); /* shade is lit by the blue sky: its white balance is set right, so paving is grey again and grass green */c=mix(c,t,ph*(1.-smoothstep(.08,.3,l2)));} /* the aerial photo carries its own shade, long and navy blue in winter, and the world casts shadows of its own: the photo's are lifted and lose their blue */
 /* Seen from the street the photo itself looks dirty and cut up: glare, shade, parked cars and roof edges lie flat on the ground. So it only says what is there, averaged over some 6 m: green, paved or bare earth, and roughly its tint. The ground is then an even material of that kind, in a narrow range of brightness, with soft uneven edges between two kinds. */
 float cw=(1.-smoothstep(260.,900.,vD))*(1.-raw),fld=0.,gr=smoothstep(1.02,1.14,c.g/max(c.r,.001))*step(c.b,c.g);
 if(cw>0.){vec2 px=1.6/vec2(textureSize(map,0)),ux=dFdx(vMapUv)/px*1.6,uy=dFdy(vMapUv)/px*1.6;float lo=max(2.2,.5*log2(max(max(dot(ux,ux),dot(uy,uy)),1e-6))),st=exp2(lo-2.2);
  vec2 w=vMapUv+(vec2(vn(q*.9),vn(q*.9+40.))-.5)*px*2.2;px*=1.7*st;
  vec3 B=.25*(textureLod(map,w+px*vec2(1.,.4),lo).rgb+textureLod(map,w+px*vec2(-.4,1.),lo).rgb+textureLod(map,w+px*vec2(-1.,-.4),lo).rgb+textureLod(map,w+px*vec2(.4,-1.),lo).rgb);
  float L=max(dot(B,vec3(.3,.59,.11)),.004);B*=mix(vec3(1.35,1.02,.74),vec3(1.),smoothstep(.04,.2,L));float rg=B.r/max(B.g,.001),bg=B.b/max(B.g,.001);
  float gn=max(1.-smoothstep(.86,.98,rg),(1.-smoothstep(.5,.74,bg))*(1.-smoothstep(1.02,1.16,rg))),ea=smoothstep(1.1,1.3,rg)*(1.-smoothstep(.45,.75,bg));gn=smoothstep(.2,.8,gn+(mid-.5)*.5);fld=(1.-smoothstep(.1,.5,vTw+(mid-.5)*.2))*(1.-gn)*smoothstep(.98,1.08,B.r/max(B.b,.001)); /* open land that is not green: bare earth, stubble or dry grass, never paving */
  float tg=mix(mix(.25,.19,ea),.1,gn),l3=dot(B,vec3(.3,.59,.11));vec3 k=B/max(l3,.004);k=mix(mix(vec3(1.04,1.,.92),k,mix(.25,.7,ea)),mix(vec3(.82,1.16,.42),k,.45),gn);float tf=clamp(l3*.62,.1,.26);gr=gn;k=mix(k,mix(vec3(1.12,1.,.62),B/max(l3,.004),.55),fld);tg=mix(tg,tf,fld);
  k=clamp(k,vec3(.3),vec3(1.5));c=mix(c,k*tg*pow(clamp(l3/tg,.25,3.),.28)*(.93+.14*big),cw);}
 /* The detail near the car is made up, from sharp seamless materials: grass, worked soil in the fields, slabs in the middle of a town, gravel round the houses. A second, larger reading of the same material hides that it repeats. */
 float nd=(1.-smoothstep(40.,170.,vD))*uSharp;if(raw>.5){nd=1.-smoothstep(30.,120.,vD);c=mix(c,c*mix(mix(vec3(1.),det(q/2.,1.),.55),det(q/2.5,0.),gr),nd);nd=0.;}
 if(nd>0.){float sl=smoothstep(.7,.95,vTw)*(1.-fld)*(1.-gr);vec2 q2=mat2(.8,.6,-.6,.8)*q/9.7;vec3 a=mix(vec3(1.),det(q/2.,1.)*mix(vec3(1.),det(q2,1.),.35),.42);
  if(sl>0.)a=mix(a,mix(vec3(1.),det(q/2.,6.),.6),sl);if(fld>0.)a=mix(a,mix(vec3(1.),det(q/2.4,5.),.7)*mix(vec3(1.),det(q2,5.),.4),fld);if(gr>0.)a=mix(a,det(q/2.5,0.)*mix(vec3(1.),det(q2,0.),.45),gr);c*=mix(vec3(1.),a,nd);}
 if(uField>=0.){vec4 z=uLs[int(uField)];vec2 t=q/z.xy,m=abs(fract(t*.5)*2.-1.);vec3 f=textureGrad(uL,vec3(m,uField),dFdx(t),dFdy(t)).rgb;c=mix(c,mix(f,c*f/max(z.z,.05),.45),hue*.9);}
 {vec3 m=texture2D(map,vMapUv).rgb,fc=cross(dFdx(vP),dFdy(vP));float wa=smoothstep(2.6,4.,m.b/max(m.g,.004));if(wa>0.){float r1=vn(q*vec2(.9,.6)+uT*.35)*.6+vn(q*vec2(2.7,3.4)-uT*.5)*.4,k=mix(.5,r1,n2);c=mix(c,mix(vec3(.03,.065,.065),vec3(.16,.23,.28),smoothstep(.2,.9,k)*.45+.2)*mix(1.,.93+.14*big,n2),wa);
  float bank=wa*(1.-smoothstep(.9,.97,abs(fc.y)/max(length(fc),1e-6)));vec3 wall=vec3(.33,.3,.25)*(.8+.4*mid)*(1.-.35*n*smoothstep(.42,.5,abs(fract(vP.y/.7)-.5)));c=mix(c,wall,bank);}} /* water does not climb: where it would, a stone quay */ /* water, painted by the worker in a blue of its own */
 diffuseColor.rgb=c*(1.-.3*uWet);`),{...pk,uPh:{value:photo?1:0}});

/* ---------- plants: leaf cards near, pictures of the same trees far away ---------- */
const rnd=(s=>()=>{s=s*16807%2147483647;return s/2147483647})(4242);
function leafTex(kind){const S=256,c=document.createElement('canvas');c.width=c.height=S;const g=c.getContext('2d');g.translate(S/2,S/2);
 g.strokeStyle='#4a3b28';g.lineWidth=3;for(let i=0;i<7;i++){g.beginPath();g.moveTo(0,0);const a=rnd()*6.3;g.quadraticCurveTo(Math.cos(a+.4)*50,Math.sin(a+.4)*50,Math.cos(a)*100,Math.sin(a)*100);g.stroke()}
 for(let i=0;i<(kind?760:620);i++){const a=rnd()*6.283,r=Math.pow(rnd(),.62)*116,l=70+rnd()*95,x=Math.cos(a)*r,y=Math.sin(a)*r;g.save();g.translate(x,y);g.rotate(rnd()*6.3);g.fillStyle=kind?`rgb(${l*.52|0},${l*.78|0},${l*.5|0})`:`rgb(${l*.60+rnd()*16|0},${l*.88|0},${l*.38|0})`;g.beginPath();kind?g.ellipse(0,0,13,1.7,0,0,7):g.ellipse(0,0,8.5+rnd()*3,4.6,0,0,7);g.fill();g.restore()}
 const d=g.getImageData(0,0,S,S);for(let i=0;i<d.data.length;i+=4)if(d.data[i+3]<8){d.data[i]=58;d.data[i+1]=76;d.data[i+2]=34}g.putImageData(d,0,0);
 const t=new T.DataTexture(new Uint8Array(d.data.buffer),S,S);t.colorSpace=T.SRGBColorSpace;t.generateMipmaps=true;t.minFilter=T.LinearMipmapLinearFilter;t.magFilter=T.LinearFilter;t.anisotropy=4;t.needsUpdate=true;return t}
// each entry: height, blobs [x,y,z,radius], card size, cards, trunk
const SPEC=[{k:0,cards:64,trunk:[.24,3.6],size:2.7,blobs:[[0,6.4,0,2.9],[1.7,5.2,.6,2.0],[-1.6,5.4,-.7,2.1],[.3,5.1,-1.8,1.9],[-.4,5.2,1.8,1.9],[.2,8.3,.1,1.8]]},{k:0,cards:46,trunk:[.2,4],size:2.2,blobs:[[0,5,0,1.35],[.1,7.4,0,1.5],[0,9.8,.1,1.35],[0,12,0,.9]]},{k:1,cards:60,trunk:[.2,3],size:2.6,blobs:[[0,2.6,0,2.1],[0,4.6,0,1.7],[0,6.7,0,1.25],[0,8.7,0,.75],[0,10.2,0,.3]]},{k:0,cards:16,trunk:null,size:1.5,blobs:[[0,.85,0,.75],[.45,.7,.2,.6],[-.45,.75,-.15,.6]]},{k:1,cards:0,fronds:26,trunk:[.24,8],size:1,blobs:[[0,8.2,0,1.3]]},{k:1,cards:70,trunk:[.3,7.6],size:2.3,blobs:[[0,9.2,0,1.9],[2.3,8.7,.4,1.5],[-2.2,8.8,-.5,1.5],[.4,8.7,2.2,1.5],[-.3,8.8,-2.3,1.5]]}];
function plant(s,cards){const p=[],n=[],u=[],c=[],ix=[];const vol=s.blobs.map(b=>b[3]**2),V=vol.reduce((a,b)=>a+b);const cy=s.blobs.reduce((a,b,i)=>a+b[1]*vol[i],0)/V,top=Math.max(...s.blobs.map(b=>b[1]+b[3]));
 for(let i=0;i<cards;i++){let r=rnd()*V,b=0;while(b<vol.length-1&&(r-=vol[b])>0)b++;const B=s.blobs[b],a=rnd()*6.283,z=rnd()*2-1,q=Math.sqrt(1-z*z),d=B[3]*(.45+.5*rnd()),x=B[0]+Math.cos(a)*q*d,y=B[1]+z*d*.9,w=B[2]+Math.sin(a)*q*d;
  const o=new T.Object3D();o.rotation.set((rnd()-.5)*1.5,rnd()*6.3,(rnd()-.5)*1.2);o.updateMatrix();const S=s.size*(.75+.5*rnd())*(cards<s.cards?1.35:1)/2,k=p.length/3;
  const nn=new T.Vector3(x-B[0]*.4,(y-cy)*.8+.9,w-B[2]*.4).normalize(),ao=clamp(.5+.55*(Math.hypot(x,w)/3+(y-cy)/top*1.1),.42,1.08);
  for(const[a,b]of[[-1,-1],[1,-1],[1,1],[-1,1]]){const v=new T.Vector3(a*S,b*S,0).applyMatrix4(o.matrix);p.push(x+v.x,Math.max(.05,y+v.y),w+v.z);n.push(nn.x,nn.y,nn.z);u.push((a+1)/2,(b+1)/2);c.push(ao,ao,ao)}ix.push(k,k+1,k+2,k,k+2,k+3)}
 for(let f=0;f<(s.fronds||0);f++){ /* a palm's leaf: a ribbon that rises from the crown, then hangs */ const a=f*2.4,up=1.5-2.1*f/s.fronds,cx=Math.cos(a),cz=Math.sin(a),h=s.trunk[1]-.1,k=p.length/3;for(let j=0;j<5;j++){const t=j/4,r=2.9*t*(1-.12*t),y=h+up*1.5*t-(2.1-.5*up)*t*t,w=.62*Math.sin(Math.PI*(.12+.8*t));for(const q of[-1,1]){p.push(cx*r-cz*w*q,y-w*.35,cz*r+cx*w*q);n.push(cx*.4,.9,cz*.4);u.push((q+1)/2,.15+t*.7);const ao=.6+.45*t;c.push(ao,ao,ao)}if(j)ix.push(k+j*2-2,k+j*2-1,k+j*2+1,k+j*2-2,k+j*2+1,k+j*2)}}
 if(s.trunk){const[r,h]=s.trunk,m=5,k=p.length/3;for(let j=0;j<2;j++)for(let i=0;i<=m;i++){const a=i/m*6.283;p.push(Math.cos(a)*r*(j?.55:1.25),j*h-.3*(1-j),Math.sin(a)*r*(j?.55:1.25));n.push(Math.cos(a),.1,Math.sin(a));u.push(-1,-1);c.push(.42,.33,.24)}for(let i=0;i<m;i++)ix.push(k+i,k+i+m+1,k+i+1,k+i+1,k+i+m+1,k+i+m+2)}
 const g=new T.BufferGeometry();g.setAttribute('position',new T.Float32BufferAttribute(p,3));g.setAttribute('normal',new T.Float32BufferAttribute(n,3));g.setAttribute('uv',new T.Float32BufferAttribute(u,2));g.setAttribute('color',new T.Float32BufferAttribute(c,3));g.setIndex(ix);g.userData.h=top;return g}
const LT=[leafTex(0),leafTex(1)];
const leafSample=`float bark=step(vMapUv.x,-.5);vec4 lt=texture2D(map,vMapUv);if(bark<.5){diffuseColor*=lt;diffuseColor.rgb*=uLeaf;}else diffuseColor.rgb=vec3(.13,.095,.065)*(.7+.6*vColor.r);` /* bark keeps its own brown: the tint a tree takes from the aerial photo turned trunks pink */;
const windV=s=>rep(s,'#include <common>','#include <common>\nuniform float uT;','#include <begin_vertex>','#include <begin_vertex>\n#ifdef USE_INSTANCING\nfloat ww=uT*1.4+instanceMatrix[3].x*.21+instanceMatrix[3].z*.17;transformed.xz+=vec2(sin(ww),cos(ww*.83))*.011*position.y*(1.+.5*sin(uT*3.7+position.x*2.));\n#endif');
const plain=s=>rep(s,'#include <normal_fragment_begin>','float faceDirection=1.;vec3 normal=normalize(vNormal);vec3 nonPerturbedNormal=normal;');
/* Nothing pops in: a tree is drawn both as its near shape and as its far picture over a band of distance, and each pixel picks one of the two by a fixed dot pattern, more and more the near one as the car comes closer. Grass thins out the same way at its edge. uFd: where the band starts, where it ends, 1 for the near shape and -1 for the far picture. */
const FADEV=s=>rep(s,'#include <common>','#include <common>\nvarying float vFd;uniform vec4 uNew;','#include <begin_vertex>','#include <begin_vertex>\n#ifdef USE_INSTANCING\nvFd=length((modelViewMatrix*instanceMatrix*vec4(0.,0.,0.,1.)).xyz);\nif(uNew.w>0.){vec2 e=(modelMatrix*instanceMatrix*vec4(0.,0.,0.,1.)).xz-uNew.xy;if(min(e.x,e.y)>=0.&&max(e.x,e.y)<uNew.z)transformed.y-=uNew.w/length(instanceMatrix[1].xyz);}\n#endif');
const FADEF=s=>rep(s,'#include <common>','#include <common>\nvarying float vFd;uniform vec3 uFd;uniform float uEnd;','#include <map_fragment>','#include <map_fragment>\n{float ff=smoothstep(uFd.x,uFd.y,vFd),dz=fract(52.9829189*fract(dot(gl_FragCoord.xy,vec2(.06711056,.00583715))));if(uFd.z>0.?dz<ff:dz>=ff||dz<smoothstep(uEnd-180.,uEnd-25.,vFd))discard;}');
const UFAR={value:new T.Vector3(.187,.239,.078)}; /* measured: with this, and darker looking into the sun than away from it as real leaves are, the far picture of a tree has the mean colour of its near shape, in every season and every way the car heads */const fdN=SPEC.map(()=>({value:new T.Vector3(1e6,2e6,1)})),fdF=SPEC.map(()=>({value:new T.Vector3(-2,-1,-1)})),fdG={value:new T.Vector3(18,27,1)};
const leafM=(k,fd)=>patch(new T.MeshLambertMaterial({map:LT[k],vertexColors:true,alphaTest:.42,side:T.DoubleSide}),s=>FADEV(windV(s)),s=>rep(FADEF(plain(s)),'#include <common>','#include <common>\nuniform float uWet,uN;uniform vec3 uLeaf;','#include <map_fragment>',leafSample,'#include <opaque_fragment>','outgoingLight+=diffuseColor.rgb*directionalLights[0].color*.045*(1.-uN);\n#include <opaque_fragment>'),{uFd:fd});
const fdE=SPEC.map(()=>({value:1e6})); /* where the far picture of a tree has faded out: before the distance at which it is dropped */
const near=[],farT=[],CAPN=[1500,700,500,1500,250,400],CAPF=9000;
const nearG=SPEC.map(s=>plant(s,s.cards));
SPEC.forEach((s,i)=>{const m=new T.InstancedMesh(nearG[i],leafM(s.k,fdN[i]),CAPN[i]);m.instanceColor=new T.InstancedBufferAttribute(new Float32Array(CAPN[i]*3),3);m.count=0;m.frustumCulled=false;m.castShadow=true;m.receiveShadow=i===3;
 m.customDepthMaterial=new T.MeshDepthMaterial({depthPacking:T.RGBADepthPacking,map:LT[s.k],alphaTest:.42,side:T.DoubleSide});scene.add(m);near.push(m)});
function impostors(){ // photograph each near tree once
 const s=new T.Scene();SPEC.forEach((sp,i)=>{const h=nearG[i].userData.h*1.05,w=i===3?1.7:i===1?2.6:i===2?3.5:i===4?3.2:4.7,o=new T.OrthographicCamera(-w,w,h,0,-20,20),rt=new T.WebGLRenderTarget(256,256,{generateMipmaps:true,minFilter:T.LinearMipmapLinearFilter,colorSpace:T.SRGBColorSpace});
  const m=new T.ShaderMaterial({side:T.DoubleSide,vertexColors:true,uniforms:{map:{value:LT[sp.k]}},vertexShader:'varying vec2 u;varying vec3 c;void main(){u=uv;c=color;gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.);}',fragmentShader:'uniform sampler2D map;varying vec2 u;varying vec3 c;void main(){vec4 t=u.x<-.5?vec4(1.):texture2D(map,u);if(t.a<.42)discard;gl_FragColor=vec4(u.x<-.5?vec3(.25,.26,.22):pow(t.rgb*c,vec3(1./2.2)),1.);}'});
  const q=new T.Mesh(nearG[i],m);s.add(q);const a=R.getClearAlpha(),cc=R.getClearColor(new T.Color());R.setRenderTarget(rt);R.setClearColor(0x35451f,0);R.clear();R.render(s,o);R.setRenderTarget(null);R.setClearColor(cc,a);s.remove(q);
  const px=new Uint8Array(256*256*4);R.readRenderTargetPixels(rt,0,0,256,256,px);for(let k=0;k<px.length;k+=4)if(px[k+3]<128){px[k]=62;px[k+1]=78;px[k+2]=36;px[k+3]=0}rt.dispose();
  const t=new T.DataTexture(px,256,256);t.colorSpace=T.SRGBColorSpace;t.generateMipmaps=true;t.minFilter=T.LinearMipmapLinearFilter;t.magFilter=T.LinearFilter;t.needsUpdate=true;
  const g=new T.BufferGeometry(),p=[],n=[],u=[],ix=[];for(let k=0;k<2;k++){const cx=k?0:1,cz=k?1:0,b=k*4;for(const[a,y]of[[-1,0],[1,0],[1,1],[-1,1]]){p.push(a*w*cx,y*h,a*w*cz);const v=new T.Vector3(a*cx*.5,.35+y*.75,a*cz*.5).normalize();n.push(v.x,v.y,v.z);u.push((a+1)/2,y)}ix.push(b,b+1,b+2,b,b+2,b+3)}
  g.setAttribute('position',new T.Float32BufferAttribute(p,3));g.setAttribute('normal',new T.Float32BufferAttribute(n,3));g.setAttribute('uv',new T.Float32BufferAttribute(u,2));g.setIndex(ix);
  // The picture stands flat to the sky and takes far more light than the leaves it shows: toned down, so a tree keeps its shade when it changes.
  const im=new T.InstancedMesh(g,patch(new T.MeshLambertMaterial({map:t,alphaTest:.12,alphaToCoverage:true,side:T.DoubleSide,blending:T.CustomBlending,blendSrc:T.OneFactor,blendDst:T.ZeroFactor,blendSrcAlpha:T.OneFactor,blendDstAlpha:T.OneFactor /* soft edges for no more drawing; the canvas itself stays opaque, or the page shows through them */}),FADEV,s=>rep(FADEF(plain(s)),'#include <common>','#include <common>\nuniform vec3 uLeaf,uFar,uSun;uniform float uN;','#include <map_fragment>','#include <map_fragment>\ndiffuseColor.rgb*=uFar*uLeaf*(.93-.38*(1.-uN)*dot(normalize(vec2(viewMatrix[0][2],viewMatrix[2][2])+1e-4),-normalize(uSun.xz+1e-4)));float fa=diffuseColor.a;','#include <dithering_fragment>','#include <dithering_fragment>\ngl_FragColor.a=clamp((fa-.4)/max(fwidth(fa),.001)+.5,0.,1.);'),{uFd:fdF[i],uFar:UFAR,uEnd:fdE[i]}),CAPF);im.instanceColor=new T.InstancedBufferAttribute(new Float32Array(CAPF*3),3);im.count=0;im.frustumCulled=false;scene.add(im);farT.push(im)})}
impostors();
// grass tufts around the car
const grassT=(()=>{const S=128,c=document.createElement('canvas');c.width=c.height=S;const g=c.getContext('2d');for(let i=0;i<70;i++){const x=S*.12+rnd()*S*.76,h=35+rnd()*85,l=80+rnd()*70;g.strokeStyle=`rgb(${l*.86|0},${l|0},${l*.42|0})`;g.lineWidth=2+rnd()*2;g.beginPath();g.moveTo(x,S);g.quadraticCurveTo(x+(rnd()-.5)*12,S-h*.6,x+(rnd()-.5)*46,S-h);g.stroke()}const d=g.getImageData(0,0,S,S),o=new Uint8Array(S*S*4);for(let y=0;y<S;y++)for(let x=0;x<S;x++){const a=(y*S+x)*4,b=((S-1-y)*S+x)*4,v=d.data[a+3]>8;o[b]=v?d.data[a]:104;o[b+1]=v?d.data[a+1]:120;o[b+2]=v?d.data[a+2]:52;o[b+3]=d.data[a+3]}const t=new T.DataTexture(o,S,S);t.colorSpace=T.SRGBColorSpace;t.generateMipmaps=true;t.minFilter=T.LinearMipmapLinearFilter;t.magFilter=T.LinearFilter;t.needsUpdate=true;return t})();
const grass=(()=>{const p=[],n=[],u=[],ix=[];for(let k=0;k<3;k++){const a=k*1.047,x=Math.cos(a)*.42,z=Math.sin(a)*.42,b=k*4;p.push(-x,-.04,-z,x,-.04,z,x,.46,z,-x,.46,-z);for(let i=0;i<4;i++)n.push(0,1,0);u.push(0,0,1,0,1,1,0,1);ix.push(b,b+1,b+2,b,b+2,b+3)}const g=new T.BufferGeometry();g.setAttribute('position',new T.Float32BufferAttribute(p,3));g.setAttribute('normal',new T.Float32BufferAttribute(n,3));g.setAttribute('uv',new T.Float32BufferAttribute(u,2));g.setIndex(ix);
 const m=new T.InstancedMesh(g,patch(new T.MeshLambertMaterial({map:grassT,alphaTest:.4,side:T.DoubleSide}),s=>FADEV(windV(s)),s=>FADEF(plain(s)),{uFd:fdG}),5200);m.instanceColor=new T.InstancedBufferAttribute(new Float32Array(5200*3).fill(1),3);m.count=0;m.frustumCulled=false;m.receiveShadow=true;scene.add(m);return m})();

/* ---------- car, rain, route line ---------- */
const head=new T.SpotLight(0xfff0d8,0,85,.5,.6,1.35);scene.add(head,head.target);
setSky('Day');car=makeCar(env);scene.add(car);
const blob=(()=>{const c=document.createElement('canvas');c.width=c.height=64;const g=c.getContext('2d'),r=g.createRadialGradient(32,32,8,32,32,32);r.addColorStop(0,'rgba(0,0,0,.72)');r.addColorStop(.6,'rgba(0,0,0,.42)');r.addColorStop(1,'rgba(0,0,0,0)');g.fillStyle=r;g.fillRect(0,0,64,64);const m=new T.Mesh(new T.PlaneGeometry(2.7,5.2),new T.MeshBasicMaterial({map:new T.CanvasTexture(c),transparent:true,depthWrite:false,polygonOffset:true,polygonOffsetFactor:-6,polygonOffsetUnits:-6}));m.rotation.x=-Math.PI/2;m.position.y=.015;m.renderOrder=3;car.add(m);return m})();
rain=(()=>{const n=900,p=new Float32Array(n*6),e=new Float32Array(n*2);for(let i=0;i<n;i++){const x=(rnd()-.5)*36,y=rnd()*16,z=(rnd()-.5)*36;p.set([x,y,z,x,y,z],i*6);e[i*2+1]=1}const g=new T.BufferGeometry();g.setAttribute('position',new T.BufferAttribute(p,3));g.setAttribute('e',new T.BufferAttribute(e,1));const m=new T.LineSegments(g,new T.ShaderMaterial({transparent:true,depthWrite:false,uniforms:{t:U.uT,v:{value:0}},vertexShader:'attribute float e;uniform float t,v;varying float a;void main(){vec3 p=position;p.y=mod(p.y-t*17.,16.)+e*.55-3.;p.z+=e*v*.02;a=e;gl_Position=projectionMatrix*modelViewMatrix*vec4(p,1.);}',fragmentShader:'varying float a;void main(){gl_FragColor=vec4(.86,.9,.95,.06+.26*a);}'}));m.frustumCulled=false;m.visible=false;m.renderOrder=8;scene.add(m);return m})();
const RN=190,rl=(()=>{const g=new T.BufferGeometry(),ix=[];g.setAttribute('position',new T.BufferAttribute(new Float32Array(RN*6),3).setUsage(T.DynamicDrawUsage));g.setAttribute('uv',new T.BufferAttribute(new Float32Array(RN*4),2).setUsage(T.DynamicDrawUsage));g.setAttribute('jam',new T.BufferAttribute(new Float32Array(RN*2),1).setUsage(T.DynamicDrawUsage));for(let i=0;i<RN-1;i++)ix.push(i*2,i*2+1,i*2+2,i*2+1,i*2+3,i*2+2);g.setIndex(ix);
 const m=new T.Mesh(g,new T.ShaderMaterial({transparent:true,depthWrite:false,side:T.DoubleSide,polygonOffset:true,polygonOffsetFactor:-9,polygonOffsetUnits:-9,uniforms:{t:U.uT,F:{value:scene.fog.color}},vertexShader:'attribute float jam;varying float j;varying vec2 u;void main(){u=uv;j=jam;gl_Position=projectionMatrix*modelViewMatrix*vec4(position,1.);}',
 fragmentShader:'varying vec2 u;varying float j;uniform float t;void main(){float e=1.-smoothstep(.55,1.,abs(u.x));float f=smoothstep(2.5,14.,u.y)*(1.-smoothstep(380.,640.,u.y));float k=fract(u.y/9.+abs(u.x)*.22-t*.55);float c=smoothstep(.0,.05,k)*(1.-smoothstep(.2,.27,k))*(1.-smoothstep(60.,130.,u.y));vec3 a=j<1.?mix(vec3(.05,.42,1.),vec3(1.,.62,.05),j):j<2.?mix(vec3(1.,.62,.05),vec3(.9,.13,.13),j-1.):mix(vec3(.9,.13,.13),vec3(.5,.03,.08),j-2.);vec3 b=mix(a,vec3(.85,.95,1.),c*.75);gl_FragColor=vec4(b,e*f*(.62+.3*c));}'}));m.frustumCulled=false;m.renderOrder=4;scene.add(m);return m})();
const beacon=(()=>{const c=document.createElement('canvas');c.width=512;c.height=150;const t=new T.CanvasTexture(c);t.colorSpace=T.SRGBColorSpace;const s=new T.Sprite(new T.SpriteMaterial({map:t,transparent:true,depthTest:false,fog:false,toneMapped:false,sizeAttenuation:false}));s.scale.set(.32,.094,1);s.renderOrder=9;s.userData={c,t,k:''};scene.add(s);const l=new T.Mesh(new T.CylinderGeometry(1.4,1.4,900,6,1,true),new T.MeshBasicMaterial({color:0xffffff,transparent:true,opacity:.55,fog:false,depthWrite:false,toneMapped:false}));l.renderOrder=7;scene.add(l);s.userData.l=l;return s})();

/* ---------- route ---------- */
let rt=null,W=null,run=0,tiles=null;
const S={d:0,v:0,playing:true,arrived:false,rate:1,view:'close',hd:0,pitch:0,steer:0},pose={x:0,y:0,z:0,ry:0};
function decode(s,p=1e5){const o=[];let i=0,a=0,b=0;const n=()=>{let r=0,h=0,c;do{c=s.charCodeAt(i++)-63;r|=(c&31)<<h;h+=5}while(c>31);return r&1?~(r>>1):r>>1};while(i<s.length){a+=n();b+=n();o.push([b/p,a/p])}return o}
function trace(ll,r){

 const {ox,oy,K}=W;let p=ll.map(q=>{const m=merc(...q);return[(m[0]-ox)*K,(m[1]-oy)*K]}).filter((q,i,a)=>!i||Math.hypot(q[0]-a[i-1][0],q[1]-a[i-1][1])>.2);
 for(let k=0;k<2;k++){const o=[p[0]];for(let i=0;i<p.length-1;i++){const a=p[i],b=p[i+1];if(i)o.push([a[0]*.75+b[0]*.25,a[1]*.75+b[1]*.25]);if(i<p.length-2)o.push([a[0]*.25+b[0]*.75,a[1]*.25+b[1]*.75])}o.push(p[p.length-1]);p=o}
 const cum=[0];for(let i=1;i<p.length;i++)cum[i]=cum[i-1]+Math.hypot(p[i][0]-p[i-1][0],p[i][1]-p[i-1][1]);const len=cum[cum.length-1],n=Math.max(2,Math.floor(len/4)+1),st=len/(n-1),x=new Float64Array(n),z=new Float64Array(n),dx=new Float32Array(n),dz=new Float32Array(n);
 let j=0;for(let i=0;i<n;i++){const d=Math.min(len,i*st);while(j<p.length-2&&cum[j+1]<d)j++;const t=(d-cum[j])/((cum[j+1]-cum[j])||1);x[i]=mix(p[j][0],p[j+1][0],t);z[i]=mix(p[j][1],p[j+1][1],t)}
 /* A route's corners are rounded to what a car can turn: the router's line makes square corners at junctions, and the car spun on the spot there. */
 for(let k=0;k<3;k++){let px=x[0],pz=z[0];for(let i=1;i<n-1;i++){const cx=x[i],cz=z[i];x[i]=(px+2*cx+x[i+1])/4;z[i]=(pz+2*cz+z[i+1])/4;px=cx;pz=cz}}
 for(let i=0;i<n;i++){const a=Math.max(0,i-2),b=Math.min(n-1,i+2),l=Math.hypot(x[b]-x[a],z[b]-z[a])||1;dx[i]=(x[b]-x[a])/l;dz[i]=(z[b]-z[a])/l}
 const k=len/(r.distance||len);let d=0;const steps=r.steps.map(([type,mod,exit,name,ref,ds,du])=>{const s={type,mod,exit,name:name||ref||'',ref,at:d,v:du?clamp(ds/du*1.12,5,36.2):8,du};d+=ds*k;s.end=d;return s});
 steps.forEach((s,i)=>{if(/^(roundabout|rotary)/.test(s.type)&&steps[i+1])s.name=steps[i+1].name||s.name});
 rt={x,z,dx,dz,n,st,len,steps,y:new Float32Array(n).fill(NaN),rk:new Float32Array(n).fill(1),ro:new Float32Array(n).fill(1.5),dest:r.dest||'Destination',end:ll[ll.length-1]};
}
function setWorld(lon,lat){const[ox,oy]=merc(lon,lat),K=C*Math.cos(lat*rad);run++;W={ox,oy,K,run}}
function setRoute(r){const ll=decode(r.geometry,r.p||1e5);setWorld(...ll[0]);trace(ll,r);fresh();
 Object.assign(S,{d:TEST?S.d:0,v:0,arrived:false,playing:true});last='';S.hd=Math.atan2(rt.dx[1],-rt.dz[1]);$('wait').hidden=false;$('wait').textContent='Building the landscape…';label()}
function fresh(){const{x,z,dx,dz}=rt;near0.reset();
 for(const c of chunks.values())drop(c);chunks.clear();if(farM){scene.remove(farM);farM.geometry.dispose();farM=null}farAt=null;pend=0;
 worker.postMessage({init:{...W,tiles,dem:DEM,route:{x,z,dx,dz},tex:lv>1?1024:2048}});sendSeen();camS=null;origin=null}
/* Reads the route as one smooth curve (cubic B-spline). Straight lines between its points, 4 m apart, turned the car and the camera one notch at every point of a bend. */
const smp=(A,d)=>{const u=clamp(d/rt.st,0,rt.n-1.001),i=u|0,t=u-i,n=rt.n-1,b=A[i],c=A[i+1],a=i?A[i-1]:2*b-c,e=i+2>n?2*c-b:A[i+2],r=1-t;return(a*r*r*r+b*(4-6*t*t+3*t*t*t)+c*(4-6*r*r+3*r*r*r)+e*t*t*t)/6};
const yAt=d=>{const c=clamp(d/rt.st,0,rt.n-1);let s=0,w=0;for(let k=-4;k<=4;k++){const i=clamp(Math.round(c)+k,0,rt.n-1),y=rt.y[i];if(y===y){const q=Math.max(0,4.5-Math.abs(i-c));s+=y*q;w+=q}}return w?s/w:NaN};
const hdAt=d=>Math.atan2(smp(rt.dx,d),-smp(rt.dz,d)),wrap=a=>Math.atan2(Math.sin(a),Math.cos(a));
/* The lane's offset from the road's middle, averaged over 50 m and read between the route's points: read at the nearest point it stepped sideways every 4 m, a jerk in every bend. */
const laneOff=d=>{const u=clamp(d/rt.st,0,rt.n-1),i=u|0,A=c=>{let s=0;for(let k=-6;k<=6;k++)s+=rt.ro[clamp(c+k,0,rt.n-1)];return s/13};const f=u-i;return mix(A(i),A(Math.min(rt.n-1,i+1)),f*f*(3-2*f))};
function lane(d){const x=smp(rt.dx,d),z=smp(rt.dz,d),l=Math.hypot(x,z)||1,o=laneOff(d);return[smp(rt.x,d)-z/l*o,smp(rt.z,d)+x/l*o]}

/* ---------- world streaming ---------- */
/* What a square on its way up sends to the graphics chip, one part a frame: all in one, the picture stopped for it. */const soon=[];const chunks=new Map();let pend=0,farM=null,farAt=null,fails=0;const TSZ=()=>W.K/2**14;
const worker=new Worker(URL.createObjectURL(new Blob([WORKER_SRC],{type:'text/javascript'})));
const ball=(b,s)=>{b.boundingSphere=new T.Sphere(new T.Vector3(s[0],s[1],s[2]),s[3]);return b};function geo(g,s){const b=new T.BufferGeometry();b.setAttribute('position',new T.BufferAttribute(g.p,3));b.setAttribute('normal',new T.BufferAttribute(g.n,4,true));b.setAttribute('color',new T.BufferAttribute(g.c,4,true));b.setAttribute('aux',new T.BufferAttribute(g.a,4));b.setIndex(new T.BufferAttribute(g.i,1));ball(b,s);for(const a of[b.attributes.position,b.attributes.normal,b.attributes.color,b.index])a.onUpload(function(){this.array=new this.array.constructor(0)});return b}
let gridIx=null,gridUv=null; /* the same for every square: sent to the graphics chip once */
worker.onmessage=({data:m})=>{if(m.run!==run)return;
 if(m.far){farMesh(m);return}
 pend--;const c=chunks.get(m.key);if(!c)return;
 /* A square drawn while the photo or IGN did not answer is asked for again, three times at most; it changes only for a complete one. */
 const again=()=>{c.tries=(c.tries||0)+1;c.redo=performance.now()+[2e4,6e4,18e4][Math.min(2,c.tries-1)]};if(c.g){if(m.error||m.src.miss){m.bmp?.close?.();again();return}drop(c);c.miss=false}else if(!m.error){if(m.src.miss){c.miss=true;again()}if(S.v>1)c.up=performance.now()} /* on the move, a new square comes up out of the ground instead of appearing at once */
 if(m.error){console.warn('chunk',m.key,m.error);chunks.delete(m.key);c.dead=1;fails++;retry.set(m.key,performance.now()+5e3);if(![...chunks.values()].some(k=>k.g))trouble();return}
 const V=201;
 if(!gridIx){const uv=new Float32Array(V*V*2);for(let j=0;j<V;j++)for(let i=0;i<V;i++){uv[(j*V+i)*2]=i/200;uv[(j*V+i)*2+1]=j/200}gridUv=new T.BufferAttribute(uv,2);const a=[];for(let j=0;j<200;j++)for(let i=0;i<200;i++){const k=j*V+i;a.push(k,k+V,k+1,k+1,k+V,k+V+1)}gridIx=new T.BufferAttribute(new Uint32Array(a),1)}
 const g=new T.BufferGeometry();g.setAttribute('position',new T.BufferAttribute(m.gp,3));g.setAttribute('normal',new T.BufferAttribute(m.nr,4,true));g.setAttribute('uv',gridUv);g.setAttribute('town',new T.BufferAttribute(m.tw,1,true));g.setIndex(gridIx);ball(g,m.balls[0]);for(const k of['position','normal'])g.attributes[k].onUpload(function(){this.array=new this.array.constructor(0)});
 const t=new T.Texture(m.bmp);t.flipY=false;t.colorSpace=T.SRGBColorSpace;t.generateMipmaps=true;t.minFilter=T.LinearMipmapLinearFilter;t.anisotropy=Math.min(8,R.capabilities.getMaxAnisotropy());t.needsUpdate=true;t.onUpdate=()=>{const i=t.image;if(i.close){t.onUpdate=null;setTimeout(()=>{t.image={width:i.width,height:i.height};i.close()},0)}};
 const G=new T.Group(),ground=new T.Mesh(g,groundM(t,m.src.photo)),road=new T.Mesh(geo(m.road,m.balls[1]),roadM),bg=geo(m.mesh,m.balls[2]),bl=new T.Mesh(bg,wallM);bg.setAttribute('lay',new T.BufferAttribute(new Float32Array(m.mesh.p.length/3).fill(-1),1));
 ground.receiveShadow=road.receiveShadow=bl.receiveShadow=bl.castShadow=true;road.renderOrder=1;G.add(ground,road,bl);scene.add(G);
 Object.assign(c,{lo:m.lo,g:G,tex:t,x0:m.x0,z0:m.z0,S:m.S,H:m.H,occ:m.occ,crop:m.crop,animals:m.animals,turb:m.turb,lab:m.lab,src:m.src,rp:m.rp,M:m.M,inst:m.inst,nb:m.nb,nt:m.nt,bd:m.bd,wl:m.wl,wb:m.wb,bl});wallPics.match(c,world);if(!c.up)sink();signs(c);landmarks(c,m.lm);if(c.up){for(const o of[ground,road,bl])o.visible=false;const v=f=>()=>{if(c.g===G)f()};soon.push(v(sink),v(()=>R.initTexture(t)),v(()=>{ground.visible=true}),v(()=>{road.visible=true}),v(()=>{if(LIVE)index(c)}),v(()=>{if(LIVE)fill(c)}),v(()=>dress(c)),v(()=>{bl.visible=true;origin=null}))}
 for(let i=0;i<m.ri.length;i++){rt.y[m.ri[i]]=m.ry[i];rt.rk[m.ri[i]]=m.rk[i];rt.ro[m.ri[i]]=m.ro[i]}if(!c.up){if(LIVE)index(c),fill(c);dress(c);origin=null}place();life(0);$('wait').hidden=true};
worker.onerror=e=>{console.warn(e.message);trouble()};
const retry=new Map();
// Landmarks with a model of their own (make_models.mjs), at the ground's height; each is read once and kept. A test page carries them inside itself (window.__models).
const LMK=new Map();
function landmarks(c,l){c.lm=[];for(const[id,x,y,z]of l||[]){let p=LMK.get(id);if(!p)LMK.set(id,p=new GLTFLoader().loadAsync(window.__models?.[id]||`models/${id}.glb`).then(g=>{g.scene.traverse(o=>{if(!o.isMesh)return;const a=o.material;o.material=new T.MeshLambertMaterial({map:a.map,color:a.color,vertexColors:a.vertexColors,side:a.side,transparent:a.transparent,opacity:a.opacity,alphaTest:a.alphaTest});if(a.map)a.map.anisotropy=4;o.castShadow=o.receiveShadow=true});return g.scene}));
  p.then(o=>{if(![...chunks.values()].includes(c))return;const g=new T.Group();g.position.set(x,y,z);g.add(o);g.userData.at=[x,y,z];c.lm.push(g);scene.add(g);place()}).catch(e=>{LMK.delete(id);console.warn('landmark',id,e)})}}
function drop(c){if(!c.g)return;for(const g of c.lm||[])scene.remove(g);c.lm=[];scene.remove(c.g);c.g.traverse(m=>{if(!m.geometry)return;if(m.geometry.index===gridIx){m.geometry.setIndex(null);m.geometry.deleteAttribute('uv')}m.geometry.dispose()});c.g.children[0].material.dispose();c.tex.image?.close?.();c.tex.dispose();for(const g of c.signs||[]){g.material.map.dispose();g.material.dispose()}}
const trouble=()=>{if(LIVE){L.off=true;return}$('wait').hidden=false;$('wait').textContent='The live map did not load. Check the connection, and open this file in Chrome, not in a chat preview.'};
function need(){if(!rt||!tiles)return;const s=TSZ(),want=new Map(),bx=W.ox*2**14,by=W.oy*2**14,add=(x,z,pr)=>{const k=(Math.floor(bx+x/s))+'/'+(Math.floor(by+z/s));if(!want.has(k)||want.get(k)>pr)want.set(k,pr)};
 const x=pose.x,z=pose.z,r=[420,330,240,160][lv];add(x,z,0);for(const d of(lv>2?[250]:lv>1?[250,700]:[250,700,1200]))if(rt.free)add(x+Math.sin(S.hd)*d,z-Math.cos(S.hd)*d,d);else if(S.d+d<rt.len+200)add(smp(rt.x,S.d+d),smp(rt.z,S.d+d),d);for(const[a,b]of[[1,0],[-1,0],[0,1],[0,-1],[.7,.7],[-.7,.7],[.7,-.7],[-.7,-.7]])add(x+a*r,z+b*r,900);
 const now=performance.now();for(const[k]of[...want].sort((a,b)=>a[1]-b[1])){if(pend>=1||U.uNew.value.w>0)break;if(chunks.has(k)||(retry.get(k)||0)>now)continue;const[a,b]=k.split('/').map(Number);chunks.set(k,{});pend++;worker.postMessage({key:k,x:a,y:b,hi:lv===0&&want.get(k)<300,lv,gw:OPT.walls})}
 if(pend<1)for(const[k,c]of chunks)if(c.g&&c.miss&&c.tries<4&&now>c.redo&&want.has(k)){const[a,b]=k.split('/').map(Number);pend++;c.redo=1e15;worker.postMessage({key:k,x:a,y:b,hi:lv===0&&want.get(k)<300,lv,gw:OPT.walls});break}
 for(const[k,c]of chunks)if(c.g&&!want.has(k)&&Math.max(Math.abs(c.x0+c.S/2-x),Math.abs(c.z0+c.S/2-z))>c.S*(chunks.size>5?.9:1.4)){drop(c);chunks.delete(k)}
 if(!farAt||Math.hypot(farAt[0]-x,farAt[1]-z)>1600){farAt=[x,z];worker.postMessage({far:[Math.round(x),Math.round(z)]})}}
function farMesh(m){const mo=new Date().getMonth(),snow=(here().lat<0?mo>4&&mo<10:mo<4||mo>10)?1500:2500;const V=m.n+1,p=new Float32Array(V*V*3),col=new Float32Array(V*V*3),cs=m.R*2/m.n,ix=[];for(let j=0;j<V;j++)for(let i=0;i<V;i++){const k=j*V+i;p.set([-m.R+i*cs,m.H[k]-7,-m.R+j*cs],k*3);const a=Math.sin((m.cx+i*cs)*.0043)*Math.sin((m.cz+j*cs)*.0051)>.25,h=m.H[k],g=Math.hypot(m.H[j*V+Math.min(V-1,i+1)]-m.H[j*V+Math.max(0,i-1)],m.H[Math.min(V-1,j+1)*V+i]-m.H[Math.max(0,j-1)*V+i])/(2*cs),st=(e0,e1,v)=>{const t=clamp((v-e0)/(e1-e0),0,1);return t*t*(3-2*t)};
  /* A mountain is woods on its slopes, then rock, then snow: all one olive, it looked like a green sky at the end of a street. shortcut: heights for the Alps and Pyrenees, make them follow the latitude for mountains elsewhere. */
  let q=a?[.08,.115,.04]:[.27,.27,.115];for(const[c,t]of[[[.055,.08,.035],st(.18,.4,g)],[[.25,.24,.22],Math.max(st(.75,1.1,g)*st(900,1500,h),st(1800,2200,h))],[[.8,.85,.93],st(snow,snow+500,h)*(1-.6*st(1.1,1.8,g))]])q=q.map((v,i)=>mix(v,c[i],t));col.set(q,k*3)}
 for(let j=0;j<m.n;j++)for(let i=0;i<m.n;i++){const k=j*V+i;ix.push(k,k+V,k+1,k+1,k+V,k+V+1)}const g=new T.BufferGeometry();g.setAttribute('position',new T.BufferAttribute(p,3));g.setAttribute('color',new T.BufferAttribute(col,3));g.setIndex(ix);g.computeVertexNormals();
 if(farM){scene.remove(farM);farM.geometry.dispose()}farM=new T.Mesh(g,new T.MeshLambertMaterial({vertexColors:true,polygonOffset:true,polygonOffsetFactor:3,polygonOffsetUnits:8}));farM.userData={x:m.cx,z:m.cz,h:Float32Array.from({length:V*V},(_,k)=>p[k*3+1]),cs,R:m.R,V};scene.add(farM);sink();place()}
/* The far land is coarse, a point every 200 m: on a valley's side it stood metres above the real ground and hid the street. Under every built square, and one point around it, it drops below that square's lowest ground. */
function sink(){if(!farM)return;const{x,z,h,cs,R,V}=farM.userData,P=farM.geometry.attributes.position,cs_=[...chunks.values()].filter(c=>c.g);
 for(let j=0;j<V;j++)for(let i=0;i<V;i++){const k=j*V+i,wx=x-R+i*cs,wz=z-R+j*cs;let y=h[k];for(const c of cs_)if(wx>c.x0-cs&&wz>c.z0-cs&&wx<c.x0+c.S+cs&&wz<c.z0+c.S+cs&&c.lo<y)y=c.lo;P.setY(k,y)}P.needsUpdate=true}
/* Rule: a shop, café, bank or filling station named on the map has its name over its door: a board on the nearest wall within 22 m. The name as the map writes it, or the brand's logo where Wikimedia Commons holds it as public domain (make_logos.mjs). At most 20 a square, shown within 160 m. */
const LOGO=new Map(),logoOf=n=>{const b=brandIn(LOGOS,n);if(!b)return null;if(!LOGO.has(b))LOGO.set(b,new Promise((ok,no)=>{const i=new Image();i.onload=()=>ok(i);i.onerror=no;i.src='data:image/svg+xml;base64,'+LOGOS[b].svg}));return LOGO.get(b)};
const SHOPK=/shop|bakery|restaurant|fast_food|cafe|bar|beer|fuel|bank|pharmacy|lodging|hotel|supermarket|post|butcher|clothing|grocery|hairdresser|laundry|cinema|theatre|library|ice_cream|alcohol/,SIGNC=k=>/fuel/.test(k)?'#12506b':/pharmacy/.test(k)?'#1b6e3a':/bank|post/.test(k)?'#263a6b':/restaurant|fast_food|cafe|bar|beer|bakery|ice_cream/.test(k)?'#7a2a1e':'#1f2a36';
function signs(c){c.signs=[];if(!c.wl||!c.lab||lv>1)return;const w=c.wl,used=new Set();
 const chain=l=>brandIn(LOGOS,l[3])?1:0;for(const l of c.lab.slice().sort((a,b)=>chain(b)-chain(a))){if(c.signs.length>=20)break;if(c.signs.length>=12&&chain(l))continue; /* chains first, they are the landmarks one looks for, but 8 places stay for the corner shops */if(!l[3]||!SHOPK.test(l[4]))continue;let best=-1,bd=22;
  for(let i=0;i<w.length;i+=8){if(w[i+5]<3.5||w[i+6]<2.6||used.has(i))continue;const tx=-w[i+4],tz=w[i+3],ex=l[0]-w[i+1],ez=l[2]-w[i+2],u=clamp(ex*tx+ez*tz,-w[i+5]/2,w[i+5]/2),d=Math.hypot(ex-tx*u,ez-tz*u);if(d<bd){bd=d;best=i}}
  if(best<0)continue;used.add(best);const name=l[3].length>26?l[3].slice(0,25)+'…':l[3],W=Math.min(w[best+5]*.85,Math.max(2.2,name.length*.3)),cv=document.createElement('canvas');cv.width=512;cv.height=Math.round(512*.62/W);
  const g=cv.getContext('2d');g.fillStyle=SIGNC(l[4]);g.fillRect(0,0,cv.width,cv.height);g.fillStyle='#fff';g.textAlign='center';g.textBaseline='middle';let fs=cv.height*.62;g.font=`700 ${fs}px "Roboto Condensed",Roboto,sans-serif`;const tw=g.measureText(name).width;if(tw>480){fs*=480/tw;g.font=`700 ${fs}px "Roboto Condensed",Roboto,sans-serif`}g.fillText(name,256,cv.height/2);
  const t=new T.CanvasTexture(cv);t.colorSpace=T.SRGBColorSpace;const b=new T.Mesh(new T.PlaneGeometry(W,.62),new T.MeshBasicMaterial({map:t})),nx=w[best+3],nz=w[best+4];
  b.position.set(w[best+1]+nx*.12,groundY(c,c.x0+w[best+1],c.z0+w[best+2])+Math.min(w[best+6]-.5,3),w[best+2]+nz*.12);b.rotation.y=Math.atan2(nx,nz);b.visible=false;c.g.add(b);c.signs.push(b);
  // the logo on a light board once it is read; the name stays if it cannot be. A chain's board is taller than a corner shop's
  const L=logoOf(l[3]);if(L)L.then(i=>{if(!c.signs.includes(b))return;const r=i.width/i.height||1,h=w[best+6],H=Math.min(clamp(1.7/Math.sqrt(r),.8,1.5),h*.38),V=Math.min(w[best+5]*.85,H*r+.3),k=512/Math.max(V,H);cv.width=Math.round(V*k);cv.height=Math.round(H*k);g.fillStyle='#fff';g.fillRect(0,0,cv.width,cv.height);const q=Math.min((cv.width-.24*k)/r,cv.height-.2*k);g.drawImage(i,(cv.width-q*r)/2,(cv.height-q)/2,q*r,q);t.dispose();t.needsUpdate=true;b.geometry.dispose();b.geometry=new T.PlaneGeometry(V,H);b.position.y+=Math.min(h-H/2-.35,3)-Math.min(h-.5,3)}).catch(()=>{})}}
function chunkAt(x,z){for(const c of chunks.values())if(c.g&&x>=c.x0&&z>=c.z0&&x<c.x0+c.S&&z<c.z0+c.S)return c}
function groundY(c,x,z){const cs=c.S/200,u=clamp((x-c.x0)/cs,0,199.99),v=clamp((z-c.z0)/cs,0,199.99),i=u|0,j=v|0,f=u-i,g=v-j,H=c.H,a=H[j*201+i],b=H[j*201+i+1],q=H[j*201+201+i],d=H[j*201+202+i];return f+g<1?a+(b-a)*f+(q-a)*g:d+(q-d)*(1-f)+(b-d)*(1-g)}

/* ---------- texture pack on buildings ---------- */
let pack=[],pins=new Map();
const world=t=>{const m=merc(t.lon,t.lat);return[(m[0]-W.ox)*W.K,(m[1]-W.oy)*W.K]};
function dress(c){if(!c.bd)return;if(c.dressed)return c.dressed.size;const by=k=>pack.map((t,i)=>[t,i]).filter(([t])=>t.kind===k),B=by('brick'),P=by('plaster'),F=by('roof'),A=c.bl.geometry.attributes,lay=A.lay.array,aux=A.aux.array;lay.fill(-1);let n=0;
 const own=new Map();for(const[t,i]of[...B,...P,...F]){if(t.lat==null)continue;const[x,z]=world(t);let best=-1,bs=70;for(let k=0;k<c.bd.length;k+=5){const mt=c.bd[k+2];if(mt!==1&&mt!==2)continue;const ex=c.bd[k+3]-x,ez=c.bd[k+4]-z;let s=Math.hypot(ex,ez);if(t.hd!=null&&s>3)s+=Math.abs(wrap(Math.atan2(ex,-ez)-t.hd*rad))*22;if(s<bs){bs=s;best=k}}if(best>=0)own.set(best+(t.kind==='roof'?.5:0),i)}
 for(let k=0;k<c.bd.length;k+=5){const mt=c.bd[k+2];if(mt!==1&&mt!==2)continue;const a=c.bd[k],b=c.bd[k+1],r=aux[a*4+3],set=mt===1?B:P,pick=s=>{const m=s.length+(s.length<4?1:0),j=Math.floor(r*977%1*m);return s[j]?s[j][1]:-1};
  const w=own.has(k)?own.get(k):set.length?pick(set):-1,f=own.has(k+.5)?own.get(k+.5):F.length?pick(F):-1;if(w>=0)n++;for(let i=a;i<b;i++){const m=aux[i*4+2];lay[i]=m===5?f:(m===1||m===2)?w:-1}}
 A.lay.needsUpdate=true;return n}
function changed(items,added){pack=items;const n=512,D=new Uint8Array(n*n*4*Math.max(1,items.length));items.forEach((t,i)=>{D.set(t.px,i*n*n*4);let s=0;for(let k=0;k<t.px.length;k+=404)s+=(t.px[k]+t.px[k+1]+t.px[k+2])/765;pk.uLs.value[i].set(t.w,t.h,Math.pow(s/(t.px.length/404),2.2),1)});
 const a=new T.DataArrayTexture(D,n,n,Math.max(1,items.length));a.colorSpace=T.SRGBColorSpace;a.generateMipmaps=true;a.minFilter=T.LinearMipmapLinearFilter;a.magFilter=T.LinearFilter;a.needsUpdate=true;pk.uL.value.dispose();pk.uL.value=a;pk.uField.value=items.findLastIndex?items.findLastIndex(t=>t.kind==='field'):-1;
 let c=0;for(const k of chunks.values())if(k.g)c+=dress(k)||0;if(added)return added.kind==='field'?'Saved. Fields now use it.':added.kind==='roof'?'Saved. Roofs around you now use it.':`Saved. ${c} building${c===1?'':'s'} around you now use${c===1?'s':''} your pack.`}

/* ---------- plants around the camera ---------- */
let origin=null,gAt=null;const MM=new T.Matrix4(),QQ=new T.Quaternion(),UP=new T.Vector3(0,1,0),PV=new T.Vector3(),SV=new T.Vector3();
const RISE=1600,DEEP=60,deep=c=>{if(!c.up)return 0;const k=(performance.now()-c.up)/RISE;if(k>=1||chunkAt(pose.x,pose.z)===c){c.up=0;return 0}return DEEP*(1-smooth(k))};
function place(){if(!rt)return;U.uNew.value.w=0;near0.place(W,pose.x,pose.z);for(const c of chunks.values())if(c.g){const d=deep(c);if(d)U.uNew.value.set(c.x0-pose.x,c.z0-pose.z,c.S,d);c.g.position.set(c.x0-pose.x,-pose.y-d,c.z0-pose.z);for(const g of c.lm||[]){const p=g.userData.at;g.position.set(p[0]-pose.x,p[1]-pose.y-d,p[2]-pose.z)}}if(farM)farM.position.set(farM.userData.x-pose.x,-pose.y,farM.userData.z-pose.z);
 if(!origin||Math.hypot(origin[0]-pose.x,origin[1]-pose.z)>18||Math.abs(wrap(origin[3]-S.hd-orb.a))>.5)sow();
 for(const m of[...near,...farT])m.position.set(origin[0]-pose.x,origin[2]-pose.y,origin[1]-pose.z);
 if(LV[lv].grass&&(!gAt||Math.hypot(gAt[0]-pose.x,gAt[1]-pose.z)>7))tufts();grass.visible=!!LV[lv].grass&&S.view==='close';if(gAt)grass.position.set(gAt[0]-pose.x,gAt[2]-pose.y,gAt[1]-pose.z)}
// What the season does to leaves, the firs left alone: fresh in spring, yellow to red in autumn, brown in winter. The months turn round south of the equator.
// shortcut: winter trees keep their leaves, browned (the leaves more than the trunks, through uLeaf); bare branches need their own tree shapes.
const SE=q=>{const m=(new Date().getMonth()+(here().lat<0?6:0))%12,k=m<2||m>10?3:m<5?0:m<8?1:2;return k===0?[1.05,1.14,.9]:k===1?[1,1,1]:k===2?[1.7+1.1*q,1.05-.3*q,.45]:[1.02,.7,.56]};
function sow(){{const m=(new Date().getMonth()+(here().lat<0?6:0))%12;m<2||m>10?U.uLeaf.value.set(1.3,.78,1):U.uLeaf.value.set(1,1,1)}const L=LV[lv],ox=pose.x,oz=pose.z,oy=Math.round(pose.y);const hd=S.hd+orb.a;origin=[ox,oz,oy,hd];const fx=Math.sin(hd),fz=-Math.cos(hd),nc=SPEC.map(()=>0),fc=SPEC.map(()=>0),f2=L.far**2,south=(h=>h.lat<44.3&&h.lat>30&&(h.lon>2.6||h.lat<42))(here()) /* evergreen country: most trees keep their green in winter */,NT=SPEC.map((_,t)=>t===3?L.near*.6:L.near),F1=NT.map(n=>n-20),F0=F1.map((f,t)=>f-Math.min(20,NT[t]*.2));NT.forEach((n,t)=>{fdN[t].value.set(F0[t],F1[t],1);fdF[t].value.set(F0[t],F1[t],-1);fdE[t].value=t===3?Math.min(400,L.far):L.far}); /* sown again every 18 m, so the band ends 20 m inside the near range and the far picture starts 20 m before the band */
 for(const c of chunks.values()){if(!c.g)continue;const I=c.inst,ax=c.x0-ox,az=c.z0-oz;for(let i=0;i<I.length;i+=7){const x=I[i]+ax,z=I[i+2]+az,d=x*x+z*z;if(d>f2)continue;if(d>4900&&x*fx+z*fz<-.25*Math.sqrt(d)&&S.view!=='bird')continue;const t=I[i+5];if(t===3&&d>160000)continue;
   const dd=Math.sqrt(d),isN=dd<NT[t]&&nc[t]<CAPN[t];for(const m of isN&&dd<F0[t]-20?[near[t]]:isN?[near[t],farT[t]]:[farT[t]]){const k=m===near[t]?nc[t]++:fc[t]<CAPF?fc[t]++:-1;if(k<0)continue;const r=I[i+4],s=I[i+3],a=r*6.283,A=m.instanceMatrix.array,o=k*16,cs=Math.cos(a)*s,sn=Math.sin(a)*s;
   A[o]=cs;A[o+1]=0;A[o+2]=-sn;A[o+3]=0;A[o+4]=0;A[o+5]=s*(.9+.25*(r*7%1));A[o+6]=0;A[o+7]=0;A[o+8]=sn;A[o+9]=0;A[o+10]=cs;A[o+11]=0;A[o+12]=x;A[o+13]=I[i+1]-oy;A[o+14]=z;A[o+15]=1;
   const q=r*13%1,v=.72+.42*(r*5%1);const C3=m.instanceColor.array;const pc=I[i+6];if(pc){const e=pc-1,cr=(e>>8)/100,cb=(e&255)/100;C3[k*3]=v*(.35+.72*cr+.12*q);C3[k*3+1]=v*.96;C3[k*3+2]=v*(.3+.8*cb)}else{C3[k*3]=v*(.88+.3*q);C3[k*3+1]=v;C3[k*3+2]=v*(.78+.3*(1-q))}
   if(t>3||t!==2&&south&&q<.7){C3[k*3]*=.95/U.uLeaf.value.x;C3[k*3+1]*=1/U.uLeaf.value.y}else if(t!==2){const e=SE(q);C3[k*3]*=e[0];C3[k*3+1]*=e[1];C3[k*3+2]*=e[2]}}}}
 near.forEach((m,i)=>{m.count=nc[i];m.instanceMatrix.needsUpdate=m.instanceColor.needsUpdate=true});farT.forEach((m,i)=>{m.count=fc[i];m.instanceMatrix.needsUpdate=m.instanceColor.needsUpdate=true})}
// width, height, tint: verge, cereals, maize, rapeseed, pasture, other crops
const CROP=[[.62,.62,1.35,1.3,1.2],[1.05,1.35,1.45,1.18,.8],[1.25,3.4,.85,1,.7],[1.2,1.9,1.25,1.15,.45],[.6,.5,1.3,1.35,1.1],[.65,.6,1.3,1.3,1.05]];
function tufts(){const ox=pose.x,oz=pose.z,oy=pose.y;gAt=[ox,oz,oy];let k=0;const G=1.15,R0=34;const a=Math.floor((ox-R0)/G),b=Math.floor((oz-R0)/G),n=Math.ceil(2*R0/G);let c=null;const A=grass.instanceMatrix.array;
 for(let j=0;j<n&&k<5200;j++)for(let i=0;i<n&&k<5200;i++){const u=a+i,v=b+j;let h=Math.imul(u,374761393)+Math.imul(v,668265263);h=Math.imul(h^h>>>13,1274126177);h=(h^h>>>16)>>>0;const r=h%997/997,q=(h>>>10)%991/991;const x=(u+r)*G,z=(v+q)*G,d=Math.hypot(x-ox,z-oz);if(d>R0)continue;
  if(!c||x<c.x0||z<c.z0||x>=c.x0+c.S||z>=c.z0+c.S)c=chunkAt(x,z);if(!c)continue;const ci=(x-c.x0)/2|0,cj=(z-c.z0)/2|0;if(c.occ[cj*c.M+ci])continue;const cr=c.crop?c.crop[cj*c.M+ci]:0,T3=CROP[cr],s=T3[0]*(.5+.75*q),t=r*6.3,cs=Math.cos(t)*s,sn=Math.sin(t)*s,o=k++*16;A[o]=cs;A[o+1]=0;A[o+2]=-sn;A[o+3]=0;A[o+4]=0;{const C3=grass.instanceColor.array,e=(k-1)*3,j=.85+.3*r;C3[e]=T3[2]*j;C3[e+1]=T3[3]*j;C3[e+2]=T3[4]*j}A[o+5]=s*T3[1];A[o+6]=0;A[o+7]=0;A[o+8]=sn;A[o+9]=0;A[o+10]=cs;A[o+11]=0;A[o+12]=x-ox;A[o+13]=groundY(c,x,z)-oy;A[o+14]=z-oz;A[o+15]=1}
 grass.count=k;grass.instanceMatrix.needsUpdate=grass.instanceColor.needsUpdate=true}
const smooth=t=>{t=clamp(t,0,1);return t*t*(3-2*t)};

/* ---------- animals, wind turbines, place names ---------- */
function blobs(list){const p=[],n=[],c=[],ix=[];for(const[x,y,z,a,b,d,col,k=7]of list){const g=new T.SphereGeometry(1,k+2,k),P=g.attributes.position,o=p.length/3;for(let i=0;i<P.count;i++){p.push(x+P.getX(i)*a,y+P.getY(i)*b,z+P.getZ(i)*d);const v=new T.Vector3(P.getX(i)/a,P.getY(i)/b,P.getZ(i)/d).normalize();n.push(v.x,v.y,v.z);const q=typeof col==='function'?col(x+P.getX(i)*a,y+P.getY(i)*b,z+P.getZ(i)*d):col;c.push(...q)}for(const i of g.index.array)ix.push(o+i)}const g=new T.BufferGeometry();g.setAttribute('position',new T.Float32BufferAttribute(p,3));g.setAttribute('normal',new T.Float32BufferAttribute(n,3));g.setAttribute('color',new T.Float32BufferAttribute(c,3));g.setIndex(ix);return g}
const spots=(x,y,z)=>Math.sin(x*4.1+z*3.3)+Math.sin(z*2.6-y*5.)+Math.sin(x*3.+y*2.)>.35?[.04,.035,.03]:[.78,.75,.7],dk=[.05,.045,.04],wl=[.72,.68,.58];
const COW=blobs([[0,1.02,0,.38,.42,.86,spots,12],[0,1.12,-.72,.27,.33,.36,spots,9],[0,1.0,-1.22,.15,.19,.29,spots,8],[0,.92,-1.45,.11,.11,.11,[.55,.4,.36]],[.22,1.12,-1.08,.13,.05,.06,dk],[-.22,1.12,-1.08,.13,.05,.06,dk],...[[.22,-.52],[-.22,-.52],[.22,.6],[-.22,.6]].flatMap(([x,z])=>[[x,.4,z,.085,.42,.1,[.62,.6,.56]],[x,.05,z,.09,.07,.12,dk]]),[0,.68,.42,.17,.13,.2,[.7,.5,.46]],[0,.85,.88,.03,.4,.03,dk]]);
const SHEEP=blobs([[0,.62,0,.29,.3,.5,wl,10],[0,.78,-.5,.11,.14,.2,dk],[.13,.84,-.46,.08,.03,.04,dk],[-.13,.84,-.46,.08,.03,.04,dk],...[[.14,-.28],[-.14,-.28],[.14,.3],[-.14,.3]].map(([x,z])=>[x,.2,z,.045,.24,.045,dk])]);
const herd=[COW,SHEEP].map(g=>{const m=new T.InstancedMesh(g,new T.MeshLambertMaterial({vertexColors:true}),160);m.count=0;m.frustumCulled=false;m.castShadow=true;scene.add(m);return m});
const bird=(()=>{const g=new T.BufferGeometry();g.setAttribute('position',new T.Float32BufferAttribute([0,0,-.25,0,0,.2,.62,.02,.1,0,0,-.25,-.62,.02,.1,0,0,.2],3));const m=new T.InstancedMesh(g,new T.MeshBasicMaterial({color:0x22262a,side:T.DoubleSide}),26);m.material.onBeforeCompile=s=>{s.uniforms.uT=U.uT;s.vertexShader=s.vertexShader.replace('#include <common>','#include <common>\nuniform float uT;').replace('#include <begin_vertex>','#include <begin_vertex>\ntransformed.y+=abs(position.x)*sin(uT*9.+float(gl_InstanceID)*1.7)*.75;')};m.frustumCulled=false;scene.add(m);return m})();
const mills=[];function mill(h){const g=new T.Group(),w=new T.MeshLambertMaterial({color:0xf2f4f5}),t=new T.Mesh(new T.CylinderGeometry(h*.013,h*.024,h,16),w);t.position.y=h/2;const n=new T.Mesh(new T.CapsuleGeometry(h*.02,h*.07,6,12),w);n.rotation.x=Math.PI/2;n.position.y=h;const r=new T.Group();r.position.set(0,h,-h*.065);const L=h*.5;for(let i=0;i<3;i++){const s=new T.Shape([new T.Vector2(-.012*L,0),new T.Vector2(.022*L,0),new T.Vector2(.05*L,.2*L),new T.Vector2(.008*L,L),new T.Vector2(-.006*L,L),new T.Vector2(-.018*L,.2*L)]),b=new T.Mesh(new T.ExtrudeGeometry(s,{depth:.012*L,bevelEnabled:false}),w);b.rotation.z=i*2.0944;r.add(b)}const c=new T.Mesh(new T.SphereGeometry(h*.022,12,8),w);r.add(c);g.add(t,n,r);g.userData.r=r;g.traverse(o=>o.castShadow=false);return g}
if(!CanvasRenderingContext2D.prototype.roundRect)CanvasRenderingContext2D.prototype.roundRect=function(x,y,w,h,r){r=Math.min(r,w/2,h/2);this.moveTo(x+r,y);this.arcTo(x+w,y,x+w,y+h,r);this.arcTo(x+w,y+h,x,y+h,r);this.arcTo(x,y+h,x,y,r);this.arcTo(x,y,x+w,y,r);this.closePath()};
const names=[];for(let i=0;i<9;i++){const c=document.createElement('canvas');c.width=512;c.height=96;const t=new T.CanvasTexture(c);t.colorSpace=T.SRGBColorSpace;const s=new T.Sprite(new T.SpriteMaterial({map:t,transparent:true,depthWrite:false,fog:false,toneMapped:false,sizeAttenuation:false}));s.visible=false;s.renderOrder=6;scene.add(s);names.push({s,c,t,k:''})}
const KIND={fuel:['#c2410c','F'],restaurant:['#b45309','R'],fast_food:['#b45309','R'],cafe:['#b45309','C'],bar:['#b45309','B'],bakery:['#a16207','B'],school:['#1d4ed8','S'],college:['#1d4ed8','S'],town_hall:['#1e3a8a','M'],hospital:['#be123c','H'],pharmacy:['#15803d','+'],doctors:['#be123c','+'],post:['#a16207','P'],parking:['#1d4ed8','P'],lodging:['#7e22ce','H'],shop:['#0f766e','S'],grocery:['#0f766e','S'],place_of_worship:['#57534e','†'],railway:['#334155','T'],stadium:['#15803d','S'],pitch:['#15803d','S'],park:['#15803d','P'],place:['#0b4ea2','']};
function life(now){const X=pose.x,Z=pose.z,near2=[];let nc=0,ns=0;const D=new T.Object3D();
 for(const c of chunks.values()){if(!c.g)continue;const A=c.animals;for(let i=0;i<A.length;i+=6){const x=c.x0+A[i]-X,z=c.z0+A[i+2]-Z;if(x*x+z*z>360000)continue;const sh=A[i+4]>.5,m=herd[sh?1:0],k=sh?ns:nc;if(k>=160)continue;D.position.set(x,A[i+1]-pose.y,z);D.rotation.set(0,A[i+3],0);D.scale.setScalar(.88+.24*A[i+5]);D.updateMatrix();m.setMatrixAt(k,D.matrix);sh?ns++:nc++}
  if(!c.mills){c.mills=[];for(let i=0;i<c.turb.length;i+=4){const g=mill(c.turb[i+3]);g.position.set(c.turb[i],c.turb[i+1],c.turb[i+2]);g.rotation.y=2.3;c.g.add(g);c.mills.push(g)}}
  for(const l of c.lab){const x=c.x0+l[0]-X,z=c.z0+l[2]-Z,d=Math.hypot(x,z),pl=l[4]==='place';if(d>(pl?1500:260)||d<14)continue;if(S.view!=='bird'&&x*Math.sin(S.hd)-z*Math.cos(S.hd)<d*.35)continue;near2.push([d*(pl?.12:1)+l[5]*.6,l,x,l[1]-pose.y,z,d])}}
 herd[0].count=nc;herd[1].count=ns;for(const m of herd){m.instanceMatrix.needsUpdate=true;m.userData.o=[X,pose.y,Z]}
 near2.sort((a,b)=>a[0]-b[0]);names.forEach((n,i)=>{const q=near2[i];n.s.visible=!!q;if(!q)return;const[,l,x,y,z,d]=q,pl=l[4]==='place',k=l[3]+l[4];if(n.k!==k){n.k=k;const g=n.c.getContext('2d'),[col,ch]=KIND[l[4]]||['#334155','•'];g.clearRect(0,0,512,96);g.font=(pl?'700 44px':'600 36px')+' system-ui,sans-serif';const t=l[3].length>24?l[3].slice(0,23)+'…':l[3],w=Math.min(500,g.measureText(t).width+(ch?84:44)),x0=256-w/2;g.fillStyle=pl?col:'rgba(255,255,255,.94)';g.beginPath();g.roundRect(x0,14,w,68,pl?10:34);g.fill();if(ch){g.fillStyle=col;g.beginPath();g.arc(x0+34,48,25,0,7);g.fill();g.fillStyle='#fff';g.textAlign='center';g.fillText(ch,x0+34,61)}g.fillStyle=pl?'#fff':'#16202b';g.textAlign='left';g.fillText(t,x0+(ch?68:22),62,w-(ch?82:40));n.t.needsUpdate=true}
  n.b=[X+x,pose.y+y+(pl?26:9)+Math.min(14,d*.03),Z+z];const e=innerWidth>innerHeight?.2:.3;n.s.scale.set(e,e*96/512,1)})}
function lively(now){for(const m of herd)if(m.userData.o)m.position.set(m.userData.o[0]-pose.x,m.userData.o[1]-pose.y,m.userData.o[2]-pose.z);for(const n of names)if(n.s.visible)n.s.position.set(n.b[0]-pose.x,n.b[1]-pose.y,n.b[2]-pose.z);for(const c of chunks.values())if(c.mills)for(const g of c.mills)g.userData.r.rotation.z=-now*.00115;
 const D=new T.Object3D(),t=now/1e3,cx=Math.sin(t*.05)*130,cz=Math.cos(t*.043)*130;for(let i=0;i<26;i++){D.position.set(cx+Math.sin(t*.31+i*2.4)*22+i*1.6,34+Math.sin(t*.4+i)*5+i%5*2,cz+Math.cos(t*.27+i*1.9)*22-60);D.rotation.y=-Math.atan2(Math.cos(t*.31+i*2.4)*7+6,Math.sin(t*.27+i*1.9)*6)-Math.PI/2;D.updateMatrix();bird.setMatrixAt(i,D.matrix)}bird.instanceMatrix.needsUpdate=true;bird.visible=sk==='Day'||sk==='Sunset'}

/* ---------- guidance ---------- */
function text(s){const n=s.name?` onto ${s.name}`:'',side=/left/.test(s.mod)?'left':'right';switch(s.type){case'roundabout':case'rotary':return`Take exit ${s.exit||1}${n}`;case'arrive':return'Arrive at '+rt.dest;case'fork':return`Keep ${side}${n}`;case'off ramp':return`Take the exit on the ${side}${s.name?` for ${s.name}`:''}`;case'on ramp':return`Take the slip road${n}`;case'new name':return`Continue${n}`;case'merge':return`Merge${n}`;default:return s.mod==='straight'?`Continue${n}`:s.mod==='uturn'?'Make a U-turn':`${/slight/.test(s.mod)?'Bear':'Turn'} ${side}${n}`}}
const fmt=m=>m>=9950?Math.round(m/1000)+' km':m>=950?(m/1000).toFixed(1)+' km':m>=100?Math.round(m/50)*50+' m':Math.max(10,Math.round(m/10)*10)+' m';
let last='';
function hud(){if(!rt)return;const Q=rt.steps.filter((s,i)=>i&&!/^exit /.test(s.type)&&s.type!=='new name'),i=Q.findIndex(s=>s.at>S.d+4),s=Q[i]||rt.steps[rt.steps.length-1],cur=[...rt.steps].reverse().find(x=>x.at<=S.d+1)||rt.steps[0];let sec=0;for(const x of rt.steps)if(x.end>S.d)sec+=x.du*(x.end-Math.max(x.at,S.d))/((x.end-x.at)||1);
 const key=run+'|'+s.at+s.type;if(key!==last){last=key;$('what').textContent=text(s)}
 $('dist').textContent=S.arrived?'You have arrived':fmt(s.at-S.d);$('road').textContent=cur.name||'Unnamed road';$('left').textContent=fmt(rt.len-S.d);const m=Math.max(1,Math.round(sec/60));$('mins').textContent=m>=60?`${m/60|0} h ${String(m%60).padStart(2,'0')}`:m+' min';$('eta').textContent=new Date(Date.now()+sec*1e3).toLocaleTimeString([],{hour:'2-digit',minute:'2-digit',hour12:false});$('kmh').textContent=Math.round(S.v*3.6);
 const k=rt.dest+fmt(rt.len-S.d),b=beacon.userData;if(k!==b.k){b.k=k;const g=b.c.getContext('2d');g.clearRect(0,0,512,150);g.textAlign='center';g.fillStyle='#fff';g.shadowColor='#0009';g.shadowBlur=9;g.font='700 54px system-ui,sans-serif';g.fillText(rt.dest.slice(0,18),256,62);g.font='500 44px system-ui,sans-serif';g.fillText(fmt(rt.len-S.d),256,120);b.t.needsUpdate=true}}

const TESTXY=(X,Y)=>{const m=merc(2.15206+X/(111320*Math.cos(49.44654*rad)),49.44654+Y/110574);return[(m[0]-W.ox)*W.K,(m[1]-W.oy)*W.K]},roadY=(x,z)=>{let b=0,s=1e9;for(let i=0;i<rt.n;i++){const d=(rt.x[i]-x)**2+(rt.z[i]-z)**2;if(d<s&&rt.y[i]===rt.y[i]){s=d;b=rt.y[i]}}return b};
/* ---------- drive ---------- */
let camS=null;
function target(){const cur=rt.steps.find(s=>s.end>S.d)||rt.steps[rt.steps.length-1];let v=smp(rt.rk,S.d)>=5?Math.max(cur.v,30):cur.v;for(const l of[6,16,30,50,80]){const b=Math.abs(wrap(hdAt(Math.min(rt.len,S.d+l))-hdAt(S.d+l*.35)))/rad;v=Math.min(v,Math.max(4.8,34-b*.62+l*.1))}return Math.min(v,Math.sqrt(3.4*Math.max(0,rt.len-S.d))+.3)}
/* ---------- live: the car's own GPS and route, from Dashwheel ---------- */
const L={fix:null,on:false,seen:0,late:0};
function index(c){c.ri=new Map();const p=c.rp;for(let i=0;i<p.length;i+=8){const k=(p[i]/12|0)+','+(p[i+2]/12|0);if(!c.ri.has(k))c.ri.set(k,[]);c.ri.get(k).push(i)}}
function roadAt(x,z,dx,dz,max=16){const c=chunkAt(x,z);if(!c||!c.ri)return null;const lx=x-c.x0,lz=z-c.z0,a=lx/12|0,b=lz/12|0,p=c.rp;let best=-1,bs=max;for(let u=-1;u<2;u++)for(let v=-1;v<2;v++)for(const i of c.ri.get((a+u)+','+(b+v))||[]){const dot=p[i+3]*dx+p[i+4]*dz;if(p[i+7]&&dot<.3)continue;const s=Math.hypot(p[i]-lx,p[i+2]-lz)+(1-Math.abs(dot))*26;if(s<bs){bs=s;best=i}}
 if(best<0)return null;const g=p[best+3]*dx+p[best+4]*dz<0?-1:1,tx=p[best+3]*g,tz=p[best+4]*g,ex=lx-p[best],ez=lz-p[best+2];return{y:p[best+1],tx,tz,o:p[best+5],rank:p[best+6],side:-ex*tz+ez*tx}}
function fill(c){if(!rt||rt.free)return;for(let i=0;i<rt.n;i++){const x=rt.x[i],z=rt.z[i];if(rt.y[i]===rt.y[i]||x<c.x0||z<c.z0||x>=c.x0+c.S||z>=c.z0+c.S)continue;const q=roadAt(x,z,rt.dx[i],rt.dz[i]);rt.y[i]=q?q.y:groundY(c,x,z)+.2;if(q){rt.ro[i]=q.o;rt.rk[i]=q.rank}}}
const freeRoute=()=>({free:true,n:2,st:1,len:1,x:new Float64Array(2),z:new Float64Array(2),dx:new Float32Array(2),dz:new Float32Array([-1,-1]),y:new Float32Array(2).fill(NaN),rk:new Float32Array(2),ro:new Float32Array(2),steps:[],dest:''});
const toXZ=(lon,lat)=>{const m=merc(lon,lat);return[(m[0]-W.ox)*W.K,(m[1]-W.oy)*W.K]};
let wantRoute=null,wantJam='';
// the traffic on each stretch of the route as given, spread over the route as drawn: 0 flows, 3 stands
function jams(ll,s){if(!s||s.length<ll.length-1)return null;const o=new Float32Array(rt.n),c=[0];for(let i=1;i<ll.length;i++){const a=toXZ(...ll[i-1]),b=toXZ(...ll[i]);c[i]=c[i-1]+Math.hypot(b[0]-a[0],b[1]-a[1])}const k=c[c.length-1]/rt.len;let j=0;for(let i=0;i<rt.n;i++){const d=i*rt.st*k;while(j<ll.length-2&&c[j+1]<d)j++;o[i]={m:1,h:2,s:3}[s[j]]||0}return o}
const pieces=()=>{const o=[];let a=0;for(let i=1;i<=rt.n;i++)if(i===rt.n||rt.jam[i]!==rt.jam[a]){if(rt.jam[a]){const l=[];for(let k=a;k<=Math.min(i,rt.n-1);k+=Math.max(1,(i-a)>>7))l.push(toLL(rt.x[k],rt.z[k]));if(l.length>1)o.push([rt.jam[a],l])}a=i}return o};
function useRoute(){if(!W)return;if(!wantRoute){rt=freeRoute();L.on=false;if(mode==='map')flat.route(null);return}const was=L.on?[pose.x,pose.z]:null;trace(wantRoute,{steps:[]});rt.jam=jams(wantRoute,wantJam);if(mode==='map')flat.route(lineLL(),rt.jam&&pieces());L.on=false;for(const c of chunks.values())if(c.g)fill(c)}
function project(x,z,all){let b=-1,bs=1e18;const c=Math.round(S.d/rt.st),a=all?0:Math.max(0,c-25),e=all?rt.n:Math.min(rt.n,c+90);for(let i=a;i<e;i++){const q=(rt.x[i]-x)**2+(rt.z[i]-z)**2;if(q<bs){bs=q;b=i}}if(b<0)return null;return{d:clamp(b*rt.st+(x-rt.x[b])*rt.dx[b]+(z-rt.z[b])*rt.dz[b],0,rt.len),off:Math.sqrt(bs)}}
function fixAt(lat,lon,hd,v){if(!isFinite(lat+lon)||!tiles)return;const now=performance.now();if(!W||Math.hypot(...toXZ(lon,lat))>45e3){setWorld(lon,lat);rt=freeRoute();fresh();useRoute();pose.x=pose.z=0;S.hd=(hd??0)*rad;L.fix=null}
 const[x,z]=toXZ(lon,lat),h=hd!=null&&isFinite(hd)?hd*rad:S.hd,jump=!L.fix||Math.hypot(x-pose.x,z-pose.z)>Math.max(90,v*5);L.fix={x,z,h,v:Math.max(0,v||0),t:now};if(jump){pose.x=x;pose.z=z;S.hd=h;camS=null;L.on=false}
 if(!rt.free){const p=project(x,z,!L.on),ok=p&&p.off<(L.on?38:26)&&Math.cos(hdAt(p.d)-h)>.2;if(ok&&!L.on)S.d=p.d;L.on=!!ok;if(ok)L.p={d:p.d,t:now}}need()}
function liveMove(dt){const f=L.fix;if(!f)return;const age=Math.min(2.2,(performance.now()-f.t)/1e3);S.v+=(f.v-S.v)*(1-Math.exp(-dt*2.5));if(S.v<.25)S.v=0;
 if(L.on){const tgt=L.p.d+f.v*(Math.min(2.2,(performance.now()-L.p.t)/1e3)+.35),e=tgt-S.d;S.d=clamp(S.d+Math.max(0,S.v*dt+e*(1-Math.exp(-dt*1.4))*(S.v>0||Math.abs(e)>12?1:0)),0,rt.len);[pose.x,pose.z]=lane(S.d);let y=yAt(S.d);if(y===y)pose.y=onGround(y);return}
 const fx=Math.sin(f.h),fz=-Math.cos(f.h),tx=f.x+fx*f.v*(age+.35),tz=f.z+fz*f.v*(age+.35);let k=1-Math.exp(-dt*1.5);if(S.v===0&&Math.hypot(tx-pose.x,tz-pose.z)<9)k=0;pose.x+=Math.sin(S.hd)*S.v*dt+(tx-pose.x-Math.sin(S.hd)*S.v*dt)*k;pose.z+=-Math.cos(S.hd)*S.v*dt+(tz-pose.z+Math.cos(S.hd)*S.v*dt)*k;
 const q=roadAt(pose.x,pose.z,fx,fz),c=chunkAt(pose.x,pose.z);if(q){const m=(q.o-q.side)*(1-Math.exp(-dt*2));pose.x+=-q.tz*m;pose.z+=q.tx*m;L.h=Math.atan2(q.tx,-q.tz)}else L.h=f.h;const y=q?q.y:c?groundY(c,pose.x,pose.z)+.25:pose.y;pose.y=camS?mix(pose.y,y,1-Math.exp(-dt*6)):y}
const ahead=l=>LIVE&&!L.on?(L.h??S.hd):hdAt(S.d+l);
/* In a narrow street the camera behind the car ended up inside a house and showed only its wall. It comes in to just short of the first wall between it and the car that is taller than its line of sight; it goes back out smoothly once clear. */
function clearBack(bk,up,fx,fz){const c=chunkAt(pose.x,pose.z),w=c&&c.wl;if(!w)return bk;const px=pose.x-c.x0,pz=pose.z-c.z0,dx=-fx,dz=-fz;let best=bk;
 for(let i=0;i<w.length;i+=8){const mx=w[i+1]-px,mz=w[i+2]-pz,l=w[i+5];if(Math.abs(mx)>bk+l||Math.abs(mz)>bk+l)continue;const tx=-w[i+4],tz=w[i+3],den=dx*tz-dz*tx;if(Math.abs(den)<1e-4)continue;const t=(mx*tz-mz*tx)/den,u=(mx*dz-mz*dx)/den;if(t>.3&&t<best&&Math.abs(u)<=l/2+.3&&1+(up-1)*t/bk<w[i+6]+.5)best=t}
 return best<bk?Math.max(4,best-.7):bk}
function step(dt){if(!rt)return;if(LIVE)liveMove(dt);else drive1(dt);show(dt)}
/* A route can cross ground that has no drawn road, a car park's lanes: the car stays on top of it instead of sinking in. Further under than 2.5 m is a tunnel, left alone. */
const onGround=y=>{const c=chunkAt(pose.x,pose.z);if(!c||!c.H)return y;const g=groundY(c,pose.x,pose.z)+.05;return g>y&&g-y<2.5?g:y};
function drive1(dt){const ready=chunkAt(pose.x,pose.z);
 if(S.playing&&!S.arrived&&ready){const v=target(),okAhead=!Number.isNaN(yAt(Math.min(rt.len,S.d+40)));S.acc=mix(S.acc||0,clamp(((okAhead?v:0)-S.v)*2,-6,3.2),1-Math.exp(-dt*5*S.rate));S.v=Math.max(0,S.v+S.acc*dt*S.rate);S.d=Math.min(rt.len,S.d+S.v*dt*S.rate);if(rt.len-S.d<1.5){S.arrived=true;S.playing=false;S.v=0;label()}}else if(!S.playing)S.v=S.acc=0;
 const[x,z]=lane(S.d);let y=yAt(S.d);if(Number.isNaN(y))y=pose.y;pose.x=x;pose.z=z;pose.y=onGround(y)}
/* Turns an angle towards q like a damped spring: it starts and stops turning gradually. Exact for any frame time, so a slow frame does not throw it off. */
function glide(o,k,w,q,r,dt){const e=wrap(o[k]-q),v=o[w]||0,c=v+r*e,x=Math.exp(-r*dt);o[w]=(v-r*c*dt)*x;return wrap(q+(e+c*dt)*x)}
/* A swipe turns the world round the car, up and down tilts the view. Like the flat map, it comes back behind the car by itself, 5 s after the finger left, unless the car stands still. dx and dy are parts of the screen's width. */
const orb={a:0,p:0,ta:0,tp:0,t:0,on:false};
function swipe(dx,dy){orb.ta-=dx*Math.PI*1.2;orb.tp=clamp(orb.tp+dy*1.6,-.25,1);orb.t=performance.now();orb.on=true}
function orbit(dt){if(orb.on&&S.v>.5&&performance.now()-orb.t>5e3){orb.on=false;orb.a=wrap(orb.a);orb.ta=orb.tp=0}const k=1-Math.exp(-dt*(orb.on?14:2.5));orb.a+=(orb.ta-orb.a)*k;orb.p+=(orb.tp-orb.p)*k}
function show(dt){if(document.body.dataset.v!==S.view)document.body.dataset.v=S.view; /* the miniature blur is set per view in the page's CSS */
 /* On a route the car points from its back wheels to its front wheels, both on the lane: it turns as a car does. Pointing it at the road ahead, late, made it slide sideways through bends. */
 const onR=!(LIVE&&!L.on)&&rt&&!rt.free,ra=onR&&lane(Math.max(0,S.d-1.35)),rb=onR&&lane(Math.min(rt.len,S.d+1.35)),q=onR&&Math.hypot(rb[0]-ra[0],rb[1]-ra[1])>.5?Math.atan2(rb[0]-ra[0],-(rb[1]-ra[1])):ahead(1.5),dh=wrap(q-S.hd);if(onR||!camS){S.hd=wrap(S.hd+dh*(camS?1-Math.exp(-dt*24*S.rate):1));S.hw=0}else S.hd=glide(S,'hd','hw',q,10,dt);S.steer=mix(S.steer,clamp(wrap(ahead(7)-S.hd)*1.5,-.5,.5),1-Math.exp(-dt*7.5));
 const free=LIVE&&!L.on,r2=o=>roadAt(pose.x+Math.sin(S.hd)*o,pose.z-Math.cos(S.hd)*o,Math.sin(S.hd),-Math.cos(S.hd))?.y??NaN,ya=free?r2(5):yAt(S.d+2),yb=free?r2(-5):yAt(Math.max(0,S.d-2));if(ya===ya&&yb===yb)S.pitch=mix(S.pitch,Math.atan2(ya-yb,free?10:4),.15);
 car.position.set(0,0,0);car.rotation.set(S.pitch,-S.hd,-S.steer*S.v*.004,'YXZ');car.userData.wheels.forEach((w,i)=>{w.rotation.order='YXZ';w.rotation.x-=S.v*dt*S.rate/.335;w.rotation.y=i%2===0?-S.steer:0});mine?.userData.wheels.forEach(p=>{p.rotation.z-=S.v*dt*S.rate/p.userData.r;if(p.userData.front)p.rotation.y=-S.steer});
 // camera
 const wide=innerWidth>innerHeight,V={close:[wide?8.4:9.6,3.1,wide?1.35:1.25,.045],high:[wide?19:24,wide?9:12,1.2,.3],bird:[70,120,0,.5]}[S.view],tgt=[V[0],V[1],V[2]];if(!camS)camS={a:S.hd,b:tgt.slice()};
 camS.a=glide(camS,'a','w',ahead(S.view==='close'?5:16),5.4*S.rate,dt);camS.b=camS.b.map((v,i)=>v+(tgt[i]-v)*(1-Math.exp(-dt*2.6)));orbit(dt);const fx=Math.sin(camS.a+orb.a),fz=-Math.cos(camS.a+orb.a);if(S.view!=='bird')camS.b[0]=Math.min(camS.b[0],clearBack(camS.b[0],camS.b[1],fx,fz));const[bk,up,ty]=camS.b;
 let cy=up+(S.view==='close'?-Math.sin(S.pitch)*bk*.6:0)+Math.max(0,V[0]-bk-.3)*.55; /* pulled in by a wall, the camera also rises: level with the car it showed only its roof */cy+=orb.p*bk*1.3;const cx=pose.x-fx*bk,cz=pose.z-fz*bk,cc=chunkAt(cx,cz);if(cc)cy=Math.max(cy,groundY(cc,cx,cz)-pose.y+1.1);
 cam.position.set(-fx*bk,cy,-fz*bk);const lk=S.view==='bird'?45:S.view==='high'?14:7;cam.lookAt(fx*lk,ty+(wide?-.1:-.5)+Math.sin(S.pitch)*Math.cos(orb.a)*lk*.7,fz*lk);cam.fov=wide?46:64;cam.updateProjectionMatrix();sky.position.copy(cam.position);
 rain.position.copy(cam.position);place();
 // sun follows, snapped to whole shadow texels
 const s=U.uSun.value,r=S.view==='bird'?170:S.view==='high'?80:58,tx=fx*r*.62,tz=fz*r*.62;sun.target.position.set(tx,0,tz);sun.position.set(tx+s.x*200,s.y*200,tz+s.z*200);const sc=sun.shadow.camera;if(sc.right!==r){sc.left=sc.bottom=-r;sc.right=sc.top=r;sc.updateProjectionMatrix()}
 if(head.intensity){const a=Math.sin(S.hd),b=-Math.cos(S.hd);head.position.set(a*1.9,.75,b*1.9);head.target.position.set(a*24,-.6,b*24)}
 rl.visible=!LIVE||L.on;if(rl.visible)line();if(LIVE){beacon.visible=beacon.userData.l.visible=false;return}const ex=smp(rt.x,rt.len)-pose.x,ez=smp(rt.z,rt.len)-pose.z,D=Math.hypot(ex,ez),k=Math.min(1,2600/D);const yy=(smp(rt.y,rt.len)||pose.y)-pose.y;beacon.position.set(ex*k,Math.max(yy*k,0)+cy+Math.min(D,2600)*.27,ez*k);beacon.userData.l.position.set(ex*k,beacon.position.y-452,ez*k);beacon.userData.l.scale.set(D*k/900,1,D*k/900);beacon.visible=beacon.userData.l.visible=D>25&&S.view!=='bird'}
function line(){const JJ=rl.geometry.attributes.jam.array;const P=rl.geometry.attributes.position.array,Q=rl.geometry.attributes.uv.array;let ly=0;for(let i=0;i<RN;i++){const t=i/(RN-1),a=2+t*t*640*.7+t*200,d=Math.min(rt.len,S.d+a),[x,z]=lane(d);let y=yAt(d);if(y!==y)y=ly+pose.y;ly=y-pose.y;const dx=smp(rt.dx,d),dz=smp(rt.dz,d),w=S.view==='bird'?3:.78+a*.0016,o=i*6;P[o]=x+dz*w-pose.x;P[o+1]=P[o+4]=ly+.03+a*.0004;P[o+2]=z-dx*w-pose.z;P[o+3]=x-dz*w-pose.x;P[o+5]=z+dx*w-pose.z;const u=i*4,e=S.d+a>rt.len?999:a;Q[u]=-1;Q[u+1]=e;Q[u+2]=1;Q[u+3]=e;JJ[i*2]=JJ[i*2+1]=rt.jam?rt.jam[Math.min(rt.n-1,Math.round(d/rt.st))]:0}rl.geometry.attributes.jam.needsUpdate=true;rl.geometry.attributes.position.needsUpdate=rl.geometry.attributes.uv.needsUpdate=true}
function size(){R.setPixelRatio(Math.min(devicePixelRatio||1,LV[lv].pr));R.setSize(innerWidth,innerHeight,false);cam.aspect=innerWidth/innerHeight;cam.updateProjectionMatrix()}addEventListener('resize',size);
function quality(i){lv=i;try{localStorage.setItem('dw3d2',JSON.stringify({...JSON.parse(localStorage.getItem('dw3d2')||'{}'),lv:i}))}catch{}const L=LV[i];sun.castShadow=!!L.sh&&OPT.shadows;if(L.sh&&sun.shadow.mapSize.x!==L.sh){sun.shadow.mapSize.set(L.sh,L.sh);sun.shadow.map?.dispose();sun.shadow.map=null}near[0].castShadow=near[1].castShadow=near[2].castShadow=near[3].castShadow=i===0;size();origin=null}
const MEM='dw3d2',mem=()=>{try{return JSON.parse(localStorage.getItem(MEM))||{}}catch{return{}}},keep=o=>{try{localStorage.setItem(MEM,JSON.stringify({...mem(),...o}))}catch{}};
const touch=matchMedia('(pointer:coarse)').matches,past=mem();let first=touch||LIVE?1:0,topLv=touch||LIVE?1:0;
// In the car's tile the page is closed with no word each time the tile leaves the screen: that is no crash and costs no step. There a step down is kept only when the frames were too slow.
if(past.busy&&!LIVE){first=topLv=Math.min(3,Math.max(first,(past.lv??first)+1))}else if(past.max!=null&&(touch||LIVE))first=topLv=Math.max(first,past.max);
quality(first);keep({busy:1,lv:first});if(first>1&&past.busy)keep({max:first});
addEventListener('pagehide',()=>keep({busy:0}));document.addEventListener('visibilitychange',()=>keep({busy:document.hidden?0:1}));
$('view').addEventListener('webglcontextlost',e=>{e.preventDefault();window.__stop=1;keep({busy:1,lv});$('wait').hidden=false;$('wait').textContent=lv<2?'The graphics ran out of memory. Restarting at a lower quality…':'This device ran out of graphics memory.';if(lv<2)setTimeout(()=>location.reload(),1800)});
let wAt=0,good=0;const inFrance=()=>{const h=here();return h.lat>41.2&&h.lat<51.2&&h.lon>-5.3&&h.lon<9.7};
let t0=performance.now(),fr=0,fAt=t0,hAt=0,bad=0,since=t0;
function loop(now){if(window.__stop)return;requestAnimationFrame(loop);if(LIVE&&now-t0<28)return; /* the car's unit cannot hold 60: an even 30 looks smoother than a pace that swings between 19 and 39 */const dt=Math.min(.1,(now-t0)/1e3);t0=now;U.uT.value=now/1e3;fr++;if(!$('studio').hidden)return;step(dt);soon.shift()?.();if(mode!=='map'){lively(now);R.render(scene,cam)}
 if(now-hAt>180){hAt=now;for(const c of chunks.values())for(const g of c.signs||[])g.visible=Math.hypot(c.x0+g.position.x-pose.x,c.z0+g.position.z-pose.z)<160;if(mode==='map')flat.car(here()); /* here, not on its own slower clock: this one was reset before the other ever came due, and the map's cursor never moved */if(!LIVE)hud();need();life(now);if(rt)near0.follow(W,pose.x,pose.z,S.hd,lv,lv<3&&OPT.sharp&&inFrance());if(rt&&now-wAt>900){wAt=now;wallPics.wear(chunks.values(),pose.x,pose.z)}}
 if(now-fAt>1000){const f=Math.round(fr*1e3/(now-fAt));fr=0;fAt=now;let b=0,t=0;for(const c of chunks.values()){b+=c.nb||0;t+=c.nt||0}$('fps').textContent=`${f} fps · ${LV[lv].n}${auto?' (auto)':''} · built ${BUILD_AT}` /* the build's time, to tell a stale saved page from the current one */;$('cnt').textContent=`${wallPics.shown?wallPics.shown+' real walls · ':''}${b.toLocaleString('en')} buildings · ${t.toLocaleString('en')} plants${[...chunks.values()].some(c=>c.src?.ign)?' · IGN data':' · basic data'}`;
  if(auto&&chunkAt(pose.x,pose.z)&&!document.hidden&&f<27&&!pend){if(++bad>3&&lv<3){quality(lv+1);topLv=lv;if(LIVE)keep({max:lv});bad=0;good=-1}}else bad=0;if(auto&&!LIVE&&lv===1&&good>=0&&f>=56&&(navigator.deviceMemory||4)>=6&&past.max==null&&!pend){if(++good>7){topLv=0;quality(0)}}else if(good>0)good=0}}
Object.assign(window,{__app:{W:()=>W,lv:()=>lv,go(){requestAnimationFrame(loop)},film(X,Y,h,hf){const f=cam;if(S.film==null){S.film=1;car.visible=rl.visible=beacon.visible=beacon.userData.l.visible=false;for(const n of names)n.s.visible=false;f.clearViewOffset()}const o=TESTXY(X,Y);pose.x=o[0];pose.z=o[1];const c=chunkAt(o[0],o[1]);const q=roadY(o[0],o[1]);pose.y=q;S.hd=h;place();f.position.set(0,1.3,0);f.fov=2*Math.atan(Math.tan(hf/2*rad)/f.aspect)/rad;f.up.set(0,1,0);f.lookAt(Math.sin(h)*50,1.3,-Math.cos(h)*50);f.updateProjectionMatrix();sky.position.copy(f.position);R.render(scene,f)},unfilm(){car.visible=true;S.film=null},L,Walls,wallPics,near0,flat,setMode,rematch,fromClip,life,lively,S,step,hud,need,setSky,chunks,cam,R,scene,pose,quality,line,get rt(){return rt},render(){R.render(scene,cam)},setRoute,changed,world}});

/* ---------- map or drive ---------- */
let mode='drive';const flat=flatMap($('map'),LIVE?null:async p=>{$('wait').hidden=false;$('wait').textContent='Finding a route…';const h=here();if(await drive([h.lon,h.lat],[p.lng,p.lat],'Destination'))setMode('drive');else{$('wait').textContent='No route found there. Tap another spot.';setTimeout(()=>{$('wait').hidden=true},2500)}});
const lineLL=()=>{if(!rt||rt.free)return null;const o=[];for(let i=0;i<rt.n;i+=Math.max(1,Math.floor(rt.n/1500))){o.push(toLL(rt.x[i],rt.z[i]))}o.push(toLL(rt.x[rt.n-1],rt.z[rt.n-1]));return o};
const toLL=(x,z)=>{const a=x/W.K+W.ox,b=z/W.K+W.oy;return[a*360-180,Math.atan(Math.sinh(Math.PI*(1-2*b)))/rad]};
function setMode(m){if(m===mode||!W)return;mode=m;for(const b of document.querySelectorAll('[data-m]'))b.setAttribute('aria-pressed',b.dataset.m===m);if(m==='map'){flat.route(lineLL(),rt.jam&&pieces());flat.dots(Walls.list.map(w=>[w.lon,w.lat]));flat.show(here(),{dark:SKIES[sk].n>.5,live:LIVE,fit:!S.v});$('view').style.visibility='hidden'}else{flat.hide();$('view').style.visibility='';origin=null}document.body.classList.toggle('flat',m==='map')}
document.querySelectorAll('[data-m]').forEach(b=>b.onclick=()=>setMode(b.dataset.m));
/* ---------- controls ---------- */
const label=()=>{$('play').textContent=S.arrived?'Restart':S.playing?'Pause':'Drive'};
{const v=$('view');let at=null,far=0;v.onpointerdown=e=>{if(!e.isPrimary)return;at=[e.clientX,e.clientY];far=0;v.setPointerCapture(e.pointerId)};v.onpointermove=e=>{if(!at||!e.isPrimary)return;far+=Math.hypot(e.clientX-at[0],e.clientY-at[1]);if(far>8)swipe((e.clientX-at[0])/innerWidth,(e.clientY-at[1])/innerWidth);at=[e.clientX,e.clientY]};/* a tap changes the view, as in the car's tile */v.onpointerup=()=>{if(at&&far<=8)nextView();at=null};v.onpointercancel=()=>{at=null}}
$('play').onclick=()=>{if(S.arrived){S.arrived=false;S.d=0;S.playing=true;camS=null}else S.playing=!S.playing;label()};
$('rate').onclick=()=>{S.rate=S.rate===1?3:1;$('rate').textContent=S.rate+'×'};
const nextView=()=>{const o=['close','high','bird'];S.view=o[(o.indexOf(S.view)+1)%3];origin=null};
/** What Gemini saw along the streets (the car's props.json, each [kind, lat, lon, heading, length, colour]), given to the worker in this world's metres. */
let seenRaw=[];const sendSeen=()=>{if(W)worker.postMessage({seen:seenRaw.map(([k,lat,lon,t,l,c])=>[k,...toXZ(lon,lat),t,l,c])})};
// shortcut: squares already built do not take what comes later, only those built after; build them again if a street just described must show at once.
async function pullProps(){try{seenRaw=await(await fetch('props.json',{cache:'no-store'})).json();sendSeen()}catch(e){console.warn('props',e)}}
async function pullLooks(){try{Walls.setSpots(await(await fetch('looks.json',{cache:'no-store'})).json());rematch()}catch(e){console.warn('looks',e)}}
async function pullWalls(){try{const j=await(await fetch('walls/index.json',{cache:'no-store'})).json(),have=new Set(Walls.list.map(w=>w.id+w.q)),seen=new Set(j.map(w=>w.id+w.q));let ch=false;for(let i=Walls.list.length-1;i>=0;i--)if(!seen.has(Walls.list[i].id+Walls.list[i].q)){Walls.list.splice(i,1);ch=true}for(const w of j)if(!have.has(w.id+w.q)){Walls.list.push({...w,src:`walls/${w.tex||w.id}.jpg?q=${w.q}`});ch=true}if(ch)rematch()}catch(e){console.warn('walls',e)}}
const rematch=()=>{for(const c of chunks.values())if(c.g){wallPics.match(c,world);c.lent=0}wAt=0};
// The driver's own car (car.glb: nose to +x, y up, wheels on the ground) in place of the drawn one; the drawn one stays when there is none.
// Its parts are named as tools/mycar/bake_car.py asks: Wheel_fl/fr/rl/rr turn and steer, Lamp_head_* and Lamp_tail_* light.
function pullCar(){const drawn=()=>{if(mine){car.remove(mine);mine=null;for(const c of car.children)c.visible=true}};if(!OPT.car)return drawn();new GLTFLoader().load('car.glb?'+Date.now(),g=>{if(!OPT.car)return;if(mine)car.remove(mine);mine=g.scene;const wheels=[],lamps=[],W=[];mine.updateMatrixWorld(true);
  mine.traverse(m=>{if(m.name.startsWith('Wheel_'))W.push(m);const lamp=m.name.startsWith('Lamp_head')?[.7,.62,.45]:m.name.startsWith('Lamp_tail')?[.75,.05,.03]:null;
    if(lamp)m.traverse(q=>{if(q.isMesh){q.material=q.material.clone();q.material.emissive.setRGB(...lamp);lamps.push(q.material)}});
    if(m.isMesh){m.castShadow=true;m.material.envMap=env;m.material.envMapIntensity=.5}});
  // A wheel turns about its own middle, wherever the model put its origin.
  for(const w of W){const bx=new T.Box3().setFromObject(w),p=new T.Group();bx.getCenter(p.position);p.userData={r:Math.max(.15,(bx.max.y-bx.min.y)/2),front:/^Wheel_f/.test(w.name)};mine.add(p);p.attach(w);wheels.push(p)}
  mine.userData={wheels,lamps};mine.rotation.y=Math.PI/2;for(const c of car.children)c.visible=false;car.add(mine);glow()},null,drawn)}
// q: the quality, 0 the best to 3, or -1 for the page to choose; the rest as OPT. Squares already built keep their walls until they are built again.
function setOptions(o){setStyle(o.style);const car=OPT.car;Object.assign(OPT,{walls:!!o.walls,sharp:!!o.sharp,shadows:!!o.shadows,car:!!o.car});U.uSharp.value=OPT.sharp?1:0;U.uPhoto.value=o.ground===1?1:0;if(o.q>=0&&o.q<LV.length){auto=false;quality(o.q)}else{auto=true;quality(lv)}if(car!==OPT.car)pullCar()}
if(LIVE){document.body.classList.add('live');window.dashwheel={car:pullCar,
 options:setOptions,fix:fixAt,route(g,s){wantJam=s||'';wantRoute=g?decode(g,1e6):null;if(wantRoute&&wantRoute.length<2)wantRoute=null;useRoute();if(L.fix&&W){const f=L.fix,p=rt.free?null:project(f.x,f.z,true);if(p&&p.off<26){S.d=p.d;L.on=true;L.p={d:p.d,t:f.t}}}},look(n){if(sk!==n&&SKIES[n])setSky(n)},view(n){S.view=n;origin=null},swipe,mode:setMode,walls:pullWalls,looks:pullLooks,props:pullProps,state:()=>[...chunks.values()].some(c=>c.g)?'ready':L.off?'offline':'loading'}}
$('sky').onclick=()=>{const o=Object.keys(SKIES);setSky(o[(o.indexOf(sk)+1)%o.length])};
{const o={q:-1,style:0,ground:0,walls:true,sharp:true,shadows:true},put=()=>{for(const[id,k]of[['oq','q'],['os','style'],['og','ground']])for(const b of $(id).children)b.setAttribute('aria-pressed',+b.dataset.v===o[k])},open=v=>{$('panel').hidden=!v;$('more').setAttribute('aria-expanded',v)};
for(const[id,k]of[['oq','q'],['os','style'],['og','ground']])$(id).onclick=e=>{const v=e.target.dataset.v;if(v==null)return;o[k]=+v;put();setOptions({...o,car:OPT.car})};
for(const k of['walls','sharp','shadows'])$('o'+k).onchange=e=>{o[k]=e.target.checked;setOptions({...o,car:OPT.car})};
put();$('more').onclick=()=>open($('panel').hidden);$('done').onclick=()=>open(false)}
$('go').onclick=()=>{$('dest').hidden=false;$('dmsg').textContent=''};$('dclose').onclick=()=>$('dest').hidden=true;
const here=()=>{const x=pose.x/W.K+W.ox,y=pose.z/W.K+W.oy;return{lon:x*360-180,lat:Math.atan(Math.sinh(Math.PI*(1-2*y)))/rad,hd:((S.hd/rad)%360+360)%360}};
async function drive(a,b,name,hd){$('dmsg').textContent='Finding a route…';try{const u=`${OSRM}${a.map(v=>v.toFixed(5))};${b.map(v=>v.toFixed(5))}?overview=full&geometries=polyline6&steps=true${hd!=null?`&bearings=${Math.round(hd)%360},45;`:''}`,j=await(await fetch(u)).json(),r=j.routes?.[0];if(!r||r.distance<40)throw 0;
  setRoute({p:1e6,geometry:r.geometry,distance:r.distance,duration:r.duration,dest:name,steps:r.legs[0].steps.map(s=>[s.maneuver.type,s.maneuver.modifier||'',s.maneuver.exit||0,s.name,s.ref||'',s.distance,s.duration])});$('dest').hidden=true;return true}catch(e){console.warn(e);$('dmsg').textContent='No route found. Try another place.';return false}}
const TRIPS=[['A16 at Nivillers → Amiens',[2.15206,49.44654],[2.2958,49.8942],'Amiens',10],['Villers-sur-Bonnières → Beauvais',[1.97403,49.53724],[2.0815,49.4322],'Beauvais',null],['Beauvais airport → cathedral',null]];
TRIPS.forEach(t=>{const b=document.createElement('button');b.textContent=t[0];b.onclick=()=>t[1]?drive(t[1],t[2],t[3],t[4]):(setRoute({...demo,dest:'Cathedral'}),$('dest').hidden=true);$('trips').append(b)});
$('find').onsubmit=async e=>{e.preventDefault();const q=$('where').value.trim();if(q.length<3)return;$('dmsg').textContent='Searching…';$('hits').textContent='';try{const h=here(),j=await(await fetch(`${GEO}?q=${encodeURIComponent(q)}&limit=5&lat=${h.lat.toFixed(3)}&lon=${h.lon.toFixed(3)}`)).json();if(!j.features?.length)throw 0;$('dmsg').textContent='';for(const f of j.features){const b=document.createElement('button');b.textContent=f.properties.label+(f.properties.postcode?` (${f.properties.postcode})`:'');b.onclick=()=>{const h=here();drive([h.lon,h.lat],f.geometry.coordinates,f.properties.city||f.properties.label)};$('hits').append(b)}}catch{$('dmsg').textContent='Nothing found in France for that. Check the spelling or the connection.'}};
document.addEventListener('visibilitychange',()=>{t0=fAt=performance.now();fr=0});
if(!LIVE)Walls.open().then(rematch);if(!LIVE)Pack.init({clip:async(f,say)=>{const r=await fromClip(f,say);if(r.error)return r.error;rematch();const n=(k,w)=>k?`${k} ${w}`:'';return[n(r.added,'new walls added'),n(r.better,'replaced by a better view'),n(r.had,'you already had'),n(r.poor,'too blurred or hidden')].filter(Boolean).join(', ')+`. Only ${r.frames} frames of the video were read.`},changed,car:()=>here(),visit:t=>drive([t.lon,t.lat],[2.0815,49.4322],'Beauvais')});
fetch(TILEJSON).then(r=>r.json()).then(async j=>{tiles=j.tiles[0];if(LIVE)return;if(TEST){setRoute({...demo,dest:'Cathedral'});return}const t=TRIPS[0];if(!await drive(t[1],t[2],t[3],t[4]))setRoute({...demo,dest:'Cathedral'})}).catch(()=>{trouble();if(LIVE)setTimeout(()=>location.reload(),20e3)});
requestAnimationFrame(loop);
booted=true;if(LIVE){setTimeout(pullWalls,1500);setTimeout(pullLooks,1500);pullProps();pullCar()}
