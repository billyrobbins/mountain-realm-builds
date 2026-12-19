package realm;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.AsyncStructureSpawnEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.BoundingBox;
public final class RealmPlugin extends JavaPlugin implements Listener {
  static final RealmMap M = new RealmMap();
  @Override public ChunkGenerator getDefaultWorldGenerator(String worldName, String id) { return new RealmGenerator(); }
  @Override public void onEnable() { getServer().getPluginManager().registerEvents(this, this); }
  /** No vanilla villages, portals, etc. inside our landmark zones: the reshaped ground would bury or strand them. We build those places ourselves. */
  @EventHandler(ignoreCancelled = true) public void onStructure(AsyncStructureSpawnEvent e) {
    if (!"world".equals(e.getWorld().getName())) return;
    BoundingBox b = e.getBoundingBox();
    for (double x = b.getMinX() - 16; x <= b.getMaxX() + 16; x += 8) for (double z = b.getMinZ() - 16; z <= b.getMaxZ() + 16; z += 8)
      if (M.zone(x, z) > 0) { e.setCancelled(true); return; }
  }
}
