package rangertrail;

import java.io.File;
import java.io.IOException;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import rangertrail.Routes.Pt;
import rangertrail.Routes.Sign;

/** Walk-to-unlock places, ranger marks that lead to them, and the Veilfall ranger trail. */
public final class RangerTrail extends JavaPlugin implements Listener {
    static final String TAG = "rangertrail", PRE = "§8[§2Rangers§8] §r";

    record Box(int x1, int y1, int z1, int x2, int y2, int z2) {
        boolean has(Location l) {
            int x = l.getBlockX(), y = l.getBlockY(), z = l.getBlockZ();
            return x >= x1 && x <= x2 && y >= y1 && y <= y2 && z >= z1 && z <= z2;
        }
    }
    record Place(String id, String name, String subtitle, String warp, List<Box> boxes) {}
    record Marker(int x, int z, String title, String text) {}
    record Head(String id, String name, Pt at) {}

    static final class Run {
        List<String> route;
        int next;               // index of the next sign; route.size() = the gate, +1 = the captain
        long start, penalty, safeUntil;
        boolean seen;           // a scout spotted them on this run
        final Set<String> cold = new HashSet<>();
        Head head;
        Boolean south;          // high road only
    }

    static final class Scout {
        final List<Pt> path;
        Mannequin body;
        int to = 1, step = 1;
        Scout(List<Pt> p) { path = p; }
    }

    private final Map<String, Place> places = new LinkedHashMap<>();
    private final List<Marker> markers = new ArrayList<>();
    private final Map<String, Sign> signs = new LinkedHashMap<>();
    private final Map<String, Head> heads = new LinkedHashMap<>();
    private final List<Scout> scouts = new ArrayList<>();
    private final Map<UUID, Run> runs = new HashMap<>();
    private final Map<UUID, Long> nagged = new HashMap<>();
    private final Map<UUID, Long> quitUntil = new HashMap<>();
    private final Map<String, List<Entity>> shown = new HashMap<>();
    private final Random random = new Random();
    private Pt captain, gate;
    private Mannequin captainBody;
    private String worldName;
    private File recordFile;
    private YamlConfiguration records;
    private int ticks;

    @Override public void onEnable() {
        saveDefaultConfig();
        recordFile = new File(getDataFolder(), "records.yml");
        records = YamlConfiguration.loadConfiguration(recordFile);
        load();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 40L, 1L);
        getLogger().info("Ranger trail ready: " + places.size() + " places, " + signs.size() + " signs, "
                + markers.size() + " marks, " + scouts.size() + " patrols.");
    }

    @Override public void onDisable() {
        clearEntities();
        save();
    }

    private static Pt pt(List<?> l) {
        return new Pt(((Number) l.get(0)).doubleValue(), ((Number) l.get(1)).doubleValue(), ((Number) l.get(2)).doubleValue());
    }

    private void load() {
        reloadConfig();
        places.clear(); markers.clear(); signs.clear(); heads.clear(); scouts.clear();
        var c = getConfig();
        worldName = c.getString("world", "world");
        ConfigurationSection ps = c.getConfigurationSection("places");
        if (ps != null) for (String id : ps.getKeys(false)) {
            ConfigurationSection s = ps.getConfigurationSection(id);
            List<Box> boxes = new ArrayList<>();
            for (Object o : s.getList("boxes", List.of())) {
                List<?> b = (List<?>) o;
                int[] v = new int[6];
                for (int i = 0; i < 6; i++) v[i] = ((Number) b.get(i)).intValue();
                boxes.add(new Box(v[0], v[1], v[2], v[3], v[4], v[5]));
            }
            places.put(id, new Place(id, s.getString("name", id), s.getString("subtitle", ""), s.getString("warp"), boxes));
        }
        for (Map<?, ?> m : c.getMapList("markers"))
            markers.add(new Marker(((Number) m.get("x")).intValue(), ((Number) m.get("z")).intValue(),
                    String.valueOf(m.get("title")), String.valueOf(m.get("text"))));
        captain = pt(c.getList("trail.captain"));
        gate = pt(c.getList("trail.gate"));
        ConfigurationSection hs = c.getConfigurationSection("trail.trailheads");
        for (String id : hs.getKeys(false))
            heads.put(id, new Head(id, hs.getString(id + ".name"), pt(hs.getList(id + ".at"))));
        ConfigurationSection ss = c.getConfigurationSection("trail.signs");
        for (String id : ss.getKeys(false))
            signs.put(id, new Sign(id, ss.getInt(id + ".ring"), ss.getString(id + ".sign"), pt(ss.getList(id + ".at"))));
        ConfigurationSection pa = c.getConfigurationSection("trail.patrols");
        if (pa != null) for (String n : pa.getKeys(false)) {
            List<Pt> path = new ArrayList<>();
            for (Object o : pa.getList(n)) path.add(pt((List<?>) o));
            if (path.size() > 1) scouts.add(new Scout(path));
        }
    }

    private void save() {
        try { records.save(recordFile); } catch (IOException e) { getLogger().warning("Could not save records: " + e.getMessage()); }
    }

    private World world() { return Bukkit.getWorld(worldName) != null ? Bukkit.getWorld(worldName) : Bukkit.getWorlds().get(0); }
    private Location at(Pt p) { return new Location(world(), p.x() + 0.5, p.y(), p.z() + 0.5); }
    private static Pt of(Location l) { return new Pt(l.getX() - 0.5, l.getY(), l.getZ() - 0.5); }
    private static Component text(String s) { return LegacyComponentSerializer.legacySection().deserialize(s); }
    private static boolean onFoot(Player p) {
        return (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
                && !p.isFlying() && !p.isGliding() && !p.isDead();
    }
    private boolean nag(Player p, long ms) {
        long now = System.currentTimeMillis();
        if (now < nagged.getOrDefault(p.getUniqueId(), 0L)) return false;
        nagged.put(p.getUniqueId(), now + ms);
        return true;
    }

    // ---- walk-to-unlock ----
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!e.hasChangedBlock()) return;
        Player p = e.getPlayer();
        if (!p.getWorld().getName().equals(world().getName()) || !onFoot(p)) return;
        for (Place pl : places.values()) {
            if (records.contains("found." + p.getUniqueId() + "." + pl.id())) continue;
            boolean was = false, is = false;
            for (Box b : pl.boxes()) { was |= b.has(e.getFrom()); is |= b.has(e.getTo()); }
            if (is && !was) discover(p, pl);
        }
    }

    private void discover(Player p, Place pl) {
        records.set("found." + p.getUniqueId() + "." + pl.id(), System.currentTimeMillis());
        records.set("found." + p.getUniqueId() + ".name", p.getName());
        save();
        if (pl.warp() != null)
            console("lp user " + p.getUniqueId() + " permission set essentials.warps." + pl.warp() + " true");
        p.showTitle(Title.title(text("§2" + pl.name()), text("§7" + pl.subtitle())));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        p.sendMessage(PRE + "§aYou have discovered §f" + pl.name() + "§a."
                + (pl.warp() != null ? " You can now return with §f/warp " + pl.warp() + "§a." : ""));
        for (Player o : Bukkit.getOnlinePlayers())
            if (o != p) o.sendMessage(PRE + "§f" + p.getName() + " §7has discovered a hidden place.");
        getLogger().info(p.getName() + " discovered " + pl.id());
    }

    private void console(String cmd) {
        getServer().getScheduler().runTask(this, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd));
    }

    // ---- the trail ----
    private void tick() {
        ticks++;
        moveScouts();
        if (ticks % 5 == 0) {
            for (Player p : world().getPlayers()) if (onFoot(p)) { follow(p); watched(p); }
        }
        if (ticks % 20 == 0) { glints(); patrolsUpkeep(); }
        if (ticks % 40 == 0) reminders();
        if (ticks % 40 == 0) upkeep();
    }

    private static boolean near(Player p, Pt t, double flat, double up) {
        Pt me = of(p.getLocation());
        return me.flat(t) <= flat && Math.abs(me.y() - t.y()) <= up;
    }

    private Pt signBlock(Sign s) { return new Pt(s.at().x(), s.at().y(), s.at().z() - 2); }

    private void follow(Player p) {
        Run r = runs.get(p.getUniqueId());
        if (r == null) {
            if (System.currentTimeMillis() >= quitUntil.getOrDefault(p.getUniqueId(), 0L))
                for (Head h : heads.values()) if (near(p, h.at(), 7, 8)) { begin(p, h); return; }
            for (Sign s : signs.values()) if (near(p, signBlock(s), 3.5, 5)) {
                if (s.ring() == 4) {
                    r = start(p, Routes.fromSign(signs.values(), s, random));
                    read(p, r);
                } else if (nag(p, 30_000))
                    p.sendMessage(PRE + "§7A " + s.kind() + ". Someone leaves signs here. The trail starts further out, along the old road.");
                return;
            }
            if (near(p, captain, 4, 3) && nag(p, 20_000))
                p.sendMessage(PRE + "§e\"Few find this hall. Fewer are trusted. Walk our trail from the old road, then come to me.\"");
            return;
        }
        for (Head h : heads.values()) if (near(p, h.at(), 7, 8)) {
            if (nag(p, 30_000)) {
                if (r.next == 0) { runs.remove(p.getUniqueId()); begin(p, h); }
                else { p.sendMessage(PRE + "§7You are already on the trail."); p.performCommand("trail"); }
                return;
            }
        }
        if (r.next < r.route.size()) {
            Sign want = signs.get(r.route.get(r.next));
            if (near(p, signBlock(want), 3.5, 5)) { read(p, r); return; }
            for (Sign s : signs.values()) if (!r.route.contains(s.id()) && near(p, signBlock(s), 3, 4) && r.cold.add(s.id()))
                p.sendMessage(PRE + "§7A " + s.kind() + ". It is old and cold, not your trail.");
        } else if (r.next == r.route.size()) {
            if (near(p, gate, 7, 6)) {
                r.next++;
                p.sendMessage(PRE + "§aThe Mossy Gate. §7Walk on into the falls and climb the stair behind them. The captain waits in the far chamber.");
                p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.8f);
            }
        } else if (near(p, captain, 4, 3)) finish(p, r);
    }

    private Run start(Player p, List<String> route) {
        Run r = new Run();
        r.route = new ArrayList<>(route);
        r.start = System.currentTimeMillis();
        r.safeUntil = r.start + 10_000;
        runs.put(p.getUniqueId(), r);
        getLogger().info(p.getName() + " took up the trail: " + String.join(">", r.route));
        p.showTitle(Title.title(text("§2The Ranger Trail"), text("§7Read the signs. Sneak past the scouts.")));
        p.sendMessage(PRE + "§aYou have taken up the ranger trail. §7/trail for your clue, /trail hint if you are lost.");
        return r;
    }

    private void begin(Player p, Head h) {
        Run r;
        if (h.id().equals("D")) {
            boolean south = random.nextBoolean();
            Pt foot = pt(getConfig().getList("trail.stairs." + (south ? "south" : "north") + ".foot",
                    south ? List.of(8549, 79, 8722) : List.of(8529, 78, 8406)));
            r = start(p, Routes.fromFord(signs.values(), south, foot, random));
            r.south = south;
        } else r = start(p, Routes.fromRoad(signs.values(), h.at(), random));
        r.head = h;
        Sign s = signs.get(r.route.get(0));
        p.sendMessage(PRE + "§7At " + h.name() + " a ranger's mark points §f" + Routes.direction(h.at(), s.at())
                + "§7, " + Routes.distance(h.at(), s.at()) + ". Look for a §f" + s.kind() + "§7.");
    }

    /** The player stands at the sign they were looking for. */
    private void read(Player p, Run r) {
        Sign s = signs.get(r.route.get(r.next));
        r.next++;
        getLogger().info(p.getName() + " read sign " + s.id() + " (" + r.next + "/" + r.route.size() + ")");
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1f + r.next * 0.1f);
        p.sendActionBar(text("§aSign " + r.next + " of " + r.route.size()));
        p.sendMessage(PRE + "§a" + cap(s.kind()) + ". §7" + clue(r, s.at()));
    }

    private static String cap(String s) { return Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private String clue(Run r, Pt from) {
        if (r.next < r.route.size()) {
            Sign n = signs.get(r.route.get(r.next));
            if (r.south != null && r.next == 2)
                return "A goat stair hides in a cleft of the cliff to the §f" + (r.south ? "south-west" : "north-west")
                        + "§7. Go down it, then search the woods for a §f" + n.kind() + "§7.";
            return Routes.reading(last(r).kind(), "§f" + Routes.direction(from, n.at()) + "§7")
                    + " It is " + Routes.distance(from, n.at()) + ". Look for a §f" + n.kind() + "§7.";
        }
        return "The last sign. Go §f" + Routes.direction(from, gate) + "§7 to two great boulders hung with ivy, where the stream comes out.";
    }

    private Sign last(Run r) { return signs.get(r.route.get(Math.max(0, r.next - 1))); }

    private void finish(Player p, Run r) {
        runs.remove(p.getUniqueId());
        long ms = System.currentTimeMillis() - r.start + r.penalty;
        String k = "trail." + p.getUniqueId();
        boolean first = !records.getBoolean(k + ".shard");
        long best = records.getLong(k + ".best", 0);
        records.set(k + ".name", p.getName());
        records.set(k + ".shard", true);
        if (!r.seen) records.set(k + ".ghost", true);
        if (best == 0 || ms < best) records.set(k + ".best", ms);
        save();
        p.showTitle(Title.title(text(first ? "§2The Veilfall Shard" : "§2Trail walked"), text("§7Your time: " + clock(ms))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        p.sendMessage(PRE + "§e\"You walked unseen and read what we left. " + (first
                ? "Take the shard. Keep our door a secret.\""
                : "Welcome back.\"") + " §7Time: §f" + clock(ms));
        if (first) {
            for (String cmd : getConfig().getStringList("trail.on-shard")) console(cmd.replace("{player}", p.getName()));
            Bukkit.broadcast(text(PRE + "§f" + p.getName() + " §ahas earned the §2Veilfall Shard§a."));
        }
        getLogger().info(p.getName() + " finished the ranger trail in " + clock(ms));
    }

    static String clock(long ms) { return String.format("%d:%02d", ms / 60000, ms / 1000 % 60); }

    private Pt target(Player p, Run r) {
        if (r.next > r.route.size()) return captain;
        if (r.next == r.route.size()) return gate;
        if (r.south != null && r.next == 2 && p.getLocation().getY() > 110)
            return pt(getConfig().getList("trail.stairs." + (r.south ? "south" : "north") + ".top",
                    r.south ? List.of(8573, 136, 8652) : List.of(8548, 135, 8476)));
        return signBlock(signs.get(r.route.get(r.next)));
    }

    /** A faint sparkle on the next sign once the walker is close, seen only by them. */
    private void glints() {
        for (Map.Entry<UUID, Run> e : runs.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !p.getWorld().equals(world())) continue;
            Pt t = target(p, e.getValue());
            if (of(p.getLocation()).flat(t) <= 24) p.spawnParticle(Particle.HAPPY_VILLAGER, at(t).add(0, 2.2, 0), 8, 0.3, 0.6, 0.3, 0);
        }
        for (Player p : world().getPlayers()) for (Marker m : markers) {
            Location l = p.getLocation();
            if (Math.hypot(l.getX() - m.x(), l.getZ() - m.z()) > 48 || !world().isChunkLoaded(m.x() >> 4, m.z() >> 4)) continue;
            p.spawnParticle(Particle.HAPPY_VILLAGER, new Location(world(), m.x() + 0.5, ground(m.x(), m.z()) + 3.5, m.z() + 0.5), 6, 0.1, 1.2, 0.1, 0);
        }
    }

    /** The current goal stays above the hotbar, so a missed chat line never strands a walker. */
    private void reminders() {
        for (Map.Entry<UUID, Run> e : runs.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null || !p.getWorld().equals(world())) continue;
            Run r = e.getValue();
            p.sendActionBar(text("§2Ranger trail §7| seek §f" + seeking(r) + " §7| §a" + Routes.direction(of(p.getLocation()), target(p, r))));
        }
    }

    private String seeking(Run r) {
        return r.next < r.route.size() ? "a " + signs.get(r.route.get(r.next)).kind()
                : r.next == r.route.size() ? "the ivy boulders of the Mossy Gate" : "the captain, behind the falls";
    }

    private int ground(int x, int z) { return world().getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES) + 1; }

    // ---- scouts ----
    private boolean hunted(Scout s) {
        for (UUID id : runs.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.getWorld().equals(world())) continue;
            Pt me = of(p.getLocation());
            for (Pt q : s.path) if (me.flat(q) < 48) return true;
        }
        return false;
    }

    private void patrolsUpkeep() {
        for (Scout s : scouts) {
            boolean want = hunted(s);
            if (want && (s.body == null || !s.body.isValid())) {
                Pt a = s.path.get(0);
                if (!world().isChunkLoaded((int) a.x() >> 4, (int) a.z() >> 4)) continue;
                s.to = 1; s.step = 1;
                s.body = figure(at(a), Color.fromRGB(0x2f4a28), Material.BOW);
            } else if (!want && s.body != null) { s.body.remove(); s.body = null; }
        }
    }

    private Mannequin figure(Location l, Color cloak, Material held) {
        return world().spawn(l, Mannequin.class, m -> {
            m.setPersistent(false); m.addScoreboardTag(TAG); m.setInvulnerable(true); m.setImmovable(true); m.setSilent(true);
            m.setDescription(Component.empty());
            EntityEquipment q = m.getEquipment();
            q.setHelmet(dyed(Material.LEATHER_HELMET, cloak));
            q.setChestplate(dyed(Material.LEATHER_CHESTPLATE, cloak));
            q.setLeggings(dyed(Material.LEATHER_LEGGINGS, Color.fromRGB(0x4a3b28)));
            q.setBoots(dyed(Material.LEATHER_BOOTS, Color.fromRGB(0x3a2c1c)));
            q.setItemInMainHand(new ItemStack(held));
        });
    }

    private static ItemStack dyed(Material m, Color c) {
        ItemStack i = new ItemStack(m);
        LeatherArmorMeta meta = (LeatherArmorMeta) i.getItemMeta();
        meta.setColor(c);
        i.setItemMeta(meta);
        return i;
    }

    private void moveScouts() {
        for (Scout s : scouts) {
            if (s.body == null || !s.body.isValid()) continue;
            Location l = s.body.getLocation();
            Pt t = s.path.get(s.to);
            double dx = t.x() + 0.5 - l.getX(), dz = t.z() + 0.5 - l.getZ(), d = Math.hypot(dx, dz);
            if (d < 0.3) {
                if (s.to + s.step < 0 || s.to + s.step >= s.path.size()) s.step = -s.step;
                s.to += s.step;
                continue;
            }
            double v = Math.min(0.11, d), x = l.getX() + dx / d * v, z = l.getZ() + dz / d * v;
            l.setY(footing(x, l.getY(), z));
            l.setX(x); l.setZ(z);
            l.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
            l.setPitch(0);
            s.body.teleport(l);
        }
    }

    /** Follow the ground up and down a little, so a patrol walks the slopes. */
    private double footing(double x, double y, double z) {
        World w = world();
        for (int dy = 2; dy >= -3; dy--) {
            Block under = w.getBlockAt((int) Math.floor(x), (int) Math.floor(y) + dy - 1, (int) Math.floor(z));
            if (under.getType().isSolid() && !Tag.LEAVES.isTagged(under.getType())
                    && under.getRelative(0, 1, 0).isPassable() && under.getRelative(0, 2, 0).isPassable())
                return under.getY() + 1;
        }
        return y;
    }

    private void watched(Player p) {
        Run r = runs.get(p.getUniqueId());
        if (r == null || r.next > r.route.size() || System.currentTimeMillis() < r.safeUntil) return;
        for (Scout s : scouts) {
            if (s.body == null || !s.body.isValid() || !s.body.getWorld().equals(p.getWorld())) continue;
            Vector to = p.getLocation().toVector().subtract(s.body.getLocation().toVector());
            double d = to.length(), range = p.isSneaking() ? 3.5 : 12;
            if (d > range) continue;
            Vector face = s.body.getLocation().getDirection();
            if (d > 2.5 && face.normalize().dot(to.normalize()) < 0.45) continue;
            if (!s.body.hasLineOfSight(p)) continue;
            spotted(p, r);
            return;
        }
    }

    private void spotted(Player p, Run r) {
        r.seen = true;
        r.safeUntil = System.currentTimeMillis() + 15_000;
        p.showTitle(Title.title(text("§cSpotted!"), text("§7The rangers brush out their tracks.")));
        p.playSound(p.getLocation(), Sound.ENTITY_PARROT_AMBIENT, 1f, 0.6f);
        if (r.next == 0) { p.sendMessage(PRE + "§7A scout saw you. Move quietly: §fsneak§7 near them."); return; }
        r.next--;
        Sign s = signs.get(r.route.get(r.next));
        p.sendMessage(PRE + "§7The trail has gone cold. Go back to the §f" + s.kind() + "§7 ("
                + Routes.direction(of(p.getLocation()), s.at()) + ") and read it again. §fSneak§7 near scouts.");
    }

    // ---- marks, trailhead signs and the captain (all made by the plugin, nothing built is changed) ----
    private void upkeep() {
        World w = world();
        for (int i = 0; i < markers.size(); i++) {
            Marker m = markers.get(i);
            if (w.isChunkLoaded(m.x() >> 4, m.z() >> 4))
                stand("m" + i, new Location(w, m.x() + 0.5, ground(m.x(), m.z()), m.z() + 0.5), "§a§l" + m.title() + "\n§7" + m.text());
        }
        for (Head h : heads.values()) {
            Location l = at(h.at());
            if (w.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4))
                stand("h" + h.id(), l, "§a§lRanger mark\n§7Stand here to take up\n§7the ranger trail.");
        }
        Location c = at(captain);
        if (w.isChunkLoaded(c.getBlockX() >> 4, c.getBlockZ() >> 4) && (captainBody == null || !captainBody.isValid())) {
            c.setYaw(90);
            captainBody = figure(c, Color.fromRGB(0x1f5a3a), Material.IRON_SWORD);
            captainBody.customName(text("§2Ranger Captain"));
            captainBody.setCustomNameVisible(true);
        }
    }

    private void stand(String key, Location l, String words) {
        List<Entity> have = shown.get(key);
        if (have != null && have.stream().allMatch(Entity::isValid)) return;
        if (have != null) have.forEach(Entity::remove);
        List<Entity> made = new ArrayList<>();
        made.add(block(l, Material.MOSSY_COBBLESTONE, -0.3f, 0f, 0.6f));
        made.add(block(l, Material.MOSSY_COBBLESTONE, -0.2f, 0.6f, 0.4f));
        made.add(block(l, Material.VERDANT_FROGLIGHT, -0.12f, 1.0f, 0.24f));
        made.add(l.getWorld().spawn(l.clone().add(0, 1.9, 0), TextDisplay.class, t -> {
            t.setPersistent(false); t.addScoreboardTag(TAG); t.setBillboard(Display.Billboard.CENTER);
            t.setLineWidth(220); t.text(text(words));
        }));
        shown.put(key, made);
    }

    private Entity block(Location l, Material m, float side, float up, float size) {
        return l.getWorld().spawn(l, BlockDisplay.class, d -> {
            d.setPersistent(false); d.addScoreboardTag(TAG); d.setBlock(m.createBlockData());
            d.setTransformation(new Transformation(new Vector3f(side, up, side), new AxisAngle4f(), new Vector3f(size, size, size), new AxisAngle4f()));
        });
    }

    private void clearEntities() {
        shown.values().forEach(l -> l.forEach(Entity::remove));
        shown.clear();
        for (Scout s : scouts) if (s.body != null) { s.body.remove(); s.body = null; }
        if (captainBody != null) { captainBody.remove(); captainBody = null; }
    }

    // ---- /trail ----
    @Override public boolean onCommand(CommandSender who, Command cmd, String label, String[] a) {
        String sub = a.length > 0 ? a[0].toLowerCase() : "";
        if (sub.equals("top")) {
            ConfigurationSection t = records.getConfigurationSection("trail");
            List<String> ids = t == null ? new ArrayList<>() : new ArrayList<>(t.getKeys(false));
            ids.removeIf(i -> records.getLong("trail." + i + ".best") == 0);
            ids.sort(Comparator.comparingLong(i -> records.getLong("trail." + i + ".best")));
            who.sendMessage(PRE + "§2Fastest on the ranger trail");
            for (int i = 0; i < Math.min(10, ids.size()); i++)
                who.sendMessage("§7" + (i + 1) + ". §f" + records.getString("trail." + ids.get(i) + ".name") + " §a" + clock(records.getLong("trail." + ids.get(i) + ".best")));
            if (ids.isEmpty()) who.sendMessage("§7No one has walked it yet.");
            return true;
        }
        if (who.hasPermission("rangertrail.admin")) {
            if (sub.equals("reload")) { clearEntities(); load(); runs.clear(); who.sendMessage(PRE + "Reloaded."); return true; }
            if (sub.equals("reset") && a.length > 1) {
                OfflinePlayer o = Bukkit.getOfflinePlayer(a[1]);
                records.set("found." + o.getUniqueId(), null);
                records.set("trail." + o.getUniqueId(), null);
                runs.remove(o.getUniqueId());
                save();
                for (Place pl : places.values()) if (pl.warp() != null)
                    console("lp user " + o.getUniqueId() + " permission unset essentials.warps." + pl.warp());
                who.sendMessage(PRE + "Forgot " + a[1] + " (the Chronicle shard is separate).");
                return true;
            }
        }
        if (!(who instanceof Player p)) return true;
        Run r = runs.get(p.getUniqueId());
        if (r == null) {
            p.sendMessage(PRE + "§7The ranger trail starts along the old road south of the dead city. Look for a §fgreen mark§7: by a fallen king, an old bridge or a standing stone.");
            return true;
        }
        if (sub.equals("quit")) { runs.remove(p.getUniqueId()); quitUntil.put(p.getUniqueId(), System.currentTimeMillis() + 60_000); p.sendMessage(PRE + "§7You leave the trail."); return true; }
        Pt t = target(p, r), me = of(p.getLocation());
        if (sub.equals("hint")) {
            r.penalty += getConfig().getLong("trail.hint-penalty-seconds", 60) * 1000;
            Vector step = new Vector(t.x() - me.x(), 0, t.z() - me.z());
            if (step.lengthSquared() > 1) {
                step.normalize();
                Location l = p.getLocation().add(0, 1.2, 0);
                for (int i = 2; i <= 12; i++) p.spawnParticle(Particle.END_ROD, l.clone().add(step.clone().multiply(i)), 3, 0.05, 0.05, 0.05, 0);
            }
            p.playSound(p.getLocation(), Sound.ENTITY_PARROT_AMBIENT, 1f, 1.4f);
            p.sendMessage(PRE + "§7A bird calls to the §f" + Routes.direction(me, t) + "§7. §8(+" + getConfig().getLong("trail.hint-penalty-seconds", 60) + "s)");
            return true;
        }
        p.sendMessage(PRE + "§7Seek §f" + seeking(r) + "§7, " + Routes.direction(me, t) + " of you. Time " + clock(System.currentTimeMillis() - r.start + r.penalty) + ".");
        return true;
    }
}
