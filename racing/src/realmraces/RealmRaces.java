package realmraces;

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
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

public final class RealmRaces extends JavaPlugin implements Listener {
    static final String P = ChatColor.GOLD + "[Race] " + ChatColor.WHITE;
    static final String TAG = "realmraces";

    final class Course {
        String id, title, type; int laps = 1;
        double sx, sy, sz; float syaw; double[] exit;
        final List<double[]> cps = new ArrayList<>();
        final List<double[]> pickups = new ArrayList<>(), slowZones = new ArrayList<>(), speedZones = new ArrayList<>(), gates = new ArrayList<>();
        final Set<Material> slowBlocks = new HashSet<>(), speedBlocks = new HashSet<>();
        double gatePenalty = 3;
        final List<double[]> pads = new ArrayList<>(); // x1 y1 z1 x2 y2 z2 mode(0 solo,1 h2h)
        boolean horse() { return type.equals("horse"); }
    }

    enum St { LOBBY, COUNT, RUN, DONE }

    final class Racer {
        final UUID id; final String name; Entity mount;
        Location prev; long boostUntil; final Map<Integer, Long> cd = new HashMap<>(); int gateMask;
        int snaps = 0; int next = 0, lap = 1; Location last; long finishMs = -1; double penalty = 0;
        Racer(Player p) { id = p.getUniqueId(); name = p.getName(); }
    }

    final class Run {
        final Course c; final boolean h2h; St st = St.LOBBY;
        final LinkedHashMap<UUID, Racer> racers = new LinkedHashMap<>();
        long startMs, doneAt; int count, lobby; boolean winnerShown;
        Run(Course c, boolean h2h) { this.c = c; this.h2h = h2h; }
    }

    private final Map<String, Course> courses = new LinkedHashMap<>();
    private final List<Run> runs = new ArrayList<>();
    private final Map<UUID, Run> byPlayer = new HashMap<>();
    private World world;
    private File recFile; private YamlConfiguration rec;
    private int tickNo;

    @Override public void onEnable() {
        saveDefaultConfig();
        recFile = new File(getDataFolder(), "records.yml"); rec = YamlConfiguration.loadConfiguration(recFile);
        loadCourses();
        getServer().getPluginManager().registerEvents(this, this);
        cleanMounts();
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20, 2);
        getLogger().info("RealmRaces: " + courses.size() + " courses");
    }

    @Override public void onDisable() {
        for (Run r : new ArrayList<>(runs)) endRun(r, "Server stopping");
        cleanMounts(); saveRec();
    }

    void cleanMounts() {
        for (World w : Bukkit.getWorlds()) for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove();
    }

    void loadCourses() {
        reloadConfig(); courses.clear();
        world = Bukkit.getWorld(getConfig().getString("world", "world"));
        ConfigurationSection cs = getConfig().getConfigurationSection("courses");
        if (cs == null) return;
        for (String id : cs.getKeys(false)) {
            ConfigurationSection s = cs.getConfigurationSection(id);
            Course c = new Course(); c.id = id; c.title = s.getString("title", id); c.type = s.getString("type", "horse");
            c.laps = Math.max(1, s.getInt("laps", 1));
            List<Double> st = s.getDoubleList("start");
            if (st.size() < 4) continue;
            List<Double> ex = s.getDoubleList("exit"); if (ex.size() >= 4) c.exit = new double[]{ex.get(0), ex.get(1), ex.get(2), ex.get(3)};
            c.sx = st.get(0); c.sy = st.get(1); c.sz = st.get(2); c.syaw = st.get(3).floatValue();
            for (List<?> l : s.getList("checkpoints", List.of()).stream().filter(o -> o instanceof List).map(o -> (List<?>) o).toList()) {
                double[] d = new double[4];
                for (int i = 0; i < 4 && i < l.size(); i++) d[i] = ((Number) l.get(i)).doubleValue();
                if (d[3] <= 0) d[3] = 8;
                c.cps.add(d);
            }
            c.gatePenalty = s.getDouble("gate-penalty", 3);
            for (List<?> l : lists(s, "pickups")) c.pickups.add(nums(l, 3));
            for (List<?> l : lists(s, "slow-zones")) c.slowZones.add(box(nums(l, 6)));
            for (List<?> l : lists(s, "speed-zones")) c.speedZones.add(box(nums(l, 6)));
            for (List<?> l : lists(s, "gates")) c.gates.add(nums(l, 4));
            for (String m : s.getStringList("slow-blocks")) { Material mt = Material.matchMaterial(m); if (mt != null) c.slowBlocks.add(mt); }
            for (String m : s.getStringList("speed-blocks")) { Material mt = Material.matchMaterial(m); if (mt != null) c.speedBlocks.add(mt); }
            ConfigurationSection ps = s.getConfigurationSection("pads");
            if (ps != null) for (String k : ps.getKeys(false)) {
                List<Double> b = ps.getDoubleList(k + ".box");
                if (b.size() < 6) continue;
                c.pads.add(new double[]{Math.min(b.get(0), b.get(3)), Math.min(b.get(1), b.get(4)), Math.min(b.get(2), b.get(5)),
                    Math.max(b.get(0), b.get(3)) + 1, Math.max(b.get(1), b.get(4)) + 2, Math.max(b.get(2), b.get(5)) + 1,
                    ps.getString(k + ".mode", "solo").startsWith("h") ? 1 : 0});
            }
            if (!c.cps.isEmpty()) courses.put(id, c);
        }
    }

    static List<List<?>> lists(ConfigurationSection s, String k) {
        List<List<?>> r = new ArrayList<>();
        for (Object o : s.getList(k, List.of())) if (o instanceof List<?> l) r.add(l);
        return r;
    }
    static double[] nums(List<?> l, int n) { double[] d = new double[n]; for (int i = 0; i < n && i < l.size(); i++) d[i] = ((Number) l.get(i)).doubleValue(); return d; }
    static double[] box(double[] d) { return new double[]{Math.min(d[0], d[3]), Math.min(d[1], d[4]), Math.min(d[2], d[5]), Math.max(d[0], d[3]) + 1, Math.max(d[1], d[4]) + 2, Math.max(d[2], d[5]) + 1}; }
    static boolean in(double[] b, Location l) { return l.getX() >= b[0] && l.getX() < b[3] && l.getY() >= b[1] - 1 && l.getY() < b[4] && l.getZ() >= b[2] && l.getZ() < b[5]; }
    static boolean cross(double ax, double az, double bx, double bz, double cx, double cz, double dx, double dz) {
        double d1 = (bx - ax) * (cz - az) - (bz - az) * (cx - ax), d2 = (bx - ax) * (dz - az) - (bz - az) * (dx - ax);
        double d3 = (dx - cx) * (az - cz) - (dz - cz) * (ax - cx), d4 = (dx - cx) * (bz - cz) - (dz - cz) * (bx - cx);
        return d1 * d2 < 0 && d3 * d4 < 0;
    }

    void saveCourses() {
        getConfig().set("courses", null);
        for (Course c : courses.values()) {
            String b = "courses." + c.id + ".";
            getConfig().set(b + "title", c.title); getConfig().set(b + "type", c.type); getConfig().set(b + "laps", c.laps);
            getConfig().set(b + "start", List.of(c.sx, c.sy, c.sz, (double) c.syaw));
            List<List<Double>> l = new ArrayList<>();
            for (double[] d : c.cps) l.add(List.of(d[0], d[1], d[2], d[3]));
            getConfig().set(b + "checkpoints", l);
            getConfig().set(b + "gate-penalty", c.gatePenalty);
            List<List<Double>> pk = new ArrayList<>(); for (double[] d : c.pickups) pk.add(List.of(d[0], d[1], d[2]));
            getConfig().set(b + "pickups", pk);
            List<List<Double>> gl = new ArrayList<>(); for (double[] d : c.gates) gl.add(List.of(d[0], d[1], d[2], d[3]));
            getConfig().set(b + "gates", gl);
            List<List<Double>> sz = new ArrayList<>(); for (double[] d : c.slowZones) sz.add(List.of(d[0], d[1], d[2], d[3] - 1, d[4] - 2, d[5] - 1));
            getConfig().set(b + "slow-zones", sz);
            List<List<Double>> fz = new ArrayList<>(); for (double[] d : c.speedZones) fz.add(List.of(d[0], d[1], d[2], d[3] - 1, d[4] - 2, d[5] - 1));
            getConfig().set(b + "speed-zones", fz);
            getConfig().set(b + "slow-blocks", c.slowBlocks.stream().map(Material::name).toList());
            getConfig().set(b + "speed-blocks", c.speedBlocks.stream().map(Material::name).toList());
            int pi = 0;
            for (double[] d : c.pads) {
                String pb = b + "pads.p" + (pi++) + ".";
                getConfig().set(pb + "mode", d[6] == 1 ? "h2h" : "solo");
                getConfig().set(pb + "box", List.of(d[0], d[1], d[2], d[3] - 1, d[4] - 2, d[5] - 1));
            }
        }
        saveConfig();
    }

    void saveRec() { try { rec.save(recFile); } catch (Exception e) { getLogger().warning("records: " + e); } }

    // ---------- tick ----------
    final Set<UUID> padLatch = new HashSet<>();
    void padTick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID u = p.getUniqueId();
            if (!p.getWorld().equals(world)) { padLatch.remove(u); continue; }
            Course hit = null; int mode = 0; Location l = p.getLocation();
            for (Course c : courses.values()) for (double[] d : c.pads)
                if (l.getX() >= d[0] && l.getX() < d[3] && l.getY() >= d[1] - 1 && l.getY() < d[4] && l.getZ() >= d[2] && l.getZ() < d[5]) { hit = c; mode = (int) d[6]; }
            if (hit == null) { padLatch.remove(u); continue; }
            if (padLatch.contains(u)) continue;
            if (!p.isSneaking()) { if (tickNo % 40 == 0 && !byPlayer.containsKey(u)) p.sendActionBar(ChatColor.YELLOW + "Crouch (sneak) on the pad to start " + hit.title); continue; }
            padLatch.add(u);
            if (byPlayer.containsKey(u) || p.getVehicle() != null) continue;
            join(p, hit.id, mode == 1);
        }
    }

    void tick() {
        tickNo += 2;
        padTick();
        for (Run r : new ArrayList<>(runs)) {
            switch (r.st) {
                case LOBBY -> {
                    if (r.racers.size() >= 2) {
                        if (r.lobby == 0) r.lobby = getConfig().getInt("countdown-seconds", 20) * 10;
                        r.lobby -= 2;
                        if (tickNo % 20 == 0) {
                            int s = r.lobby / 10;
                            for (Player p : players(r)) p.sendActionBar(ChatColor.YELLOW + r.c.title + ": race starts in " + s + "s (" + r.racers.size() + " racers)");
                        }
                        if (r.lobby <= 0 || r.racers.size() >= getConfig().getInt("max-racers", 4)) beginCountdown(r);
                    } else r.lobby = 0;
                }
                case COUNT -> {
                    if (tickNo % 20 == 0) {
                        if (r.count > 0) {
                            for (Player p : players(r)) { p.showTitle(net.kyori.adventure.title.Title.title(net.kyori.adventure.text.Component.text(String.valueOf(r.count)), net.kyori.adventure.text.Component.empty(), net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(900), java.time.Duration.ZERO))); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1f); }
                            r.count--;
                        } else go(r);
                    }
                }
                case RUN -> runTick(r);
                case DONE -> { if (System.currentTimeMillis() > r.doneAt) endRun(r, null); }
            }
        }
    }

    List<Player> players(Run r) {
        List<Player> l = new ArrayList<>();
        for (UUID u : r.racers.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) l.add(p); }
        return l;
    }

    final Map<String, List<Entity>> pickupEnts = new HashMap<>();
    void spawnPickups(Course c) {
        if (pickupEnts.containsKey(c.id) || c.pickups.isEmpty()) return;
        List<Entity> l = new ArrayList<>();
        for (double[] d : c.pickups) {
            ItemDisplay e = world.spawn(new Location(world, d[0], d[1] + 1.2, d[2]), ItemDisplay.class, x -> {
                x.setItemStack(new ItemStack(c.horse() ? Material.GOLDEN_CARROT : Material.PRISMARINE_CRYSTALS));
                x.setBillboard(Display.Billboard.CENTER);
                x.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.Quaternionf(), new org.joml.Vector3f(1.6f, 1.6f, 1.6f), new org.joml.Quaternionf()));
                x.setGlowing(true); x.setPersistent(false); x.addScoreboardTag(TAG);
            });
            l.add(e);
        }
        pickupEnts.put(c.id, l);
    }
    void dropPickups(Course c) {
        if (runs.stream().anyMatch(x -> x.c == c)) return;
        List<Entity> l = pickupEnts.remove(c.id);
        if (l != null) for (Entity e : l) e.remove();
    }

    void beginCountdown(Run r) {
        r.st = St.COUNT; r.count = 3; spawnPickups(r.c);
        int n = r.racers.size(), i = 0;
        for (Racer rc : r.racers.values()) {
            Player p = Bukkit.getPlayer(rc.id); if (p == null) continue;
            Location l = slot(r.c, i++, n); rc.last = l;
            p.teleport(l, PlayerTeleportEvent.TeleportCause.PLUGIN);
        }
    }

    Location slot(Course c, int i, int n) {
        double yaw = Math.toRadians(c.syaw);
        double rx = Math.cos(yaw), rz = Math.sin(yaw);
        double off = (i - (n - 1) / 2.0) * 3.0;
        return new Location(world, c.sx + rx * off, c.sy, c.sz + rz * off, c.syaw, 0);
    }

    void go(Run r) {
        r.st = St.RUN; r.startMs = System.currentTimeMillis();
        for (Racer rc : r.racers.values()) {
            Player p = Bukkit.getPlayer(rc.id); if (p == null) continue;
            mountUp(r.c, rc, p, rc.last);
            p.showTitle(net.kyori.adventure.title.Title.title(net.kyori.adventure.text.Component.text(ChatColor.GREEN + "GO!"), net.kyori.adventure.text.Component.empty()));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 2f);
        }
    }

    boolean spawning;
    @EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
    public void onSpawn(org.bukkit.event.entity.CreatureSpawnEvent e) { if (spawning) e.setCancelled(false); }

    void mountUp(Course c, Racer rc, Player p, Location at) {
        if (rc.mount != null) rc.mount.remove();
        Entity m;
        spawning = true;
        try {
        if (c.horse()) {
            Horse h = (Horse) world.spawnEntity(at, EntityType.HORSE);
            h.setTamed(true); h.setOwner(p); h.setAdult();
            h.getInventory().setSaddle(new ItemStack(Material.SADDLE));
            h.setColor(Horse.Color.CHESTNUT); h.setStyle(Horse.Style.NONE);
            attr(h, "movement_speed", 0.3375); attr(h, "jump_strength", 0.62);
            h.setHealth(h.getAttribute(Objects.requireNonNull(Registry.ATTRIBUTE.get(NamespacedKey.minecraft("max_health")))).getBaseValue());
            m = h;
        } else {
            EntityType t; try { t = EntityType.valueOf("OAK_BOAT"); } catch (IllegalArgumentException e) { t = EntityType.valueOf("BOAT"); }
            m = world.spawnEntity(at, t);
        }
        } finally { spawning = false; }
        m.setInvulnerable(true); m.setPersistent(false); m.addScoreboardTag(TAG); m.setSilent(false);
        m.setRotation(at.getYaw(), 0);
        rc.mount = m;
        final Entity fm = m;
        Bukkit.getScheduler().runTaskLater(this, () -> { if (fm.isValid() && p.isOnline()) fm.addPassenger(p); }, 2);
    }

    void attr(LivingEntity e, String key, double v) {
        Attribute a = Registry.ATTRIBUTE.get(NamespacedKey.minecraft(key));
        if (a == null) return;
        AttributeInstance ai = e.getAttribute(a);
        if (ai != null) ai.setBaseValue(v);
    }

    void runTick(Run r) {
        long now = System.currentTimeMillis();
        long maxMs = getConfig().getLong("max-run-seconds", 900) * 1000;
        int n = r.c.cps.size();
        boolean anyLeft = false;
        for (Racer rc : new ArrayList<>(r.racers.values())) {
            if (rc.finishMs >= 0) continue;
            Player p = Bukkit.getPlayer(rc.id);
            if (p == null) { r.racers.remove(rc.id); byPlayer.remove(rc.id); if (rc.mount != null) rc.mount.remove(); continue; }
            long el = now - r.startMs + (long) (rc.penalty * 1000);
            if (el > maxMs) { fail(r, rc, p, "Out of time."); continue; }
            anyLeft = true;
            if (rc.mount != null && rc.mount.getPassengers().contains(p)) rc.snaps = 0;
            // keep rider on the mount
            if (rc.mount == null || !rc.mount.isValid() || rc.mount.isDead()) { mountUp(r.c, rc, p, rc.last); rc.penalty += 3; }
            else if (!rc.mount.getPassengers().contains(p)) { if (tickNo % 10 == 0) { if (++rc.snaps >= 4) { fail(r, rc, p, "You lost your mount."); continue; } snapBack(r, rc, p, 3); } }
            else if (p.getLocation().getY() < r.c.sy - 40) { snapBack(r, rc, p, getConfig().getDouble("reset-penalty-seconds", 5)); }
            double[] cp = r.c.cps.get(rc.next);
            Location pl = p.getLocation();
            effects(r, rc, p, pl, now);

            double dx = pl.getX() - cp[0], dz = pl.getZ() - cp[2], dy = pl.getY() - cp[1];
            if (dx * dx + dz * dz <= cp[3] * cp[3] && Math.abs(dy) <= cp[3] + 6) {
                rc.last = new Location(world, cp[0], cp[1], cp[2], pl.getYaw(), 0);
                if (rc.next == n - 1 && !r.c.gates.isEmpty()) {
                    int missed = r.c.gates.size() - Integer.bitCount(rc.gateMask);
                    if (missed > 0) { rc.penalty += missed * r.c.gatePenalty; el += (long) (missed * r.c.gatePenalty * 1000); p.sendMessage(P + ChatColor.RED + "Missed " + missed + " gate" + (missed > 1 ? "s" : "") + " (+" + (int) (missed * r.c.gatePenalty) + "s)"); }
                    rc.gateMask = 0;
                }
                if (rc.next == n - 1 && rc.lap >= r.c.laps) { finish(r, rc, p, el); continue; }
                p.playSound(pl, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.4f);
                if (rc.next == n - 1) { rc.next = 0; rc.lap++; p.sendMessage(P + "Lap " + rc.lap + " of " + r.c.laps); }
                else rc.next++;
            }
            if (tickNo % 4 == 0) {
                p.sendActionBar(ChatColor.AQUA + fmt(el) + ChatColor.GRAY + "  |  checkpoint " + (rc.next + 1) + "/" + n + (r.c.laps > 1 ? "  lap " + rc.lap + "/" + r.c.laps : ""));
            }
            if (tickNo % 10 == 0) {
                double[] nc = r.c.cps.get(rc.next);
                for (int y = 0; y < 14; y += 2) p.spawnParticle(Particle.END_ROD, nc[0], nc[1] + 1 + y, nc[2], 1, 0, 0, 0, 0);
                for (int a = 0; a < 12; a++) { double an = a * Math.PI / 6; p.spawnParticle(Particle.END_ROD, nc[0] + Math.cos(an) * nc[3], nc[1] + 1, nc[2] + Math.sin(an) * nc[3], 1, 0, 0, 0, 0); }
            }
        }
        if (!anyLeft) { r.st = St.DONE; r.doneAt = now + 5000; }
        else if (r.winnerShown && r.racers.values().stream().anyMatch(x -> x.finishMs >= 0)) {
            // after the first finisher, others get 60 s
            long first = r.racers.values().stream().filter(x -> x.finishMs >= 0).mapToLong(x -> x.finishMs).min().orElse(0);
            if ((now - r.startMs) - first > 60000) { r.st = St.DONE; r.doneAt = now; }
        }
    }

    void boost(Racer rc, Player p, long now, int ms) {
        rc.boostUntil = now + ms;
        if (rc.mount instanceof LivingEntity le) {
            org.bukkit.potion.PotionEffectType t = org.bukkit.potion.PotionEffectType.SPEED;
            le.addPotionEffect(new org.bukkit.potion.PotionEffect(t, ms / 50, 2, false, true));
        }
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.8f);
        p.sendActionBar(ChatColor.GOLD + "BOOST!");
    }

    void effects(Run r, Racer rc, Player p, Location pl, long now) {
        Course c = r.c;
        Location from = rc.prev == null ? pl : rc.prev; rc.prev = pl.clone();
        for (int i = 0; i < c.gates.size(); i++) {
            if ((rc.gateMask & (1 << i)) != 0) continue;
            double[] g = c.gates.get(i);
            if (cross(from.getX(), from.getZ(), pl.getX(), pl.getZ(), g[0], g[1], g[2], g[3])) {
                rc.gateMask |= 1 << i;
                p.playSound(pl, Sound.BLOCK_BELL_USE, 0.8f, 1.6f);
                p.sendActionBar(ChatColor.GREEN + "Gate " + (i + 1) + "/" + c.gates.size());
            }
        }
        for (int i = 0; i < c.pickups.size(); i++) {
            double[] d = c.pickups.get(i);
            if (rc.cd.getOrDefault(i, 0L) > now) continue;
            double dx = pl.getX() - d[0], dz = pl.getZ() - d[2];
            if (dx * dx + dz * dz <= 6.25 && Math.abs(pl.getY() - d[1]) < 4) { rc.cd.put(i, now + 8000); boost(rc, p, now, 3000); }
        }
        if (rc.mount == null) return;
        Location ml = rc.mount.getLocation();
        boolean slow = false, fast = false;
        for (double[] b : c.slowZones) if (in(b, ml)) slow = true;
        for (double[] b : c.speedZones) if (in(b, ml)) fast = true;
        Material under = ml.clone().subtract(0, 0.3, 0).getBlock().getType();
        if (c.slowBlocks.contains(under)) slow = true;
        if (c.speedBlocks.contains(under)) fast = true;
        if (fast && rc.boostUntil < now + 400) boost(rc, p, now, 1000);
        if (slow && rc.boostUntil < now) {
            if (rc.mount instanceof LivingEntity le) le.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SLOWNESS, 14, 2, false, false));
            else rc.mount.setVelocity(rc.mount.getVelocity().multiply(0.5));
            if (tickNo % 20 == 0) p.sendActionBar(ChatColor.DARK_GREEN + "Slowed!");
        }
        if (!(rc.mount instanceof LivingEntity) && rc.boostUntil > now) {
            org.bukkit.util.Vector v = rc.mount.getVelocity(); v.setY(0);
            org.bukkit.util.Vector dir = v.lengthSquared() > 0.0025 ? v.normalize() : ml.getDirection().setY(0).normalize();
            rc.mount.setVelocity(dir.multiply(0.8));
        }
    }

    void snapBack(Run r, Racer rc, Player p, double pen) {
        rc.penalty += pen;
        Location at = rc.last;
        internalTp = true;
        try {
            if (rc.mount != null) { rc.mount.eject(); rc.mount.teleport(at); }
            p.teleport(at, PlayerTeleportEvent.TeleportCause.PLUGIN);
        } finally { internalTp = false; }
        final Entity m = rc.mount;
        Bukkit.getScheduler().runTaskLater(this, () -> { if (m != null && m.isValid() && p.isOnline()) m.addPassenger(p); }, 2);
        p.sendMessage(P + "Back to your last checkpoint (+" + (int) pen + "s).");
    }

    void fail(Run r, Racer rc, Player p, String why) {
        rc.finishMs = Long.MAX_VALUE / 4;
        p.sendMessage(P + ChatColor.RED + why + " Run over.");
        internalTp = true;
        try {
            if (rc.mount != null) { rc.mount.eject(); rc.mount.remove(); }
            p.teleport(exitLoc(r.c), PlayerTeleportEvent.TeleportCause.PLUGIN);
        } finally { internalTp = false; }
    }

    void finish(Run r, Racer rc, Player p, long ms) {
        rc.finishMs = ms;
        if (rc.mount != null) { rc.mount.eject(); rc.mount.remove(); rc.mount = null; }
        p.teleport(exitLoc(r.c), PlayerTeleportEvent.TeleportCause.PLUGIN);
        String base = "best." + r.c.id + "." + rc.id;
        long old = rec.getLong(base + ".ms", Long.MAX_VALUE);
        boolean pb = ms < old;
        if (pb) { rec.set(base + ".ms", ms); rec.set(base + ".name", rc.name); }
        int total = rec.getInt("runs." + rc.id, 0) + 1; rec.set("runs." + rc.id, total);
        rec.set("runs-course." + r.c.id + "." + rc.id, rec.getInt("runs-course." + r.c.id + "." + rc.id, 0) + 1);
        int rank = rankOf(r.c.id, rc.id);
        p.sendMessage(P + ChatColor.GREEN + "Finished " + r.c.title + " in " + fmt(ms) + (pb ? ChatColor.GOLD + "  New personal best!" : "") + ChatColor.GRAY + "  (rank #" + rank + ")");
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        if (pb && rank == 1) Bukkit.broadcastMessage(P + ChatColor.GOLD + rc.name + ChatColor.WHITE + " set a new record at " + r.c.title + ": " + fmt(ms));
        if (r.h2h && !r.winnerShown) {
            r.winnerShown = true;
            rec.set("wins." + rc.id, rec.getInt("wins." + rc.id, 0) + 1);
            for (Player q : players(r)) q.sendMessage(P + ChatColor.GOLD + rc.name + " wins the race!");
        }
        for (int t : new int[]{1, 10, 25, 50, 100}) if (total == t) {
            Bukkit.broadcastMessage(P + rc.name + " has finished " + t + " race" + (t > 1 ? "s" : "") + "!");
            for (String cmd : getConfig().getStringList("tier-commands." + t)) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", rc.name));
        }
        saveRec();
    }

    int rankOf(String course, UUID u) {
        List<long[]> l = new ArrayList<>();
        ConfigurationSection s = rec.getConfigurationSection("best." + course);
        if (s == null) return 1;
        long mine = s.getLong(u + ".ms");
        int rank = 1;
        for (String k : s.getKeys(false)) if (s.getLong(k + ".ms") < mine) rank++;
        return rank;
    }

    void endRun(Run r, String why) {
        runs.remove(r); dropPickups(r.c);
        for (Racer rc : r.racers.values()) {
            byPlayer.remove(rc.id);
            if (rc.mount != null) { rc.mount.eject(); rc.mount.remove(); }
            Player p = Bukkit.getPlayer(rc.id);
            if (p != null) {
                if (why != null) p.sendMessage(P + why);
                if (rc.finishMs < 0) p.teleport(exitLoc(r.c), PlayerTeleportEvent.TeleportCause.PLUGIN);
            }
        }
    }

    Location exitLoc(Course c) { return c.exit != null ? new Location(world, c.exit[0], c.exit[1], c.exit[2], (float) c.exit[3], 0) : new Location(world, c.sx, c.sy, c.sz, c.syaw, 0); }

    static String fmt(long ms) {
        long m = ms / 60000, s = (ms / 1000) % 60, t = (ms % 1000) / 10;
        return String.format("%d:%02d.%02d", m, s, t);
    }

    // ---------- joining ----------
    void join(Player p, String id, boolean h2h) {
        Course c = courses.get(id);
        if (c == null) { p.sendMessage(P + "No such course. /race list"); return; }
        if (byPlayer.containsKey(p.getUniqueId())) { p.sendMessage(P + "You're already in a race. /race leave"); return; }
        if (p.getVehicle() != null || p.getGameMode() == GameMode.SPECTATOR) { p.sendMessage(P + "Get off your mount first."); return; }
        Run run = null;
        if (h2h) for (Run r : runs) if (r.c == c && r.h2h && r.st == St.LOBBY && r.racers.size() < getConfig().getInt("max-racers", 4)) run = r;
        if (run == null) { run = new Run(c, h2h); runs.add(run); }
        Racer rc = new Racer(p); run.racers.put(p.getUniqueId(), rc); byPlayer.put(p.getUniqueId(), run);
        if (!h2h) { beginCountdown(run); p.sendMessage(P + "Time trial: " + c.title + ". Get ready."); }
        else {
            p.sendMessage(P + "Queued for " + c.title + " head-to-head (" + run.racers.size() + " waiting). /race leave to cancel.");
            for (Player q : players(run)) if (q != p) q.sendMessage(P + p.getName() + " joined the race.");
            if (run.racers.size() == 1) Bukkit.broadcastMessage(P + p.getName() + " is looking for a head-to-head at " + c.title + ". /race join " + c.id + " h2h");
        }
    }

    void leave(Player p) {
        Run r = byPlayer.get(p.getUniqueId());
        if (r == null) { p.sendMessage(P + "You're not in a race."); return; }
        Racer rc = r.racers.remove(p.getUniqueId()); byPlayer.remove(p.getUniqueId());
        if (rc != null && rc.mount != null) { rc.mount.eject(); rc.mount.remove(); }
        p.teleport(exitLoc(r.c), PlayerTeleportEvent.TeleportCause.PLUGIN);
        p.sendMessage(P + "You left the race.");
        if (r.racers.isEmpty()) runs.remove(r);
    }

    // ---------- events ----------
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        Run r = byPlayer.get(e.getPlayer().getUniqueId());
        if (r == null) return;
        Racer rc = r.racers.remove(e.getPlayer().getUniqueId()); byPlayer.remove(e.getPlayer().getUniqueId());
        if (rc != null && rc.mount != null) { rc.mount.eject(); rc.mount.remove(); }
        if (r.racers.isEmpty()) runs.remove(r);
    }
    @EventHandler public void onDeath(PlayerDeathEvent e) {
        Run r = byPlayer.get(e.getEntity().getUniqueId());
        if (r == null) return;
        Racer rc = r.racers.remove(e.getEntity().getUniqueId()); byPlayer.remove(e.getEntity().getUniqueId());
        if (rc != null && rc.mount != null) { rc.mount.eject(); rc.mount.remove(); }
        if (r.racers.isEmpty()) runs.remove(r);
    }
    boolean internalTp = false;
    @EventHandler public void onTp(PlayerTeleportEvent e) {
        if (internalTp) return;
        if (!byPlayer.containsKey(e.getPlayer().getUniqueId())) return;
        PlayerTeleportEvent.TeleportCause c = e.getCause();
        if (c == PlayerTeleportEvent.TeleportCause.PLUGIN || c == PlayerTeleportEvent.TeleportCause.UNKNOWN) return;
        e.setCancelled(true);
        e.getPlayer().sendMessage(P + "No teleporting during a race. /race leave to quit.");
    }
    @EventHandler public void onDmg(EntityDamageEvent e) {
        if (e.getEntity().getScoreboardTags().contains(TAG)) e.setCancelled(true);
    }
    @EventHandler public void onSign(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || !(e.getClickedBlock().getState() instanceof Sign s)) return;
        String l0 = org.bukkit.ChatColor.stripColor(plain(s, 0));
        if (!l0.equalsIgnoreCase("[Race]")) return;
        String id = org.bukkit.ChatColor.stripColor(plain(s, 1)).trim().toLowerCase();
        String mode = org.bukkit.ChatColor.stripColor(plain(s, 2)).trim().toLowerCase();
        e.setCancelled(true);
        join(e.getPlayer(), id, mode.startsWith("h2h") || mode.startsWith("head"));
    }
    String plain(Sign s, int line) {
        return s.getSide(Side.FRONT).getLine(line);
    }

    // ---------- commands ----------
    @Override public boolean onCommand(CommandSender who, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "list" : a[0].toLowerCase();
        switch (sub) {
            case "list" -> {
                who.sendMessage(P + "Courses:");
                for (Course c : courses.values()) who.sendMessage(ChatColor.GRAY + " " + c.id + ChatColor.WHITE + " - " + c.title + " (" + c.type + (c.laps > 1 ? ", " + c.laps + " laps" : "") + ")");
                who.sendMessage(ChatColor.GRAY + "/race join <course> [h2h], /race top <course>, /race me, /race reset, /race leave");
            }
            case "join" -> {
                if (!(who instanceof Player p) || a.length < 2) { who.sendMessage(P + "/race join <course> [solo|h2h]"); return true; }
                join(p, a[1].toLowerCase(), a.length > 2 && a[2].toLowerCase().startsWith("h"));
            }
            case "leave" -> { if (who instanceof Player p) leave(p); }
            case "reset" -> {
                if (!(who instanceof Player p)) return true;
                Run r = byPlayer.get(p.getUniqueId());
                if (r == null || r.st != St.RUN) { p.sendMessage(P + "No race running."); return true; }
                snapBack(r, r.racers.get(p.getUniqueId()), p, getConfig().getDouble("reset-penalty-seconds", 5));
            }
            case "top" -> {
                if (a.length < 2) { who.sendMessage(P + "/race top <course>"); return true; }
                top(who, a[1].toLowerCase());
            }
            case "me" -> {
                if (!(who instanceof Player p)) return true;
                p.sendMessage(P + "Finished races: " + rec.getInt("runs." + p.getUniqueId(), 0) + ", head-to-head wins: " + rec.getInt("wins." + p.getUniqueId(), 0));
                for (Course c : courses.values()) {
                    long ms = rec.getLong("best." + c.id + "." + p.getUniqueId() + ".ms", -1);
                    if (ms >= 0) p.sendMessage(ChatColor.GRAY + " " + c.title + ": " + ChatColor.WHITE + fmt(ms) + ChatColor.GRAY + " (#" + rankOf(c.id, p.getUniqueId()) + ")");
                }
            }
            default -> admin(who, a);
        }
        return true;
    }

    void top(CommandSender who, String id) {
        Course c = courses.get(id);
        ConfigurationSection s = rec.getConfigurationSection("best." + id);
        if (c == null || s == null) { who.sendMessage(P + "No times yet."); return; }
        List<String> keys = new ArrayList<>(s.getKeys(false));
        keys.sort(Comparator.comparingLong(k -> s.getLong(k + ".ms")));
        who.sendMessage(P + c.title + " - best times");
        for (int i = 0; i < Math.min(10, keys.size()); i++)
            who.sendMessage(ChatColor.GOLD + " " + (i + 1) + ". " + ChatColor.WHITE + s.getString(keys.get(i) + ".name", "?") + ChatColor.GRAY + "  " + fmt(s.getLong(keys.get(i) + ".ms")));
    }

    // admin: new <id> <horse|boat> [laps] | title <id> <text..> | setstart <id> | cp <id> add [r] | cp <id> clear | cp <id> list | sign x y z course solo|h2h | reload | stop <id> | delete <id>
    void admin(CommandSender who, String[] a) {
        if (!who.hasPermission("realmraces.admin")) { who.sendMessage(P + "Unknown subcommand."); return; }
        String sub = a[0].toLowerCase();
        try {
            switch (sub) {
                case "reload" -> { for (Run r : new ArrayList<>(runs)) endRun(r, "Races reloaded."); loadCourses(); who.sendMessage(P + courses.size() + " courses."); }
                case "new" -> {
                    Course c = new Course(); c.id = a[1].toLowerCase(); c.title = c.id; c.type = a[2].toLowerCase(); c.laps = a.length > 3 ? Integer.parseInt(a[3]) : 1;
                    Player p = (Player) who; c.sx = p.getLocation().getX(); c.sy = p.getLocation().getY(); c.sz = p.getLocation().getZ(); c.syaw = p.getLocation().getYaw();
                    courses.put(c.id, c); saveCourses(); who.sendMessage(P + "Course created at your feet. Add checkpoints: /race cp " + c.id + " add [radius]");
                }
                case "title" -> { Course c = courses.get(a[1]); c.title = String.join(" ", Arrays.copyOfRange(a, 2, a.length)); saveCourses(); who.sendMessage(P + "Title set."); }
                case "setstart" -> { Course c = courses.get(a[1]); Player p = (Player) who; c.sx = p.getLocation().getX(); c.sy = p.getLocation().getY(); c.sz = p.getLocation().getZ(); c.syaw = p.getLocation().getYaw(); saveCourses(); who.sendMessage(P + "Start set."); }
                case "cp" -> {
                    Course c = courses.get(a[1]);
                    switch (a[2].toLowerCase()) {
                        case "add" -> { Player p = (Player) who; double r = a.length > 3 ? Double.parseDouble(a[3]) : 8; c.cps.add(new double[]{p.getLocation().getX(), p.getLocation().getY(), p.getLocation().getZ(), r}); saveCourses(); who.sendMessage(P + "Checkpoint " + c.cps.size() + " added."); }
                        case "clear" -> { c.cps.clear(); saveCourses(); who.sendMessage(P + "Cleared."); }
                        default -> who.sendMessage(P + c.cps.size() + " checkpoints.");
                    }
                }
                case "sign" -> {
                    World w = world; Block b = w.getBlockAt(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                    if (!(b.getState() instanceof Sign s)) { who.sendMessage(P + "No sign there."); return; }
                    Course c = courses.get(a[4].toLowerCase());
                    var side = s.getSide(Side.FRONT);
                    side.line(0, net.kyori.adventure.text.Component.text("[Race]"));
                    side.line(1, net.kyori.adventure.text.Component.text(c.id));
                    side.line(2, net.kyori.adventure.text.Component.text(a[5].toLowerCase().startsWith("h") ? "h2h" : "solo"));
                    side.line(3, net.kyori.adventure.text.Component.text(c.title));
                    s.update(); who.sendMessage(P + "Sign set.");
                }
                case "pad" -> { // pad <course> <solo|h2h> : box from your feet, 4x4 starting at your block
                    Course c = courses.get(a[1]); Player p = (Player) who; Location l = p.getLocation();
                    int x = l.getBlockX(), y = l.getBlockY() - 1, z = l.getBlockZ();
                    c.pads.add(new double[]{x, y, z, x + 4, y + 2, z + 4, a[2].toLowerCase().startsWith("h") ? 1 : 0});
                    saveCourses(); who.sendMessage(P + "Pad added.");
                }
                case "padclear" -> { courses.get(a[1]).pads.clear(); saveCourses(); who.sendMessage(P + "Pads cleared."); }
                case "stop" -> { for (Run r : new ArrayList<>(runs)) if (r.c.id.equals(a[1])) endRun(r, "Race stopped."); }
                case "delete" -> { courses.remove(a[1]); saveCourses(); who.sendMessage(P + "Deleted."); }
                default -> who.sendMessage(P + "Unknown subcommand.");
            }
        } catch (RuntimeException ex) { who.sendMessage(P + "Bad command: " + ex.getClass().getSimpleName() + " " + ex.getMessage()); }
    }
}
