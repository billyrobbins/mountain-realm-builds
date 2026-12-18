package realm;
import org.bukkit.block.Biome;
import org.bukkit.generator.*;
import java.util.*;
final class RealmBiomes extends BiomeProvider {
  final RealmMap M;
  RealmBiomes(RealmMap m) { M = m; }
  static final class Entry { RealmMap.Col c; String surface; }
  final ThreadLocal<LinkedHashMap<Long, Entry>> cache = ThreadLocal.withInitial(() -> new LinkedHashMap<Long, Entry>(4096, .75f, true) {
    @Override protected boolean removeEldestEntry(Map.Entry<Long, Entry> e) { return size() > 8192; } });
  @Override public Biome getBiome(WorldInfo w, int x, int y, int z) {
    double t = M.zone(x, z);
    if (t < .5 || (t < .75 && ((x * 7 + z * 13) & 3) == 0)) return w.vanillaBiomeProvider().getBiome(w, x, y, z);
    long key = (((long) (x >> 2)) << 32) ^ ((z >> 2) & 0xffffffffL);
    Entry e = cache.get().get(key);
    if (e == null) { e = new Entry(); e.c = M.col(x, z); e.surface = M.biome(x, z, e.c); cache.get().put(key, e); }
    return Biomes.of(M.caveBiome(x, y, z, e.c, e.surface));
  }
  @Override public List<Biome> getBiomes(WorldInfo w) { LinkedHashSet<Biome> all = new LinkedHashSet<>(Biomes.all()); all.addAll(w.vanillaBiomeProvider().getBiomes(w)); return new ArrayList<>(all); }
}
