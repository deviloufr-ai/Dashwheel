// Self-check of walls.js look(): node look.selftest.mjs [all.rgba index.json out.json]
import assert from 'node:assert';import fs from 'node:fs';import{look}from './src/walls.js';
const N=256,fill=f=>{const p=new Uint8Array(N*N*4);for(let y=0;y<N;y++)for(let x=0;x<N;x++)p.set(f(x,y),(y*N+x)*4);return p};
const brick=look(fill((x,y)=>y<60?[225,228,235,255]:x>170&&y>150?[240,240,236,255]:[150+(x*7+y*3)%9,82,62,255]),N); // sky above, a white van at the foot
assert(brick&&brick.brick&&brick.rgb[0]>brick.rgb[1]*1.7&&brick.rgb[0]<215,'a brick wall behind a van is brick, in its own colour');
const cream=look(fill((x,y)=>[232,216,170,255]),N);assert(cream&&!cream.brick,'a cream wall is not brick');
assert.equal(look(fill((x,y)=>[60+x%40,120+y%60,50,255]),N),null,'a hedge says nothing');
console.log('look: ok');
if(process.argv[2]){const b=fs.readFileSync(process.argv[2]),I=JSON.parse(fs.readFileSync(process.argv[3]));fs.writeFileSync(process.argv[4],JSON.stringify(I.map((x,i)=>({...x,look:look(b.subarray(i*N*N*4,(i+1)*N*N*4),N)}))))}
