package realm;
import org.bukkit.Material;
import org.bukkit.block.Biome;
import org.bukkit.generator.*;
import java.util.*;

/** Paper world generator: our map shapes the land; vanilla still adds surface, caves, ores, trees, structures and mobs. */
public final class RealmGenerator extends ChunkGenerator {
  final RealmMap M = new RealmMap();
  final Noise D = new Noise(9001L), C = new Noise(31337L);
  final double lavaLevel;
  public RealmGenerator() { lavaLevel = M.col(10000, 8000).h + 6; }

  // ---- per-column data on a 4-block grid, bilinear in between ----
  static final class Grid { final double[] h = new double[25], det = new double[25], water = new double[25], ash = new double[25], ring = new double[25], cliff = new double[25]; final String[] bio = new String[25]; }
  Grid grid(int cx, int cz) {
    Grid g = new Grid();
    for (int i = 0; i < 5; i++) for (int j = 0; j < 5; j++) {
      RealmMap.Col c = M.col(cx * 16 + i * 4, cz * 16 + j * 4); int k = i * 5 + j;
      g.h[k] = c.h; g.det[k] = c.detail;
      double[] vf = villageFlat(cx * 16 + i * 4, cz * 16 + j * 4);
      if (vf != null) { g.h[k] = Noise.lerp(vf[0], c.h, vf[1]); g.det[k] = Noise.lerp(vf[0], c.detail, 1.0); } g.water[k] = wl(c); g.ash[k] = "ash".equals(c.region) ? 1 : 0; g.ring[k] = c.ashRing; g.cliff[k] = c.shore > -45 ? c.cliffs : 0; g.bio[k] = M.biome(cx * 16 + i * 4, cz * 16 + j * 4, c);
    }
    return g;
  }
  static double bl(double[] a, int x, int z) { int i = x >> 2, j = z >> 2; double fx = (x & 3) / 4.0, fz = (z & 3) / 4.0;
    int i1 = Math.min(4, i + 1), j1 = Math.min(4, j + 1);
    return (a[i * 5 + j] * (1 - fx) + a[i1 * 5 + j] * fx) * (1 - fz) + (a[i * 5 + j1] * (1 - fx) + a[i1 * 5 + j1] * fx) * fz; }

  @Override public void generateNoise(WorldInfo w, Random rnd, int cx, int cz, ChunkData d) {
    seed = w.getSeed(); int minY = d.getMinHeight(), maxY = d.getMaxHeight() - 1; Grid g = grid(cx, cz); java.util.List<Rav> ravs = ravines(cx, cz);
    // cave fields on a coarse 4x4x4 lattice
    int ny = (maxY - minY) / 4 + 2; double[][][] spa = new double[5][ny][5], spb = new double[5][ny][5], chz = new double[5][ny][5];
    for (int i = 0; i < 5; i++) for (int k = 0; k < ny; k++) for (int j = 0; j < 5; j++) {
      double x = cx * 16 + i * 4, y = minY + k * 4, z = cz * 16 + j * 4;
      spa[i][k][j] = C.n3(x / 95, y / 48, z / 95); spb[i][k][j] = C.n3(x / 95 + 300, y / 48 + 50, z / 95); chz[i][k][j] = C.fbm3(x / 170, y / 75, z / 170, 2);
    }
    for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
      int x = cx * 16 + lx, z = cz * 16 + lz;
      double h = bl(g.h, lx, lz), det = bl(g.det, lx, lz), wl = waterAt(g, lx, lz, x, z);
      int bottom = (int) Math.floor(h - det * 1.6), top = (int) Math.ceil(h + det * 1.6);
      boolean underwater = wl > h + .5;
      double volcano = Math.hypot(x - 10000, z - 8000);
      int surf = minY; Rav rav = null; int ravWater = Integer.MIN_VALUE;
      for (Rav r : ravs) if (r.near(x, z)) { rav = r; ravWater = r.wet ? r.floorY + 2 : Integer.MIN_VALUE; break; }
      for (int y = minY; y <= Math.min(maxY, top); y++) {
        boolean solid;
        if (y <= bottom) solid = true;
        else if (wl > h - 4 && y > h - 1) solid = y <= h;      // under or beside water: no floating blobs or overhangs
        else solid = (h - y) + det * (D.fbm3(x / 46.0, y / 22.0, z / 46.0, 3) * 1.25 + .35 * D.n3(x / 14.0, y / 10.0, z / 14.0)) > 0;
        if (!solid) continue;
        if (rav != null && carved(rav, x, y, z)) { if (y <= ravWater) d.setBlock(lx, y, lz, Material.WATER); continue; }
        // caves
        if (y > minY + 4 && y < h - (underwater ? 16 : 7)) {
          double fy = (y - minY) / 4.0; int k = (int) fy; double ty = fy - k, tx = lx / 4.0, tz = lz / 4.0;
          int i = lx >> 2, j = lz >> 2; double fx = tx - i, fz = tz - j;
          double a = tri(spa, i, k, j, fx, ty, fz), b = tri(spb, i, k, j, fx, ty, fz), ch = tri(chz, i, k, j, fx, ty, fz);
          double depthFade = Math.min(1, (h - y) / 30.0);
          boolean tunnel = a * a + b * b < .0042 * (.6 + .4 * depthFade);
          boolean cavern = ch > .36 - .05 * Math.max(0, Math.min(1, (40 - y) / 80.0)) && y < h - 22;
          if (tunnel || cavern) { if (y < -54) d.setBlock(lx, y, lz, Material.LAVA); continue; }
        }
        d.setBlock(lx, y, lz, y < -6 || (y < 2 && ((x * 31 + y * 17 + z * 7) & 7) < (2 - y) + 4) ? Material.DEEPSLATE : Material.STONE);
        surf = y;
      }
      // surface water (sea, rivers, lakes)
      // fill every open block from the water level down to the first solid block (no dry pockets under overhangs)
      if (rav == null) for (int y = Math.min(maxY, (int) Math.floor(wl)); y > minY && d.getType(lx, y, lz) == Material.AIR; y--) d.setBlock(lx, y, lz, Material.WATER);
      // volcano crater lava
      if (volcano < 70) for (int y = surf + 1; y <= (int) lavaLevel; y++) d.setBlock(lx, y, lz, Material.LAVA);
    }
    // seal: any open air beside or under water becomes stone, so water stays put (no stray waterfalls)
    for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
      for (int y = minY + 1; y <= maxY; y++) {
        if (d.getType(lx, y, lz) != Material.WATER) continue;
        if (d.getType(lx, y - 1, lz) == Material.AIR) d.setBlock(lx, y - 1, lz, Material.STONE);
        if (lx > 0 && d.getType(lx - 1, y, lz) == Material.AIR) d.setBlock(lx - 1, y, lz, Material.STONE);
        if (lx < 15 && d.getType(lx + 1, y, lz) == Material.AIR) d.setBlock(lx + 1, y, lz, Material.STONE);
        if (lz > 0 && d.getType(lx, y, lz - 1) == Material.AIR) d.setBlock(lx, y, lz - 1, Material.STONE);
        if (lz < 15 && d.getType(lx, y, lz + 1) == Material.AIR) d.setBlock(lx, y, lz + 1, Material.STONE);
      }
    }
  }
  /** Water level: interpolated where all four corners agree; computed exactly at the edges of raised lakes, so water never floats at in-between heights. */
  double waterAt(Grid g, int lx, int lz, int x, int z) {
    int i = lx >> 2, j = lz >> 2, i1 = Math.min(4, i + 1), j1 = Math.min(4, j + 1);
    double a = g.water[i * 5 + j], b = g.water[i1 * 5 + j], c = g.water[i * 5 + j1], e = g.water[i1 * 5 + j1];
    if (Math.max(Math.max(a, b), Math.max(c, e)) - Math.min(Math.min(a, b), Math.min(c, e)) < .5) return a;
    return wl(M.col(x, z));
  }
  /** Water level of a column: seas, rivers and lakes. */
  static double wl(RealmMap.Col c) { return c.wet || c.sea > 0 ? c.water : RealmMap.SEA; }
  static double tri(double[][][] f, int i, int k, int j, double fx, double fy, double fz) {
    int i1 = Math.min(4, i + 1), j1 = Math.min(4, j + 1), k1 = Math.min(f[0].length - 1, k + 1);
    double c00 = f[i][k][j] * (1 - fx) + f[i1][k][j] * fx, c01 = f[i][k][j1] * (1 - fx) + f[i1][k][j1] * fx;
    double c10 = f[i][k1][j] * (1 - fx) + f[i1][k1][j] * fx, c11 = f[i][k1][j1] * (1 - fx) + f[i1][k1][j1] * fx;
    return (c00 * (1 - fz) + c01 * fz) * (1 - fy) + (c10 * (1 - fz) + c11 * fz) * fy;
  }

  /** Runs after vanilla surface rules: ash lands, black peaks, white sea cliffs. */
  @Override public void generateSurface(WorldInfo w, Random rnd, int cx, int cz, ChunkData d) {
    seed = w.getSeed(); Grid g = grid(cx, cz); int maxY = d.getMaxHeight() - 1; java.util.List<Rav> ravs = ravines(cx, cz);
    for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
      Rav rav = null; for (Rav r : ravs) if (r.near(cx * 16 + lx, cz * 16 + lz)) { rav = r; break; }
      if (rav != null) {   // ravine walls and floor are bare rock, like a real ravine
        int top = (int) Math.min(maxY, bl(g.h, lx, lz) + bl(g.det, lx, lz) * 1.7 + 2), keep = (int) bl(g.h, lx, lz) - 3;
        for (int y = Math.min(top, keep); y >= rav.floorY - 1; y--) { Material t = d.getType(lx, y, lz);
          if (t == Material.GRASS_BLOCK || t == Material.DIRT || t == Material.COARSE_DIRT || t == Material.PODZOL || t == Material.ROOTED_DIRT || t == Material.MOSS_BLOCK || t == Material.SNOW_BLOCK || t == Material.MUD)
            d.setBlock(lx, y, lz, y < 0 ? Material.DEEPSLATE : (((cx * 16 + lx) * 31 + y * 7 + (cz * 16 + lz) * 17) & 15) == 0 ? Material.GRAVEL : Material.STONE); }
        continue;
      }
      double ash = bl(g.ash, lx, lz), ring = bl(g.ring, lx, lz), cliff = bl(g.cliff, lx, lz);
      if (ash < .5 && ring < .35 && cliff < .3) { cover(g, d, lx, lz, cx * 16 + lx, cz * 16 + lz, maxY); continue; }
      int x = cx * 16 + lx, z = cz * 16 + lz;
      int start = (int) Math.min(maxY, bl(g.h, lx, lz) + bl(g.det, lx, lz) * 1.7 + 2), depth = 0;
      for (int y = start; y > 40 && depth < 4; y--) {
        Material t = d.getType(lx, y, lz);
        if (t == Material.AIR || t == Material.WATER || t == Material.LAVA) { if (depth > 0) depth = 4; continue; }
        if (ash >= .5 || ring >= .35) {
          double n = D.fbm3(x / 31.0, y / 9.0, z / 31.0, 3) * 1.4 + ((x * 73856093 ^ z * 19349663 ^ y * 83492791) & 15) / 60.0 - .12;
          Material m = ring >= .35 && y > 110 ? (n > .25 ? Material.BASALT : Material.BLACKSTONE)
            : n > .62 ? Material.MAGMA_BLOCK : n > .2 ? Material.BASALT : n > -.05 ? Material.BLACKSTONE : n > -.3 ? Material.TUFF : n > -.45 ? Material.GRAVEL : Material.SMOOTH_BASALT;
          d.setBlock(lx, y, lz, m);
        } else if (cliff >= .3 && y > 64) {
          Material m = ((y / 3) & 3) == 0 ? Material.DIORITE : Material.CALCITE;
          if (t == Material.STONE || t == Material.ANDESITE || t == Material.GRAVEL) d.setBlock(lx, y, lz, m);
        }
        depth++;
      }
    }
  }


  static boolean bare(Material t) { return t == Material.STONE || t == Material.DEEPSLATE || t == Material.ANDESITE || t == Material.DIORITE || t == Material.TUFF; }
  /** Vanilla surface rules skip columns where our ground is lower than vanilla expected, leaving bare stone. Give gentle exposed stone the right top layer for its biome. */
  void cover(Grid g, ChunkData d, int lx, int lz, int x, int z, int maxY) {
    String b = g.bio[((lx + 2) >> 2) * 5 + ((lz + 2) >> 2)];
    if (b.endsWith("PEAKS") || b.equals("STONY_SHORE") || b.equals("WINDSWEPT_GRAVELLY_HILLS")) return;
    double h0 = bl(g.h, lx, lz), sl = Math.max(Math.abs(bl(g.h, Math.min(15, lx + 1), lz) - bl(g.h, Math.max(0, lx - 1), lz)), Math.abs(bl(g.h, lx, Math.min(15, lz + 1)) - bl(g.h, lx, Math.max(0, lz - 1))));
    if (sl > 3.5) return;                                    // steep: stone looks natural there
    int y = (int) Math.min(maxY, h0 + bl(g.det, lx, lz) * 1.7 + 2);
    while (y > 0 && (d.getType(lx, y, lz) == Material.AIR)) y--;
    boolean wet = false;
    while (y > 0 && d.getType(lx, y, lz) == Material.WATER) { y--; wet = true; }
    if (y <= 0 || !bare(d.getType(lx, y, lz))) return;
    long hh = x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL; hh ^= hh >>> 29; hh *= 0xBF58476D1CE4E5B9L; hh ^= hh >>> 32; int hash = (int) (hh & 15);
    boolean patch = D.n3(x / 7.0, 5.5, z / 7.0) > .25;
    Material top, under; int n = 3;
    if (wet) { top = b.contains("OCEAN") && y < 46 ? Material.GRAVEL : b.equals("MANGROVE_SWAMP") ? Material.MUD : patch ? (hash < 13 ? Material.GRAVEL : Material.CLAY) : Material.SAND; under = top == Material.SAND ? Material.SAND : top; n = 2; }
    else if (b.equals("DESERT") || b.equals("BEACH")) { top = Material.SAND; under = Material.SAND; n = 4; }
    else if (b.contains("BADLANDS")) { top = Material.RED_SAND; under = Material.TERRACOTTA; n = 4; }
    else if (b.equals("MUSHROOM_FIELDS")) { top = Material.MYCELIUM; under = Material.DIRT; }
    else if (b.equals("MANGROVE_SWAMP")) { top = Material.MUD; under = Material.MUD; }
    else if (b.startsWith("OLD_GROWTH") && b.contains("TAIGA")) { top = !patch ? Material.PODZOL : Material.COARSE_DIRT; under = Material.DIRT; }
    else if (b.equals("SNOWY_SLOPES")) { top = Material.SNOW_BLOCK; under = Material.SNOW_BLOCK; n = 2; }
    else if (b.equals("SNOWY_BEACH")) { top = Material.SAND; under = Material.SAND; }
    else if (b.equals("WINDSWEPT_SAVANNA") || b.equals("WINDSWEPT_HILLS")) { top = patch ? Material.COARSE_DIRT : Material.GRASS_BLOCK; under = Material.DIRT; }
    else { top = Material.GRASS_BLOCK; under = Material.DIRT; }
    d.setBlock(lx, y, lz, top);
    for (int i = 1; i <= n && bare(d.getType(lx, y - i, lz)); i++) d.setBlock(lx, y - i, lz, under);
    if (top == Material.SAND && !wet) for (int i = n + 1; i <= n + 2 && bare(d.getType(lx, y - i, lz)); i++) d.setBlock(lx, y - i, lz, Material.SANDSTONE);
  }


  // ---------- seed-dependent features ----------
  volatile long seed;
  /** A short, deep Minecraft-style ravine: a curved slot with near-vertical rock walls, sometimes a little water on the floor. */
  static final class Rav { double x, z, ux, uz, L, hw, bend; int floorY; boolean wet;
    boolean near(double px, double pz) { double rx = px - x, rz = pz - z, u = rx * ux + rz * uz; if (Math.abs(u) >= L) return false;
      double v = -rx * uz + rz * ux - bend * (1 - (u / L) * (u / L)); return Math.abs(v) < hw * 1.35 + 1; } }
  static final Rav NONE = new Rav();
  final java.util.concurrent.ConcurrentHashMap<Long, Rav> ravCells = new java.util.concurrent.ConcurrentHashMap<>();
  static final int RCELL = 448;
  Rav ravCell(int i, int j) {
    long key = ((long) i << 32) ^ (j & 0xffffffffL);
    return ravCells.computeIfAbsent(key, k -> {
      Random r = new Random(seed * 31 + i * 341873128712L + j * 132897987541L + 77);
      if (r.nextDouble() > .42) return NONE;
      Rav v = new Rav(); v.x = (i + .15 + .7 * r.nextDouble()) * RCELL; v.z = (j + .15 + .7 * r.nextDouble()) * RCELL;
      double a = r.nextDouble() * Math.PI; v.ux = Math.cos(a); v.uz = Math.sin(a);
      v.L = 55 + r.nextDouble() * 85; v.hw = 3.5 + r.nextDouble() * 3.5; v.bend = (r.nextDouble() - .5) * 40; v.wet = r.nextDouble() < .4;
      RealmMap.Col c = M.col(v.x, v.z);
      if (c.wet || c.sea > 0 || c.h < 68 || c.h > 150 || c.shore > -250) return NONE;
      for (Object[] cap : RealmMap.CAPITALS) if (Math.hypot(v.x - ((Number) cap[1]).doubleValue(), v.z - ((Number) cap[2]).doubleValue()) < 520) return NONE;
      if (Math.hypot(v.x - 8200, v.z + 9400) < 1700 || Math.hypot(v.x + 1250, v.z + 2400) < 500) return NONE;
      if (villageFlat(v.x, v.z) != null) return NONE;
      v.floorY = (int) Math.max(-20, c.h - 32 - r.nextDouble() * 28);
      return v; });
  }
  java.util.List<Rav> ravines(int cx, int cz) {
    java.util.List<Rav> out = new java.util.ArrayList<>(2);
    int i0 = Math.floorDiv(cx * 16 - 200, RCELL), i1 = Math.floorDiv(cx * 16 + 216, RCELL), j0 = Math.floorDiv(cz * 16 - 200, RCELL), j1 = Math.floorDiv(cz * 16 + 216, RCELL);
    for (int i = i0; i <= i1; i++) for (int j = j0; j <= j1; j++) { Rav r = ravCell(i, j); if (r == NONE) continue;
      if (Math.abs(r.x - cx * 16 - 8) < r.L + 40 && Math.abs(r.z - cz * 16 - 8) < r.L + 40) out.add(r); }
    return out;
  }
  boolean carved(Rav r, int x, int y, int z) {
    double rx = x - r.x, rz = z - r.z, u = rx * r.ux + rz * r.uz; if (Math.abs(u) >= r.L) return false;
    double v = -rx * r.uz + rz * r.ux - r.bend * (1 - (u / r.L) * (u / r.L));
    double mid = Math.max(0, 1 - Math.abs((y - r.floorY) - 22) / 40.0);          // a bit wider part-way down, like vanilla ravines
    double wd = r.hw * Math.sqrt(1 - Math.pow(u / r.L, 4)) * (1 + .3 * mid + .28 * D.n3(x / 11.0, y / 7.0, z / 11.0));
    if (wd <= 0 || Math.abs(v) >= wd) return false;
    return y > r.floorY + 70 * Math.pow(Math.abs(v) / wd, 4) + 60 * Math.pow(Math.abs(u) / r.L, 6);
  }

  /** Vanilla village spots (same spacing/salt as vanilla) get a level pad, so houses don't hang off hillsides. Returns {weight, height} or null. */
  final java.util.concurrent.ConcurrentHashMap<Long, double[]> villCells = new java.util.concurrent.ConcurrentHashMap<>();
  static final java.util.Set<String> VILLAGE_BIOMES = java.util.Set.of("PLAINS", "MEADOW", "DESERT", "SAVANNA", "TAIGA", "SNOWY_PLAINS");
  double[] villCell(int i, int j) {
    long key = ((long) i << 32) ^ (j & 0xffffffffL);
    return villCells.computeIfAbsent(key, k -> {
      Random r = new Random(i * 341873128712L + j * 132897987541L + seed + 10387312L);
      int ox = r.nextInt(26), oz = r.nextInt(26);
      double x = (i * 34 + ox) * 16, z = (j * 34 + oz) * 16;
      RealmMap.Col c = M.col(x, z);
      if (c.wet || c.sea > 0 || !VILLAGE_BIOMES.contains(M.biome(x, z, c))) return new double[0];
      return new double[]{x, z, Math.round(c.h)}; });
  }
  double[] villageFlat(double x, double z) {
    int ci = Math.floorDiv((int) Math.floor(x), 544), cj = Math.floorDiv((int) Math.floor(z), 544);
    for (int i = ci - 1; i <= ci + 1; i++) for (int j = cj - 1; j <= cj + 1; j++) {
      double[] v = villCell(i, j); if (v.length == 0) continue;
      double dd = Math.hypot(x - v[0], z - v[1]); if (dd < 140) return new double[]{RealmMap.smooth((140 - dd) / 60), v[2]};
    }
    return null;
  }

  /** Ground height for structure placement (villages, temples...), so they sit on our terrain instead of vanilla's. */
  @Override public int getBaseHeight(WorldInfo w, Random rnd, int x, int z, org.bukkit.HeightMap hm) {
    // the exact top block generateNoise will make here (same grid, same 3D detail), so structures sit on the real ground
    seed = w.getSeed(); int cx = Math.floorDiv(x, 16), cz = Math.floorDiv(z, 16), lx = x - cx * 16, lz = z - cz * 16;
    Rav rav = null; for (Rav r : ravines(cx, cz)) if (r.near(x, z)) { rav = r; break; }
    long key = ((long) cx << 32) ^ (cz & 0xffffffffL); Object[] cg = gridCache.get();
    Grid g; if (cg[0] != null && (Long) cg[0] == key) g = (Grid) cg[1]; else { g = grid(cx, cz); cg[0] = key; cg[1] = g; }
    double h = bl(g.h, lx, lz), det = bl(g.det, lx, lz), wl = waterAt(g, lx, lz, x, z);
    int top = (int) Math.ceil(h + det * 1.6), bottom = (int) Math.floor(h - det * 1.6), ground = bottom + 1;
    for (int y = top; y > bottom; y--) {
      boolean solid = (wl > h - 4 && y > h - 1) ? y <= h
        : (h - y) + det * (D.fbm3(x / 46.0, y / 22.0, z / 46.0, 3) * 1.25 + .35 * D.n3(x / 14.0, y / 10.0, z / 14.0)) > 0;
      if (solid && rav != null && carved(rav, x, y, z)) solid = false;
      if (solid) { ground = y + 1; break; }
    }
    if (hm == org.bukkit.HeightMap.OCEAN_FLOOR || hm == org.bukkit.HeightMap.OCEAN_FLOOR_WG) return ground;
    return Math.max(ground, (int) Math.floor(wl) + 1);
  }
  final ThreadLocal<Object[]> gridCache = ThreadLocal.withInitial(() -> new Object[2]);
  @Override public BiomeProvider getDefaultBiomeProvider(WorldInfo w) { return new RealmBiomes(M); }
  @Override public boolean shouldGenerateNoise() { return false; }
  @Override public boolean shouldGenerateSurface() { return true; }
  @Override public boolean shouldGenerateBedrock() { return true; }
  @Override public boolean shouldGenerateCaves() { return false; }   // vanilla carvers use vanilla water levels: floating water. We carve our own caves.
  @Override public boolean shouldGenerateDecorations() { return true; }
  @Override public boolean shouldGenerateMobs() { return true; }
  @Override public boolean shouldGenerateStructures() { return true; }
}
