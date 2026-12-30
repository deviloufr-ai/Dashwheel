// Landmarks in 3D for the World in 3D: open models tied to OpenStreetMap (its 3dmr tag, https://3dmr.eu), made light enough for a head unit.
// node make_models.mjs <folder of raw .glb, named by their 3dmr number> <3dmr info as json: [{id,name,info:{lat,lon,license}}]>
// Needs @gltf-transform/core, /extensions, /functions, meshoptimizer and sharp: set GLTF to the folder whose node_modules has them.
// Out: models/<id>.glb beside the app's page, and src/models.json: place, name, and the ground each covers (cell size, columns, rows, corner, bits).
import{createRequire}from'node:module';import fs from'node:fs';import{pathToFileURL}from'node:url';
const req=createRequire(process.env.GLTF+'/'),load=n=>import(pathToFileURL(req.resolve(n)));
const{NodeIO}=await load('@gltf-transform/core'),{ALL_EXTENSIONS}=await load('@gltf-transform/extensions'),F=await load('@gltf-transform/functions'),{MeshoptSimplifier}=await load('meshoptimizer'),sharp=(await load('sharp')).default;
const[raw,info]=process.argv.slice(2),out=new URL('../../app/src/main/assets/world3d/models/',import.meta.url);fs.mkdirSync(out,{recursive:true});
const io=new NodeIO().registerExtensions(ALL_EXTENSIONS),MAX=14000,todo=JSON.parse(fs.readFileSync(info)),src=new URL('src/models.json',import.meta.url),list=JSON.parse(fs.readFileSync(src)).filter(m=>!todo.some(t=>t.id===m.id));let sum=0; // the others stay as they are
for(const m of todo){const f=`${raw}/${m.id}.glb`;
  if(!fs.existsSync(f)||m.info.license!==0)continue; // public domain only (3dmr's licence 0, CC0)
  const d=await io.read(f);
  // colour only: the head unit's lights are simple, the bumps and shine would double the weight
  for(const a of d.getRoot().listMaterials())a.setNormalTexture(null).setMetallicRoughnessTexture(null).setOcclusionTexture(null).setMetallicFactor(0).setRoughnessFactor(1);
  await d.transform(F.dedup(),F.flatten(),F.join({keepNamed:false}),F.weld());
  const tris=()=>d.getRoot().listMeshes().flatMap(x=>x.listPrimitives()).reduce((t,p)=>t+(p.getIndices()||p.getAttribute('POSITION')).getCount()/3,0),n0=tris();
  if(n0>MAX)await d.transform(F.simplify({simplifier:MeshoptSimplifier,ratio:MAX/n0,error:.004}));
  await d.transform(F.textureCompress({encoder:sharp,targetFormat:'webp',resize:[512,512],quality:72}),F.prune());
  // the ground covered by what stands over 2 m: x east, y up, z south, in metres about the origin
  const T=[];for(const node of d.getRoot().listNodes()){const mesh=node.getMesh();if(!mesh)continue;const w=node.getWorldMatrix();for(const p of mesh.listPrimitives()){const a=p.getAttribute('POSITION'),ix=p.getIndices(),v=[],N=(ix||a).getCount();for(let i=0;i<N;i++){const q=a.getElement(ix?ix.getScalar(i):i,[]);v.push([0,1,2].map(k=>w[k]*q[0]+w[4+k]*q[1]+w[8+k]*q[2]+w[12+k]))}for(let i=0;i<N;i+=3)T.push([v[i],v[i+1],v[i+2]])}}
  const all=T.flat(),lo=k=>all.reduce((t,p)=>Math.min(t,p[k]),1e9),hi=k=>all.reduce((t,p)=>Math.max(t,p[k]),-1e9),x0=Math.floor(lo(0)),z0=Math.floor(lo(2)),c=2,nx=Math.ceil((hi(0)-x0)/c)+1,nz=Math.ceil((hi(2)-z0)/c)+1,B=Buffer.alloc(Math.ceil(nx*nz/8)),set=(i,j)=>{if(i>=0&&j>=0&&i<nx&&j<nz){const k=j*nx+i;B[k>>3]|=1<<(k&7)}};
  for(const[p,q,r]of T){if(Math.max(p[1],q[1],r[1])<2)continue;const L=Math.max(Math.hypot(q[0]-p[0],q[2]-p[2]),Math.hypot(r[0]-p[0],r[2]-p[2]),Math.hypot(r[0]-q[0],r[2]-q[2])),n=Math.max(1,Math.ceil(L/1.2));for(let i=0;i<=n;i++)for(let j=0;j<=n-i;j++){const u=i/n,v=j/n;set(Math.floor((p[0]+(q[0]-p[0])*u+(r[0]-p[0])*v-x0)/c),Math.floor((p[2]+(q[2]-p[2])*u+(r[2]-p[2])*v-z0)/c))}}
  await d.transform(F.quantize());const b=Buffer.from(await io.writeBinary(d));fs.writeFileSync(new URL(m.id+'.glb',out),b);sum+=b.length;
  list.push({id:m.id,name:m.name||m.info.title,lat:m.info.lat,lon:m.info.lon,c,nx,nz,x0,z0,b:B.toString('base64')});
  console.log(m.id,list.at(-1).name,`${fs.statSync(f).size>>10} -> ${b.length>>10} KB, ${n0|0} -> ${tris()|0} triangles, ${hi(0)-lo(0)|0} x ${hi(2)-lo(2)|0} m, ${lo(1)|0} to ${hi(1)|0} m`)}
fs.writeFileSync(src,'[\n'+list.sort((a,b)=>a.id-b.id).map(m=>JSON.stringify(m)).join(',\n')+'\n]\n');console.log(list.length,'models',(sum/1e6).toFixed(1)+' MB')
