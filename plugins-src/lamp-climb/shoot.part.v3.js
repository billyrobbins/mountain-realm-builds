// ---- the lamp shoot: seven lamps up the great tree, bottom to top, each shot from an archer's mark ----
const BULB = def("Shoot lamp (copper bulb, unlit)", "waxed_copper_bulb[lit=false,powered=false]", "#ff8a2a", "lit", "e");
const SHOOT = [];
function shootLamps() {
 const t = GREAT, [P1, P2, P3] = t.levels, pol = (a, r) => [Math.round(r * Math.cos(a * DEG)), Math.round(r * Math.sin(a * DEG))];
 const open = (x, y, z) => { const g = get(x, y, z); return !g || g === AIR; };
 // the lamp itself: a gold cap, the bulb the arrow must strike, a silver lamp under it; hung on a cord of rails from whatever is above
 const hang = (x, yTop, z, drop) => { let y = yTop; for (let k = 0; k < drop; k++, y--) set(x, y, z, PFENCE); set(x, y, z, GOLD); set(x, y - 1, z, BULB); set(x, y - 2, z, HSLANT);
  for (let dx = -2; dx <= 2; dx++) for (let dz = -2; dz <= 2; dz++) for (let dy = -4; dy <= 1; dy++) if ((dx || dz) && isLeaf(get(x + dx, y + dy, z + dz))) set(x + dx, y + dy, z + dz, AIR);
  return [x, y - 1, z]; };
 const under = (x, yFrom, z) => { let y = yFrom; while (open(x, y, z) && y > yFrom - 12) y--; while (!open(x, y, z) || !open(x, y - 1, z)) { y--; if (y < yFrom - 40) throw new Error("no underside at " + x + "," + z); } return y; };      // first free cell below whatever is built there
 // an archer's mark: a gold tile with a chiselled ring, set in a floor that is already there
 const mark = (a, r, fy) => { let best = null; for (let dx = -3; dx <= 3; dx++) for (let dz = -3; dz <= 3; dz++) { const [cx, cz] = pol(a, r), x = cx + dx, z = cz + dz;
   let ok = true; for (let ex = -1; ex <= 1 && ok; ex++) for (let ez = -1; ez <= 1 && ok; ez++) { const f = get(x + ex, fy, z + ez); ok = (f ? SOLID(f) && B[f][5] === "cube" : fy <= T(x + ex, z + ez)) && open(x + ex, fy + 1, z + ez) && open(x + ex, fy + 2, z + ez) && get(x + ex, fy, z + ez) !== FROG; }
   const d = Math.hypot(dx, dz); if (ok && (!best || d < best.d)) best = { d, x, z }; }
  if (!best) throw new Error("no room for a mark at " + a + "," + r + "," + fy);
  for (let ex = -1; ex <= 1; ex++) for (let ez = -1; ez <= 1; ez++) set(best.x + ex, fy, best.z + ez, ex || ez ? CQ : GOLD);
  return [best.x, fy + 1, best.z]; };
 const bough = (a, y0, len, rise) => { const ys = stairYs(t, a * DEG); while (ys.some(sy => y0 >= sy - 3 && y0 <= sy + 6)) y0++; const e = limb(0, y0, 0, a * DEG, len, rise, 1, t.r); return e; };
 const add = (n, name, lamp, m, where) => { SHOOT.push({ n, name, lamp, mark: [...m], where }); PLACES["mark" + n] = [...m]; };
 // three pads, one on each flet, straight out from where the stair arrives
 const land = li => { const g = t.segs[2 * li + 1]; return ((t.th0 + (g.a + g.b) / 2) / DEG % 360 + 360) % 360; };
 const A1 = land(0), A2 = land(1), A3 = land(2); STATS.shootLand = [A1, A2, A3].map(Math.round);
 const M1 = mark(A1, 16.5, P1), M2 = mark(A2, 23, P2), M3 = mark(A3, 12, P3);
 const near = a => INNER.slice().sort((p, q) => angD(p.a * DEG, a * DEG) - angD(q.a * DEG, a * DEG));
 const homeBough = (o, toward, y0, len, rise) => { const a = Math.atan2(-o.z, -o.x) + toward * DEG; const ys = stairYs(o, a); while (ys.some(sy => y0 >= sy - 3 && y0 <= sy + 6)) y0++; return limb(o.x, y0, o.z, a, len, rise, 1, o.r); };
 const aimBough = (o, M, off, y0, len, rise) => { const a = Math.atan2(M[2] - o.z, M[0] - o.x) + off * DEG; const ys = stairYs(o, a); while (ys.some(sy => y0 >= sy - 3 && y0 <= sy + 6)) y0++; return limb(o.x, y0, o.z, a, len, rise, 1, o.r); };
 // from the Gift Bower: a bough of the great tree, a bough of the home tree across the gap, and one under the rim of the hall above
 { const e = bough(A1 - 34, 117, 31, 6); add(1, "the Bough Lamp", hang(e[0], e[1] - 2, e[2], 2), M1, "the Gift Bower"); }
 { const o = near(A1)[0], e = aimBough(o, M1, +(process.env.L2O||-14), 113, +(process.env.L2L||20), 3); add(2, "the Gap Lamp", hang(e[0], e[1] - 2, e[2], 2), M1, "the Gift Bower"); }
 { const [x, z] = pol(A1 + 52, 23); for (let dy = 0; dy < 3; dy++) { const y = under(x, P2 + 1, z); if (get(x, y + 1, z) === HSLANT || get(x, y + 1, z) === HLANT) set(x, y + 1, z, AIR); } add(3, "the Hall Lamp", hang(x, under(x, P2 + 1, z), z, 3), M1, "the Gift Bower"); }
 // from the rim of the Bough Hall: two home trees across the gap, one near and one far
 { const o = near(A2)[0], e = homeBough(o, 16, 138, 13, 3); add(4, "the Near Lamp", hang(e[0], e[1] - 2, e[2], 2), M2, "the Bough Hall"); }
 { const o = near(A2)[0], e = aimBough(o, M2, +(process.env.L5O||-22), +(process.env.L5Y||147), +(process.env.L5L||15), 4); add(5, "the High Lamp", hang(e[0], e[1] - 2, e[2], 2), M2, "the Bough Hall"); }
 // from the Crown Nest: one out in the leaves at the end of a limb, and the top lamp on its spire
 { const limbs = []; for (let i = 1; i < 12; i += 2) limbs.push(((t.a * DEG + .4 + i * TAU / 12) / DEG) % 360); const a = limbs.sort((p, q) => Math.abs(angD(p * DEG, A3 * DEG) - 55 * DEG) - Math.abs(angD(q * DEG, A3 * DEG) - 55 * DEG))[0], r = 33, [x, z] = pol(a, r); let y = 185; while (y > 150 && get(x, y, z) !== POAK) y--; if (y <= 150) throw new Error("no limb for lamp 6");
  for (let k = 1; k <= 16; k++) set(x, y + k, z, k === 16 ? GOLD : POAK); const [x1, z1] = pol(a, r - 1), [x2, z2] = pol(a, r - 2); set(x1, y + 15, z1, POAK); set(x2, y + 15, z2, POAK);
  add(6, "the Leaf Lamp", hang(x2, y + 14, z2, 1), M3, "the Crown Nest"); }
 { const [ax, az] = pol(A3, 2), [bx, bz] = pol(A3, 1); for (let y = t.top + 5; y <= 193; y++) set(0, y, 0, y % 4 === 0 ? GOLD : POAK); set(0, 194, 0, GOLD); set(0, 195, 0, SEAL); for (let x = 0; x !== ax; x += Math.sign(ax)) set(x, 193, 0, POAK); for (let z = 0; z !== az; z += Math.sign(az)) set(ax, 193, z, POAK); set(ax, 193, az, POAK);
  add(7, "the Top Lamp", hang(ax, 192, az, 1), M3, "the Crown Nest"); }
 // every lamp must be seen and reached by an arrow from its mark: clear leaves from the lane, fail on anything else
 STATS.shoot = SHOOT.map(s => { const e = [s.mark[0] + .5, s.mark[1] + 1.62, s.mark[2] + .5], l = [s.lamp[0] + .5, s.lamp[1] + .5, s.lamp[2] + .5], d = Math.hypot(l[0] - e[0], l[1] - e[1], l[2] - e[2]), sag = .0016 * d * d, hits = new Set(); let cut = 0;
  for (const lift of [0, sag * .5, sag]) for (let u = 0; u <= 1; u += .25 / d) { const px = e[0] + (l[0] - e[0]) * u, py = e[1] + (l[1] - e[1]) * u + 4 * lift * u * (1 - u), pz = e[2] + (l[2] - e[2]) * u;
   for (let dx = -1; dx <= 1; dx++) for (let dy = -1; dy <= 1; dy++) for (let dz = -1; dz <= 1; dz++) { const x = Math.floor(px + dx * .8), y = Math.floor(py + dy * .8), z = Math.floor(pz + dz * .8), g = get(x, y, z);
    if (isLeaf(g)) { set(x, y, z, AIR); cut++; } else if (g && g !== AIR && !dx && !dy && !dz && !(x === s.lamp[0] && z === s.lamp[2] && Math.abs(y - s.lamp[1]) <= 1)) hits.add(B[g][0] + "@" + x + "," + y + "," + z); } }
  return { n: s.n, name: s.name, from: s.where, dist: +d.toFixed(1), rise: +(l[1] - e[1]).toFixed(1), leavesCut: cut, blocked: [...hits].slice(0, 6) }; });
}
