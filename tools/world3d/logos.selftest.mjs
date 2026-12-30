// Self-check of the shop logos: node logos.selftest.mjs
import assert from'node:assert';import fs from'node:fs';import{brandIn}from'./src/brands.js';
const L=JSON.parse(fs.readFileSync(new URL('src/logos.json',import.meta.url)));
for(const[n,k]of[["McDonald's",'mcdonalds'],['McDonald’s Annecy','mcdonalds'],['Intermarché Super','intermarche'],['LIDL','lidl'],['Orange','orange'],['Orange Bleue',null],['Le Subway Bar',null],['Boulanger',L.boulanger?'boulanger':null],['Boulanger Martin',null],['Lidlou',null],['Chez Zara',null],['La Poste','poste'],['Crédit Agricole Centre France','ca'],['',null],[undefined,null]])assert.equal(brandIn(L,n),k,n);
for(const k in L){const s=Buffer.from(L[k].svg,'base64').toString();assert(L[k].file&&/<svg/.test(s)&&!/<script|<foreignObject|href="http/i.test(s),k)}
console.log('logos ok',Object.keys(L).length);
