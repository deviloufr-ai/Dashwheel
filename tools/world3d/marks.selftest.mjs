// Self-check of marks.js on made-up ground: node marks.selftest.mjs
import assert from'node:assert';import{zebras,bays}from'./src/marks.js';
const road=[0,20,40,60].map(d=>({x:0,z:d,tx:0,tz:1,d})),noise=(x,z)=>(Math.abs(Math.sin(Math.floor(x*5)*12.9898+Math.floor(z*5)*78.233)*43758.5453)%1)*8,tar=(x,z)=>100+noise(x,z);
const zebra=(x,z)=>z>28&&z<31&&((x%1)+1)%1<.5?215:tar(x,z),Z=zebras(road,3,zebra,.8);
assert(Z.length===1&&Math.abs(Z[0].z-29.5)<1,'one zebra, where it lies');
assert.equal(zebras(road,3,(x,z)=>zebra(x,z)*.3,.8).length,1,'in the shade too');
assert.equal(zebras(road,3,tar,.5).length,0,'bare tarmac has none');
assert.equal(zebras(road,3,(x,z)=>((x%1)+1)%1<.5?215:tar(x,z),.8).length,0,'stripes that never stop are paving');
assert.equal(zebras(road,3,()=>-1,.5).length,0,'no photo, nothing');
const inside=(x,z,[r])=>x>r[0][0]&&x<r[2][0]&&z>r[0][1]&&z<r[2][1],R=[[0,0],[40,0],[40,16],[0,16],[0,0]];
// two rows of bays, 2.5 m wide and 5 m deep, on either side of an aisle; a white car, its windows dark, in every other bay of the first
const lot=(x,z)=>{const row=z<5||z>11;if(!row)return tar(x,z);const f=((x%2.5)+2.5)%2.5;return f<.25?220:z<5&&z>.4&&z<4.6&&Math.floor(x/2.5)%2===0&&f>.5&&f<2.2?(z>1.4&&z<2.2||z>3.6&&z<4.2?40:235):tar(x,z)};
const B=bays(R,lot,inside);assert(B.length>24&&B.length<=34,'some 32 bays: '+B.length);assert(B.every(b=>Math.abs(b.uz)>.99),'cars stand square to the aisle');assert(B.every(b=>b.z<5.6||b.z>10.4),'none in the aisle');
// two rows back to back, cars left at random off their middle: the lines run on from one row into the other, and the rows touch
const twin=(x,z)=>{if(z<5||z>15)return tar(x,z);const n=Math.floor(x/2.5),f=x-n*2.5,k=z<10?1:2,o=.45+(n*7*k%4)*.12;return f<.2?215:(n*k+k)%3&&f>o&&f<o+1.7&&(z-5)%5>.5&&(z-5)%5<4.6?(z%5>1.5&&z%5<2.2?45:[235,60,150][n%3]):tar(x,z)},R2=[[0,0],[40,0],[40,20],[0,20],[0,0]],U=bays(R2,twin,inside),up=U.filter(b=>b.z<10),lo=U.filter(b=>b.z>10);
assert(up.length>9&&lo.length>9,'both rows: '+up.length+' '+lo.length);for(const b of up){const c=lo.reduce((m,q)=>Math.abs(q.x-b.x)<Math.abs(m.x-b.x)?q:m);if(Math.abs(c.x-b.x)<1.2)assert(Math.abs(c.x-b.x)<.01&&Math.abs(c.z-b.z-5)<.01,'the two rows line up')}
assert.equal(bays(R,tar,inside).length,0,'a bare yard is no car park');assert.equal(bays([[0,0],[9,0],[9,9],[0,9],[0,0]],lot,inside).length,0,'the symbol of an underground one');
console.log('marks: ok');
