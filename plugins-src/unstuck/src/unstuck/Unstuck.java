package unstuck;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** /unstuck: moves a trapped player to the nearest safe, dry, open ground they can walk away from. */
public class Unstuck extends JavaPlugin implements Listener {
    private static final Set<String> GROUND = Set.of(
            "GRASS_BLOCK", "DIRT", "COARSE_DIRT", "ROOTED_DIRT", "PODZOL", "MYCELIUM", "DIRT_PATH",
            "MOSS_BLOCK", "PALE_MOSS_BLOCK", "MUD", "PACKED_MUD", "MUD_BRICKS", "GRAVEL", "SAND", "RED_SAND",
            "SANDSTONE", "SNOW_BLOCK", "PACKED_ICE", "ICE", "STONE", "ANDESITE", "DIORITE", "GRANITE",
            "DEEPSLATE", "TUFF", "COBBLESTONE", "MOSSY_COBBLESTONE", "STONE_BRICKS", "MOSSY_STONE_BRICKS",
            "CRACKED_STONE_BRICKS", "SMOOTH_STONE", "POLISHED_ANDESITE", "POLISHED_DIORITE",
            "POLISHED_DEEPSLATE", "DEEPSLATE_BRICKS", "DEEPSLATE_TILES", "COBBLED_DEEPSLATE",
            "BLACKSTONE", "POLISHED_BLACKSTONE_BRICKS", "BASALT", "SMOOTH_BASALT", "TERRACOTTA",
            "CALCITE", "BRICKS", "QUARTZ_BLOCK", "SMOOTH_QUARTZ");
    private static final Set<String> HAZARD = Set.of(
            "FIRE", "SOUL_FIRE", "LAVA", "WATER", "POWDER_SNOW", "SWEET_BERRY_BUSH", "COBWEB",
            "NETHER_PORTAL", "END_PORTAL", "CACTUS", "WITHER_ROSE", "BUBBLE_COLUMN", "KELP",
            "KELP_PLANT", "SEAGRASS", "TALL_SEAGRASS");

    private final Map<UUID, Long> ready = new HashMap<>();
    private final Map<UUID, Long> hurt = new HashMap<>();
    private final Set<UUID> waiting = new HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        // WorldEdit also registers /unstuck (its own, permission-locked one): take the plain name back
        Bukkit.getScheduler().runTask(this, () -> {
            Bukkit.getCommandMap().getKnownCommands().put("unstuck", getCommand("unstuck"));
            for (Player p : Bukkit.getOnlinePlayers()) p.updateCommands();
        });
        getLogger().info("Unstuck ready, regions=" + (regions(Bukkit.getWorlds().get(0).getSpawnLocation()) >= 0));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player p) hurt.put(p.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlayerCommand(PlayerCommandPreprocessEvent e) {
        String m = ours(e.getMessage().substring(1));
        if (m != null) e.setMessage("/" + m);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onConsoleCommand(ServerCommandEvent e) {
        String m = ours(e.getCommand());
        if (m != null) e.setCommand(m);
    }

    /** "unstuck ..." or "stuck ..." pointed at this plugin; null for anything else (//unstuck stays WorldEdit's). */
    private static String ours(String line) {
        String[] part = line.split(" ", 2);
        if (!part[0].equalsIgnoreCase("unstuck") && !part[0].equalsIgnoreCase("stuck")) return null;
        return "unstuck:unstuck" + (part.length > 1 ? " " + part[1] : "");
    }

    /** highest WorldGuard region priority at a spot; 0 when none, -1 when WorldGuard cannot be read. */
    private int regions(Location loc) {
        try {
            Plugin wgp = getServer().getPluginManager().getPlugin("WorldGuard");
            Plugin wep = getServer().getPluginManager().getPlugin("WorldEdit");
            if (wep == null) wep = getServer().getPluginManager().getPlugin("FastAsyncWorldEdit");
            ClassLoader cl = wgp.getClass().getClassLoader();
            Class<?> wg = Class.forName("com.sk89q.worldguard.WorldGuard", true, cl);
            Object inst = wg.getMethod("getInstance").invoke(null);
            Object platform = inst.getClass().getMethod("getPlatform").invoke(inst);
            Object container = platform.getClass().getMethod("getRegionContainer").invoke(platform);
            Object query = container.getClass().getMethod("createQuery").invoke(container);
            Class<?> adapter = Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter", true,
                    wep != null ? wep.getClass().getClassLoader() : cl);
            Object weLoc = adapter.getMethod("adapt", Location.class).invoke(null, loc);
            for (Method m : query.getClass().getMethods()) {
                if (m.getName().equals("getApplicableRegions") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isInstance(weLoc)) {
                    int top = 0;
                    for (Object r : (Iterable<?>) m.invoke(query, weLoc))
                        top = Math.max(top, (Integer) r.getClass().getMethod("getPriority").invoke(r));
                    return top;
                }
            }
            return -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    private boolean inGameArea(Location l) {
        var sec = getConfig().getConfigurationSection("blocked");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                List<Integer> b = sec.getIntegerList(k);
                if (b.size() != 6) continue;
                int x = l.getBlockX(), y = l.getBlockY(), z = l.getBlockZ();
                if (x >= b.get(0) && y >= b.get(1) && z >= b.get(2) && x <= b.get(3) && y <= b.get(4) && z <= b.get(5))
                    return true;
            }
        }
        return regions(l) >= getConfig().getInt("game-region-priority", 10);
    }

    /** true while the player is signed up to a game that is not tied to one region. */
    private boolean inGame(Player p) {
        try {
            Plugin side = getServer().getPluginManager().getPlugin("SideGames");
            if (side != null && side.isEnabled()) {
                Method m = side.getClass().getDeclaredMethod("busy", UUID.class);
                m.setAccessible(true);
                if ((Boolean) m.invoke(side, p.getUniqueId())) return true;
            }
        } catch (Throwable t) {
            getLogger().warning("SideGames check failed: " + t);
        }
        try {
            Plugin raid = getServer().getPluginManager().getPlugin("AshmarRaid");
            if (raid != null && raid.isEnabled()) {
                Field f = raid.getClass().getDeclaredField("party");
                f.setAccessible(true);
                if (((Collection<?>) f.get(raid)).contains(p.getUniqueId())) return true;
            }
        } catch (Throwable t) {
            getLogger().warning("AshmarRaid check failed: " + t);
        }
        return false;
    }

    // ---- finding the spot ----

    private static boolean open(Block b) {
        return b.isPassable() && !b.isLiquid() && !HAZARD.contains(b.getType().name());
    }

    /** can a player stand with their feet in this block? */
    private static boolean standable(World w, int x, int y, int z) {
        if (y <= w.getMinHeight() || y >= w.getMaxHeight() - 2) return false;
        Block below = w.getBlockAt(x, y - 1, z);
        String n = below.getType().name();
        if (below.isPassable() || n.endsWith("_FENCE") || n.endsWith("_WALL") || n.endsWith("FENCE_GATE")
                || n.equals("MAGMA_BLOCK") || n.endsWith("CAMPFIRE")) return false;
        return open(w.getBlockAt(x, y, z)) && open(w.getBlockAt(x, y + 1, z));
    }

    /** flood fill on foot (step up 1, drop up to 3): true when it gets far enough from the start. */
    private static boolean walksOut(World w, int sx, int sy, int sz, int far, Set<Long> dead) {
        ArrayDeque<int[]> q = new ArrayDeque<>();
        Set<Long> seen = new HashSet<>();
        q.add(new int[] {sx, sy, sz});
        seen.add(key(sx, sy, sz));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty() && seen.size() < 4000) {
            int[] c = q.poll();
            if (Math.max(Math.abs(c[0] - sx), Math.abs(c[2] - sz)) >= far) return true;
            for (int[] d : dirs) {
                int nx = c[0] + d[0], nz = c[2] + d[1];
                for (int dy = 1; dy >= -3; dy--) {
                    int ny = c[1] + dy;
                    if (dy == 1 && !open(w.getBlockAt(c[0], c[1] + 2, c[2]))) continue;
                    // dropping needs the column above the landing to be clear
                    if (dy < 0 && !open(w.getBlockAt(nx, c[1] + 1, nz))) break;
                    if (standable(w, nx, ny, nz)) {
                        if (seen.add(key(nx, ny, nz))) q.add(new int[] {nx, ny, nz});
                        break;
                    }
                }
            }
        }
        if (q.isEmpty()) dead.addAll(seen);
        return false;
    }

    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y + 2048 & 0xFFF);
    }

    /** nearest open-sky, dry, natural-or-paved spot that is not a pen, pit, roof or game area. */
    Location find(Location from) {
        World w = from.getWorld();
        int r = getConfig().getInt("search-radius", 64);
        int far = getConfig().getInt("walk-out-blocks", 16);
        int fx = from.getBlockX(), fy = from.getBlockY(), fz = from.getBlockZ();
        List<int[]> spots = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                int d2 = dx * dx + dz * dz;
                if (d2 < 9 || d2 > r * r) continue;
                int x = fx + dx, z = fz + dz;
                Block ground = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
                if (!GROUND.contains(ground.getType().name())) continue;
                int y = ground.getY() + 1;
                int score = (int) Math.sqrt(d2) + 2 * Math.abs(y - fy);
                spots.add(new int[] {score, x, y, z});
            }
        }
        spots.sort(Comparator.comparingInt(s -> s[0]));
        Set<Long> dead = new HashSet<>();
        int tries = 0;
        for (int[] s : spots) {
            if (dead.contains(key(s[1], s[2], s[3])) || !standable(w, s[1], s[2], s[3])) continue;
            Location at = new Location(w, s[1] + 0.5, s[2], s[3] + 0.5, from.getYaw(), from.getPitch());
            if (!w.getWorldBorder().isInside(at) || inGameArea(at)) continue;
            if (++tries > 300) break;
            if (walksOut(w, s[1], s[2], s[3], far, dead)) return at;
        }
        return null;
    }

    // ---- command ----

    /** why the player cannot use it right now, or null. */
    private String refusal(Player p) {
        if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return "You can't use /unstuck right now.";
        if (!p.getWorld().getName().equals(getConfig().getString("world", "world")))
            return "/unstuck only works in the overworld.";
        if (p.isInsideVehicle()) return "Get out of your boat or off your mount first.";
        if (inGame(p) || inGameArea(p.getLocation()))
            return "/unstuck is off inside games, arenas, parkour and dungeons.";
        return null;
    }

    private void start(Player p) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        if (waiting.contains(id)) return;
        String no = refusal(p);
        if (no != null) { p.sendMessage("\u00a7c" + no); return; }
        long wait = ready.getOrDefault(id, 0L) - now;
        if (wait > 0) {
            long s = (wait + 999) / 1000;
            p.sendMessage("\u00a7cYou can use /unstuck again in " + (s / 60) + "m " + (s % 60) + "s.");
            return;
        }
        long combat = getConfig().getInt("combat-seconds", 10) * 1000L;
        if (now - hurt.getOrDefault(id, 0L) < combat) { p.sendMessage("\u00a7cNot while you are in a fight."); return; }
        int warm = getConfig().getInt("warmup-seconds", 3);
        Location began = p.getLocation().clone();
        waiting.add(id);
        p.sendMessage("\u00a7eHold still for " + warm + " seconds...");
        Bukkit.getScheduler().runTaskLater(this, () -> {
            waiting.remove(id);
            if (!p.isOnline() || refusal(p) != null) return;
            Location here = p.getLocation();
            // water can push a swimmer a little, so only sideways walking cancels
            double slack = p.isInWater() ? 4.0 : 1.5;
            if (!here.getWorld().equals(began.getWorld())
                    || Math.hypot(here.getX() - began.getX(), here.getZ() - began.getZ()) > slack) {
                p.sendMessage("\u00a7cYou moved, so /unstuck was cancelled.");
                return;
            }
            if (hurt.getOrDefault(id, 0L) >= now) { p.sendMessage("\u00a7cYou were hit, so /unstuck was cancelled."); return; }
            Location to = find(here);
            if (to == null) { p.sendMessage("\u00a7cNo safe open ground found nearby. Ask an admin for help."); return; }
            p.setFallDistance(0f);
            if (p.teleport(to)) {
                p.setFallDistance(0f);
                ready.put(id, System.currentTimeMillis() + getConfig().getInt("cooldown-seconds", 300) * 1000L);
                p.sendMessage("\u00a7aMoved you to open ground.");
                getLogger().info(p.getName() + " unstuck " + fmt(here) + " -> " + fmt(to));
            }
        }, warm * 20L);
    }

    private static String fmt(Location l) {
        return l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (a.length > 0 && s.hasPermission("unstuck.admin")) {
            if (a[0].equalsIgnoreCase("reload")) {
                reloadConfig();
                s.sendMessage("Unstuck reloaded.");
                return true;
            }
            // dry run: where would someone standing at x y z end up?
            if (a[0].equalsIgnoreCase("check") && a.length == 4) {
                World w = Bukkit.getWorld(getConfig().getString("world", "world"));
                try {
                    Location from = new Location(w, Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3]));
                    long t = System.currentTimeMillis();
                    boolean game = inGameArea(from);
                    Location to = game ? null : find(from);
                    String msg = "Unstuck check " + fmt(from) + ": " + (game ? "game area, off" : to == null ? "no spot"
                            : "-> " + fmt(to) + " on " + to.clone().subtract(0, 1, 0).getBlock().getType())
                            + " (" + (System.currentTimeMillis() - t) + " ms)";
                    s.sendMessage(msg);
                    getLogger().info(msg);
                } catch (NumberFormatException e) {
                    s.sendMessage("Usage: /unstuck check <x> <y> <z>");
                }
                return true;
            }
        }
        if (s instanceof Player p) start(p);
        else s.sendMessage("Usage: unstuck check <x> <y> <z> | reload");
        return true;
    }
}
