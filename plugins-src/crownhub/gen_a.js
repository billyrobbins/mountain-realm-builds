// Crossway, the crossroads hub town: stand-alone CONCEPT model on made-up rolling ground (NOT fitted to the real site yet).
// Conventions as eldwood/gen.js: cell 0 = untouched, AIR = carved, else index into B. idx is x-major, z fastest. North = -z.
// gen.js is BUILT: cat gen_a.js gen_b.js > gen.js   (gen_a = block palette copied from eldwood, gen_b = everything Hollowmere)
const fs = require("fs"), path = require("path");
const B = [null];
function def(name, id, color, style, flags = "", shape = "cube") { B.push([name, id, color, style, flags, shape]); return B.length - 1; }
const AIR = 65535;
const QB = def("Quartz bricks", "quartz_bricks", "#e9e4da", "bricks"), SQ = def("Smooth quartz", "smooth_quartz", "#efeae2", "smooth"),
 QP = def("Quartz pillar", "quartz_pillar", "#e6e0d4", "log"), CQ = def("Chiseled quartz", "chiseled_quartz_block", "#e3ddd0", "chiseled"),
 CALC = def("Calcite", "calcite", "#dedfda", "noise"), DIO = def("Diorite", "diorite", "#c2c2c5", "noise"), PDIO = def("Polished diorite", "polished_diorite", "#cdcdd1", "smooth"),
 SSAND = def("Smooth sandstone", "smooth_sandstone", "#e2d7ab", "smooth"), CSAND = def("Cut sandstone", "cut_sandstone", "#d9cd9d", "bricks"), SAND_S = def("Sandstone", "sandstone", "#d6ca98", "noise"),
 SB = def("Stone bricks", "stone_bricks", "#7d8088", "bricks"), MSB = def("Mossy stone bricks", "mossy_stone_bricks", "#6f7a66", "bricks"), CSB = def("Cracked stone bricks", "cracked_stone_bricks", "#74767c", "bricks"),
 COB = def("Cobblestone", "cobblestone", "#73757a", "cobble"), MCOB = def("Mossy cobblestone", "mossy_cobblestone", "#67735c", "cobble"),
 SMOOTH = def("Smooth stone", "smooth_stone", "#a6a8ad", "smooth"), PAND = def("Polished andesite", "polished_andesite", "#9a9ea1", "smooth"),
 STONE = def("Stone", "stone", "#787a7f", "noise"), ANDES = def("Andesite", "andesite", "#86898b", "noise"),
 GRAVEL = def("Gravel", "gravel", "#827d7a", "noise"), CDIRT = def("Coarse dirt", "coarse_dirt", "#77553a", "noise"), MOSS = def("Moss block", "moss_block", "#5c7a30", "noise"),
 DTILE = def("Deepslate tiles", "deepslate_tiles", "#3d3f4c", "bricks"), DSB = def("Deepslate bricks", "deepslate_bricks", "#4c4c53", "bricks"),
 WCOP = def("Green copper roof (oxidized cut copper)", "waxed_oxidized_cut_copper", "#4f9e86", "bricks"),
 GOLD = def("Gold block", "gold_block", "#f2c33a", "metal"), IRON = def("Iron block", "iron_block", "#d4d6d8", "metal"),
 SEAL = def("Sea lantern", "sea_lantern", "#d6efe9", "lit", "e"),
 OAK = def("Oak log", "oak_log", "#5d4526", "log"), CLOG = def("Cherry log", "cherry_log", "#3a2330", "log"), SLOG = def("Spruce log", "spruce_log", "#3d2a17", "log"), BLOG = def("Birch log", "birch_log", "#d7d3c9", "log"),
 OPL = def("Oak planks", "oak_planks", "#a8854f", "planks"), SPL = def("Spruce planks", "spruce_planks", "#6f4d2d", "planks"), DOPL = def("Dark oak planks", "dark_oak_planks", "#43301a", "planks"), BPL = def("Birch planks", "birch_planks", "#c8b77a", "planks"),
 WATER = def("Water", "water", "#3f76e4", "water", "t"), WFALL = def("Waterfall (falling water)", "water", "#cfe9fb", "water", "t"),
 LEAF = def("Oak leaves", "oak_leaves[persistent=true]", "#4c8a2e", "leaves", "t"), CLEAF = def("Cherry leaves", "cherry_leaves[persistent=true]", "#f1acc9", "leaves", "t"),
 BLEAF = def("Birch leaves", "birch_leaves[persistent=true]", "#7fa84e", "leaves", "t"), SLEAF = def("Spruce leaves", "spruce_leaves[persistent=true]", "#34573a", "leaves", "t"),
 AZL = def("Flowering azalea leaves", "flowering_azalea_leaves[persistent=true]", "#7b9a52", "leaves", "t"),
 BARREL = def("Barrel", "barrel", "#8a6236", "barrel"), HAY = def("Hay bale", "hay_block", "#c9a52a", "log"),
 WIN = def("Lit window (glass pane)", "glass_pane", "#ffd98a", "lit", "e"), GLASS = def("Light blue glass", "light_blue_stained_glass", "#9fd0f5", "glass", "t"),
 BARSX = def("Iron bars", "iron_bars[east=true,west=true]", "#2a2a2e", "metal", "t", "barsX"), BARSZ = def("Iron bars", "iron_bars[north=true,south=true]", "#2a2a2e", "metal", "t", "barsZ"),
 LANT = def("Lantern", "lantern[hanging=false]", "#ffcf6a", "lantern", "e", "lantern"), HLANT = def("Hanging lantern", "lantern[hanging=true]", "#ffcf6a", "lantern", "e", "hlantern"),
 SLANT = def("Soul lantern (verse light)", "soul_lantern[hanging=false]", "#7ff0f4", "lantern", "e", "lantern"),
 CAMP = def("Campfire", "campfire[lit=true]", "#ff9a3a", "lit", "e", "campfire");
const FLOWERS = [def("Poppy", "poppy", "#d8382c", "noise", "tp", "flower"), def("Dandelion", "dandelion", "#f4d93a", "noise", "tp", "flower"), def("Cornflower", "cornflower", "#5a7fe0", "noise", "tp", "flower"), def("Allium", "allium", "#b878e8", "noise", "tp", "flower"), def("Oxeye daisy", "oxeye_daisy", "#f2f2ee", "noise", "tp", "flower"), def("Fern", "fern", "#4f8a34", "noise", "tp", "flower")];
const WOOL = {}, CARP = {};
for (const [k, c] of Object.entries({ red: "#a12722", white: "#e9ecec", yellow: "#f0bd2a", blue: "#2f3ea8", light_blue: "#3aafd9", lime: "#70b919", orange: "#f07613", cyan: "#158991", green: "#546d1b", black: "#1d1d21", brown: "#724728", light_gray: "#8e8e86", purple: "#7b2bad" })) {
 const nm = k[0].toUpperCase() + k.slice(1).replace("_", " ");
 WOOL[k] = def(nm + " wool", k + "_wool", c, "wool"); CARP[k] = def(nm + " carpet", k + "_carpet", c, "wool", "t", "carpet");
}
function stairSet(nm, id, color, style) {
 const o = {};
 for (const f of ["north", "south", "east", "west"]) {
  const k = f[0].toUpperCase();
  o[k] = { b: def(nm + " stairs", `${id}_stairs[facing=${f},half=bottom]`, color, style, "t", "st" + k + "b"), t: def(nm + " stairs", `${id}_stairs[facing=${f},half=top]`, color, style, "t", "st" + k + "t") };
 }
 return o;
}
const slabSet = (nm, id, color, style) => ({ b: def(nm + " slab", `${id}_slab[type=bottom]`, color, style, "t", "slabB"), t: def(nm + " slab", `${id}_slab[type=top]`, color, style, "t", "slabT") });
const ST_Q = stairSet("Quartz", "quartz", "#ece7de", "smooth"), ST_SP = stairSet("Spruce", "spruce", "#6f4d2d", "planks"), ST_SB = stairSet("Stone brick", "stone_brick", "#7d8088", "bricks"),
 ST_COP = stairSet("Green copper roof", "waxed_oxidized_cut_copper", "#4f9e86", "bricks");
const SL_Q = slabSet("Quartz", "quartz", "#ece7de", "smooth"), SL_SP = slabSet("Spruce", "spruce", "#6f4d2d", "planks"), SL_SB = slabSet("Stone brick", "stone_brick", "#7d8088", "bricks"),
 SL_COP = slabSet("Green copper roof", "waxed_oxidized_cut_copper", "#4f9e86", "bricks"), SL_SM = slabSet("Smooth stone", "smooth_stone", "#a6a8ad", "smooth");
const W_DIO = def("Diorite wall", "diorite_wall[up=true]", "#c8c8cb", "noise", "t", "post"), W_SB = def("Stone brick wall", "stone_brick_wall[up=true]", "#7d8088", "bricks", "t", "post");
const F4N = { N: "north", S: "south", E: "east", W: "west" }, OPP = { N: "S", S: "N", E: "W", W: "E" }, DV = { N: [0, -1], S: [0, 1], E: [1, 0], W: [-1, 0] };
const dir4 = (nm, idf, color, style, flags, shape) => { const o = {}; for (const k in F4N) o[k] = def(nm, idf(F4N[k]), color, style, flags, typeof shape === "function" ? shape(k) : shape); return o; };
const dshape = k => k === "N" || k === "S" ? "wallX" : "wallZ";
const mkDoor = hg => ({ lo: dir4("Spruce door", f => `spruce_door[facing=${f},half=lower,hinge=${hg},open=false,powered=false]`, "#5f4324", "planks", "tp", dshape), up: dir4("Spruce door", f => `spruce_door[facing=${f},half=upper,hinge=${hg},open=false,powered=false]`, "#5f4324", "planks", "tp", dshape) });
const DOORB = { L: mkDoor("left"), R: mkDoor("right") };
const LADDER = dir4("Ladder", f => `ladder[facing=${f}]`, "#9a7440", "planks", "tpl", "chain");
const CHEST = dir4("Chest", f => `chest[facing=${f},type=single]`, "#a8722a", "barrel", "t", "cube");
const FURN = dir4("Furnace", f => `furnace[facing=${f},lit=false]`, "#6c6c6c", "cobble", "t", "cube");
const BEDC = {}; for (const [c, cl] of [["red", "#a12722"], ["blue", "#2f3ea8"], ["white", "#e9ecec"], ["cyan", "#158991"], ["green", "#546d1b"]]) BEDC[c] = { head: dir4(c + " bed", f => `${c}_bed[facing=${f},part=head]`, cl, "wool", "t", "slabB"), foot: dir4(c + " bed", f => `${c}_bed[facing=${f},part=foot]`, cl, "wool", "t", "slabB") };
const CRAFT = def("Crafting table", "crafting_table", "#a0703c", "planks"), BOOK = def("Bookshelf", "bookshelf", "#8a6a3a", "planks"), FLET = def("Fletching table", "fletching_table", "#c9b98a", "planks"),
 CARTO = def("Cartography table", "cartography_table", "#6b5136", "planks"), LODE = def("Lodestone", "lodestone", "#8d8f94", "chiseled"),
 POT = def("Potted poppy", "potted_poppy", "#c0392b", "noise", "t", "flower"), SPF = def("Spruce fence", "spruce_fence", "#6f4d2d", "planks", "t", "fpost");
const BARU = def("Barrel", "barrel[facing=up,open=false]", "#8a6236", "barrel");
const CASK = dir4("Cask (barrel on its side)", f => `barrel[facing=${f},open=false]`, "#7d5830", "barrel", "", "cube");
const TRAP = def("Spruce shelf (trapdoor)", "spruce_trapdoor[facing=north,half=top,open=false]", "#6f4d2d", "planks", "t", "slabT");
const LECT = dir4("Lectern", f => `lectern[facing=${f}]`, "#a8854f", "planks", "t", "post");
const SMOKER = dir4("Smoker", f => `smoker[facing=${f},lit=false]`, "#5c5650", "cobble", "", "cube");
const CAULD = def("Cauldron", "cauldron", "#48484e", "metal", "t", "cube"), COMP = def("Composter", "composter", "#7a5a30", "planks", "t", "cube"), LOOM = def("Loom", "loom", "#9a7a50", "planks"),
 CANDLE = def("Candles", "white_candle[candles=3,lit=true]", "#fff0b8", "lantern", "e", "flower"), POTF = def("Potted fern", "potted_fern", "#4c8a2e", "noise", "t", "flower"),
 WINB = def("Lit window (glass block)", "glass", "#ffd98a", "lit", "et");
const ENCH = def("Enchanting table", "enchanting_table", "#5a2f6e", "chiseled", "t", "slabB"), ANVIL = def("Anvil", "anvil[facing=north]", "#46464c", "metal", "t", "post"), GRIND = def("Grindstone", "grindstone[face=floor,facing=east]", "#8d8f94", "cobble", "t", "post"),
 BREW = def("Brewing stand", "brewing_stand", "#c9b36a", "metal", "t", "torch"), SSOIL = def("Soul sand", "soul_sand", "#4d3a2e", "noise"), WART = def("Nether wart", "nether_wart[age=3]", "#a01c2c", "noise", "tp", "flower"),
 CAULDW = def("Water cauldron", "water_cauldron[level=3]", "#3f76e4", "metal", "t", "cube");
const WFLOW = [null, 1, 2, 3, 4, 5, 6, 7].map(k => k && def("Flowing water", `water[level=${k}]`, "#3f76e4", "water", "t")), HOPS = def("Hopper", "hopper[enabled=true,facing=south]", "#4a4a50", "metal", "t", "cube"), GLS = def("Glass", "glass", "#dff3f7", "glass", "t");
const FURNB = new Set([BARREL, BARU, CRAFT, FLET, CARTO, HAY, LOOM, CAULD, COMP, ...Object.values(CASK), ...Object.values(CHEST), ...Object.values(FURN), ...Object.values(SMOKER)]);

