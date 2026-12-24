// ---- Nether hub: compact hall. North = -z. Floor top is y=0. ----
const LE = +process.env.LANE_END || -108;   // north end of the ice lane
const X0 = -24, X1 = 24, Y0 = -3, Y1 = 26, Z0 = LE - 24, Z1 = 56, NX = X1 - X0 + 1, NY = Y1 - Y0 + 1, NZ = Z1 - Z0 + 1;
const G = new Uint16Array(NX * NY * NZ), idx = (x, y, z) => ((x - X0) * NY + (y - Y0)) * NZ + (z - Z0);
const inb = (x, y, z) => x >= X0 && x <= X1 && y >= Y0 && y <= Y1 && z >= Z0 && z <= Z1;
const set = (x, y, z, b) => { if (inb(x, y, z)) G[idx(x, y, z)] = b; }, get = (x, y, z) => inb(x, y, z) ? G[idx(x, y, z)] : 0;
const fill = (x0, y0, z0, x1, y1, z1, b) => { for (let x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) for (let y = Math.min(y0, y1); y <= Math.max(y0, y1); y++) for (let z = Math.min(z0, z1); z <= Math.max(z0, z1); z++) set(x, y, z, typeof b === "function" ? b(x, y, z) : b); };
const PBB = def("Polished blackstone bricks", "polished_blackstone_bricks", "#3a353f", "bricks"), PB = def("Polished blackstone", "polished_blackstone", "#343039", "smooth"),
 CPBB = def("Cracked blackstone bricks", "cracked_polished_blackstone_bricks", "#322d36", "cobble"), CHB = def("Chiseled blackstone", "chiseled_polished_blackstone", "#3d3742", "chiseled"),
 GILD = def("Gilded blackstone", "gilded_blackstone", "#6b5426", "cobble"), BAS = def("Polished basalt", "polished_basalt", "#55555c", "log"),
 NBR = def("Nether bricks", "nether_bricks", "#3a1c22", "bricks"), RNB = def("Red nether bricks", "red_nether_bricks", "#54151a", "bricks"),
 NRACK = def("Netherrack", "netherrack", "#6e2b2b", "noise"), SHROOM = def("Shroomlight", "shroomlight", "#ffb660", "lit", "e"),
 OBSI = def("Obsidian", "obsidian", "#1b1427", "smooth"), CRY = def("Crying obsidian", "crying_obsidian", "#3b1670", "lit"),
 PORTZ = def("Portal", "nether_portal[axis=z]", "#a14df0", "lit", "et", "paneZ"), PORTX = def("Portal", "nether_portal[axis=x]", "#a14df0", "lit", "et", "paneX"),
 BICE = def("Blue ice", "blue_ice", "#74a8ee", "smooth"), PICE = def("Packed ice", "packed_ice", "#8db6f2", "noise"),
 ENDER = def("Ender chest", "ender_chest", "#1f4a48", "chiseled"), BELL = def("Bell", "bell[attachment=floor]", "#e0b23a", "metal", "t", "post"),
 MAPW = def("Green terracotta", "green_terracotta", "#4c532a", "noise"), MAPS = def("Blue terracotta", "blue_terracotta", "#35508a", "noise"),
 BOAT = def("Spruce slab (moored boat)", "spruce_slab[type=bottom]", "#8a6238", "planks", "t", "slabB"),
 CHAIN = def("Chain", "iron_chain[axis=y]", "#3a3f4c", "metal", "t", "chain");
const ST_B = stairSet("Blackstone brick", "polished_blackstone_brick", "#3a353f", "bricks"), SL_B = slabSet("Blackstone brick", "polished_blackstone_brick", "#3a353f", "bricks");
const LABELS = [], GATES = [], AIRBOX = [];
const hash = (x, y, z) => { const h = Math.sin(x * 91.7 + y * 37.3 + z * 53.1) * 4375.85; return h - Math.floor(h); };
const wallB = (x, y, z) => hash(x, y, z) < .12 ? CPBB : PBB;

// capital: [name, banner wool, frame, accent, lit in preview]
const C = {
 hollow: ["Hollowmere", "lime", OPL, HAY, 1], eld: ["Eldwood", "light_blue", QP, QB, 1], dun: ["Dunmarrow", "orange", DSB, DTILE, 1],
 aur: ["Aurelwood", "yellow", BLEAF, GOLD, 0], watch: ["Watchhill", "white", SB, MSB, 0], high: ["Highmead", "orange", SPL, HAY, 0],
 deep: ["Deepwall", "blue", SB, COB, 0], iron: ["Ironspire", "white", DTILE, IRON, 0], veil: ["Veilfall", "lime", MSB, MOSS, 0],
 val: ["Valcrest", "white", SQ, CQ, 0], dusk: ["Duskspire", "cyan", CRY, BAS, 0], ash: ["Ashmar", "red", NBR, RNB, 0],
 silver: ["Silverhaven", "light_blue", CALC, PDIO, 0] };

// ---- shell: hall x -17..17, z -40..40 ----
const HW = 17, ZN = -40, ZS = 40;
fill(-HW - 6, -2, ZN - 2, HW + 6, -1, ZS + 2, PB);
fill(-HW, -1, ZN, HW, -1, ZS, (x, y, z) => Math.abs(x) <= 2 ? (Math.abs(x) === 2 ? GILD : RNB) : ((x + 100) % 6 === 0 || (z + 100) % 9 === 0) ? PBB : PB);
for (const s of [-1, 1]) {
 fill(s * (HW + 5), 0, ZN - 1, s * (HW + 6), 15, ZS + 1, wallB);      // back wall
 fill(s * (HW + 1), 0, ZN - 1, s * (HW + 4), 15, ZS + 1, wallB);      // wall mass the bays are cut from
}
for (const z of [ZN - 1, ZN - 2, ZS + 1, ZS + 2]) fill(-HW - 6, 0, z, HW + 6, 22, z, wallB);
// vault: stepped roof with ribs every 9
const roofY = x => 15 + Math.floor((HW + 1 - Math.abs(x)) / 2.6);
for (let z = ZN; z <= ZS; z++) for (let x = -HW - 6; x <= HW + 6; x++) {
 const y = Math.abs(x) > HW ? 16 : roofY(x), rib = (z - ZN) % 9 === 0;
 fill(x, y, z, x, y + 1, z, rib ? PB : NBR);
 if (rib && Math.abs(x) <= HW) { set(x, y - 1, z, Math.abs(x) % 6 === 0 ? CHB : SL_B.t); }
}
for (const z of [ZN, ZS]) for (let x = -HW; x <= HW; x++) fill(x, 15, z, x, roofY(x), z, wallB);
// chandeliers
for (let z = ZN + 9; z < ZS; z += 18) { const top = roofY(0) - 1; fill(0, 12, z, 0, top, z, CHAIN);
 for (const [dx, dz] of [[0,0],[1,0],[-1,0],[0,1],[0,-1],[2,0],[-2,0],[0,2],[0,-2]]) set(dx, 11, z + dz, PB);
 set(0, 10, z, SHROOM); for (const [dx, dz] of [[2,0],[-2,0],[0,2],[0,-2]]) set(dx, 10, z + dz, HLANT); }

// ---- 18 bays, 9 a side ----
const WEST = ["hollow", "eld", null, "dun", "aur", null, "watch", "high", "silver"];   // walking north from the door
const EAST = ["ash", "dusk", null, "val", "veil", null, "iron", "deep", null];     // listed south to north
function bay(s, i, key) {
 const zc = 32 - i * 8, w = x => s * x;               // bay centre; w() mirrors
 // pilasters and lintel
 for (const dz of [-4, 4]) { fill(w(HW), 0, zc + dz, w(HW), 15, zc + dz, BAS); set(w(HW - 1), 0, zc + dz, CHB); set(w(HW - 1), 1, zc + dz, SLANT); set(w(HW - 1), 8, zc + dz, ST_B[s > 0 ? "E" : "W"].t); set(w(HW - 1), 7, zc + dz, HLANT); }
 fill(w(HW + 1), 0, zc - 3, w(HW + 4), 9, zc + 3, AIR);
 for (const dz of [-3, 3]) { set(w(HW + 1), 9, zc + dz, ST_B[dz < 0 ? "N" : "S"].t); set(w(HW + 1), 8, zc + dz, SL_B.t); }
 fill(w(HW + 1), -1, zc - 3, w(HW + 4), -1, zc + 3, PB);
 const sealed = !key, c = sealed ? null : C[key];
 if (sealed) {   // spare arch: bricked up, scaffold of supplies in front
  fill(w(HW + 3), 0, zc - 3, w(HW + 3), 9, zc + 3, (x, y, z) => hash(x, y, z) < .4 ? CPBB : NBR);
  fill(w(HW + 2), 0, zc - 2, w(HW + 2), 6, zc + 2, (x, y, z) => (Math.abs(z - zc) === 2 || y === 6) ? PB : BARSZ);
  set(w(HW + 1), 0, zc - 3, BARU); set(w(HW + 1), 1, zc - 3, LANT); set(w(HW + 1), 0, zc + 3, CHEST[s > 0 ? "W" : "E"]); set(w(HW + 1), 0, zc + 2, BARU);
  set(w(HW + 1), 11, zc, CHB); LABELS.push([w(HW - 1), 11, zc, "Sealed"]); return;
 }
 const [name, wool, frame, acc, lit] = c;
 // portal frame 4 wide x 5 high opening
 fill(w(HW + 3), 0, zc - 3, w(HW + 3), 8, zc + 2, frame);
 fill(w(HW + 3), 0, zc - 2, w(HW + 3), 6, zc + 1, OBSI);
 fill(w(HW + 3), 1, zc - 1, w(HW + 3), 5, zc, lit ? PORTZ : AIR);
 fill(w(HW + 4), 0, zc - 3, w(HW + 4), 9, zc + 3, lit ? PB : NBR);
 if (!lit) { fill(w(HW + 3), 1, zc - 1, w(HW + 3), 5, zc, BARSZ); }
 GATES.push({ key, name, box: [w(HW + 3), 1, zc - 1, w(HW + 3), 5, zc], axis: "z", label: [w(HW - 1), 9, zc] });
 fill(w(HW + 2), 0, zc - 1, w(HW + 2), 0, zc, ST_B[s > 0 ? "E" : "W"].b);   // step up
 // themed piers either side
 for (const dz of [-3, 3]) { set(w(HW + 2), 0, zc + dz, acc); set(w(HW + 2), 1, zc + dz, acc); set(w(HW + 2), 2, zc + dz, lit ? LANT : CANDLE); }
 // banner above
 fill(w(HW), 10, zc - 2, w(HW), 14, zc + 2, (x, y, z) => (y === 10 && Math.abs(z - zc) !== 2) ? AIR : (y === 12 && z === zc) ? GOLD : WOOL[wool]);
 fill(w(HW + 1), 10, zc - 3, w(HW + 1), 14, zc + 3, PBB);
 set(w(HW + 1), 0, zc - 3, BARU); set(w(HW + 1), 0, zc + 3, lit ? LECT[s > 0 ? "W" : "E"] : BARU);
 set(w(HW + 3), 8, zc - 1, lit ? SEAL : frame);
 LABELS.push([w(HW - 1), 9, zc, lit ? name : name + " · not yet found"]);
}
WEST.forEach((k, i) => bay(-1, i, k)); EAST.forEach((k, i) => bay(1, i, k));

// ---- south: the arrival portal from Crossway ----
fill(-5, 0, ZS - 2, 5, 0, ZS, PB); for (let x = -5; x <= 5; x++) set(x, 0, ZS - 3, ST_B.S.b);
fill(-4, 1, ZS, 4, 10, ZS, (x, y) => (Math.abs(x) === 4 || y === 10) ? QP : OBSI); fill(-4, 1, ZS, 4, 1, ZS, QP); fill(-2, 1, ZS, 2, 8, ZS, PORTX);
GATES.push({ key: "crossway", name: "Back to Crossway", box: [-2, 1, ZS, 2, 8, ZS], axis: "x", label: [0, 12, ZS - 1] });
for (const x of [-7, 7]) { fill(x, 0, ZS - 1, x, 5, ZS - 1, BAS); set(x, 6, ZS - 1, SHROOM); }
for (const x of [-11, -10, -9, 9, 10, 11]) { set(x, 0, ZS, Math.abs(x) === 10 ? ENDER : BARU); }
for (const x of [-14, 14]) { set(x, 0, ZS, BOOK); set(x, 1, ZS, BOOK); set(x, 2, ZS, LANT); set(x - 1, 0, ZS, BOOK); set(x + 1, 0, ZS, BOOK); }
LABELS.push([0, 12, ZS - 1, "Back to Crossway"]);

// ---- centre: world-map floor, lodestone, benches, braziers ----
for (let x = -9; x <= 9; x++) for (let z = -9; z <= 9; z++) { const d = Math.hypot(x, z); if (d > 9.4) continue;
 set(x, -1, z, d > 8.4 ? GILD : d > 7.6 ? PB : (Math.sin(x * .55) + Math.cos(z * .42 + x * .2) > .1 ? MAPW : MAPS)); }
set(0, 0, 0, LODE); for (const [x, z, f] of [[0, 1, "N"], [0, -1, "S"], [1, 0, "W"], [-1, 0, "E"]]) set(x, 0, z, SL_B.b);
for (const [x, z] of [[2,3],[-4,1],[5,-3],[-3,-5],[1,6],[-6,-2],[4,4],[-2,-1],[6,1],[0,-7],[3,-6],[-5,5]]) set(x, -1, z, SEAL);
for (const [sx, sz] of [[-1,-1],[1,-1],[-1,1],[1,1]]) { fill(sx * 8, 0, sz * 8, sx * 8, 1, sz * 8, CHB); set(sx * 8, 2, sz * 8, CAMP); }
for (const s of [-1, 1]) { for (let z = -4; z <= 4; z++) set(s * 11, 0, z, ST_B[s < 0 ? "W" : "E"].b); set(s * 11, 0, -5, BARU); set(s * 11, 1, -5, LANT); set(s * 11, 0, 5, BARU); set(s * 11, 1, 5, POTF); }
// floor braziers along the walk
for (const z of [-28, -17, 17, 28]) for (const x of [-6, 6]) { set(x, 0, z, CHB); set(x, 1, z, SPF === undefined ? PB : LANT); }

// ---- north: the great Kingsfell gate and the boat dock behind it ----
const kz = ZN;
for (const x of [-9, 9]) { fill(x - 1, 0, kz, x + 1, 13, kz + 1, (a, y) => y % 4 === 3 ? GOLD : DSB); set(x, 14, kz + 1, SHROOM); }
fill(-7, 0, kz - 2, 7, 13, kz, DSB);
fill(-5, 0, kz - 2, 5, 9, kz, AIR); for (let x = -5; x <= 5; x++) { const h = Math.abs(x) === 5 ? 7 : Math.abs(x) === 4 ? 8 : 9; fill(x, h + 1, kz, x, 10, kz, GOLD); set(x, h + 1, kz + 1, ST_B.S.t); }
for (let x = -7; x <= 7; x += 7) set(x, 12, kz + 1, GOLD);
LABELS.push([0, 13, kz + 2, "Kingsfell · the market road"]);
// dock room z -41..-56
fill(-12, -2, -58, 12, -1, kz - 3, PB);
for (const x of [-12, 12]) fill(x, 0, -58, x, 10, kz - 3, wallB);
fill(-12, 0, -58, 12, 10, -58, wallB); fill(-12, 11, -58, 12, 11, kz - 3, (x, y, z) => (x + 60) % 6 === 0 && (z + 90) % 6 === 0 ? SHROOM : NBR);
fill(-3, -1, -56, 3, -1, -46, BICE);
for (const x of [-4, 4]) for (let z = -56; z <= -46; z++) set(x, 0, z, (z % 5 === 0) ? SPF : SL_B.b);
for (let z = -54; z <= -44; z += 5) { set(-7, 0, z, BOAT); set(-8, 0, z, BOAT); set(-9, 0, z, BOAT); }   // boat racks
for (let z = -55; z <= -45; z += 2) { set(11, 0, z, z % 4 ? BARU : CHEST.W); set(11, 1, z, z % 6 === 0 ? LANT : BARU); }
for (const x of [-11, 11]) for (const z of [-43, -57]) { set(x, 0, z, CHB); set(x, 1, z, LANT); }
set(8, 0, -44, CRAFT); set(9, 0, -44, BELL); set(-11, 0, -49, FURN.E);
for (const x of [-6, 6]) for (const z of [-44, -53]) { fill(x, 8, z, x, 10, z, CHAIN); set(x, 7, z, HLANT); }
// the lane: 5 wide blue ice, runs about 1,590 blocks in the real build (60 shown)
for (let z = LE; z <= -57; z++) {
 fill(-4, -2, z, 4, -1, z, PB); fill(-2, -1, z, 2, -1, z, BICE);
 for (const x of [-3, 3]) { set(x, -1, z, GILD); set(x, 0, z, PB); set(x, 1, z, (z % 6 === 0) ? SHROOM : BARSZ); set(x, 2, z, PBB); }
 for (let x = -3; x <= 3; x++) { set(x, 5, z, z % 12 === 0 ? SHROOM : NBR); set(x, 6, z, NRACK); }
 for (const x of [-3, 3]) { fill(x, 3, z, x, 4, z, z % 8 === 0 ? BAS : GLASS); set(x + Math.sign(x), 0, z, NRACK); }
}
fill(-2, 0, -58, 2, 4, -57, AIR);
// ---- the far end: arrival room and the gate into Kingsfell ----
fill(-9, -2, LE - 18, 9, 11, LE - 1, wallB); fill(-7, 0, LE - 16, 7, 8, LE - 1, AIR); fill(-7, -1, LE - 16, 7, -1, LE - 1, (x, y, z) => Math.abs(x) <= 2 ? RNB : PB);
fill(-4, 0, LE - 17, 4, 8, LE - 17, (x, y) => y % 4 === 3 ? GOLD : DSB); fill(-3, 0, LE - 17, 3, 6, LE - 17, OBSI);
fill(-2, 1, LE - 17, 2, 5, LE - 17, AIR); fill(-2, 0, LE - 16, 2, 0, LE - 16, ST_B.N.b);
for (const x of [-6, 6]) for (const z of [LE - 15, LE - 3]) { set(x, 0, z, CHB); set(x, 1, z, LANT); }
for (let z = LE - 12; z <= LE - 6; z++) { set(-7, 0, z, z % 2 ? BARU : CHEST.E); set(7, 0, z, z % 3 ? BARU : HAY); }
for (const x of [-4, 4]) for (const z of [LE - 13, LE - 5]) { fill(x, 7, z, x, 8, z, CHAIN); set(x, 6, z, HLANT); }
set(0, 9, LE - 9, SHROOM);
GATES.push({ key: "kingsfell", name: "Kingsfell", box: [-2, 1, LE - 17, 2, 5, LE - 17], axis: "x", label: [0, 8, LE - 15] });
// open air inside the shell (the Nether around it is solid rock, so every room is carved)
const air = (x0, y0, z0, x1, y1, z1) => { for (let x = x0; x <= x1; x++) for (let y = y0; y <= y1; y++) for (let z = z0; z <= z1; z++) if (!get(x, y, z)) set(x, y, z, AIR); };
for (let x = -HW; x <= HW; x++) air(x, 0, ZN, x, roofY(x) - 1, ZS);
air(-11, 0, -57, 11, 10, ZN - 3); air(-2, 0, LE, 2, 4, -57);
for (const g of GATES) fill(...g.box, process.env.LANE_END ? AIR : (get(g.box[0], g.box[1], g.box[2]) || AIR));
module.exports = { B, AIR, G, idx, dims: { X0, X1, Y0, Y1, Z0, Z1 }, LABELS, GATES, LE };
