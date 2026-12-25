package crownhub;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.entity.boat.SpruceBoat;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** The Nether hub. Gates hold no real portal blocks: each player is shown a portal or bars, and walking in teleports. */
public class CrownHub extends JavaPlugin implements Listener {
    /** A gate opening: inclusive block box in one world. */
    record Gate(String key, String name, boolean nether, int x0, int y0, int z0, int x1, int y1, int z1, String axis, double[] label) {
        boolean contains(Location l) {
            return l.getBlockX() >= x0 && l.getBlockX() <= x1 && l.getBlockY() >= y0 && l.getBlockY() <= y1 && l.getBlockZ() >= z0 && l.getBlockZ() <= z1;
        }
    }

    private final List<Gate> gates = new ArrayList<>();
    private final Map<UUID, Set<String>> found = new HashMap<>();
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final Map<String, TextDisplay[]> labels = new HashMap<>();
    private int ox, oy, oz, laneEnd;
    private boolean building, built;
    private NamespacedKey boatKey, labelKey;
    private File dataFile;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        boatKey = new NamespacedKey(this, "lane-boat");
        labelKey = new NamespacedKey(this, "label");
        dataFile = new File(getDataFolder(), "data.yml");
        load();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 40L, 20L);
        getLogger().info("Nether hub ready: " + gates.size() + " gates, built=" + built);
    }

    @Override
    public void onDisable() {
        clearLabels();
    }

    private void load() {
        reloadConfig();
        ox = getConfig().getInt("origin.x");
        oy = getConfig().getInt("origin.y");
        oz = getConfig().getInt("origin.z");
        YamlConfiguration g = YamlConfiguration.loadConfiguration(new InputStreamReader(getResource("gates.yml")));
        laneEnd = g.getInt("lane-end");
        gates.clear();
        ConfigurationSection all = g.getConfigurationSection("gates");
        for (String key : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(key);
            List<Integer> b = s.getIntegerList("box"), l = s.getIntegerList("label");
            gates.add(new Gate(key, s.getString("name"), true, ox + b.get(0), oy + b.get(1), oz + b.get(2), ox + b.get(3), oy + b.get(4), oz + b.get(5),
                    s.getString("axis"), new double[] {ox + l.get(0) + 0.5, oy + l.get(1) + 0.5, oz + l.get(2) + 0.5}));
        }
        List<Integer> min = getConfig().getIntegerList("waygate.min"), max = getConfig().getIntegerList("waygate.max");
        gates.add(new Gate("waygate", "The Waygate", false, min.get(0), min.get(1), min.get(2), max.get(0), max.get(1), max.get(2),
                getConfig().getString("waygate.axis"), null));
        YamlConfiguration d = YamlConfiguration.loadConfiguration(dataFile);
        built = d.getBoolean("built");
        found.clear();
        ConfigurationSection p = d.getConfigurationSection("found");
        if (p != null) for (String id : p.getKeys(false)) found.put(UUID.fromString(id), new HashSet<>(p.getStringList(id)));
        clearLabels();
    }

    private void save() {
        YamlConfiguration d = new YamlConfiguration();
        d.set("built", built);
        found.forEach((id, set) -> d.set("found." + id, new ArrayList<>(set)));
        try {
            d.save(dataFile);
        } catch (IOException e) {
            getLogger().warning("Could not save data.yml: " + e.getMessage());
        }
    }

    private World nether() {
        for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == World.Environment.NETHER) return w;
        return null;
    }

    private World overworld() {
        return Bukkit.getWorlds().get(0);
    }

    private World worldOf(Gate g) {
        return g.nether() ? nether() : overworld();
    }

    private boolean isOpen(Player p, String key) {
        if (key.equals("crossway") || key.equals("waygate")) return true;
        if (getConfig().getBoolean("gates." + key + ".open")) return true;
        String perm = getConfig().getString("gates." + key + ".permission");
        if (perm != null && p.hasPermission(perm)) return true;
        String shard = getConfig().getString("gates." + key + ".chronicle-shard");
        if (shard != null && chronicle().getBoolean("players." + p.getUniqueId() + ".shards." + shard)) return true;
        Set<String> s = found.get(p.getUniqueId());
        return s != null && s.contains(key);
    }

    private YamlConfiguration chronicleData;
    private long chronicleRead;

    /** Chronicle's saved shards, re-read at most every five seconds. */
    private YamlConfiguration chronicle() {
        if (chronicleData == null || System.currentTimeMillis() - chronicleRead > 5000) {
            chronicleData = YamlConfiguration.loadConfiguration(new File(getDataFolder().getParentFile(), "Chronicle/data.yml"));
            chronicleRead = System.currentTimeMillis();
        }
        return chronicleData;
    }

    // ---- every second: discovery, what each player sees, labels, boats ----
    /** New players have not heard of the hub yet: stay quiet until the story flag in config (message-flag) is theirs. */
    private boolean knowsHub(Player p) {
        String flag = getConfig().getString("message-flag", "shard2");
        if (flag == null || flag.isBlank() || Bukkit.getPluginManager().getPlugin("RealmStory") == null) return true;
        try { return (Boolean) Class.forName("story.RealmStory", true, Bukkit.getPluginManager().getPlugin("RealmStory").getClass().getClassLoader()).getMethod("hasFlag", UUID.class, String.class).invoke(null, p.getUniqueId(), flag); }
        catch (Throwable t) { return true; }
    }
    private void tick() {
        boolean changed = false;
        ConfigurationSection all = getConfig().getConfigurationSection("gates");
        for (Player p : Bukkit.getOnlinePlayers()) {
            Location l = p.getLocation();
            if (l.getWorld().equals(overworld())) {
                for (String key : all.getKeys(false)) {
                    List<Integer> b = all.getIntegerList(key + ".discover");
                    if (b.size() == 4 && l.getX() >= b.get(0) && l.getZ() >= b.get(1) && l.getX() <= b.get(2) && l.getZ() <= b.get(3)
                            && found.computeIfAbsent(p.getUniqueId(), k -> new HashSet<>()).add(key)) {
                        changed = true;
                        if (knowsHub(p)) p.sendMessage(Component.text("A gate has lit for you in the Nether hub.", NamedTextColor.GOLD));
                    }
                }
            }
            if (built) show(p);
        }
        if (changed) save();
        if (built) boats();
    }

    private void show(Player p) {
        for (Gate g : gates) {
            World w = worldOf(g);
            if (!p.getWorld().equals(w)) continue;
            Location at = p.getLocation();
            if (Math.abs(at.getX() - g.x0()) > 64 || Math.abs(at.getZ() - g.z0()) > 64 || !w.isChunkLoaded(g.x0() >> 4, g.z0() >> 4)) continue;
            boolean open = isOpen(p, g.key());
            BlockData data = Bukkit.createBlockData(open ? "minecraft:nether_portal[axis=" + g.axis() + "]"
                    : g.axis().equals("z") ? "minecraft:iron_bars[north=true,south=true]" : "minecraft:iron_bars[east=true,west=true]");
            for (int x = g.x0(); x <= g.x1(); x++)
                for (int y = g.y0(); y <= g.y1(); y++)
                    for (int z = g.z0(); z <= g.z1(); z++) p.sendBlockChange(new Location(w, x, y, z), data);
            if (g.label() != null) label(p, g, open);
        }
    }

    private void label(Player p, Gate g, boolean open) {
        Location l = new Location(nether(), g.label()[0], g.label()[1], g.label()[2]);
        TextDisplay[] pair = labels.get(g.key());
        if (pair == null || !pair[0].isValid() || !pair[1].isValid()) {
            if (pair != null) for (TextDisplay t : pair) t.remove();
            pair = new TextDisplay[] {
                    spawnLabel(l, Component.text(g.name(), NamedTextColor.GOLD)),
                    spawnLabel(l, Component.text(g.name() + " · " + getConfig().getString("gates." + g.key() + ".locked-text", "not yet found"), NamedTextColor.GRAY))};
            labels.put(g.key(), pair);
        }
        p.showEntity(this, pair[open ? 0 : 1]);
        p.hideEntity(this, pair[open ? 1 : 0]);
    }

    private TextDisplay spawnLabel(Location l, Component text) {
        return l.getWorld().spawn(l, TextDisplay.class, t -> {
            t.text(text);
            t.setBillboard(Display.Billboard.CENTER);
            t.setPersistent(false);
            t.setVisibleByDefault(false);
            t.getPersistentDataContainer().set(labelKey, PersistentDataType.BYTE, (byte) 1);
        });
    }

    private void clearLabels() {
        labels.values().forEach(pair -> {
            for (TextDisplay t : pair) t.remove();
        });
        labels.clear();
    }

    /** Keep three boats waiting at the head of the lane while somebody is nearby. */
    private void boats() {
        World n = nether();
        Location dock = new Location(n, ox + 0.5, oy, oz - 49.5);
        if (!n.isChunkLoaded(dock.getBlockX() >> 4, dock.getBlockZ() >> 4) || dock.getNearbyPlayers(40).isEmpty()) return;
        long waiting = n.getNearbyEntities(dock, 4, 2, 7).stream().filter(e -> e.getPersistentDataContainer().has(boatKey)).count();
        for (long i = waiting; i < 3; i++) {
            n.spawn(dock.clone().add((i - 1) * 1.6, 0, 0), SpruceBoat.class, b -> {
                b.setRotation(180, 0);
                b.setPersistent(false);
                b.getPersistentDataContainer().set(boatKey, PersistentDataType.BYTE, (byte) 1);
            });
        }
    }

    // ---- walking and boating through ----
    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (built && e.hasChangedBlock()) check(e.getPlayer(), e.getTo());
    }

    @EventHandler
    public void onBoat(org.bukkit.event.vehicle.VehicleMoveEvent e) {
        if (!built || !e.getVehicle().getPersistentDataContainer().has(boatKey)) return;
        Location l = e.getTo();
        if (l.getWorld().equals(nether()) && l.getZ() < oz + laneEnd - 2) {   // end of the lane: step out
            e.getVehicle().eject();
            e.getVehicle().remove();
        }
    }

    private void check(Player p, Location to) {
        if (p.getGameMode() == GameMode.SPECTATOR || p.isInsideVehicle()) return;
        if (cooldown.getOrDefault(p.getUniqueId(), 0L) > System.currentTimeMillis()) return;
        for (Gate g : gates) {
            if (!to.getWorld().equals(worldOf(g)) || !g.contains(to) || !isOpen(p, g.key())) continue;
            Location dest = destination(g);
            if (dest == null) {
                p.sendMessage(Component.text("That road is not ready yet.", NamedTextColor.GRAY));
                cooldown.put(p.getUniqueId(), System.currentTimeMillis() + 3000);
                return;
            }
            cooldown.put(p.getUniqueId(), System.currentTimeMillis() + 3000);
            getServer().getScheduler().runTask(this, () -> {
                p.teleportAsync(dest, PlayerTeleportEvent.TeleportCause.PLUGIN);
                p.playSound(dest, Sound.BLOCK_PORTAL_TRAVEL, 0.25f, 1.4f);
                String warp = getConfig().getString("gates." + g.key() + ".unlocks-warp");
                if (warp != null && !p.hasPermission("essentials.warps." + warp)) {
                    getServer().dispatchCommand(getServer().getConsoleSender(), "lp user " + p.getUniqueId() + " permission set essentials.warps." + warp + " true");
                    p.sendMessage(Component.text("You can now /warp " + warp + ".", NamedTextColor.GOLD));
                }
            });
            return;
        }
    }

    private Location hallArrival() {
        return new Location(nether(), ox + 0.5, oy, oz + 34.5, 180, 0);
    }

    private Location destination(Gate g) {
        if (g.key().equals("waygate")) return hallArrival();
        if (g.key().equals("crossway")) {
            ConfigurationSection r = getConfig().getConfigurationSection("waygate-return");
            return new Location(overworld(), r.getDouble("x"), r.getDouble("y"), r.getDouble("z"), (float) r.getDouble("yaw"), 0);
        }
        String warp = getConfig().getString("gates." + g.key() + ".warp");
        File f = new File(getDataFolder().getParentFile(), "Essentials/warps/" + warp + ".yml");
        if (!f.exists()) return null;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        return new Location(overworld(), y.getDouble("x"), y.getDouble("y"), y.getDouble("z"), (float) y.getDouble("yaw"), (float) y.getDouble("pitch"));
    }

    // ---- the hall is protected; vanilla portal rules never apply to it ----
    private boolean inHub(Location l) {
        if (!built || l.getWorld() == null || !l.getWorld().equals(nether())) return false;
        int x = l.getBlockX() - ox, y = l.getBlockY() - oy, z = l.getBlockZ() - oz;
        return x >= -24 && x <= 24 && y >= -3 && y <= 26 && z >= laneEnd - 20 && z <= 45;
    }

    private void guard(Cancellable e, Player p, Location l) {
        if (inHub(l) && (p == null || !p.hasPermission("crownhub.admin"))) e.setCancelled(true);
    }

    @EventHandler public void onBreak(BlockBreakEvent e) { guard(e, e.getPlayer(), e.getBlock().getLocation()); }
    @EventHandler public void onPlace(BlockPlaceEvent e) { guard(e, e.getPlayer(), e.getBlock().getLocation()); }
    @EventHandler public void onBucket(PlayerBucketEmptyEvent e) { guard(e, e.getPlayer(), e.getBlock().getLocation()); }
    @EventHandler public void onFill(PlayerBucketFillEvent e) { guard(e, e.getPlayer(), e.getBlock().getLocation()); }
    @EventHandler public void onSpread(BlockSpreadEvent e) { guard(e, null, e.getBlock().getLocation()); }
    @EventHandler public void onBurn(BlockBurnEvent e) { guard(e, null, e.getBlock().getLocation()); }
    @EventHandler public void onFlow(BlockFromToEvent e) { guard(e, null, e.getToBlock().getLocation()); }
    @EventHandler public void onBlast(EntityExplodeEvent e) { e.blockList().removeIf(b -> inHub(b.getLocation())); }
    @EventHandler public void onBedBlast(BlockExplodeEvent e) { e.blockList().removeIf(b -> inHub(b.getLocation())); }
    @EventHandler public void onPortal(PortalCreateEvent e) { if (e.getBlocks().stream().anyMatch(s -> inHub(s.getLocation()))) e.setCancelled(true); }

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.COMMAND
                && e.getEntity() instanceof LivingEntity && !(e.getEntity() instanceof ArmorStand) && inHub(e.getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onFall(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player && inHub(e.getEntity().getLocation())) e.setCancelled(true);
    }

    // ---- building ----
    private record Cells(List<BlockData> palette, short[] data) {}

    private Cells readCells() throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(getResource("hall.bin"))))) {
            int np = in.readShort();
            List<BlockData> pal = new ArrayList<>();
            for (int i = 0; i < np; i++) {
                byte[] b = new byte[in.readShort()];
                in.readFully(b);
                String s = new String(b);
                try {
                    pal.add(Bukkit.createBlockData(s));
                } catch (IllegalArgumentException ex) {
                    getLogger().warning("Unknown block, left as air: " + s);
                    pal.add(Bukkit.createBlockData(Material.AIR));
                }
            }
            short[] data = new short[in.readInt() * 4];
            for (int i = 0; i < data.length; i++) data[i] = in.readShort();
            return new Cells(pal, data);
        }
    }

    /** Group cell indexes by chunk so each chunk is loaded once. */
    private Map<Long, List<Integer>> byChunk(short[] d) {
        Map<Long, List<Integer>> m = new LinkedHashMap<>();
        for (int i = 0; i < d.length; i += 4)
            m.computeIfAbsent(Chunk.getChunkKey((ox + d[i]) >> 4, (oz + d[i + 2]) >> 4), k -> new ArrayList<>()).add(i);
        return m;
    }

    /** Walks every cell, a few thousand a tick. scan = count player-made blocks already there; otherwise place. */
    private void walk(CommandSender who, boolean scan) {
        Cells cells;
        try {
            cells = readCells();
        } catch (IOException ex) {
            who.sendMessage("Could not read the hall: " + ex.getMessage());
            return;
        }
        building = true;
        World w = nether();
        Deque<Map.Entry<Long, List<Integer>>> queue = new ArrayDeque<>(byChunk(cells.data()).entrySet());
        Map<Material, Integer> made = new TreeMap<>();
        int[] count = {0, 0};   // cells done, chunks in flight
        int perTick = getConfig().getInt("blocks-per-tick", 3000);
        who.sendMessage((scan ? "Scanning " : "Building ") + queue.size() + " chunks...");
        getServer().getScheduler().runTaskTimer(this, task -> {
            if (count[1] > 0) return;
            if (queue.isEmpty()) {
                task.cancel();
                building = false;
                if (scan) {
                    who.sendMessage("Scan done. Player-made blocks in the space: " + (made.isEmpty() ? "none" : made.toString()));
                } else {
                    built = true;
                    save();
                    who.sendMessage("Hub built: " + count[0] + " blocks.");
                }
                return;
            }
            List<Map.Entry<Long, List<Integer>>> batch = new ArrayList<>();
            for (int n = 0; !queue.isEmpty() && n < perTick; n += batch.get(batch.size() - 1).getValue().size()) batch.add(queue.poll());
            count[1] = batch.size();
            for (Map.Entry<Long, List<Integer>> chunk : batch) {
                long key = chunk.getKey();
                w.getChunkAtAsync((int) key, (int) (key >> 32), true).thenAccept(c -> {
                    short[] d = cells.data();
                    for (int i : chunk.getValue()) {
                        org.bukkit.block.Block b = w.getBlockAt(ox + d[i], oy + d[i + 1], oz + d[i + 2]);
                        if (scan) {
                            if (playerMade(b.getType())) made.merge(b.getType(), 1, Integer::sum);
                        } else {
                            b.setBlockData(cells.palette().get(d[i + 3]), false);
                        }
                        count[0]++;
                    }
                    count[1]--;
                });
            }
        }, 1L, 2L);
    }

    private static boolean playerMade(Material m) {
        String n = m.name();
        return n.endsWith("_PLANKS") && !n.startsWith("CRIMSON") && !n.startsWith("WARPED") || n.endsWith("_BED") || n.endsWith("CHEST") || n.contains("TORCH") && !n.startsWith("SOUL_FIRE")
                || m == Material.CRAFTING_TABLE || m == Material.FURNACE || m == Material.COBBLESTONE || m == Material.NETHER_PORTAL || m == Material.OBSIDIAN
                || n.endsWith("_DOOR") || n.endsWith("_SIGN") || n.endsWith("RAIL");
    }

    // ---- command ----
    @Override
    public boolean onCommand(CommandSender who, Command cmd, String label, String[] a) {
        if (!who.hasPermission("crownhub.admin")) {
            who.sendMessage("Walk into the Waygate at Crossway to reach the hub.");
            return true;
        }
        String sub = a.length == 0 ? "status" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "status" -> who.sendMessage("built=" + built + " building=" + building + " nether=" + (nether() == null ? "missing" : nether().getName())
                    + " hall=" + ox + " " + oy + " " + oz + " players with gates=" + found.size());
            case "scan", "build" -> {
                if (nether() == null || building) who.sendMessage(building ? "Already working." : "No Nether world.");
                else if (sub.equals("build") && (a.length < 2 || !a[1].equals("confirm"))) who.sendMessage("Run /hub scan first, then /hub build confirm.");
                else walk(who, sub.equals("scan"));
            }
            case "tp" -> {
                if (who instanceof Player p && built) p.teleportAsync(hallArrival());
            }
            case "unlock", "lock" -> {
                if (a.length < 3) return false;
                OfflinePlayer t = Bukkit.getOfflinePlayerIfCached(a[1]);
                if (t == null) {
                    who.sendMessage("No player by that name has joined.");
                    return true;
                }
                Set<String> set = found.computeIfAbsent(t.getUniqueId(), k -> new HashSet<>());
                Set<String> keys = a[2].equals("all") ? getConfig().getConfigurationSection("gates").getKeys(false) : Set.of(a[2]);
                if (sub.equals("unlock")) set.addAll(keys);
                else set.removeAll(keys);
                save();
                who.sendMessage(sub + "ed " + a[2] + " for " + a[1]);
            }
            case "reload" -> {
                load();
                who.sendMessage("Reloaded.");
            }
            default -> {
                return false;
            }
        }
        return true;
    }
}
