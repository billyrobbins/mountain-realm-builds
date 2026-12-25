package realmhavens;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Capital safe havens: reads WorldGuard regions by reflection (no compile dependency). */
public class RealmHavens extends JavaPlugin implements Listener {
    private Set<String> capitals = new HashSet<>();
    private Set<String> dangers = new HashSet<>();
    private int dangerPriority = 10;
    private boolean noHunger, noFall, noTarget, noHotFloor;
    private boolean wgOk;
    private Method mGetInstance, mGetPlatform, mGetContainer, mCreateQuery, mAdaptLoc, mGetApplicable, mId, mPrio;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        load();
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("RealmHavens: " + capitals.size() + " capital regions, wg=" + wgOk);
    }

    private void load() {
        reloadConfig();
        capitals = new HashSet<>(getConfig().getStringList("capitals"));
        dangers = new HashSet<>(getConfig().getStringList("danger-regions"));
        dangerPriority = getConfig().getInt("danger-priority", 10);
        noHunger = getConfig().getBoolean("no-hunger-loss", true);
        noFall = getConfig().getBoolean("no-fall-damage", true);
        noHotFloor = getConfig().getBoolean("no-hot-floor-damage", true);
        noTarget = getConfig().getBoolean("monsters-ignore-players", true);
        try {
            ClassLoader cl = getServer().getPluginManager().getPlugin("WorldGuard").getClass().getClassLoader();
            Class<?> wg = Class.forName("com.sk89q.worldguard.WorldGuard", true, cl);
            mGetInstance = wg.getMethod("getInstance");
            Object inst = mGetInstance.invoke(null);
            mGetPlatform = inst.getClass().getMethod("getPlatform");
            Object platform = mGetPlatform.invoke(inst);
            mGetContainer = platform.getClass().getMethod("getRegionContainer");
            Object container = mGetContainer.invoke(platform);
            mCreateQuery = container.getClass().getMethod("createQuery");
            Class<?> adapter = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter", true,
                    getServer().getPluginManager().getPlugin("WorldEdit") != null
                            ? getServer().getPluginManager().getPlugin("WorldEdit").getClass().getClassLoader() : cl);
            mAdaptLoc = adapter.getMethod("adapt", Location.class);
            Object query = mCreateQuery.invoke(container);
            Class<?> weLoc = Class.forName("com.sk89q.worldedit.util.Location", true, adapter.getClassLoader());
            mGetApplicable = null;
            for (Method m : query.getClass().getMethods())
                if (m.getName().equals("getApplicableRegions") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isAssignableFrom(weLoc)) { mGetApplicable = m; break; }
            Class<?> pr = Class.forName("com.sk89q.worldguard.protection.regions.ProtectedRegion", true, cl);
            mId = pr.getMethod("getId");
            mPrio = pr.getMethod("getPriority");
            wgOk = mGetApplicable != null;
        } catch (Throwable t) {
            wgOk = false;
            getLogger().warning("WorldGuard link failed: " + t);
        }
    }

    /** true when the location is inside a capital and outside every danger area. */
    private boolean isHaven(Location loc) {
        if (!wgOk || loc == null || loc.getWorld() == null) return false;
        try {
            Object platform = mGetPlatform.invoke(mGetInstance.invoke(null));
            Object container = mGetContainer.invoke(platform);
            Object query = mCreateQuery.invoke(container);
            Object set = mGetApplicable.invoke(query, mAdaptLoc.invoke(null, loc));
            boolean cap = false;
            for (Object r : (Iterable<?>) set) {
                String id = (String) mId.invoke(r);
                int p = (Integer) mPrio.invoke(r);
                if (p >= dangerPriority || dangers.contains(id)) return false;
                if (capitals.contains(id)) cap = true;
            }
            return cap;
        } catch (Throwable t) {
            return false;
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (!noHunger || !(e.getEntity() instanceof Player p)) return;
        if (e.getFoodLevel() < p.getFoodLevel() && isHaven(p.getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        EntityDamageEvent.DamageCause c = e.getCause();
        boolean covered = (noFall && c == EntityDamageEvent.DamageCause.FALL)
                || (noHotFloor && c == EntityDamageEvent.DamageCause.HOT_FLOOR);
        if (covered && isHaven(p.getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (!noTarget || !(e.getEntity() instanceof Monster) || !(e.getTarget() instanceof Player p)) return;
        if (isHaven(p.getLocation())) e.setCancelled(true);
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (a.length > 0 && a[0].equalsIgnoreCase("reload") && s.hasPermission("realmhavens.admin")) {
            load();
            s.sendMessage("RealmHavens reloaded, wg=" + wgOk);
            return true;
        }
        if (s instanceof Player p) {
            s.sendMessage(isHaven(p.getLocation()) ? "You are in a safe haven." : "This is not a safe haven.");
        }
        return true;
    }
}
