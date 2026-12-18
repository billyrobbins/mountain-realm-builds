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
  static final class Grid { final double[] h = new double[25], det = new double[25], water = new double[25], ash = new double[25], ring = new double[25], cliff = new double[25]; }
  Grid grid(int cx, int cz) {
    Grid g = new Grid();
    for (int i = 0; i < 5; i++) for (int j = 0; j < 5; j++) {
      RealmMap.Col c = M.col(cx * 16 + i * 4, cz * 16 + j * 4); int k = i * 5 + j;
      g.h[k] = c.h; g.det[k] = c.detail; g.water[k] = c.wet || c.sea > 0 ? c.water : RealmMap.SEA; g.ash[k] = "ash".equals(c.region) ? 1 : 0; g.ring[k] = c.ashRing; g.cliff[k] = c.shore > -45 ? c.cliffs : 0;
    }
    return g;
  }
  static double bl(double[] a, int x, int z) { int i = x >> 2, j = z >> 2; double fx = (x & 3) / 4.0, fz = (z & 3) / 4.0;
    int i1 = Math.min(4, i + 1), j1 = Math.min(4, j + 1);
    return (a[i * 5 + j] * (1 - fx) + a[i1 * 5 + j] * fx) * (1 - fz) + (a[i * 5 + j1] * (1 - fx) + a[i1 * 5 + j1] * fx) * fz; }

  @Override public void generateNoise(WorldInfo w, Random rnd, int cx, int cz, ChunkData d) {
    int minY = d.getMinHeight(), maxY = d.getMaxHeight() - 1; Grid g = grid(cx, cz);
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
      int surf = minY;
      for (int y = minY; y <= Math.min(maxY, top); y++) {
        boolean solid;
        if (y <= bottom) solid = true;
        else if (wl > h - 4 && y > h - 1) solid = y <= h;      // under or beside water: no floating blobs or overhangs
        else solid = (h - y) + det * (D.fbm3(x / 46.0, y / 22.0, z / 46.0, 3) * 1.25 + .35 * D.n3(x / 14.0, y / 10.0, z / 14.0)) > 0;
        if (!solid) continue;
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
      for (int y = Math.min(maxY, (int) Math.floor(wl)); y > minY && d.getType(lx, y, lz) == Material.AIR; y--) d.setBlock(lx, y, lz, Material.WATER);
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
    RealmMap.Col col = M.col(x, z); return col.wet || col.sea > 0 ? col.water : RealmMap.SEA;
  }
  static double tri(double[][][] f, int i, int k, int j, double fx, double fy, double fz) {
    int i1 = Math.min(4, i + 1), j1 = Math.min(4, j + 1), k1 = Math.min(f[0].length - 1, k + 1);
    double c00 = f[i][k][j] * (1 - fx) + f[i1][k][j] * fx, c01 = f[i][k][j1] * (1 - fx) + f[i1][k][j1] * fx;
    double c10 = f[i][k1][j] * (1 - fx) + f[i1][k1][j] * fx, c11 = f[i][k1][j1] * (1 - fx) + f[i1][k1][j1] * fx;
    return (c00 * (1 - fz) + c01 * fz) * (1 - fy) + (c10 * (1 - fz) + c11 * fz) * fy;
  }

  /** Runs after vanilla surface rules: ash lands, black peaks, white sea cliffs. */
  @Override public void generateSurface(WorldInfo w, Random rnd, int cx, int cz, ChunkData d) {
    Grid g = grid(cx, cz); int maxY = d.getMaxHeight() - 1;
    for (int lx = 0; lx < 16; lx++) for (int lz = 0; lz < 16; lz++) {
      double ash = bl(g.ash, lx, lz), ring = bl(g.ring, lx, lz), cliff = bl(g.cliff, lx, lz);
      if (ash < .5 && ring < .35 && cliff < .3) continue;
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

  /** Ground height for structure placement (villages, temples...), so they sit on our terrain instead of vanilla's. */
  @Override public int getBaseHeight(WorldInfo w, Random rnd, int x, int z, org.bukkit.HeightMap hm) {
    RealmMap.Col c = M.col(x, z); int ground = (int) Math.floor(c.h) + 1;
    if (hm == org.bukkit.HeightMap.OCEAN_FLOOR || hm == org.bukkit.HeightMap.OCEAN_FLOOR_WG) return ground;
    double wl = c.wet || c.sea > 0 ? c.water : RealmMap.SEA;
    return Math.max(ground, (int) Math.floor(wl) + 1);
  }
  @Override public BiomeProvider getDefaultBiomeProvider(WorldInfo w) { return new RealmBiomes(M); }
  @Override public boolean shouldGenerateNoise() { return false; }
  @Override public boolean shouldGenerateSurface() { return true; }
  @Override public boolean shouldGenerateBedrock() { return true; }
  @Override public boolean shouldGenerateCaves() { return true; }
  @Override public boolean shouldGenerateDecorations() { return true; }
  @Override public boolean shouldGenerateMobs() { return true; }
  @Override public boolean shouldGenerateStructures() { return true; }
}
