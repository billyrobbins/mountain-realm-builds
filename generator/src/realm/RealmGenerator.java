package realm;
import org.bukkit.Material;
import org.bukkit.block.Biome;
import org.bukkit.generator.*;
import java.util.*;

/** Paper world generator: vanilla Minecraft terrain, with our landmark zones (Kingsfell, Eldwood Vale, Valcrest, Ironspire, Ashmar) shaped in by hand. */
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
      g.h[k] = c.h; g.det[k] = c.detail; g.water[k] = wl(c); g.ash[k] = "ash".equals(c.region) ? 1 : 0; g.ring[k] = c.ashRing; g.cliff[k] = c.shore > -45 ? c.cliffs : 0; g.bio[k] = M.biome(cx * 16 + i * 4, cz * 16 + j * 4, c);
    }
    return g;
  }
  static double bl(double[] a, int x, int z) { int i = x >> 2, j = z >> 2; double fx = (x & 3) / 4.0, fz = (z & 3) / 4.0;
    int i1 = Math.min(4, i + 1), j1 = Math.min(4, j + 1);
    return (a[i * 5 + j] * (1 - fx) + a[i1 * 5 + j] * fx) * (1 - fz) + (a[i * 5 + j1] * (1 - fx) + a[i1 * 5 + j1] * fx) * fz; }

  /** Vanilla terrain everywhere; inside our landmark zones the column is rebuilt to our shape, blended at the edges. */
  @Override public void generateNoise(WorldInfo w, Random rnd, int cx, int cz, ChunkData d) {
    if (!zoneChunk(cx, cz)) return;
    int minY = d.getMinHeight(), maxY = d.getMaxHeight() - 1; Grid g = grid(cx, cz);
    boolean changed = false;
    for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
      int x = cx * 16 + lx, z = cz * 16 + lz; double t = M.zone(x, z); if (t <= 0) continue; changed = true;
      int yv = maxY; while (yv > minY && !solidish(d.getType(lx, yv, lz))) yv--;
      double hOur = bl(g.h, lx, lz), det = bl(g.det, lx, lz) * t, wlOur = waterAt(g, lx, lz, x, z);
      double h = yv + (hOur - yv) * t, wlv = t > .5 ? wlOur : RealmMap.SEA;
      int top = (int) Math.ceil(Math.max(h + det * 1.6, yv)) + 1, bottom = (int) Math.floor(Math.min(h - det * 1.6, yv - 1)) - 1;
      bottom = Math.max(minY + 1, bottom);
      for (int y = Math.min(maxY, top); y >= bottom; y--) {
        boolean solid;
        if (wlv > h - 4 && y > h - 1) solid = y <= h;
        else solid = (h - y) + det * (D.fbm3(x / 46.0, y / 22.0, z / 46.0, 3) * 1.25 + .35 * D.n3(x / 14.0, y / 10.0, z / 14.0)) > 0;
        Material cur = d.getType(lx, y, lz);
        if (solid) { if (!solidish(cur)) d.setBlock(lx, y, lz, y < 0 ? Material.DEEPSLATE : Material.STONE); }
        else d.setBlock(lx, y, lz, y <= wlv ? Material.WATER : Material.AIR);
      }
      if (M.zone(x, z) > .5) { double volcano = Math.hypot(x - 10000, z - 8000);
        if (volcano < 70) for (int y = (int) h + 1; y <= (int) lavaLevel; y++) d.setBlock(lx, y, lz, Material.LAVA); }
    }
    if (!changed) return;
    // seal: open air beside or under water becomes stone, so water stays put
    for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) for (int y = minY + 1; y <= maxY; y++) {
      if (d.getType(lx, y, lz) != Material.WATER) continue;
      if (d.getType(lx, y - 1, lz) == Material.AIR) d.setBlock(lx, y - 1, lz, Material.STONE);
      if (lx > 0 && d.getType(lx - 1, y, lz) == Material.AIR) d.setBlock(lx - 1, y, lz, Material.STONE);
      if (lx < 15 && d.getType(lx + 1, y, lz) == Material.AIR) d.setBlock(lx + 1, y, lz, Material.STONE);
      if (lz > 0 && d.getType(lx, y, lz - 1) == Material.AIR) d.setBlock(lx, y, lz - 1, Material.STONE);
      if (lz < 15 && d.getType(lx, y, lz + 1) == Material.AIR) d.setBlock(lx, y, lz + 1, Material.STONE);
    }
  }
  static boolean isPlant(Material m) { return m == Material.SEAGRASS || m == Material.TALL_SEAGRASS || m == Material.KELP || m == Material.KELP_PLANT; }
  static boolean solidish(Material m) { return m != Material.AIR && m != Material.WATER && m != Material.LAVA; }
  /** True if any part of this chunk is inside a landmark zone. */
  boolean zoneChunk(int cx, int cz) {
    for (int i = 0; i <= 16; i += 8) for (int j = 0; j <= 16; j += 8) if (M.zone(cx * 16 + i, cz * 16 + j) > 0) return true;
    return M.zone(cx * 16 + 8, cz * 16 + 8) > -1 && near(cx, cz);
  }
  boolean near(int cx, int cz) { // zone edges are warped; check a ring around the chunk too
    for (int i = -16; i <= 32; i += 16) for (int j = -16; j <= 32; j += 16) if (M.zone(cx * 16 + i, cz * 16 + j) > 0) return true;
    return false;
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
    if (!zoneChunk(cx, cz)) return;
    Grid g = grid(cx, cz); int maxY = d.getMaxHeight() - 1;
    for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
      if (M.zone(cx * 16 + lx, cz * 16 + lz) <= 0) continue;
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
    if (sl > 3.5 && M.zone(x, z) > .9) return;                                    // steep: stone looks natural there
    int y = maxY;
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


  /** Structure ground: our exact ground deep inside a zone; vanilla's everywhere else (Paper falls back on this exception). */
  @Override public int getBaseHeight(WorldInfo w, Random rnd, int x, int z, org.bukkit.HeightMap hm) {
    if (M.zone(x, z) < .99) throw new UnsupportedOperationException();
    RealmMap.Col c = M.col(x, z); int ground = (int) Math.floor(c.h) + 1;
    if (hm == org.bukkit.HeightMap.OCEAN_FLOOR || hm == org.bukkit.HeightMap.OCEAN_FLOOR_WG) return ground;
    return Math.max(ground, (int) Math.floor(wl(c)) + 1);
  }
  /** After vanilla caves: clear any cave water left hanging above our reshaped ground. */
  @Override public java.util.List<BlockPopulator> getDefaultPopulators(org.bukkit.World world) {
    return java.util.List.of(new BlockPopulator() {
      @Override public void populate(WorldInfo w, Random r, int cx, int cz, LimitedRegion reg) {
        if (!zoneChunk(cx, cz)) return;
        for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
          int x = cx * 16 + lx, z = cz * 16 + lz; if (M.zone(x, z) <= 0) continue;
          RealmMap.Col c = M.col(x, z); double t = M.zone(x, z), lvl = Math.max(RealmMap.SEA, wl(c));
          // our lakes and rivers: after vanilla caves and features, enforce a clean bed and a full, still water body
          if (t > .9 && c.wet && c.water > c.h + .5) {
            int bed = (int) Math.floor(c.h), top = (int) Math.floor(c.water);
            for (int y = bed - 6; y <= bed; y++) { Material m = reg.getType(x, y, z); if (!solidish(m) || m == Material.GRASS_BLOCK || m == Material.DIRT) reg.setType(x, y, z, y == bed ? (((x * 7 + z * 3) & 7) < 2 ? Material.GRAVEL : Material.SAND) : Material.STONE); }
            for (int y = bed + 1; y <= top; y++) { Material m = reg.getType(x, y, z); if (m != Material.WATER && !isPlant(m)) reg.setType(x, y, z, Material.WATER); }
            for (int y = top + 1; y <= top + 12; y++) { Material m = reg.getType(x, y, z); if (m == Material.WATER || m == Material.GRASS_BLOCK || m == Material.DIRT || m == Material.STONE || m == Material.SAND) reg.setType(x, y, z, Material.AIR); }
            continue;
          }
          for (int y = Math.min(w.getMaxHeight() - 1, 320); y > lvl + 1; y--) {
            Material m = reg.getType(x, y, z);
            if (m == Material.WATER) { boolean below = false; for (int k = 1; k < 4; k++) if (solidish(reg.getType(x, y - k, z))) below = true;
              if (!below || y > c.h + 3) reg.setType(x, y, z, Material.AIR); }
          }
          // seal vanilla cave and ravine cuts under shallow water so lakes don't drain into them
          for (int y = (int) lvl; y > (int) lvl - 25; y--) { if (reg.getType(x, y, z) != Material.WATER) continue;
            for (int k = 1; k <= 3; k++) { Material m = reg.getType(x, y - k, z); if (m == Material.AIR || m == Material.CAVE_AIR) reg.setType(x, y - k, z, Material.STONE); else break; } }
        }
      }
    });
  }
  @Override public BiomeProvider getDefaultBiomeProvider(WorldInfo w) { return new RealmBiomes(M); }
  @Override public boolean shouldGenerateNoise() { return true; }
  @Override public boolean shouldGenerateSurface() { return true; }
  @Override public boolean shouldGenerateBedrock() { return true; }
  @Override public boolean shouldGenerateCaves() { return true; }
  @Override public boolean shouldGenerateDecorations() { return true; }
  @Override public boolean shouldGenerateMobs() { return true; }
  @Override public boolean shouldGenerateStructures() { return true; }
}
