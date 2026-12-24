package highmeadgames;

import java.io.File;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

public final class HighmeadGames extends JavaPlugin implements Listener {
    static final String GP = ChatColor.GOLD + "[Gauntlet] " + ChatColor.WHITE;
    static final String AP = ChatColor.GOLD + "[Archery] " + ChatColor.WHITE;
    static final String TAG = "highmeadgames";

    enum St { LOBBY, COUNT, RUN }

    static final class Rider {
        final UUID id; final String name; Horse horse; double s, offSince; Location prevHorse;
        int falls; boolean done, out; long doneMs;
        Rider(Player p) { id = p.getUniqueId(); name = p.getName(); }
    }
    static final class Range {
        String id, title; float yaw; boolean alongZ, announce; int side; double[] bounds, holo, solo, duel;
        final List<double[]> spots = new ArrayList<>(), targets = new ArrayList<>();
    }
    static final class Gauntlet {
        St st = St.LOBBY; boolean team; int count; long lobbyEnd, startMs, firstDone;
        final LinkedHashMap<UUID, Rider> riders = new LinkedHashMap<>();
        final Set<Integer> wavesDone = new HashSet<>(); final List<Mob> mobs = new ArrayList<>();
        final Map<UUID, Double> mobS = new HashMap<>();
        int score, kills, falls; boolean horn; int size;
    }
    static final class Shooter {
        final UUID id; final String name; int score, hits, bulls, spot, lit; BlockDisplay mark;
        Shooter(Player p) { id = p.getUniqueId(); name = p.getName(); }
    }
    static final class Shoot {
        St st = St.LOBBY; boolean duel; int count; long lobbyEnd, endMs; final List<Integer> order = new ArrayList<>(); final Range r;
        Shoot(Range r) { this.r = r; }
        final LinkedHashMap<UUID, Shooter> shooters = new LinkedHashMap<>();
    }

    private Gauntlet g;
    private final Map<String, Range> ranges = new LinkedHashMap<>();
    private final Map<String, Shoot> shoots = new LinkedHashMap<>();
    private World world;
    private final List<double[]> path = new ArrayList<>();
    private double[] cum; private double total;
    private File recFile; private YamlConfiguration rec;
    private final Set<UUID> padLatch = new HashSet<>();
    private final Set<UUID> moving = new HashSet<>();
    private boolean spawning;
    private int tickNo;

    @Override public void onEnable() {
        saveDefaultConfig();
        recFile = new File(getDataFolder(), "records.yml"); rec = YamlConfiguration.loadConfiguration(recFile);
        loadCourse();
        getServer().getPluginManager().registerEvents(this, this);
        sweep();
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 40, 2);
        for (Player p : Bukkit.getOnlinePlayers()) restore(p);
        getLogger().info("HighmeadGames: course " + (int) total + " blocks, " + waves().size() + " waves");
    }

    @Override public void onDisable() {
        endGauntlet("Server stopping.");
        endShoots("Server stopping.");
        sweep(); saveRec();
    }

    void loadCourse() {
        reloadConfig(); path.clear();
        world = Bukkit.getWorld(getConfig().getString("world", "world"));
        for (List<?> l : lists("gauntlet.path")) path.add(nums(l, 3));
        cum = new double[path.size()];
        for (int i = 1; i < path.size(); i++) cum[i] = cum[i - 1] + Math.hypot(path.get(i)[0] - path.get(i - 1)[0], path.get(i)[2] - path.get(i - 1)[2]);
        total = path.isEmpty() ? 0 : cum[path.size() - 1];
        ranges.clear();
        var rs = getConfig().getConfigurationSection("archery.ranges");
        if (rs != null) for (String id : rs.getKeys(false)) {
            var c = rs.getConfigurationSection(id);
            Range r = new Range(); r.id = id; r.title = c.getString("title", id);
            r.yaw = (float) c.getDouble("yaw"); r.alongZ = "z".equals(c.getString("axis", "x")); r.side = c.getInt("side", 1);
            r.announce = c.getBoolean("announce", true);
            r.bounds = nums(c.getList("bounds"), 4); r.holo = nums(c.getList("holo"), 3);
            r.solo = nums(c.getList("pad-solo"), 5); r.duel = nums(c.getList("pad-duel"), 5);
            for (Object o : c.getList("spots")) r.spots.add(nums((List<?>) o, 3));
            for (Object o : c.getList("targets")) r.targets.add(nums((List<?>) o, 4));
            ranges.put(id, r);
        }
    }

    List<List<?>> lists(String k) {
        List<List<?>> r = new ArrayList<>();
        for (Object o : getConfig().getList(k, List.of())) if (o instanceof List<?> l) r.add(l);
        return r;
    }
    List<List<?>> waves() { return lists("gauntlet.waves"); }
    static double[] nums(List<?> l, int n) { double[] d = new double[n]; for (int i = 0; i < n && i < l.size(); i++) d[i] = ((Number) l.get(i)).doubleValue(); return d; }
    double[] dl(String k, int n) { return nums(getConfig().getList(k, List.of()), n); }

    void saveRec() { try { rec.save(recFile); } catch (Exception e) { getLogger().warning("records: " + e); } }

    void sweep() {
        for (World w : Bukkit.getWorlds()) for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove();
    }

    // ---------- course geometry ----------
    /** point at distance s: x, y, z, direction x, direction z */
    double[] at(double s) {
        s = Math.max(0, Math.min(total, s));
        int i = 1; while (i < path.size() - 1 && cum[i] < s) i++;
        double[] p = path.get(i - 1), q = path.get(i);
        double len = Math.max(1e-6, cum[i] - cum[i - 1]), t = (s - cum[i - 1]) / len;
        double dx = (q[0] - p[0]) / len, dz = (q[2] - p[2]) / len;
        return new double[]{p[0] + (q[0] - p[0]) * t + .5, p[1] + (q[1] - p[1]) * t, p[2] + (q[2] - p[2]) * t + .5, dx, dz};
    }
    /** nearest course distance within [lo, hi]: {s, distance off the line} */
    double[] project(Location l, double lo, double hi) {
        double best = 1e9, bs = lo;
        for (double s = Math.max(0, lo); s <= Math.min(total, hi); s += 1) {
            double[] p = at(s); double d = Math.hypot(l.getX() - p[0], l.getZ() - p[2]);
            if (d < best) { best = d; bs = s; }
        }
        return new double[]{bs, best};
    }
    boolean standable(int x, int y, int z) {
        return world.getBlockAt(x, y - 1, z).getType().isSolid() && world.getBlockAt(x, y, z).isPassable() && world.getBlockAt(x, y + 1, z).isPassable()
            && !world.getBlockAt(x, y, z).isLiquid();
    }
    Location ground(double x, double ref, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z), r = (int) Math.round(ref);
        for (int d = 0; d <= 7; d++) for (int y : new int[]{r + d, r - d})
            if (standable(bx, y, bz)) return new Location(world, bx + .5, y, bz + .5);
        return null;
    }
    Location courseLoc(double s) {
        double[] p = at(s);
        Location l = ground(p[0], p[1], p[2]);
        if (l == null) l = new Location(world, p[0], p[1] + 1, p[2]);
        l.setYaw((float) Math.toDegrees(Math.atan2(-p[3], p[4])));
        return l;
    }

    // ---------- player state ----------
    File savedFile(UUID u) { return new File(getDataFolder(), "saved/" + u + ".yml"); }
    boolean busy(UUID u) { return (g != null && g.riders.containsKey(u)) || shootOf(u) != null; }
    Shoot shootOf(UUID u) { for (Shoot s : shoots.values()) if (s.shooters.containsKey(u)) return s; return null; }

    boolean stash(Player p) {
        File f = savedFile(p.getUniqueId());
        if (f.exists()) restore(p);
        YamlConfiguration y = new YamlConfiguration();
        y.set("inv", Arrays.asList(p.getInventory().getContents()));
        y.set("mode", p.getGameMode().name());
        y.set("health", p.getHealth()); y.set("food", p.getFoodLevel());
        try { y.save(f); } catch (Exception e) { getLogger().warning("save " + p.getName() + ": " + e); p.sendMessage("Could not save your inventory, not starting."); return false; }
        p.closeInventory();
        p.getInventory().clear();
        p.setGameMode(GameMode.ADVENTURE);
        p.setHealth(maxHealth(p)); p.setFoodLevel(20);
        return true;
    }
    void restore(Player p) {
        File f = savedFile(p.getUniqueId());
        if (!f.exists() || p.isDead()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        List<?> l = y.getList("inv");
        if (l == null) return;
        ItemStack[] it = new ItemStack[p.getInventory().getContents().length];
        for (int i = 0; i < it.length && i < l.size(); i++) it[i] = (ItemStack) l.get(i);
        p.closeInventory();
        p.getInventory().setContents(it);
        try { p.setGameMode(GameMode.valueOf(y.getString("mode", "SURVIVAL"))); } catch (IllegalArgumentException ignored) {}
        p.setHealth(Math.max(1, Math.min(maxHealth(p), y.getDouble("health", 20)))); p.setFoodLevel(y.getInt("food", 20));
        p.setFireTicks(0);
        f.delete();
    }
    static Attribute attr(String key) { return Registry.ATTRIBUTE.get(NamespacedKey.minecraft(key)); }
    static double maxHealth(LivingEntity e) { AttributeInstance i = e.getAttribute(Objects.requireNonNull(attr("max_health"))); return i == null ? 20 : i.getValue(); }
    static void set(LivingEntity e, String key, double v) {
        Attribute x = attr(key); if (x == null) return;
        AttributeInstance i = e.getAttribute(x); if (i != null) i.setBaseValue(v);
    }

    static ItemStack item(Material m, String name) {
        ItemStack it = new ItemStack(m); ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.GOLD + name); meta.setUnbreakable(true); it.setItemMeta(meta);
        return it;
    }
    static ItemStack bow(String name, int power) {
        ItemStack b = item(Material.BOW, name);
        b.addUnsafeEnchantment(Objects.requireNonNull(Registry.ENCHANTMENT.get(NamespacedKey.minecraft("infinity"))), 1);
        if (power > 0) b.addUnsafeEnchantment(Objects.requireNonNull(Registry.ENCHANTMENT.get(NamespacedKey.minecraft("power"))), power);
        return b;
    }

    void title(Player p, String t, String sub) {
        p.showTitle(net.kyori.adventure.title.Title.title(net.kyori.adventure.text.Component.text(t), net.kyori.adventure.text.Component.text(sub)));
    }
    static String fmt(long ms) { return String.format("%d:%02d", ms / 60000, (ms / 1000) % 60); }

    // ---------- tick ----------
    void tick() {
        tickNo += 2;
        if (world == null) return;
        pads();
        if (g != null) gauntletTick();
        for (Shoot s : new ArrayList<>(shoots.values())) shootTick(s);
        if (tickNo % 200 == 0) holos(false);
    }

    boolean inPad(Location l, String key) {
        List<?> raw = getConfig().getList(key);
        if (raw == null || raw.size() < 6) return false;
        double[] d = nums(raw, 6);
        return l.getX() >= d[0] && l.getX() < d[3] + 1 && l.getY() >= d[1] && l.getY() < d[4] + 2.5 && l.getZ() >= d[2] && l.getZ() < d[5] + 1;
    }
    void pads() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().equals(world)) continue;
            Location l = p.getLocation(); UUID u = p.getUniqueId();
            String hit = null;
            for (String k : new String[]{"gauntlet.pads.solo", "gauntlet.pads.team"}) if (inPad(l, k)) hit = k;
            Range range = null; boolean duel = false;
            for (Range r : ranges.values()) {
                if (onPad(l, r.solo)) { hit = "archery"; range = r; }
                if (onPad(l, r.duel)) { hit = "archery"; range = r; duel = true; }
            }
            if (hit == null) { padLatch.remove(u); continue; }
            if (!padLatch.add(u) || busy(u)) continue;
            if (hit.startsWith("gauntlet")) joinGauntlet(p, hit.endsWith("team"));
            else joinShoot(p, range, duel);
        }
    }

    // ---------- the Gauntlet ----------
    void joinGauntlet(Player p, boolean team) {
        if (busy(p.getUniqueId())) { p.sendMessage(GP + "You're already in a game. /gauntlet leave"); return; }
        if (p.getVehicle() != null || p.getGameMode() == GameMode.SPECTATOR || !p.getWorld().equals(world)) { p.sendMessage(GP + "Come to Highmead on foot first (/warp highmead-gauntlet)."); return; }
        if (path.size() < 2) { p.sendMessage(GP + "The course isn't set up."); return; }
        if (g != null && !(team && g.team && g.st == St.LOBBY && g.riders.size() < getConfig().getInt("gauntlet.max-riders", 4))) {
            p.sendMessage(GP + "Riders are on the course. Wait for the horn."); return;
        }
        if (g == null) {
            g = new Gauntlet(); g.team = team;
            g.lobbyEnd = System.currentTimeMillis() + (team ? getConfig().getInt("gauntlet.lobby-seconds", 20) * 1000L : 0);
            if (team) Bukkit.broadcastMessage(GP + p.getName() + " is mustering a team at Highmead. /warp highmead-gauntlet and /gauntlet join team");
        }
        g.riders.put(p.getUniqueId(), new Rider(p));
        if (team) for (Player q : riders()) q.sendMessage(GP + p.getName() + " joined (" + g.riders.size() + "). /gauntlet start to ride now.");
    }

    List<Player> riders() {
        List<Player> l = new ArrayList<>();
        if (g != null) for (UUID u : g.riders.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) l.add(p); }
        return l;
    }

    void muster() {
        g.st = St.COUNT; g.count = 3;
        Location base = courseLoc(1);
        double[] dir = at(1);
        int n = g.riders.size(), i = 0;
        for (Rider r : new ArrayList<>(g.riders.values())) {
            Player p = Bukkit.getPlayer(r.id);
            if (p == null || p.getVehicle() != null || p.isDead() || !stash(p)) { g.riders.remove(r.id); continue; }
            double off = (i++ - (n - 1) / 2.0) * 2.5;
            Location l = base.clone().add(-dir[4] * off, 0, dir[3] * off);
            moving.add(r.id); p.teleport(l, PlayerTeleportEvent.TeleportCause.PLUGIN); moving.remove(r.id);
            kit(p);
        }
        g.size = g.riders.size();
        if (g.size == 0) g = null;
    }

    void kit(Player p) {
        var inv = p.getInventory();
        inv.setItem(0, bow("Horse-lord's bow", 2));
        ItemStack sword = item(Material.IRON_SWORD, "Horse-lord's blade");
        inv.setItem(1, sword);
        inv.setItem(9, new ItemStack(Material.ARROW));
        inv.setHelmet(item(Material.IRON_HELMET, "Rider's helm"));
        inv.setChestplate(item(Material.IRON_CHESTPLATE, "Rider's mail"));
        inv.setLeggings(item(Material.IRON_LEGGINGS, "Rider's greaves"));
        inv.setBoots(item(Material.IRON_BOOTS, "Rider's boots"));
        inv.setHeldItemSlot(0);
    }

    void mount(Rider r, Player p, Location at) {
        if (r.horse != null) { r.horse.remove(); r.horse = null; }
        spawning = true;
        try {
            r.horse = world.spawn(at, Horse.class, h -> {
                h.setTamed(true); h.setAdult(); h.setColor(Horse.Color.WHITE); h.setStyle(Horse.Style.NONE);
                h.setInvulnerable(true); h.setPersistent(false); h.addScoreboardTag(TAG);
                set(h, "movement_speed", 0.31); set(h, "jump_strength", 0.65); set(h, "safe_fall_distance", 30);
            });
        } finally { spawning = false; }
        r.horse.setOwner(p);
        r.horse.getInventory().setSaddle(new ItemStack(Material.SADDLE));
        r.prevHorse = at;
        final Horse h = r.horse;
        Bukkit.getScheduler().runTaskLater(this, () -> { if (h.isValid() && p.isOnline() && g != null && g.riders.containsKey(r.id) && !r.done) h.addPassenger(p); }, 2);
    }

    void gauntletTick() {
        long now = System.currentTimeMillis();
        if (g.st == St.LOBBY) {
            if (g.riders.isEmpty()) { g = null; return; }
            if (now >= g.lobbyEnd || g.riders.size() >= getConfig().getInt("gauntlet.max-riders", 4)) muster();
            else if (tickNo % 20 == 0) for (Player p : riders()) p.sendActionBar(ChatColor.YELLOW + "Riding out in " + ((g.lobbyEnd - now) / 1000 + 1) + "s  (" + g.riders.size() + " riders)");
            return;
        }
        if (g.st == St.COUNT) {
            if (tickNo % 20 != 0) return;
            if (g.count > 0) {
                for (Player p : riders()) { title(p, String.valueOf(g.count), "Charge down the horde"); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 1f); }
                g.count--; return;
            }
            g.st = St.RUN; g.startMs = now;
            for (Rider r : g.riders.values()) {
                Player p = Bukkit.getPlayer(r.id); if (p == null) continue;
                mount(r, p, p.getLocation());
                title(p, "Ride!", "Cut them down and reach the finish");
                p.playSound(p.getLocation(), Sound.ITEM_GOAT_HORN_SOUND_0, 4f, 1f);
            }
            return;
        }
        long maxMs = getConfig().getLong("gauntlet.max-seconds", 600) * 1000;
        double lead = 0, last = total; boolean riding = false;
        for (Rider r : new ArrayList<>(g.riders.values())) {
            Player p = Bukkit.getPlayer(r.id);
            if (p == null || r.done || r.out) continue;
            if (p.isDead()) continue;
            riding = true;
            if (r.horse == null || !r.horse.isValid()) mount(r, p, courseLoc(r.s));
            else if (!r.horse.getPassengers().contains(p) && tickNo % 10 == 0) {
                moving.add(r.id);
                r.horse.teleport(p.getLocation()); r.horse.addPassenger(p);
                moving.remove(r.id);
            }
            Location l = p.getLocation();
            double[] pr = project(l, r.s - 20, r.s + 25);
            if (pr[1] <= 20) { r.offSince = 0; if (pr[0] > r.s) r.s = pr[0]; }
            else if (r.offSince == 0) r.offSince = now;
            else if (now - r.offSince > 4000) { backOnCourse(r, p); p.sendMessage(GP + "Stay on the course. Back you go."); }
            if (r.offSince != 0 && tickNo % 10 == 0) p.sendActionBar(ChatColor.RED + "Off the course!");
            lead = Math.max(lead, r.s); last = Math.min(last, r.s);
            if (r.s >= total - 4) { finishRider(r, p, now); continue; }
            trample(r, p);
            if (tickNo % 10 == 0 && r.offSince == 0) {
                p.sendActionBar(ChatColor.AQUA + fmt(now - g.startMs) + ChatColor.GOLD + "   score " + g.score + ChatColor.GRAY + "   " + (int) (100 * r.s / total) + "%   falls " + g.falls + "/" + allowedFalls());
                for (int k = 6; k <= 18; k += 6) { double[] q = at(r.s + k); Location m = ground(q[0], q[1], q[2]); if (m != null) p.spawnParticle(Particle.END_ROD, m.getX(), m.getY() + 1.2, m.getZ(), 1, 0, 0, 0, 0); }
            }
        }
        if (!riding) { if (g.riders.values().stream().noneMatch(r -> !r.done && !r.out)) conclude(); else if (riders().isEmpty()) endGauntlet(null); return; }
        if (now - g.startMs > maxMs) { conclude(); return; }
        if (g.firstDone > 0 && now - g.firstDone > 45000) { conclude(); return; }
        if (!g.horn && lead >= getConfig().getDouble("gauntlet.horn-at", 1e9)) {
            g.horn = true;
            for (Player p : riders()) { title(p, "Forth!", "The great charge"); p.playSound(p.getLocation(), Sound.ITEM_GOAT_HORN_SOUND_1, 6f, 0.9f); }
        }
        int i = 0;
        for (List<?> w : waves()) {
            double[] d = nums(w, 6);
            if (lead >= d[0] && g.wavesDone.add(i)) wave(d);
            i++;
        }
        if (tickNo % 20 == 0) mobTick(last);
    }

    int allowedFalls() { return getConfig().getInt("gauntlet.falls", 3) + g.size - 1; }

    void wave(double[] d) {
        double mult = 1 + 0.6 * (g.size - 1);
        int orcs = (int) Math.round(d[2] * mult), archers = (int) Math.round(d[3] * mult), captains = (int) d[4];
        double width = d[5];
        Random rng = new Random();
        for (int k = 0; k < orcs + archers + captains; k++) {
            boolean captain = k >= orcs + archers, archer = !captain && k >= orcs;
            double s = d[1] + (archer ? 5 : 0) + rng.nextDouble() * 5 - 2.5;
            double[] p = at(s);
            double off = captain ? 0 : (orcs > 1 ? (rng.nextDouble() * 2 - 1) * width : 0);
            Location l = ground(p[0] - p[4] * off, p[1], p[2] + p[3] * off);
            if (l == null) l = courseLoc(s);
            spawnOrc(l, s, archer, captain);
        }
    }

    void spawnOrc(Location l, double s, boolean archer, boolean captain) {
        Class<? extends Mob> type = archer ? Skeleton.class : Husk.class;
        Mob m;
        spawning = true;
        try {
            m = world.spawn(l, type, x -> {
                x.addScoreboardTag(TAG); x.setPersistent(false); x.setRemoveWhenFarAway(false); x.setCanPickupItems(false);
                if (x instanceof Zombie z) z.setAdult();
            });
        } finally { spawning = false; }
        if (!m.isValid()) return;
        m.setCustomName(captain ? ChatColor.DARK_RED + "Orc Captain" : archer ? ChatColor.GRAY + "Orc Archer" : ChatColor.GRAY + "Orc Raider");
        m.setCustomNameVisible(captain);
        var eq = m.getEquipment();
        eq.clear();
        eq.setHelmet(new ItemStack(captain ? Material.NETHERITE_HELMET : Material.LEATHER_HELMET));
        if (archer) eq.setItemInMainHand(new ItemStack(Material.BOW));
        else eq.setItemInMainHand(new ItemStack(captain ? Material.IRON_AXE : Math.random() < .5 ? Material.STONE_SWORD : Material.WOODEN_AXE));
        eq.setHelmetDropChance(0); eq.setItemInMainHandDropChance(0);
        double hp = captain ? 60 : 10;
        set(m, "max_health", hp); m.setHealth(hp);
        set(m, "follow_range", 32);
        if (captain) { set(m, "scale", 1.35); eq.setChestplate(new ItemStack(Material.CHAINMAIL_CHESTPLATE)); eq.setChestplateDropChance(0); }
        g.mobs.add(m); g.mobS.put(m.getUniqueId(), s);
    }

    void mobTick(double lastRider) {
        for (Iterator<Mob> it = g.mobs.iterator(); it.hasNext(); ) {
            Mob m = it.next();
            if (!m.isValid() || m.isDead()) { it.remove(); continue; }
            if (g.mobS.getOrDefault(m.getUniqueId(), 0.0) < lastRider - 70) { m.remove(); it.remove(); continue; }
            Player best = null; double bd = 30 * 30;
            for (Player p : riders()) {
                Rider r = g.riders.get(p.getUniqueId());
                if (r.done || r.out || !p.getWorld().equals(world)) continue;
                double dd = p.getLocation().distanceSquared(m.getLocation());
                if (dd < bd) { bd = dd; best = p; }
            }
            if (best != null && m.getTarget() != best) m.setTarget(best);
        }
    }

    void trample(Rider r, Player p) {
        if (r.horse == null) return;
        Location now = r.horse.getLocation(), was = r.prevHorse;
        r.prevHorse = now;
        if (was == null || !was.getWorld().equals(now.getWorld())) return;
        double dx = now.getX() - was.getX(), dz = now.getZ() - was.getZ(), v = Math.hypot(dx, dz);
        if (v < 0.45 || v > 4) return;
        for (Entity e : r.horse.getNearbyEntities(1.3, 1.0, 1.3)) {
            if (!(e instanceof Mob m) || !m.getScoreboardTags().contains(TAG) || m.getNoDamageTicks() > 8) continue;
            m.damage(14, p);
            if (!m.isDead()) m.setVelocity(new Vector(dx / v * 0.9, 0.45, dz / v * 0.9));
            p.playSound(now, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 0.8f);
        }
    }

    void backOnCourse(Rider r, Player p) {
        double[] cps = nums(getConfig().getList("gauntlet.checkpoints", List.of()), getConfig().getList("gauntlet.checkpoints", List.of()).size());
        double s = 0; for (double c : cps) if (c <= r.s) s = c;
        r.s = s; r.offSince = 0;
        moving.add(r.id);
        if (r.horse != null) { r.horse.eject(); r.horse.remove(); r.horse = null; }
        Location l = courseLoc(s);
        p.teleport(l, PlayerTeleportEvent.TeleportCause.PLUGIN);
        moving.remove(r.id);
        mount(r, p, l);
    }

    void unhorse(Rider r, Player p) {
        r.falls++; g.falls++; g.score -= 300;
        p.setHealth(maxHealth(p)); p.setFireTicks(0);
        p.playSound(p.getLocation(), Sound.ENTITY_HORSE_DEATH, 1f, 1f);
        if (g.falls > allowedFalls()) {
            r.out = true; dismount(r, p);
            title(p, "Unhorsed", "No falls left");
            release(r.id, p);
            return;
        }
        title(p, "Unhorsed!", "-300  |  back to the last banner");
        backOnCourse(r, p);
    }

    void dismount(Rider r, Player p) {
        moving.add(r.id);
        if (r.horse != null) { r.horse.eject(); r.horse.remove(); r.horse = null; }
        moving.remove(r.id);
    }

    /** give a rider their own things back and put them by the start */
    void release(UUID id, Player p) {
        if (p == null) return;
        moving.add(id);
        p.teleport(courseLoc(0), PlayerTeleportEvent.TeleportCause.PLUGIN);
        moving.remove(id);
        restore(p);
        padLatch.add(id);
    }

    void finishRider(Rider r, Player p, long now) {
        r.done = true; r.doneMs = now - g.startMs;
        if (g.firstDone == 0) g.firstDone = now;
        dismount(r, p);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        p.sendMessage(GP + ChatColor.GREEN + "You're through, in " + fmt(r.doneMs) + ".");
        release(r.id, p);
    }

    void conclude() {
        long finishers = g.riders.values().stream().filter(r -> r.done).count();
        long ms = g.riders.values().stream().filter(r -> r.done).mapToLong(r -> r.doneMs).max().orElse(System.currentTimeMillis() - g.startMs);
        int bonus = finishers > 0 ? (int) Math.max(0, getConfig().getInt("gauntlet.par-seconds", 300) - ms / 1000) * 10 : 0;
        int score = Math.max(0, g.score + bonus);
        String names = String.join(" & ", g.riders.values().stream().map(r -> r.name).toList());
        String kind = g.team && g.riders.size() > 1 ? "team" : "solo";
        String key = String.join("+", g.riders.keySet().stream().map(UUID::toString).sorted().toList());
        boolean pb = false, fast = false, top = false;
        if (!g.riders.isEmpty()) {
            String base = "gauntlet." + kind + "." + key;
            if (score > rec.getInt(base + ".score", -1)) { pb = true; top = score > best("gauntlet." + kind, "score", false); rec.set(base + ".score", score); rec.set(base + ".name", names); }
            if (finishers > 0 && ms < rec.getLong(base + ".ms", Long.MAX_VALUE)) { fast = true; rec.set(base + ".ms", ms); rec.set(base + ".name", names); }
        }
        for (Rider r : g.riders.values()) {
            Player p = Bukkit.getPlayer(r.id); if (p == null) continue;
            p.sendMessage(GP + (finishers > 0 ? ChatColor.GREEN + "The charge is won. " : ChatColor.RED + "The charge is broken. ") + ChatColor.WHITE + "Kills " + g.kills + ", time " + fmt(ms) + ", time bonus " + bonus + ", " + ChatColor.GOLD + "score " + score
                + (pb ? "  New best score!" : "") + (fast ? "  Fastest ride yet!" : ""));
            if (r.done) for (String c : getConfig().getStringList("gauntlet-finish-commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", r.name));
        }
        if (top && score > 0) Bukkit.broadcastMessage(GP + ChatColor.GOLD + names + ChatColor.WHITE + " set the " + kind + " record at the Riders' Gauntlet: " + score);
        saveRec();
        endGauntlet(null);
        holos(true);
    }

    void endGauntlet(String why) {
        if (g == null) return;
        Gauntlet old = g;
        for (Rider r : old.riders.values()) {
            Player p = Bukkit.getPlayer(r.id);
            dismount(r, p);
            if (p != null && why != null) p.sendMessage(GP + why);
            if (p != null && !r.done && !r.out && old.st != St.LOBBY) release(r.id, p);
        }
        for (Mob m : old.mobs) m.remove();
        g = null;
    }

    void leaveGauntlet(Player p) {
        if (g == null || !g.riders.containsKey(p.getUniqueId())) { p.sendMessage(GP + "You're not riding."); return; }
        Rider r = g.riders.remove(p.getUniqueId());
        if (g.st != St.LOBBY && !r.done && !r.out) { dismount(r, p); release(r.id, p); }
        p.sendMessage(GP + "You left the Gauntlet.");
        if (g.riders.isEmpty()) endGauntlet(null);
    }

    // ---------- archery ----------
    static boolean onPad(Location l, double[] d) {
        double x2 = d[3] == 0 ? d[0] : d[3], z2 = d[4] == 0 ? d[2] : d[4];
        return l.getX() >= d[0] && l.getX() < x2 + 1 && l.getZ() >= d[2] && l.getZ() < z2 + 1 && l.getY() >= d[1] - 0.2 && l.getY() < d[1] + 1.5;
    }
    /** the range a player is standing at, within 40 blocks */
    Range near(Player p) {
        Range best = null; double bd = 40 * 40;
        if (p.getWorld().equals(world)) for (Range r : ranges.values()) {
            double[] q = r.spots.get(0); Location l = p.getLocation();
            double d = (l.getX() - q[0]) * (l.getX() - q[0]) + (l.getZ() - q[2]) * (l.getZ() - q[2]) + (l.getY() - q[1]) * (l.getY() - q[1]);
            if (d < bd) { bd = d; best = r; }
        }
        return best;
    }

    void joinShoot(Player p, Range r, boolean duel) {
        if (r == null) { p.sendMessage(AP + "Stand at an archery range first."); return; }
        if (busy(p.getUniqueId())) { p.sendMessage(AP + "You're already in a game."); return; }
        if (p.getVehicle() != null || p.getGameMode() == GameMode.SPECTATOR || !p.getWorld().equals(world)) { p.sendMessage(AP + "Come to the range on foot first."); return; }
        Shoot a = shoots.get(r.id);
        if (a != null && !(duel && a.duel && a.st == St.LOBBY && a.shooters.size() < r.spots.size())) { p.sendMessage(AP + "The range is in use. Try again in a minute."); return; }
        if (a == null) {
            a = new Shoot(r); a.duel = duel; a.lobbyEnd = 0; shoots.put(r.id, a);
            if (duel && r.announce) Bukkit.broadcastMessage(AP + p.getName() + " wants a shooting match at " + r.title + ". Stand on the orange carpet there.");
        }
        a.shooters.put(p.getUniqueId(), new Shooter(p));
        if (duel && a.shooters.size() == 2) a.lobbyEnd = System.currentTimeMillis() + getConfig().getInt("archery.lobby-seconds", 10) * 1000L;
        if (duel) for (Player q : shooters(a)) q.sendMessage(AP + p.getName() + " is in (" + a.shooters.size() + ").");
    }

    List<Player> shooters(Shoot a) {
        List<Player> l = new ArrayList<>();
        for (UUID u : a.shooters.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) l.add(p); }
        return l;
    }

    Location spot(Range r, int i) {
        double[] d = r.spots.get(i);
        return new Location(world, d[0], d[1], d[2], r.yaw, 0);
    }
    /** the n-th lit butt of this round: the same order for every shooter, never the same one twice running */
    double[] butt(Shoot a, int n) {
        List<double[]> t = a.r.targets;
        Random rng = new Random();
        while (a.order.size() <= n) {
            int last = a.order.isEmpty() ? -1 : a.order.get(a.order.size() - 1), k;
            do k = rng.nextInt(t.size()); while (t.size() > 1 && k == last);
            a.order.add(k);
        }
        return t.get(a.order.get(n));
    }
    void unmark(Shooter s) { if (s.mark != null) { s.mark.remove(); s.mark = null; } }
    /** light this shooter's next butt: a gold glow that only they can see */
    void mark(Shoot a, Player p, Shooter s) {
        unmark(s);
        double[] d = butt(a, s.lit);
        s.mark = world.spawn(new Location(world, d[0], d[1], d[2]), BlockDisplay.class, x -> {
            x.setBlock(Material.GOLD_BLOCK.createBlockData());
            x.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(0.3f, 1.25f, 0.3f), new org.joml.Quaternionf(), new org.joml.Vector3f(0.4f, 0.4f, 0.4f), new org.joml.Quaternionf()));
            x.setGlowing(true); x.setGlowColorOverride(Color.YELLOW); x.setPersistent(false); x.addScoreboardTag(TAG);
            x.setBrightness(new Display.Brightness(15, 15));
            x.setVisibleByDefault(false);
        });
        p.showEntity(this, s.mark);
    }
    /** gold sparks round the face of the lit butt, seen only by its shooter */
    void ring(Shoot a, Player p, Shooter s) {
        double[] d = butt(a, s.lit);
        double face = a.r.side > 0 ? 1.08 : -0.08;
        for (double k = 0; k <= 1.001; k += 0.25) for (double[] q : new double[][]{{k, 0}, {k, 1}, {0, k}, {1, k}}) {
            if (a.r.alongZ) p.spawnParticle(Particle.WAX_ON, d[0] + q[1], d[1] + q[0], d[2] + face, 1, 0, 0, 0, 0, null, true);
            else p.spawnParticle(Particle.WAX_ON, d[0] + face, d[1] + q[0], d[2] + q[1], 1, 0, 0, 0, 0, null, true);
        }
    }

    void lineUp(Shoot a) {
        a.st = St.COUNT; a.count = 3;
        int i = 0;
        for (Shooter s : new ArrayList<>(a.shooters.values())) {
            Player p = Bukkit.getPlayer(s.id);
            if (p == null || p.isDead() || !stash(p)) { a.shooters.remove(s.id); continue; }
            s.spot = i++;
            moving.add(s.id); p.teleport(spot(a.r, s.spot), PlayerTeleportEvent.TeleportCause.PLUGIN); moving.remove(s.id);
        }
        if (a.shooters.isEmpty()) shoots.remove(a.r.id);
    }

    void shootTick(Shoot a) {
        long now = System.currentTimeMillis();
        if (a.shooters.isEmpty()) { shoots.remove(a.r.id); return; }
        if (a.st == St.LOBBY) {
            if (!a.duel) lineUp(a);
            else if (a.lobbyEnd > 0 && now >= a.lobbyEnd) lineUp(a);
            else if (tickNo % 20 == 0) for (Player p : shooters(a)) p.sendActionBar(ChatColor.YELLOW + (a.lobbyEnd == 0 ? "Waiting for a challenger  (/archery leave)" : "Match starts in " + ((a.lobbyEnd - now) / 1000 + 1) + "s"));
            return;
        }
        if (a.st == St.COUNT) {
            if (tickNo % 20 != 0) return;
            if (a.count > 0) { for (Player p : shooters(a)) { title(p, String.valueOf(a.count), "Hit the glowing target"); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 1f); } a.count--; return; }
            a.st = St.RUN; a.endMs = now + getConfig().getInt("archery.round-seconds", 60) * 1000L;
            for (Player p : shooters(a)) {
                p.getInventory().setItem(0, bow("Range bow", 0));
                p.getInventory().setItem(9, new ItemStack(Material.ARROW));
                p.getInventory().setHeldItemSlot(0);
                mark(a, p, a.shooters.get(p.getUniqueId()));
                title(p, "Loose!", "Hit the glowing target");
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 2f);
            }
            return;
        }
        if (now >= a.endMs) { score(a); return; }
        double[] b = a.r.bounds;
        for (Player p : shooters(a)) {
            Shooter s = a.shooters.get(p.getUniqueId());
            Location l = p.getLocation();
            if (l.getX() < b[0] || l.getZ() < b[1] || l.getX() > b[2] || l.getZ() > b[3]) {
                moving.add(s.id); p.teleport(spot(a.r, s.spot), PlayerTeleportEvent.TeleportCause.PLUGIN); moving.remove(s.id);
            }
            if (tickNo % 6 == 0) ring(a, p, s);
            if (tickNo % 10 == 0) {
                String others = a.shooters.size() > 1 ? "   " + String.join("  ", a.shooters.values().stream().filter(x -> x != s).map(x -> x.name + " " + x.score).toList()) : "";
                p.sendActionBar(ChatColor.AQUA + "" + ((a.endMs - now) / 1000) + "s" + ChatColor.GOLD + "   you " + s.score + ChatColor.GRAY + others);
            }
        }
    }

    void arrowHit(Shoot a, Player p, Block b, Entity ar) {
        Shooter s = a.shooters.get(p.getUniqueId());
        double[] d = butt(a, s.lit);
        if (b.getX() != (int) d[0] || b.getY() != (int) d[1] || b.getZ() != (int) d[2]) {
            for (double[] t : a.r.targets) if (b.getX() == (int) t[0] && b.getY() == (int) t[1] && b.getZ() == (int) t[2]) {
                title(p, "", ChatColor.RED + "Wrong target");
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
            }
            return;
        }
        Vector v = ar.getVelocity();
        RayTraceResult rt = v.lengthSquared() > 0 ? world.rayTraceBlocks(ar.getLocation(), v.clone().normalize(), v.length() + 2) : null;
        Vector h = rt != null ? rt.getHitPosition() : ar.getLocation().toVector();
        double across = a.r.alongZ ? h.getX() - b.getX() : h.getZ() - b.getZ();
        double off = Math.max(Math.abs(h.getY() - b.getY() - .5), Math.abs(across - .5));
        int base = off <= 0.17 ? 10 : off <= 0.34 ? 5 : 2;
        int pts = base * (int) d[3];
        s.score += pts; s.hits++; if (base == 10) s.bulls++;
        title(p, "", (base == 10 ? "Bullseye! " : "") + "+" + pts);
        p.playSound(p.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 1f, base == 10 ? 2f : 1f);
        s.lit++;
        mark(a, p, s);
    }

    void score(Shoot a) {
        int top = a.shooters.values().stream().mapToInt(s -> s.score).max().orElse(0);
        List<String> winners = a.shooters.values().stream().filter(s -> s.score == top).map(s -> s.name).toList();
        String section = "archery.lit." + a.r.id;
        for (Shooter s : a.shooters.values()) {
            Player p = Bukkit.getPlayer(s.id); if (p == null) continue;
            String base = section + "." + s.id;
            boolean pb = s.score > rec.getInt(base + ".score", 0);
            boolean record = s.score > Math.max(0, best(section, "score", false));
            if (pb) { rec.set(base + ".score", s.score); rec.set(base + ".name", s.name); }
            p.sendMessage(AP + "Time. " + ChatColor.GOLD + "Score " + s.score + ChatColor.WHITE + " (" + s.hits + " hits, " + s.bulls + " bullseyes)" + (pb ? ChatColor.GREEN + "  New personal best!" : ""));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
            if (record && a.r.announce) Bukkit.broadcastMessage(AP + ChatColor.GOLD + s.name + ChatColor.WHITE + " set the record at " + a.r.title + ": " + s.score);
        }
        if (a.duel && a.shooters.size() > 1) for (Player p : shooters(a)) p.sendMessage(AP + ChatColor.GOLD + (winners.size() > 1 ? "A draw between " + String.join(" and ", winners) : winners.get(0) + " wins the match!"));
        saveRec();
        endShoot(a, null);
        holos(true);
    }

    void endShoot(Shoot a, String why) {
        a.shooters.values().forEach(this::unmark);
        for (Player p : shooters(a)) { if (why != null) p.sendMessage(AP + why); if (a.st != St.LOBBY) restore(p); padLatch.add(p.getUniqueId()); }
        shoots.remove(a.r.id);
    }
    void endShoots(String why) { for (Shoot a : new ArrayList<>(shoots.values())) endShoot(a, why); }

    /** take a shooter off whatever range they are on; true if they were on one */
    boolean drop(Player p, boolean giveBack) {
        Shoot a = shootOf(p.getUniqueId());
        if (a == null) return false;
        unmark(a.shooters.remove(p.getUniqueId()));
        if (giveBack && a.st != St.LOBBY) restore(p);
        if (a.shooters.isEmpty()) shoots.remove(a.r.id);
        else if (a.st == St.LOBBY && a.shooters.size() < 2) a.lobbyEnd = 0;
        return true;
    }

    void leaveShoot(Player p) {
        p.sendMessage(AP + (drop(p, true) ? "You left the range." : "You're not on the range."));
    }

    @EventHandler public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity() instanceof AbstractArrow ar) || !(ar.getShooter() instanceof Entity s)) return;
        if (s.getScoreboardTags().contains(TAG) || (s instanceof Player p && busy(p.getUniqueId()))) {
            ar.addScoreboardTag(TAG); ar.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED); ar.setPersistent(false);
        }
    }

    @EventHandler public void onHit(ProjectileHitEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        Entity ar = e.getEntity(); Block b = e.getHitBlock();
        if (b == null) return;
        if (ar instanceof AbstractArrow x && x.getShooter() instanceof Player p) {
            Shoot a = shootOf(p.getUniqueId());
            if (a != null && a.st == St.RUN) arrowHit(a, p, b, ar);
        }
        Bukkit.getScheduler().runTask(this, ar::remove);
    }

    // ---------- leaderboards ----------
    long best(String section, String field, boolean low) {
        var s = rec.getConfigurationSection(section);
        long r = low ? Long.MAX_VALUE : -1;
        if (s != null) for (String k : s.getKeys(false)) if (s.contains(k + "." + field)) r = low ? Math.min(r, s.getLong(k + "." + field)) : Math.max(r, s.getLong(k + "." + field));
        return r;
    }
    List<String> board(String section, String field, boolean low, int n) {
        var s = rec.getConfigurationSection(section);
        List<String> out = new ArrayList<>();
        if (s != null) {
            List<String> keys = new ArrayList<>(s.getKeys(false));
            keys.removeIf(k -> !s.contains(k + "." + field));
            keys.sort(Comparator.comparingLong(k -> (low ? 1 : -1) * s.getLong(k + "." + field)));
            for (int i = 0; i < Math.min(n, keys.size()); i++) {
                long v = s.getLong(keys.get(i) + "." + field);
                out.add((i + 1) + ". " + s.getString(keys.get(i) + ".name", "?") + "  " + (field.equals("ms") ? fmt(v) : String.valueOf(v)));
            }
        }
        if (out.isEmpty()) out.add("no one yet");
        return out;
    }
    String gauntletText() {
        String h = ChatColor.GOLD + "THE RIDERS' GAUNTLET\n";
        h += ChatColor.YELLOW + "Solo score\n" + ChatColor.WHITE + String.join("\n", board("gauntlet.solo", "score", false, 5)) + "\n";
        h += ChatColor.YELLOW + "Solo time\n" + ChatColor.WHITE + String.join("\n", board("gauntlet.solo", "ms", true, 3)) + "\n";
        h += ChatColor.YELLOW + "Team score\n" + ChatColor.WHITE + String.join("\n", board("gauntlet.team", "score", false, 3)) + "\n";
        return h + ChatColor.GRAY + "Green: ride alone   Orange: ride as a team";
    }
    String archeryText(Range r) {
        return ChatColor.GOLD + r.title.toUpperCase() + "\n" + ChatColor.YELLOW + "Best 60 seconds\n" + ChatColor.WHITE + String.join("\n", board("archery.lit." + r.id, "score", false, 5))
            + "\n" + ChatColor.GRAY + "Green: shoot alone   Orange: match";
    }
    void holos(boolean redo) {
        holo(dl("gauntlet.holo", 3), "hg_g", gauntletText(), redo);
        for (Range r : ranges.values()) holo(r.holo, "hg_a", archeryText(r), redo);
    }
    void holo(double[] d, String tag, String text, boolean redo) {
        Location l = new Location(world, d[0], d[1], d[2]);
        if (!world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;
        List<Entity> have = new ArrayList<>();
        for (Entity e : world.getNearbyEntities(l, 2, 3, 2)) if (e instanceof TextDisplay && e.getScoreboardTags().contains(tag)) have.add(e);
        if (have.size() == 1) { if (redo) ((TextDisplay) have.get(0)).setText(text); return; }
        have.forEach(Entity::remove);
        world.spawn(l, TextDisplay.class, t -> { t.setText(text); t.setBillboard(Display.Billboard.CENTER); t.addScoreboardTag(tag); t.addScoreboardTag(TAG); t.setPersistent(false); });
    }

    // ---------- events ----------
    Rider rider(Entity e) { return g != null && e instanceof Player && g.st != St.LOBBY ? active(g.riders.get(e.getUniqueId())) : null; }
    static Rider active(Rider r) { return r == null || r.done || r.out ? null : r; }
    boolean playing(UUID u) { return savedFile(u).exists() && busy(u); }

    @EventHandler(priority = EventPriority.HIGHEST) public void onSpawn(CreatureSpawnEvent e) { if (spawning) e.setCancelled(false); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true) public void onDamage(EntityDamageEvent e) {
        Entity v = e.getEntity();
        Entity src = null;
        if (e instanceof EntityDamageByEntityEvent by) {
            src = by.getDamager();
            if (src instanceof Projectile pr && pr.getShooter() instanceof Entity s) src = s;
        }
        boolean gmob = src != null && src instanceof Mob && src.getScoreboardTags().contains(TAG);
        if (v.getScoreboardTags().contains(TAG)) {
            // only riders may hurt the horde; horses are never hurt
            if (v instanceof Horse || src == null || rider(src) == null) e.setCancelled(true);
            return;
        }
        if (gmob && rider(v) == null) { e.setCancelled(true); return; }
        if (v instanceof Player p && busy(p.getUniqueId())) {
            if (src instanceof Player) { e.setCancelled(true); return; }
            if (!playing(p.getUniqueId())) return;
            Rider r = rider(p);
            if (r == null || e.getCause() == EntityDamageEvent.DamageCause.FALL) { e.setCancelled(true); return; }
            if (e.getFinalDamage() >= p.getHealth() + p.getAbsorptionAmount()) {
                e.setCancelled(true);
                Bukkit.getScheduler().runTask(this, () -> { if (rider(p) == r && p.isOnline()) unhorse(r, p); });
                p.setHealth(maxHealth(p));
            }
        }
    }

    @EventHandler public void onDeath(EntityDeathEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        e.getDrops().clear(); e.setDroppedExp(0);
        if (g == null) return;
        Player k = e.getEntity().getKiller();
        if (k == null || !g.riders.containsKey(k.getUniqueId())) return;
        boolean captain = e.getEntity().getCustomName() != null && e.getEntity().getCustomName().contains("Captain");
        int pts = captain ? 1000 : e.getEntity() instanceof Skeleton ? 150 : 100;
        g.score += pts; g.kills++;
        k.playSound(k.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, captain ? 0.5f : 1.5f);
        if (captain) Bukkit.getScheduler().runTask(this, () -> { for (Player p : riders()) title(p, "", "The Orc Captain falls!  +1000"); });
    }

    @EventHandler public void onPlayerDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        if (!playing(p.getUniqueId())) return;
        e.setKeepInventory(true); e.getDrops().clear(); e.setKeepLevel(true); e.setDroppedExp(0);
        if (g != null && g.riders.containsKey(p.getUniqueId())) { Rider r = g.riders.get(p.getUniqueId()); r.out = true; dismount(r, p); }
        drop(p, false);
    }
    @EventHandler public void onRespawn(PlayerRespawnEvent e) { Bukkit.getScheduler().runTaskLater(this, () -> { if (!busyRiding(e.getPlayer().getUniqueId())) restore(e.getPlayer()); }, 2); }
    boolean busyRiding(UUID u) { if (shootOf(u) != null) return true; return g != null && active(g.riders.get(u)) != null; }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (g != null && g.riders.containsKey(p.getUniqueId())) {
            Rider r = g.riders.remove(p.getUniqueId());
            dismount(r, p);
            if (savedFile(r.id).exists()) { moving.add(r.id); p.teleport(courseLoc(0), PlayerTeleportEvent.TeleportCause.PLUGIN); moving.remove(r.id); restore(p); }
            if (g.riders.isEmpty()) endGauntlet(null);
        }
        drop(p, true);
    }
    @EventHandler public void onJoin(PlayerJoinEvent e) { restore(e.getPlayer()); }

    @EventHandler(ignoreCancelled = true) public void onDismount(EntityDismountEvent e) {
        Rider r = rider(e.getEntity());
        if (r != null && g.st == St.RUN && !moving.contains(r.id) && e.getDismounted() == r.horse && e.isCancellable()) e.setCancelled(true);
    }
    @EventHandler public void onTarget(EntityTargetEvent e) {
        if (e.getEntity().getScoreboardTags().contains(TAG) && e.getTarget() != null && rider(e.getTarget()) == null) e.setCancelled(true);
    }
    @EventHandler public void onCombust(EntityCombustEvent e) { if (e.getEntity() instanceof Mob && e.getEntity().getScoreboardTags().contains(TAG)) e.setCancelled(true); }

    @EventHandler public void onDrop(PlayerDropItemEvent e) { if (playing(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler public void onPickup(EntityPickupItemEvent e) { if (e.getEntity() instanceof Player p && playing(p.getUniqueId())) e.setCancelled(true); }
    @EventHandler public void onOpen(InventoryOpenEvent e) { if (playing(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler public void onUseEntity(PlayerInteractEntityEvent e) {
        if (!playing(e.getPlayer().getUniqueId())) return;
        Rider r = rider(e.getPlayer());
        if (r == null || e.getRightClicked() != r.horse) e.setCancelled(true);
    }
    @EventHandler public void onUseStand(PlayerInteractAtEntityEvent e) { if (playing(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler public void onTp(PlayerTeleportEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        if (!playing(u)) return;
        PlayerTeleportEvent.TeleportCause c = e.getCause();
        if (c == PlayerTeleportEvent.TeleportCause.COMMAND || c == PlayerTeleportEvent.TeleportCause.ENDER_PEARL) {
            e.setCancelled(true);
            e.getPlayer().sendMessage("No teleporting mid-game. Use /gauntlet leave or /archery leave.");
        }
    }

    @EventHandler public void onSign(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || !(e.getClickedBlock().getState() instanceof Sign s)) return;
        String l0 = ChatColor.stripColor(s.getSide(Side.FRONT).getLine(0)).trim();
        String l1 = ChatColor.stripColor(s.getSide(Side.FRONT).getLine(1)).trim().toLowerCase();
        if (l0.equalsIgnoreCase("[Gauntlet]")) { e.setCancelled(true); joinGauntlet(e.getPlayer(), l1.startsWith("team")); }
        else if (l0.equalsIgnoreCase("[Archery]")) { e.setCancelled(true); joinShoot(e.getPlayer(), near(e.getPlayer()), l1.startsWith("duel") || l1.startsWith("match")); }
    }

    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        boolean gauntlet = cmd.getName().equalsIgnoreCase("gauntlet");
        String pre = gauntlet ? GP : AP;
        String sub = args.length == 0 ? "help" : args[0].toLowerCase();
        if (sub.equals("top")) {
            List<String> texts = new ArrayList<>();
            if (gauntlet) texts.add(gauntletText()); else for (Range r : ranges.values()) texts.add(archeryText(r));
            for (String t : texts) for (String line : t.split("\n")) sender.sendMessage(line);
            return true;
        }
        if (sender.hasPermission("highmeadgames.admin")) {
            if (sub.equals("stop")) { if (gauntlet) endGauntlet("Stopped by an admin."); else endShoots("Stopped by an admin."); sender.sendMessage(pre + "Stopped."); return true; }
            if (sub.equals("reload")) { endGauntlet("Reloading."); endShoots("Reloading."); loadCourse(); holos(true); sender.sendMessage(pre + "Reloaded: " + (int) total + " blocks, " + waves().size() + " waves."); return true; }
            if (sub.equals("status")) {
                sender.sendMessage(pre + "gauntlet " + (g == null ? "idle" : g.st + " riders=" + g.riders.size() + " mobs=" + g.mobs.size() + " score=" + g.score) + "; range " + shoots.size() + " of " + ranges.size() + " in use");
                return true;
            }
        }
        if (!(sender instanceof Player p)) { sender.sendMessage(pre + "Players only."); return true; }
        switch (sub) {
            case "join" -> { if (gauntlet) joinGauntlet(p, args.length > 1 && args[1].equalsIgnoreCase("team")); else joinShoot(p, near(p), args.length > 1 && !args[1].equalsIgnoreCase("solo")); }
            case "start" -> {
                if (gauntlet) { if (g != null && g.st == St.LOBBY && g.riders.containsKey(p.getUniqueId())) g.lobbyEnd = 0; else p.sendMessage(pre + "Nothing to start."); }
                else { Shoot a = shootOf(p.getUniqueId()); if (a != null && a.st == St.LOBBY && a.shooters.size() > 1) a.lobbyEnd = 1; else p.sendMessage(pre + "A match needs two archers."); }
            }
            case "leave", "quit" -> { if (gauntlet) leaveGauntlet(p); else leaveShoot(p); }
            case "me" -> {
                if (gauntlet) p.sendMessage(pre + "Your best solo score: " + rec.getInt("gauntlet.solo." + p.getUniqueId() + ".score", 0)
                    + (rec.contains("gauntlet.solo." + p.getUniqueId() + ".ms") ? ", fastest " + fmt(rec.getLong("gauntlet.solo." + p.getUniqueId() + ".ms")) : ""));
                else for (Range r : ranges.values()) p.sendMessage(pre + r.title + ": " + rec.getInt("archery.lit." + r.id + "." + p.getUniqueId() + ".score", 0));
            }
            default -> p.sendMessage(pre + "/" + label + (gauntlet ? " join [team] | start | leave | top | me" : " join [duel] | start | leave | top | me"));
        }
        return true;
    }
}
