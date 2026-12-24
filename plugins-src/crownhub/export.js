// LANE_END=-1608 node export.js  ->  plugin/res/hall.bin (gzip) + gates.yml lines
const fs = require("fs"), zlib = require("zlib");
const K = require("./gen.js"); const { B, AIR, G, idx, dims: d, GATES, LE } = K;
const pal = ["minecraft:air"], at = new Map(), cells = [];
for (let y = d.Y0; y <= d.Y1; y++) for (let x = d.X0; x <= d.X1; x++) for (let z = d.Z0; z <= d.Z1; z++) {
 const b = G[idx(x, y, z)]; if (!b) continue; let p = 0;
 if (b !== AIR) { const s = "minecraft:" + B[b][1]; if (s.startsWith("minecraft:nether_portal")) p = 0; else { if (!at.has(s)) { at.set(s, pal.length); pal.push(s); } p = at.get(s); } }
 cells.push(x, y, z, p);
}
const out = []; const i16 = v => { const b = Buffer.alloc(2); b.writeInt16BE(v); out.push(b); };
i16(pal.length); for (const s of pal) { i16(Buffer.byteLength(s)); out.push(Buffer.from(s)); }
const n = Buffer.alloc(4); n.writeInt32BE(cells.length / 4); out.push(n);
const c = Buffer.alloc(cells.length * 2); cells.forEach((v, i) => c.writeInt16BE(v, i * 2)); out.push(c);
fs.mkdirSync("plugin/res", { recursive: true }); fs.writeFileSync("plugin/res/hall.bin", zlib.gzipSync(Buffer.concat(out)));
fs.writeFileSync("plugin/res/gates.yml", "lane-end: " + LE + "\ngates:\n" + GATES.map(g => `  ${g.key}: {name: "${g.name}", box: [${g.box}], axis: ${g.axis}, label: [${g.label}]}`).join("\n") + "\n");
console.log("cells", cells.length / 4, "palette", pal.length, d);
