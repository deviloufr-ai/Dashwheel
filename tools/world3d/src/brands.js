// Which brand a shop's name on the map stands for. A name that is also a plain word ("Action", "Orange", "Paul") must be the whole name: "Chez Paul" is not the bakery.
const plain=s=>s.normalize('NFD').replace(/[\u0300-\u036f]/g,'').toLowerCase().replace(/[’'`.]/g,'').replace(/[^a-z0-9&]+/g,' ').trim();
export function brandIn(logos,name){const n=plain(name||'');for(const k in logos)for(const w of logos[k].names){const p=plain(w);if(n===p||!logos[k].word&&n.startsWith(p+' '))return k}return null}
