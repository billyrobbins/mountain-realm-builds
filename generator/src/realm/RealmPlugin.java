package realm;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.java.JavaPlugin;
public final class RealmPlugin extends JavaPlugin {
  @Override public ChunkGenerator getDefaultWorldGenerator(String worldName, String id) { return new RealmGenerator(); }
}
