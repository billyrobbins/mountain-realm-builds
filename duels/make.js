// Data files for the Duels Optimised plugin (plugins/Duels/*.json), Deepwall arenas, kits, queues and alcove signs.
const fs = require("fs"), W = "world";
const loc = (x, y, z, yaw = 0) => ({ world: W, x, y, z, pitch: 0, yaw });
const A = (name, p1, p2, kits = []) => ({ name, disabled: false, kits, positions: { 1: loc(...p1), 2: loc(...p2) } });
const arenas = [
 A("Crucible", [-10059.5, 89, -3184.5, 180], [-10059.5, 89, -3244.5, 0]),
 A("HillArena", [-10126.5, 93, -3097.5, 180], [-10126.5, 93, -3127.5, 0]),
 A("SwordPit", [-9989.5, 93, -3084.5, 180], [-9989.5, 93, -3100.5, 0], ["Sword"]),
 A("NetheritePit", [-10059.5, 93, -3084.5, 180], [-10059.5, 93, -3100.5, 0], ["Netherite"]),
 A("MacePit", [-10069.5, 93, -3333.5, -90], [-10049.5, 93, -3333.5, 90], ["Mace"]),
 A("ArcheryPit", [-10005.5, 93, -3336.5, -90], [-9973.5, 93, -3336.5, 90], ["Archery"]),
];
const it = (material, o = {}) => ({ material, unbreakable: true, ...o }), n = (material, amount) => ({ material, amount });
const armor = (t, e) => ({ 1: it(t + "_HELMET", e), 2: it(t + "_CHESTPLATE", e), 3: it(t + "_LEGGINGS", e), 4: it(t + "_BOOTS", e) });
const P = l => ({ enchantments: { PROTECTION: l } });
const kit = (name, shown, inv, arm) => ({ name, displayed: { material: shown, displayName: "&e" + name }, usePermission: false, arenaSpecific: false, characteristics: [], items: { INVENTORY: inv, ARMOR: arm } });
const food = { 5: n("COBWEB", 8), 6: it("WATER_BUCKET"), 7: n("GOLDEN_APPLE", 4), 8: n("COOKED_BEEF", 32) };
const kits = {
 Sword: kit("Sword", "IRON_SWORD", { 0: it("DIAMOND_SWORD", { enchantments: { SHARPNESS: 1 } }), ...food }, armor("IRON", P(2))),
 AxeShield: kit("AxeShield", "IRON_AXE", { 0: it("DIAMOND_AXE"), 1: it("IRON_SWORD"), 40: it("SHIELD"), ...food }, armor("IRON", P(2))),
 Archery: kit("Archery", "BOW", { 0: it("BOW", { enchantments: { POWER: 2, INFINITY: 1 } }), 1: it("CROSSBOW"), 2: it("STONE_SWORD"), 4: n("ARROW", 64), ...food }, armor("CHAINMAIL", P(1))),
 Netherite: kit("Netherite", "NETHERITE_SWORD", { 0: it("NETHERITE_SWORD", { enchantments: { SHARPNESS: 5 } }), 1: it("NETHERITE_AXE", { enchantments: { SHARPNESS: 3 } }), 40: it("SHIELD"), 4: n("OBSIDIAN", 16), 5: n("COBWEB", 16), 6: it("WATER_BUCKET"), 7: n("GOLDEN_APPLE", 8), 8: n("COOKED_BEEF", 32) }, armor("NETHERITE", P(4))),
 Crystal: kit("Crystal", "END_CRYSTAL", { 0: it("NETHERITE_SWORD", { enchantments: { SHARPNESS: 5 } }), 1: n("END_CRYSTAL", 64), 2: n("OBSIDIAN", 64), 3: it("NETHERITE_PICKAXE", { enchantments: { EFFICIENCY: 5 } }), 4: n("TOTEM_OF_UNDYING", 1), 5: n("COBWEB", 16), 6: it("WATER_BUCKET"), 7: n("GOLDEN_APPLE", 16), 8: n("COOKED_BEEF", 32), 40: n("TOTEM_OF_UNDYING", 1) }, { ...armor("NETHERITE", P(4)), 1: it("NETHERITE_HELMET", { enchantments: { PROTECTION: 4, BLAST_PROTECTION: 4 } }) }),
 Mace: kit("Mace", "MACE", { 0: it("MACE", { enchantments: { DENSITY: 3, WIND_BURST: 1 } }), 1: it("DIAMOND_SWORD", { enchantments: { SHARPNESS: 2 } }), 2: n("WIND_CHARGE", 32), ...food }, { ...armor("DIAMOND", P(3)), 4: it("DIAMOND_BOOTS", { enchantments: { PROTECTION: 3, FEATHER_FALLING: 4 } }) }),
 Spear: kit("Spear", "DIAMOND_SPEAR", { 0: it("DIAMOND_SPEAR", { enchantments: { LUNGE: 2 } }), 1: it("IRON_SWORD"), 40: it("SHIELD"), ...food }, armor("IRON", P(2))),
 Diamond: kit("Diamond", "DIAMOND_CHESTPLATE", { 0: it("DIAMOND_SWORD", { enchantments: { SHARPNESS: 3 } }), 1: it("BOW", { enchantments: { POWER: 1 } }), 4: n("ARROW", 16), 40: it("SHIELD"), ...food }, armor("DIAMOND", P(2))),
 Trident: kit("Trident", "TRIDENT", { 0: it("TRIDENT", { enchantments: { LOYALTY: 3, IMPALING: 3 } }), 1: it("DIAMOND_SWORD"), ...food }, armor("DIAMOND", P(1))),
};
const order = ["Sword", "AxeShield", "Archery", "Netherite", "Mace", "Spear", "Diamond", "Trident"];
const queues = [...order, "Crystal"].map(k => ({ name: k, kit: k, bet: 0, teamSize: 1, rated: true }));
const signZ = [-3176, -3185, -3194, -3203, -3226, -3235, -3244, -3253];
const signs = order.map(k => k === "Spear" ? "Crystal" : k).map((k, i) => ({ location: loc(-9923, 98, signZ[i]), queueName: k, kit: k, bet: 0, teamSize: 1 }));
const out = { "arenas.json": arenas, "kits.json": kits, "queues.json": queues, "signs.json": signs, "lobby.json": loc(-9936.5, 97, -3214.5, -90) };
for (const [f, v] of Object.entries(out)) fs.writeFileSync(f, JSON.stringify(v, null, 1));
fs.writeFileSync("setblocks.txt", signZ.map(z => `setblock -9923 98 ${z} minecraft:spruce_wall_sign[facing=west]`).join("\n"));
fs.writeFileSync("all.json", JSON.stringify(out));
console.log(Object.keys(out), fs.statSync("all.json").size);
