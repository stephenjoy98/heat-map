// Packs Eurostat's worldwide shipping lane network (searoute "marnet_plus_20km", EUPL-1.2) for the app:
//   npm pack searoute-ts@2.3.3 && tar xzf searoute-ts-*.tgz
//   node tools/make_sea_lanes.js package/dist/data/marnet-20km.cjs app/src/main/assets/sea_lanes.bin
// Changed from the original: only points and links are kept, and the Arctic passages (northwest, northeast) are left out.
// Format, big-endian ints: node count, edge count, then lat, lon (x 10,000) per node, then two node numbers per edge.
const fs = require('fs');
let net = require(require('path').resolve(process.argv[2]));
net = net.default || net;
if (typeof net === 'string') net = JSON.parse(net);
const ids = new Map(), nodes = [], edges = [];
const nodeOf = ([lon, lat]) => {
  const p = [Math.round(lat * 1e4), Math.round(lon * 1e4)], key = p.join();
  if (!ids.has(key)) { ids.set(key, nodes.length); nodes.push(p); }
  return ids.get(key);
};
for (const f of net.features) {
  if (['northwest', 'northeast'].includes((f.properties || {}).pass)) continue;
  f.geometry.coordinates.map(nodeOf).forEach((n, i, all) => { if (i && all[i - 1] !== n) edges.push([all[i - 1], n]); });
}
const ints = [nodes.length, edges.length, ...nodes.flat(), ...edges.flat()];
const out = Buffer.alloc(ints.length * 4);
ints.forEach((v, i) => out.writeInt32BE(v, i * 4));
fs.writeFileSync(process.argv[3], out);
console.log(`${nodes.length} nodes, ${edges.length} edges, ${out.length} bytes`);
