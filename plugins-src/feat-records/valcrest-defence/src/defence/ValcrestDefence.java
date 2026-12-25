package defence;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.*;
import java.util.zip.GZIPInputStream;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;

import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.AsyncStructureSpawnEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * ValcrestDefence: chapter 11, "Man the Gate".
 * A fighting retreat in a battle copy of Valcrest (a second world, same coordinates):
 * hold the gate, fall back up the first stair, hold the stair, fall back to the Crown, stop the Hollow Captain at the statue.
 */
public final class ValcrestDefence extends JavaPlugin implements Listener {

    enum Beat { MUSTER, GATE, FALLBACK1, STAIR, FALLBACK2, COURT, WON }

    static final String TAG = "vdef";
    NamespacedKey LENT;
    World battle;
    Run run;
    Paste paste;
    final Random rnd = new Random();

    // ------------------------------------------------------------------ lifecycle
    @Override public void onEnable() {
        saveDefaultConfig();
        LENT = new NamespacedKey(this, "lent");
        new File(getDataFolder(), "schem").mkdirs();
        getServer().getPluginManager().registerEvents(this, this);
        // the battle world needs the other plugins (the terrain generator) to be up: make it on the first tick
        Bukkit.getScheduler().runTask(this, this::makeWorld);
        new BukkitRunnable() { @Override public void run() { tick(); } }.runTaskTimer(this, 40L, 10L);
        new BukkitRunnable() { @Override public void run() { if (paste != null) paste.step(); } }.runTaskTimer(this, 40L, 1L);
    }

    @Override public void onDisable() {
        if (run != null) finish(false);
        if (battle != null) for (Entity e : battle.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove();
    }

    void makeWorld() {
        String name = getConfig().getString("battle-world", "valcrest_battle");
        battle = Bukkit.getWorld(name);
        if (battle == null) {
            World main = Bukkit.getWorld(getConfig().getString("main-world", "world"));
            WorldCreator wc = new WorldCreator(name).environment(World.Environment.NORMAL);
            if (main != null) wc.seed(main.getSeed());
            String gen = getConfig().getString("generator", "");
            if (!gen.isEmpty() && Bukkit.getPluginManager().getPlugin(gen) != null) wc.generator(gen);
            try { battle = wc.createWorld(); } catch (Throwable t) { getLogger().severe("Could not make the battle world: " + t); return; }
        }
        if (battle == null) { getLogger().severe("No battle world."); return; }
        try {
            battle.setGameRule(GameRules.ADVANCE_TIME, false);
            battle.setGameRule(GameRules.ADVANCE_WEATHER, false);
            battle.setGameRule(GameRules.SPAWN_MOBS, false);
            battle.setGameRule(GameRules.KEEP_INVENTORY, true);
            battle.setGameRule(GameRules.MOB_GRIEFING, false);
            battle.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
            battle.setGameRule(GameRules.SHOW_ADVANCEMENT_MESSAGES, false);
        } catch (Throwable t) { getLogger().warning("Game rules: " + t); }
        battle.setTime(18000); battle.setStorm(false); battle.setThundering(false);
        battle.setDifficulty(Difficulty.NORMAL);
        for (Entity e : battle.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove();
        getLogger().info("Battle world '" + battle.getName() + "' ready. Copy pasted: " + data().getBoolean("built", false));
    }

    YamlConfiguration dataCache;
    YamlConfiguration data() { if (dataCache == null) dataCache = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "records.yml")); return dataCache; }
    void saveData() { try { data().save(new File(getDataFolder(), "records.yml")); } catch (IOException e) { getLogger().warning("records.yml: " + e); } }

    // ------------------------------------------------------------------ small helpers
    ConfigurationSection cs(String p) { return getConfig().getConfigurationSection(p); }
    String line(String k) { return getConfig().getString("lines." + k, k); }
    String text(String k) { return getConfig().getString("text." + k, k); }
    Location locOf(World w, String path) {
        ConfigurationSection s = cs(path); if (s == null) return w.getSpawnLocation();
        return new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), (float) s.getDouble("yaw", 0), 0f);
    }
    Location pt(String s) { String[] a = s.trim().split("\\s*,\\s*"); return new Location(battle, Double.parseDouble(a[0]) + .5, Double.parseDouble(a[1]), Double.parseDouble(a[2]) + .5); }
    List<Location> pts(String path) { List<Location> l = new ArrayList<>(); for (String s : getConfig().getStringList(path)) try { l.add(pt(s)); } catch (Exception e) { getLogger().warning("Bad point " + path + ": " + s); } return l; }
    /** nearest standable spot at this column, near the given height */
    Location ground(Location l) {
        World w = l.getWorld(); int x = l.getBlockX(), z = l.getBlockZ(), y0 = l.getBlockY();
        for (int d = 0; d <= 10; d++) for (int y : new int[] { y0 + d, y0 - d }) {
            if (w.getBlockAt(x, y - 1, z).getType().isSolid() && w.getBlockAt(x, y, z).isPassable() && w.getBlockAt(x, y + 1, z).isPassable())
                return new Location(w, x + .5, y, z + .5, l.getYaw(), 0f);
        }
        return l;
    }
    void say(Player p, String msg) { p.sendMessage(Component.text(msg, NamedTextColor.GRAY)); }

    // ------------------------------------------------------------------ the run
    final class Run {
        final Set<UUID> players = new LinkedHashSet<>();
        final Set<UUID> arrived = new HashSet<>();
        final List<Mob> mobs = new ArrayList<>();
        final List<Entity> allies = new ArrayList<>();
        final List<Mob> bearers = new ArrayList<>();
        final List<Integer> bearerDue = new ArrayList<>();
        Beat beat = Beat.MUSTER; int t; int pause; boolean restart;
        double gate; int leaks; Mob captain; boolean captainCalled; BlockDisplay ram; BossBar bar;
        int wp; Location lastAt; int stuck;
        long began; int size;
        boolean ramOut;
        boolean broke;          // a beat was failed or skipped
        List<Player> online() { List<Player> l = new ArrayList<>(); for (UUID u : players) { Player p = Bukkit.getPlayer(u); if (p != null && p.isOnline()) l.add(p); } return l; }
        List<Player> fighting() { List<Player> l = new ArrayList<>(); for (Player p : online()) if (p.getWorld() == battle && !p.isDead()) l.add(p); return l; }
    }

    int waveSize() {
        int n = Math.max(1, run.players.size());
        return Math.min(getConfig().getInt("wave.max", 14), getConfig().getInt("wave.base", 6) + getConfig().getInt("wave.per-extra-player", 3) * (n - 1));
    }

    void ione(String key) {
        if (run == null) return;
        Component c = Component.text(getConfig().getString("names.speaker", "Ione Castellan") + ": ", NamedTextColor.GOLD).append(Component.text(line(key), NamedTextColor.WHITE));
        for (Player p : run.online()) {
            p.sendMessage(c);
            p.showTitle(Title.title(Component.empty(), Component.text(line(key), NamedTextColor.WHITE), Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(700))));
        }
    }
    void horn() { for (Player p : run.online()) p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, 60f, 1f); }

    void startMuster(Player starter, int seconds) {
        run = new Run(); run.players.add(starter.getUniqueId()); run.t = -seconds * 2;
        run.bar = Bukkit.createBossBar("", BarColor.WHITE, BarStyle.SOLID);
        say(starter, text("muster").replace("{s}", "" + seconds));
        Component inv = Component.text(text("invite").replace("{player}", starter.getName()) + " ", NamedTextColor.GRAY)
            .append(Component.text(text("invite-button"), NamedTextColor.GOLD).decorate(TextDecoration.BOLD).clickEvent(ClickEvent.runCommand("/defence join")));
        for (Player o : starter.getWorld().getPlayers()) if (o != starter && o.getLocation().distanceSquared(starter.getLocation()) < 24 * 24) o.sendMessage(inv);
    }

    boolean mayJoin(Player p) {
        String flag = getConfig().getString("join-flag", "");
        if (flag.isEmpty() || p.isOp()) return true;
        File f = new File(getDataFolder().getParentFile(), "RealmStory/players/" + p.getUniqueId() + ".yml");
        return f.isFile() && YamlConfiguration.loadConfiguration(f).getStringList("flags").contains(flag);
    }

    void enter(Player p) {
        p.setFallDistance(0);
        p.teleport(ground(locOf(battle, "gate.start")));
        lend(p);
        run.bar.addPlayer(p);
    }

    void begin(Beat b, boolean restart) {
        Run r = run; r.beat = b; r.t = 0; r.pause = 0; r.restart = restart;
        boolean keepMobs = !restart && (b == Beat.FALLBACK1 || b == Beat.FALLBACK2);
        if (!keepMobs) clearMobs();
        clearAllies();
        r.arrived.clear(); r.wp = 0; r.lastAt = null; r.stuck = 0; r.captain = null; r.captainCalled = false; r.leaks = 0; r.ramOut = false; r.bearerDue.clear();
        switch (b) {
            case GATE -> {
                r.gate = getConfig().getDouble("gate.strength", 100);
                setGate(true);
                for (Player p : r.online()) { if (p.getWorld() != battle || restart) { p.setFallDistance(0); p.teleport(ground(locOf(battle, "gate.start"))); } heal(p); }
                allies("gate"); ione("start"); bar(getConfig().getString("bars.gate"), BarColor.WHITE, 1);
            }
            case FALLBACK1 -> { bar(getConfig().getString("goals.fallback1"), BarColor.YELLOW, 1); }
            case STAIR -> {
                Location rally = ground(locOf(battle, "stair.rally"));
                for (Player p : r.online()) {
                    if (restart || !inZone(p, "fallback1.zone")) { if (!restart) say(p, text("carried")); p.setFallDistance(0); p.teleport(rally); }
                    if (restart) heal(p);
                }
                allies("stair"); ione("stair"); barStair();
            }
            case FALLBACK2 -> { bar(getConfig().getString("goals.fallback2"), BarColor.YELLOW, 1); }
            case COURT -> {
                Location rally = ground(locOf(battle, "court.rally"));
                for (Player p : r.online()) {
                    if (restart || !inCrown(p)) { if (!restart) say(p, text("carried")); p.setFallDistance(0); p.teleport(rally); }
                    if (restart) heal(p);
                }
                allies("court"); ione("court");
                int n = Math.max(1, r.players.size());
                r.captain = hollow(ground(pt(getConfig().getString("court.captain-spawn"))), "captain");
                double hp = getConfig().getDouble("court.captain-health", 70) + getConfig().getDouble("court.captain-health-per-extra-player", 35) * (n - 1);
                attr(r.captain, Attribute.MAX_HEALTH, hp); r.captain.setHealth(hp);
                wave(pts("court.escort-spawns"), Math.max(2, waveSize() / 2), false);
                bar(getConfig().getString("bars.captain"), BarColor.PURPLE, 1);
            }
            case WON -> { clearMobs(); ione("won"); bar(getConfig().getString("bars.captain"), BarColor.PURPLE, 0); for (Player p : r.online()) p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f); }
            default -> { }
        }
    }

    void heal(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(a == null ? 20 : a.getValue()); p.setFoodLevel(20); p.setSaturation(8); p.setFireTicks(0);
    }
    void bar(String title, BarColor c, double prog) { run.bar.setTitle(title == null ? "" : title); run.bar.setColor(c); run.bar.setProgress(Math.max(0, Math.min(1, prog))); }
    void barStair() { int max = getConfig().getInt("stair.max-leaks", 8); bar(getConfig().getString("bars.stair", "").replace("{n}", "" + run.leaks).replace("{max}", "" + max), BarColor.RED, 1 - run.leaks / (double) max); }

    boolean inZone(Player p, String path) {
        ConfigurationSection z = cs(path); Location l = p.getLocation(); if (z == null || l.getWorld() != battle) return false;
        return l.getX() >= z.getInt("x1") && l.getX() <= z.getInt("x2") + 1 && l.getY() >= z.getInt("y1") && l.getY() <= z.getInt("y2") && l.getZ() >= z.getInt("z1") && l.getZ() <= z.getInt("z2") + 1;
    }
    boolean inCrown(Player p) {
        Location l = p.getLocation(); if (l.getWorld() != battle) return false;
        double dx = l.getX() - getConfig().getDouble("fallback2.centre.x"), dz = l.getZ() - getConfig().getDouble("fallback2.centre.z");
        return l.getY() >= getConfig().getDouble("fallback2.min-y", 191) && dx * dx + dz * dz <= Math.pow(getConfig().getDouble("fallback2.radius", 74), 2);
    }

    void fail() {
        Run r = run; if (r.pause > 0) return;
        r.broke = true;
        ione("fail"); clearMobs(); r.pause = 8; r.restart = true;
        for (Player p : r.online()) p.playSound(p.getLocation(), Sound.BLOCK_BELL_USE, 1f, .6f);
    }

    // ------------------------------------------------------------------ the half-second tick
    void tick() {
        if (paste != null) return;
        Run r = run; if (r == null || battle == null) return;
        if (r.beat != Beat.MUSTER && r.online().isEmpty()) { finish(false); return; }
        if (r.pause > 0) { if (--r.pause == 0) begin(r.beat == Beat.FALLBACK1 ? Beat.GATE : r.beat == Beat.FALLBACK2 ? Beat.STAIR : r.beat, true); return; }
        r.t++;
        r.mobs.removeIf(m -> !m.isValid() || m.isDead());
        int sec = r.t / 2; boolean whole = r.t % 2 == 0;
        switch (r.beat) {
            case MUSTER -> {
                if (r.t >= 0) {
                    if (r.online().isEmpty()) { run = null; return; }
                    for (Player p : r.online()) enter(p);
                    r.began = System.currentTimeMillis(); r.size = r.players.size();
                    begin(Beat.GATE, false);
                }
            }
            case GATE -> tickGate(r, sec, whole);
            case FALLBACK1 -> {
                int dur = getConfig().getInt("fallback1.seconds", 75);
                if (whole && sec == 6) wave(List.of(pt(getConfig().getString("gate.inside-spawn"))), Math.max(3, waveSize() / 2), false);
                for (Player p : r.fighting()) if (inZone(p, "fallback1.zone")) r.arrived.add(p.getUniqueId());
                goal("fallback1", dur - sec); r.bar.setProgress(Math.max(0, 1 - sec / (double) dur));
                retarget(r);
                if (sec >= dur || r.arrived.size() >= r.fighting().size() && !r.fighting().isEmpty()) begin(Beat.STAIR, false);
            }
            case STAIR -> {
                int dur = getConfig().getInt("stair.seconds", 180), every = getConfig().getInt("stair.wave-every", 20);
                if (whole && sec % every == 2) wave(pts("stair.spawns"), waveSize(), true);
                double lz = getConfig().getDouble("stair.leak-z", 8617);
                for (Iterator<Mob> it = r.mobs.iterator(); it.hasNext(); ) {
                    Mob m = it.next();
                    if (m.getLocation().getZ() < lz && m.getLocation().getY() > 148) {
                        battle.spawnParticle(Particle.SMOKE, m.getLocation().add(0, 1, 0), 20, .3, .6, .3, .02); m.remove(); it.remove(); leak(1);
                    }
                }
                goal("stair", dur - sec); retarget(r); allyFight(r, whole);
                if (r.leaks >= getConfig().getInt("stair.max-leaks", 8)) { fail(); return; }
                if (sec >= dur) { horn(); ione("horn2"); begin(Beat.FALLBACK2, false); }
            }
            case FALLBACK2 -> {
                int dur = getConfig().getInt("fallback2.seconds", 120);
                if (whole && (sec == 4 || sec == 30 || sec == 60)) wave(List.of(pt(getConfig().getString("fallback2.pursuer-spawn"))), Math.max(3, waveSize() / 2), false);
                for (Player p : r.fighting()) if (inCrown(p)) r.arrived.add(p.getUniqueId());
                // drop pursuers left far behind
                for (Iterator<Mob> it = r.mobs.iterator(); it.hasNext(); ) { Mob m = it.next(); boolean near = false; for (Player p : r.fighting()) if (p.getLocation().distanceSquared(m.getLocation()) < 80 * 80) near = true; if (!near) { m.remove(); it.remove(); } }
                goal("fallback2", dur - sec); r.bar.setProgress(Math.max(0, 1 - sec / (double) dur));
                retarget(r);
                if (sec >= dur || r.arrived.size() >= r.fighting().size() && !r.fighting().isEmpty()) begin(Beat.COURT, false);
            }
            case COURT -> tickCourt(r, sec, whole);
            case WON -> { if (sec >= 8) finish(true); }
        }
    }

    void goal(String key, int left) {
        String g = getConfig().getString("goals." + key, "");
        Component c = Component.text(g, NamedTextColor.YELLOW);
        if (left >= 0) c = c.append(Component.text("  " + left / 60 + ":" + String.format("%02d", left % 60), NamedTextColor.WHITE));
        for (Player p : run.online()) p.sendActionBar(c);
    }

    void leak(int n) {
        run.leaks += n; barStair();
        for (Player p : run.online()) p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, .6f, .7f);
    }

    void tickGate(Run r, int sec, boolean whole) {
        int dur = getConfig().getInt("gate.seconds", 180), every = getConfig().getInt("gate.wave-every", 25);
        Location ramPt = pt(getConfig().getString("gate.ram-point"));
        if (whole && sec % every == 3) wave(pts("gate.spawns"), waveSize(), true);
        if (whole && sec == getConfig().getInt("gate.ram-at", 25)) {
            r.ramOut = true; ione("ram");
            Location s = ground(pt(getConfig().getString("gate.ram-spawn")));
            for (int i = 0; i < 4; i++) r.bearers.add(bearer(s.clone().add(i % 2 == 0 ? -1.2 : 1.2, 0, i < 2 ? -1.5 : 1.5)));
            r.ram = battle.spawn(s.clone().add(0, .9, 0), BlockDisplay.class, d -> {
                d.setPersistent(false); d.addScoreboardTag(TAG);
                d.setBlock(Bukkit.createBlockData("minecraft:stripped_dark_oak_log[axis=z]"));
                d.setTransformation(new Transformation(new Vector3f(-.45f, 0f, -2.5f), new AxisAngle4f(), new Vector3f(.9f, .9f, 5f), new AxisAngle4f()));
                d.setTeleportDuration(10);
            });
        }
        if (r.ramOut) {
            // fallen bearers are replaced after a pause
            int alive = 0; for (Iterator<Mob> it = r.bearers.iterator(); it.hasNext(); ) { Mob m = it.next(); if (!m.isValid() || m.isDead()) { it.remove(); r.bearerDue.add(r.t + getConfig().getInt("gate.bearer-respawn", 10) * 2); } else alive++; }
            for (Iterator<Integer> it = r.bearerDue.iterator(); it.hasNext(); ) if (it.next() <= r.t) { it.remove(); r.bearers.add(bearer(ground(pt(getConfig().getString("gate.ram-spawn"))))); }
            double cx = 0, cz = 0; int at = 0;
            for (Mob m : r.bearers) { m.setTarget(null); m.getPathfinder().moveTo(ramPt, 1.0); cx += m.getLocation().getX(); cz += m.getLocation().getZ(); if (m.getLocation().distanceSquared(ramPt) < 5 * 5) at++; }
            if (alive > 0 && r.ram != null && r.ram.isValid()) r.ram.teleport(new Location(battle, cx / alive, ramPt.getY() + .9, cz / alive));
            int iv = getConfig().getInt("gate.ram-interval", 4);
            if (whole && sec % iv == 0 && at > 0) {
                r.gate -= at * getConfig().getDouble("gate.ram-hit-per-bearer", 1.5);
                battle.playSound(ramPt, Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 3f, .5f);
                battle.spawnParticle(Particle.CRIT, ramPt.clone().add(0, 2, -3), 40, 2, 2, .3, .1);
            }
        }
        goal("gate", dur - sec);
        r.bar.setProgress(Math.max(0, Math.min(1, r.gate / getConfig().getDouble("gate.strength", 100))));
        retarget(r); allyFight(r, whole);
        if (r.gate <= 0) { fail(); return; }
        if (sec >= dur) {
            // the great ram: the gate goes down whatever was done
            setGate(false);
            Location g = ramPt.clone().add(0, 3, -3);
            battle.spawnParticle(Particle.EXPLOSION, g, 12, 3, 3, 1, 0); battle.playSound(g, Sound.ENTITY_GENERIC_EXPLODE, 6f, .6f);
            for (Mob m : r.bearers) m.remove(); r.bearers.clear(); if (r.ram != null) r.ram.remove(); r.ram = null;
            horn(); ione("horn1");
            wave(pts("gate.spawns"), waveSize(), false);
            begin(Beat.FALLBACK1, false);
        }
    }

    void tickCourt(Run r, int sec, boolean whole) {
        Mob c = r.captain;
        if (c == null || !c.isValid() || c.isDead()) { begin(Beat.WON, false); return; }
        Location statue = pt(getConfig().getString("court.statue"));
        List<Location> path = pts("court.captain-path"); path.add(statue);
        if (r.wp >= path.size()) r.wp = path.size() - 1;
        Location next = path.get(r.wp);
        if (r.wp < path.size() - 1 && c.getLocation().distanceSquared(next) < 3 * 3) next = path.get(++r.wp);
        Player near = null; double best = 3.6 * 3.6;
        for (Player p : r.fighting()) { double d = p.getLocation().distanceSquared(c.getLocation()); if (d < best) { best = d; near = p; } }
        c.setTarget(near);
        if (near == null) {
            c.getPathfinder().moveTo(next, 1.0);
            // if it cannot find its way for eight seconds, it is set down at the next mark
            if (r.lastAt != null && r.lastAt.distanceSquared(c.getLocation()) < .04) { if (++r.stuck >= 16) { c.teleport(ground(next)); r.stuck = 0; } } else r.stuck = 0;
        } else r.stuck = 0;
        r.lastAt = c.getLocation();
        AttributeInstance mh = c.getAttribute(Attribute.MAX_HEALTH); double max = mh == null ? 100 : mh.getValue();
        r.bar.setProgress(Math.max(0, Math.min(1, c.getHealth() / max)));
        if (!r.captainCalled && c.getHealth() < max / 2) { r.captainCalled = true; wave(pts("court.escort-spawns"), Math.max(2, waveSize() / 2), false); horn(); }
        int every = getConfig().getInt("court.escort-every", 35);
        if (whole && sec > 0 && sec % every == 0) wave(pts("court.escort-spawns"), Math.max(2, waveSize() / 3), false);
        goal("court", -1); retarget(r); allyFight(r, whole);
        double reach = getConfig().getDouble("court.reach", 3.5);
        if (c.getLocation().getY() > statue.getY() - 3 && c.getLocation().distanceSquared(statue) < reach * reach) fail();
    }

    /** every suit of armour goes for the nearest defender */
    void retarget(Run r) {
        List<Player> ps = r.fighting(); if (ps.isEmpty()) return;
        for (Mob m : r.mobs) {
            if (m == r.captain || r.bearers.contains(m)) continue;
            LivingEntity cur = m.getTarget();
            if (cur instanceof Player cp && r.players.contains(cp.getUniqueId()) && !cp.isDead() && cp.getWorld() == battle && rnd.nextInt(10) > 0) continue;
            Player best = null; double bd = Double.MAX_VALUE;
            for (Player p : ps) { double d = p.getLocation().distanceSquared(m.getLocation()); if (d < bd) { bd = d; best = p; } }
            m.setTarget(best);
        }
        if (rnd.nextInt(4) == 0 && !r.mobs.isEmpty()) { Mob m = r.mobs.get(rnd.nextInt(r.mobs.size())); battle.playSound(m.getLocation(), Sound.ITEM_ARMOR_EQUIP_IRON, 1.4f, .6f + rnd.nextFloat() * .3f); }
    }

    // ------------------------------------------------------------------ the hollow armour
    ItemStack it(Material m) { return new ItemStack(m); }
    void attr(LivingEntity e, Attribute a, double v) { AttributeInstance i = e.getAttribute(a); if (i != null) i.setBaseValue(v); }

    Mob hollow(Location l, String kind) {
        boolean bow = kind.equals("bowman");
        Mob m = (Mob) battle.spawnEntity(l, bow ? EntityType.SKELETON : EntityType.ZOMBIE, org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM);
        m.addScoreboardTag(TAG); m.setPersistent(false); m.setRemoveWhenFarAway(false); m.setCanPickupItems(false); m.setSilent(true);
        m.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0, false, false, false));
        m.customName(Component.text(getConfig().getString("names." + kind, "Hollow Armour"))); m.setCustomNameVisible(false);
        if (m instanceof Zombie z) { z.setAdult(); z.setShouldBurnInDay(false); z.setCanBreakDoors(false); }
        if (m instanceof AbstractSkeleton s) s.setShouldBurnInDay(false);
        if (m.getVehicle() != null) m.getVehicle().remove();
        attr(m, Attribute.FOLLOW_RANGE, kind.equals("captain") ? 128 : 64);
        attr(m, Attribute.ATTACK_DAMAGE, getConfig().getDouble("wave.attack-base", 1.0));
        if (kind.equals("bearer")) m.addScoreboardTag("vdef_bearer"); if (kind.equals("captain")) m.addScoreboardTag("vdef_captain");
        EntityEquipment q = m.getEquipment();
        if (q != null) {
            switch (kind) {
                case "bowman" -> { q.setHelmet(it(Material.CHAINMAIL_HELMET)); q.setChestplate(it(Material.CHAINMAIL_CHESTPLATE)); q.setLeggings(it(Material.CHAINMAIL_LEGGINGS)); q.setBoots(it(Material.CHAINMAIL_BOOTS)); q.setItemInMainHand(it(Material.BOW)); }
                case "captain" -> {
                    q.setHelmet(it(Material.NETHERITE_HELMET)); q.setChestplate(it(Material.NETHERITE_CHESTPLATE)); q.setLeggings(it(Material.NETHERITE_LEGGINGS)); q.setBoots(it(Material.NETHERITE_BOOTS));
                    q.setItemInMainHand(it(Material.NETHERITE_AXE)); q.setItemInOffHand(it(Material.SHIELD));
                    attr(m, Attribute.SCALE, getConfig().getDouble("court.captain-scale", 2.0)); attr(m, Attribute.KNOCKBACK_RESISTANCE, 1.0);
                    attr(m, Attribute.MOVEMENT_SPEED, getConfig().getDouble("court.captain-speed", .085)); attr(m, Attribute.ATTACK_DAMAGE, getConfig().getDouble("court.captain-attack-base", 0.0));
                }
                case "bearer" -> { q.setHelmet(it(Material.IRON_HELMET)); q.setChestplate(it(Material.IRON_CHESTPLATE)); q.setLeggings(it(Material.IRON_LEGGINGS)); q.setBoots(it(Material.IRON_BOOTS)); q.setItemInMainHand(null);
                    double hp = getConfig().getDouble("gate.bearer-health", 24); attr(m, Attribute.MAX_HEALTH, hp); m.setHealth(hp); attr(m, Attribute.MOVEMENT_SPEED, .17); }
                default -> {
                    boolean chain = rnd.nextInt(3) == 0;
                    q.setHelmet(it(Material.IRON_HELMET)); q.setChestplate(it(chain ? Material.CHAINMAIL_CHESTPLATE : Material.IRON_CHESTPLATE));
                    q.setLeggings(it(chain ? Material.CHAINMAIL_LEGGINGS : Material.IRON_LEGGINGS)); q.setBoots(it(Material.IRON_BOOTS));
                    q.setItemInMainHand(it(Material.IRON_SWORD)); if (rnd.nextInt(4) == 0) q.setItemInOffHand(it(Material.SHIELD));
                }
            }
            q.setHelmetDropChance(0); q.setChestplateDropChance(0); q.setLeggingsDropChance(0); q.setBootsDropChance(0); q.setItemInMainHandDropChance(0); q.setItemInOffHandDropChance(0);
        }
        if (run != null) run.mobs.add(m);
        return m;
    }
    Mob bearer(Location l) { return hollow(l, "bearer"); }

    void wave(List<Location> spawns, int n, boolean bowmen) {
        if (run == null || spawns.isEmpty()) return;
        int cap = (int) (waveSize() * getConfig().getDouble("wave.alive-cap-factor", 2.0)) + 4;
        int every = getConfig().getInt("wave.bowman-every", 5);
        for (int i = 0; i < n && run.mobs.size() < cap; i++) {
            Location s = ground(spawns.get(i % spawns.size()).clone().add(rnd.nextInt(3) - 1, 0, rnd.nextInt(3) - 1));
            hollow(s, bowmen && every > 0 && i % every == every - 1 ? "bowman" : "armour");
        }
    }

    void clearMobs() {
        if (run == null) return;
        for (Mob m : run.mobs) m.remove(); run.mobs.clear(); run.bearers.clear();
        if (run.ram != null) { run.ram.remove(); run.ram = null; }
        if (battle != null) for (Entity e : battle.getEntities()) if (e.getScoreboardTags().contains(TAG) && !(e instanceof Mannequin)) e.remove();
    }
    void clearAllies() { if (run == null) return; for (Entity e : run.allies) e.remove(); run.allies.clear(); }

    // ------------------------------------------------------------------ the garrison
    ItemStack dyed(Material m, Color c) { ItemStack i = new ItemStack(m); if (i.getItemMeta() instanceof LeatherArmorMeta lm) { lm.setColor(c); i.setItemMeta(lm); } return i; }

    void allies(String beat) {
        for (Location l : pts(beat + ".archers")) ally(l, true);
        for (Location l : pts(beat + ".guards")) ally(l, false);
    }
    void ally(Location at, boolean archer) {
        Location l = ground(at); l.setYaw(archer ? 0 : 0);
        try {
            Mannequin m = battle.spawn(l, Mannequin.class, q -> {
                q.setPersistent(false); q.addScoreboardTag(TAG); q.addScoreboardTag(archer ? "vdef_archer" : "vdef_guard");
                q.setImmovable(true); q.setInvulnerable(true); q.setSilent(true); q.setCollidable(false); q.setDescription(null);
                q.customName(Component.text(getConfig().getString(archer ? "names.archer" : "names.guard", "Guard"))); q.setCustomNameVisible(false);
                EntityEquipment e = q.getEquipment();
                if (e != null) {
                    e.setHelmet(it(Material.IRON_HELMET)); e.setChestplate(dyed(Material.LEATHER_CHESTPLATE, Color.fromRGB(0x2f4ea8)));
                    e.setLeggings(it(Material.IRON_LEGGINGS)); e.setBoots(it(Material.IRON_BOOTS));
                    e.setItemInMainHand(it(archer ? Material.BOW : Material.IRON_SWORD)); if (!archer) e.setItemInOffHand(it(Material.SHIELD));
                }
            });
            m.setRotation(180f, 0f);
            run.allies.add(m);
        } catch (Throwable t) { getLogger().warning("Could not place a guard: " + t); }
    }

    /** archers loose at the nearest armour, guards strike what comes within reach */
    void allyFight(Run r, boolean whole) {
        if (r.mobs.isEmpty()) return;
        for (Entity a : r.allies) {
            if (!a.isValid()) continue;
            boolean archer = a.getScoreboardTags().contains("vdef_archer");
            Mob best = null; double bd = archer ? 45 * 45 : 3.2 * 3.2;
            for (Mob m : r.mobs) { double d = m.getLocation().distanceSquared(a.getLocation()); if (d < bd) { bd = d; best = m; } }
            if (best == null) continue;
            Location from = a.getLocation().add(0, 1.6, 0), to = best.getLocation().add(0, 1.2, 0);
            Vector dir = to.toVector().subtract(from.toVector());
            float yaw = (float) Math.toDegrees(Math.atan2(-dir.getX(), dir.getZ()));
            a.setRotation(yaw, 0f);
            if (archer) {
                if (!whole || rnd.nextInt(3) != 0) continue;
                double dist = Math.sqrt(bd); dir.setY(dir.getY() + dist * dist * .006);
                Arrow ar = battle.spawnArrow(from.add(dir.clone().normalize().multiply(.8)), dir, 2.2f, 4f);
                ar.addScoreboardTag(TAG); ar.addScoreboardTag("vdef_ally"); ar.setDamage(3.0); ar.setPersistent(false);
                ar.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                battle.playSound(from, Sound.ENTITY_ARROW_SHOOT, .8f, 1f);
            } else if (whole) {
                if (a instanceof LivingEntity le) le.swingMainHand();
                best.damage(4.0);
                battle.playSound(a.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, .7f, 1f);
            }
        }
    }

    // ------------------------------------------------------------------ the gate
    void setGate(boolean closed) {
        ConfigurationSection f = cs("gate.fill"); if (f == null || battle == null) return;
        BlockData wood; try { wood = Bukkit.createBlockData("minecraft:" + getConfig().getString("gate.block", "dark_oak_planks")); } catch (Exception e) { wood = Material.DARK_OAK_PLANKS.createBlockData(); }
        BlockData iron = Material.IRON_BLOCK.createBlockData(), air = Material.AIR.createBlockData();
        int z = f.getInt("z"), x1 = f.getInt("x1"), x2 = f.getInt("x2"), y1 = f.getInt("y1"), y2 = f.getInt("y2");
        for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2 + 2; y++) {
            Block b = battle.getBlockAt(x, y, z); Material t = b.getType();
            if (closed) { if (t == Material.AIR || t == Material.CAVE_AIR) b.setBlockData((y - y1) % 4 == 3 || x == x1 + (x2 - x1) / 2 ? iron : wood, false); }
            else if (t == wood.getMaterial() || t == Material.IRON_BLOCK) b.setBlockData(air, false);
        }
    }

    // ------------------------------------------------------------------ lent gear
    ItemStack lent(Material m, String nameKey, int n) {
        ItemStack i = new ItemStack(m, n); ItemMeta im = i.getItemMeta();
        String nm = getConfig().getString("lent." + nameKey);
        if (nm != null) im.displayName(Component.text(nm, NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
        im.getPersistentDataContainer().set(LENT, PersistentDataType.BYTE, (byte) 1); im.setUnbreakable(true);
        i.setItemMeta(im); return i;
    }
    boolean isLent(ItemStack i) { return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(LENT, PersistentDataType.BYTE); }
    boolean has(Player p, String... ends) {
        PlayerInventory inv = p.getInventory();
        List<ItemStack> all = new ArrayList<>(Arrays.asList(inv.getContents())); all.add(inv.getItemInOffHand());
        for (ItemStack i : all) if (i != null) for (String e : ends) if (i.getType().name().endsWith(e) && !i.getType().name().endsWith("PICKAXE")) return true;
        return false;
    }
    void lend(Player p) {
        PlayerInventory inv = p.getInventory();
        if (inv.getHelmet() == null) inv.setHelmet(lent(Material.IRON_HELMET, "helm", 1));
        if (inv.getChestplate() == null) inv.setChestplate(lent(Material.IRON_CHESTPLATE, "coat", 1));
        if (inv.getLeggings() == null) inv.setLeggings(lent(Material.IRON_LEGGINGS, "greaves", 1));
        if (inv.getBoots() == null) inv.setBoots(lent(Material.IRON_BOOTS, "boots", 1));
        List<ItemStack> give = new ArrayList<>();
        if (!has(p, "_SWORD", "_AXE", "MACE", "TRIDENT")) give.add(lent(Material.IRON_SWORD, "sword", 1));
        if (!has(p, "BOW")) give.add(lent(Material.BOW, "bow", 1));
        if (!has(p, "SHIELD")) { if (inv.getItemInOffHand().getType() == Material.AIR) inv.setItemInOffHand(lent(Material.SHIELD, "shield", 1)); else give.add(lent(Material.SHIELD, "shield", 1)); }
        int ar = getConfig().getInt("lent.arrows", 64), br = getConfig().getInt("lent.bread", 8);
        if (ar > 0) give.add(lent(Material.ARROW, null, ar)); if (br > 0) give.add(lent(Material.BREAD, null, br));
        inv.addItem(give.toArray(new ItemStack[0]));
    }
    void strip(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int s = 0; s < inv.getSize(); s++) if (isLent(inv.getItem(s))) inv.setItem(s, null);
        if (isLent(p.getItemOnCursor())) p.setItemOnCursor(null);
    }

    // ------------------------------------------------------------------ ending
    void sendHome(Player p) {
        strip(p); if (run != null && run.bar != null) run.bar.removePlayer(p);
        World main = Bukkit.getWorld(getConfig().getString("main-world", "world"));
        if (main != null && p.getWorld() == battle) { p.setFallDistance(0); p.teleport(locOf(main, "return")); }
    }
    void finish(boolean won) {
        Run r = run; if (r == null) return;
        clearMobs(); clearAllies();
        List<Player> ps = r.online();
        run = null;
        for (Player p : ps) { strip(p); r.bar.removePlayer(p); }
        r.bar.removeAll();
        World main = Bukkit.getWorld(getConfig().getString("main-world", "world"));
        for (Player p : ps) if (main != null && p.getWorld() == battle) { p.setFallDistance(0); p.teleport(locOf(main, "return")); }
        if (won) {
            // times are kept on two boards: alone, and as a company
            int secs = (int) ((System.currentTimeMillis() - r.began) / 1000); String board = r.size <= 1 ? "solo" : "company";
            for (Player p : ps) {
                String k = "players." + p.getUniqueId() + ".best-" + board;
                if (r.began > 0 && (!data().contains(k) || data().getInt(k) > secs)) data().set(k, secs);
                data().set("players." + p.getUniqueId() + ".won", data().getInt("players." + p.getUniqueId() + ".won", 0) + 1);
                data().set("players." + p.getUniqueId() + ".name", p.getName());
                if (!r.broke) data().set("players." + p.getUniqueId() + ".gatekeeper", true);
                for (String c : getConfig().getStringList("win-commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("{player}", p.getName()).replace("{uuid}", p.getUniqueId().toString()));
            }
            saveData();
        }
        setGate(false);
    }
    void leave(Player p) {
        if (run == null || !run.players.remove(p.getUniqueId())) { if (battle != null && p.getWorld() == battle) { strip(p); World main = Bukkit.getWorld(getConfig().getString("main-world", "world")); if (main != null) p.teleport(locOf(main, "return")); } return; }
        Run r = run; strip(p); r.bar.removePlayer(p);
        World main = Bukkit.getWorld(getConfig().getString("main-world", "world"));
        if (main != null && p.getWorld() == battle) { p.setFallDistance(0); p.teleport(locOf(main, "return")); }
        say(p, text("left"));
        if (r.players.isEmpty()) finish(false);
    }

    // ------------------------------------------------------------------ commands
    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        boolean admin = s.hasPermission("valcrestdefence.admin");
        switch (sub) {
            case "leave" -> { if (s instanceof Player p) leave(p); return true; }
            case "join" -> {
                if (!(s instanceof Player p)) return true;
                if (run == null || run.beat != Beat.MUSTER || run.players.contains(p.getUniqueId())) return true;
                if (run.players.size() >= getConfig().getInt("max-players", 4) || !mayJoin(p)) return true;
                run.players.add(p.getUniqueId()); say(p, text("joined")); return true;
            }
        }
        if (!admin) { s.sendMessage("/defence leave"); return true; }
        switch (sub) {
            case "start" -> {
                Player p = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : s instanceof Player sp ? sp : null;
                if (p == null) { s.sendMessage("No such player."); return true; }
                if (battle == null) { s.sendMessage("The battle world is missing."); return true; }
                if (!data().getBoolean("built", false)) s.sendMessage("Warning: the copy has not been pasted yet (/defence build).");
                if (paste != null) { s.sendMessage("The copy is being pasted. Wait."); return true; }
                if (run != null) { if (run.beat == Beat.MUSTER && !run.players.contains(p.getUniqueId()) && run.players.size() < getConfig().getInt("max-players", 4)) { run.players.add(p.getUniqueId()); say(p, text("joined")); } else say(p, text("busy")); return true; }
                int secs = a.length > 2 ? Integer.parseInt(a[2]) : getConfig().getInt("muster-seconds", 20);
                startMuster(p, secs); s.sendMessage("Muster started for " + p.getName() + ".");
            }
            case "stop" -> { if (run != null) { finish(false); s.sendMessage("Stopped."); } else s.sendMessage("No battle."); }
            case "skip" -> {
                if (run == null || run.beat == Beat.MUSTER || run.beat == Beat.WON) { s.sendMessage("Nothing to skip."); return true; }
                if (run.beat == Beat.GATE) setGate(false);
                run.broke = true;
                Beat n = Beat.values()[run.beat.ordinal() + 1]; begin(n, false); s.sendMessage("Now: " + n);
            }
            case "status" -> {
                s.sendMessage("Battle world: " + (battle == null ? "missing" : battle.getName()) + ", copy pasted: " + data().getBoolean("built", false) + (paste != null ? ", pasting " + paste.progress() : ""));
                if (run == null) s.sendMessage("No battle."); else s.sendMessage("Beat " + run.beat + " t=" + run.t / 2 + "s players=" + run.players.size() + " armour=" + run.mobs.size() + " gate=" + (int) run.gate + " leaks=" + run.leaks);
            }
            case "reload" -> { reloadConfig(); dataCache = null; s.sendMessage("Reloaded."); }
            case "build" -> {
                if (battle == null) { s.sendMessage("The battle world is missing."); return true; }
                if (paste != null) { s.sendMessage("Already pasting: " + paste.progress()); return true; }
                if (run != null) { s.sendMessage("A battle is running."); return true; }
                File[] fs = new File(getDataFolder(), "schem").listFiles((d, n) -> n.endsWith(".schem"));
                if (fs == null || fs.length == 0) { s.sendMessage("No .schem files in plugins/ValcrestDefence/schem."); return true; }
                Arrays.sort(fs);
                ConfigurationSection an = cs("paste-anchor");
                paste = new Paste(battle, new ArrayList<>(Arrays.asList(fs)), an.getInt("x"), an.getInt("y"), an.getInt("z"), s, true);
                s.sendMessage("Pasting " + fs.length + " files into " + battle.getName() + ".");
            }
            case "paste" -> {   // /defence paste <file> <world> <x> <y> <z>
                if (a.length < 6) { s.sendMessage("/defence paste <file> <world> <x> <y> <z>"); return true; }
                if (paste != null) { s.sendMessage("Already pasting."); return true; }
                File f = new File(getDataFolder(), "schem-extra/" + a[1]); World w = Bukkit.getWorld(a[2]);
                if (!f.isFile() || w == null) { s.sendMessage("File or world not found."); return true; }
                paste = new Paste(w, new ArrayList<>(List.of(f)), Integer.parseInt(a[3]), Integer.parseInt(a[4]), Integer.parseInt(a[5]), s, false);
                s.sendMessage("Pasting " + f.getName() + " into " + w.getName() + ".");
            }
            case "tp" -> { if (s instanceof Player p && battle != null) p.teleport(ground(locOf(battle, "gate.start"))); }
            default -> s.sendMessage("/defence start <player> [seconds] | stop | skip | status | build | paste | tp | reload | leave");
        }
        return true;
    }

    // ------------------------------------------------------------------ events
    boolean inRun(Player p) { return run != null && run.players.contains(p.getUniqueId()); }
    boolean inBattle(Entity e) { return battle != null && e.getWorld() == battle; }

    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (inBattle(p) && !inRun(p)) Bukkit.getScheduler().runTask(this, () -> { strip(p); World main = Bukkit.getWorld(getConfig().getString("main-world", "world")); if (main != null && !p.isOp()) p.teleport(locOf(main, "return")); });
        else if (!inBattle(p)) strip(p);
        else if (run != null && run.bar != null) run.bar.addPlayer(p);
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer(); if (!inRun(p)) return;
        strip(p); run.players.remove(p.getUniqueId()); run.bar.removePlayer(p);
        if (run.players.isEmpty()) Bukkit.getScheduler().runTask(this, () -> { if (run != null && run.players.isEmpty()) finish(false); });
    }
    @EventHandler public void onWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        if (e.getFrom() == battle) { strip(p); if (inRun(p) && run.beat != Beat.MUSTER) { run.players.remove(p.getUniqueId()); run.bar.removePlayer(p); if (run.players.isEmpty()) Bukkit.getScheduler().runTask(this, () -> { if (run != null && run.players.isEmpty()) finish(false); }); } }
    }
    @EventHandler public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity(); if (!inBattle(p)) return;
        e.setKeepInventory(true); e.getDrops().clear(); e.setKeepLevel(true); e.setDroppedExp(0); e.deathMessage(null);
        if (!inRun(p) || run.pause > 0) return;
        switch (run.beat) {
            case GATE -> run.gate -= getConfig().getDouble("death-penalty.gate", 5);
            case STAIR -> leak(getConfig().getInt("death-penalty.stair", 1));
            case COURT -> { if (run.captain != null && run.captain.isValid()) run.captain.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, getConfig().getInt("death-penalty.captain-speed-seconds", 3) * 20, 2, false, false)); }
            default -> { }
        }
    }
    @EventHandler public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer(); if (!inRun(p) || run.beat == Beat.MUSTER) return;
        String path = switch (run.beat) { case GATE -> "gate.start"; case FALLBACK1, STAIR -> "stair.rally"; default -> "court.rally"; };
        if (run.beat == Beat.FALLBACK1) run.arrived.add(p.getUniqueId());
        if (run.beat == Beat.FALLBACK2) run.arrived.add(p.getUniqueId());
        e.setRespawnLocation(ground(locOf(battle, path)));
        say(p, text("died"));
        Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, 4, false, false)); }, 2L);
    }
    @EventHandler(ignoreCancelled = true) public void onBreak(BlockBreakEvent e) { if (inBattle(e.getPlayer()) && !(e.getPlayer().isOp() && e.getPlayer().getGameMode() == GameMode.CREATIVE)) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onPlace(BlockPlaceEvent e) { if (inBattle(e.getPlayer()) && !(e.getPlayer().isOp() && e.getPlayer().getGameMode() == GameMode.CREATIVE)) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onBucket(PlayerBucketEmptyEvent e) { if (inBattle(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onBucketFill(PlayerBucketFillEvent e) { if (inBattle(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onExplode(EntityExplodeEvent e) { if (inBattle(e.getEntity())) e.blockList().clear(); }
    @EventHandler(ignoreCancelled = true) public void onChange(EntityChangeBlockEvent e) { if (inBattle(e.getEntity())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onCombust(EntityCombustEvent e) { if (e.getEntity().getScoreboardTags().contains(TAG)) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onItemDamage(PlayerItemDamageEvent e) { if (inBattle(e.getPlayer())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onDrop(PlayerDropItemEvent e) { if (isLent(e.getItemDrop().getItemStack())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onSpawn(CreatureSpawnEvent e) {
        if (!inBattle(e.getEntity())) return;
        if (e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.CUSTOM && e.getSpawnReason() != CreatureSpawnEvent.SpawnReason.COMMAND) e.setCancelled(true);
    }
    /** our own spawns must get through anything that blocks mobs in a city */
    @EventHandler(priority = EventPriority.HIGHEST) public void onSpawnLast(CreatureSpawnEvent e) {
        if (inBattle(e.getEntity()) && e.getSpawnReason() == CreatureSpawnEvent.SpawnReason.CUSTOM && e.isCancelled()) e.setCancelled(false);
    }
    @EventHandler(ignoreCancelled = true) public void onStructure(AsyncStructureSpawnEvent e) { if (battle != null ? e.getWorld() == battle : e.getWorld().getName().equals(getConfig().getString("battle-world"))) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onTarget(EntityTargetLivingEntityEvent e) {
        Set<String> tags = e.getEntity().getScoreboardTags();
        if (!tags.contains(TAG) || e.getTarget() == null) return;
        if (!(e.getTarget() instanceof Player p) || !inRun(p)) { e.setCancelled(true); return; }
        // ram bearers and the Captain only turn on someone when the game says so
        if ((tags.contains("vdef_bearer") || tags.contains("vdef_captain")) && e.getReason() != EntityTargetEvent.TargetReason.CUSTOM) e.setCancelled(true);
    }
    @EventHandler public void onMobDeath(EntityDeathEvent e) { if (e.getEntity().getScoreboardTags().contains(TAG)) { e.getDrops().clear(); e.setDroppedExp(0); } }
    @EventHandler(ignoreCancelled = true) public void onDamage(EntityDamageByEntityEvent e) {
        if (!inBattle(e.getEntity())) return;
        Entity d = e.getDamager(), v = e.getEntity();
        if (d.getScoreboardTags().contains("vdef_ally") && v instanceof Player) { e.setCancelled(true); return; }
        Player attacker = d instanceof Player pl ? pl : d instanceof Projectile pr && pr.getShooter() instanceof Player ps ? ps : null;
        if (attacker != null && v instanceof Player) { e.setCancelled(true); return; }
        if (attacker != null && v instanceof Mannequin) { e.setCancelled(true); return; }
        // armour does not fight armour
        if (v.getScoreboardTags().contains(TAG) && attacker == null && !d.getScoreboardTags().contains("vdef_ally") && (d.getScoreboardTags().contains(TAG) || d instanceof Projectile pr2 && pr2.getShooter() instanceof Entity se && se.getScoreboardTags().contains(TAG))) { e.setCancelled(true); return; }
        if (run != null && v == run.captain && attacker != null) run.captain.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 30, 3, false, false));
    }
    @EventHandler(ignoreCancelled = true) public void onCommandPre(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer(); if (!inBattle(p) || p.isOp()) return;
        String c = e.getMessage().substring(1).split(" ")[0].toLowerCase(Locale.ROOT); int i = c.indexOf(':'); if (i >= 0) c = c.substring(i + 1);
        if (!getConfig().getStringList("allowed-commands").contains(c)) { e.setCancelled(true); say(p, text("no-commands")); }
    }

    // ------------------------------------------------------------------ pasting .schem files (Sponge v3) without any other plugin
    final class Paste {
        final World w; final List<File> files; final int ax, ay, az; final CommandSender who; final boolean markBuilt;
        int fileNo = 0; long done = 0, changed = 0; final long t0 = System.currentTimeMillis();
        // current file
        BlockData[] pal; byte[] dat; int pos, W, H, L, ox, oy, oz, x, y, z; boolean open;
        final Set<Long> tickets = new HashSet<>();
        Paste(World w, List<File> files, int ax, int ay, int az, CommandSender who, boolean markBuilt) { this.w = w; this.files = files; this.ax = ax; this.ay = ay; this.az = az; this.who = who; this.markBuilt = markBuilt; }
        String progress() { return "file " + Math.min(fileNo + 1, files.size()) + "/" + files.size() + ", " + done + " cells, " + changed + " set"; }
        void tell(String m) { getLogger().info(m); if (who instanceof Player p && p.isOnline()) p.sendMessage(m); }

        @SuppressWarnings("unchecked") boolean load(File f) {
            try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(new GZIPInputStream(new FileInputStream(f)), 1 << 16))) {
                in.readByte(); in.readUTF();
                Map<String, Object> root = (Map<String, Object>) nbt(in, 10);
                Map<String, Object> s = root.containsKey("Schematic") ? (Map<String, Object>) root.get("Schematic") : root;
                W = ((Number) s.get("Width")).intValue() & 0xffff; H = ((Number) s.get("Height")).intValue() & 0xffff; L = ((Number) s.get("Length")).intValue() & 0xffff;
                int[] off = (int[]) s.get("Offset"); ox = ax + off[0]; oy = ay + off[1]; oz = az + off[2];
                Map<String, Object> bl = (Map<String, Object>) s.get("Blocks");
                Map<String, Object> p = (Map<String, Object>) bl.get("Palette"); dat = (byte[]) bl.get("Data");
                pal = new BlockData[p.size()];
                for (Map.Entry<String, Object> e : p.entrySet()) {
                    int id = ((Number) e.getValue()).intValue();
                    if (e.getKey().equals("minecraft:structure_void")) { pal[id] = null; continue; }
                    try { pal[id] = Bukkit.createBlockData(e.getKey()); } catch (Exception ex) {
                        try { pal[id] = Bukkit.createBlockData(e.getKey().replaceAll("=0([,\\]])", "=false$1").replaceAll("=1([,\\]])", "=true$1")); }
                        catch (Exception ex2) { getLogger().warning("Unknown block " + e.getKey() + ", skipped"); pal[id] = null; }
                    }
                }
                pos = 0; x = y = z = 0; open = true;
                for (int cx = ox >> 4; cx <= (ox + W - 1) >> 4; cx++) for (int cz = oz >> 4; cz <= (oz + L - 1) >> 4; cz++) { w.addPluginChunkTicket(cx, cz, ValcrestDefence.this); tickets.add(((long) cx << 32) | (cz & 0xffffffffL)); }
                return true;
            } catch (Exception ex) { tell("Could not read " + f.getName() + ": " + ex); return false; }
        }
        void close() { for (long k : tickets) w.removePluginChunkTicket((int) (k >> 32), (int) k, ValcrestDefence.this); tickets.clear(); open = false; pal = null; dat = null; }

        void step() {
            long end = System.nanoTime() + 35_000_000L;
            while (System.nanoTime() < end) {
                if (!open) {
                    if (fileNo >= files.size()) { finishPaste(); return; }
                    if (!load(files.get(fileNo))) { fileNo++; continue; }
                    tell("Pasting " + files.get(fileNo).getName() + " (" + W + "x" + H + "x" + L + ")");
                }
                for (int k = 0; k < 4000; k++) {
                    if (y >= H) { close(); fileNo++; break; }
                    int v = 0, sh = 0, b;
                    do { b = dat[pos++]; v |= (b & 0x7f) << sh; sh += 7; } while ((b & 0x80) != 0);
                    BlockData d = v < pal.length ? pal[v] : null; done++;
                    if (d != null) {
                        Block bk = w.getBlockAt(ox + x, oy + y, oz + z);
                        if (!(d.getMaterial() == bk.getType() && bk.getBlockData().matches(d))) { bk.setBlockData(d, false); changed++; }
                    }
                    if (++x >= W) { x = 0; if (++z >= L) { z = 0; y++; } }
                }
            }
        }
        void finishPaste() {
            paste = null;
            tell("Paste finished: " + changed + " blocks set in " + (System.currentTimeMillis() - t0) / 1000 + " s.");
            if (markBuilt) { data().set("built", true); saveData(); }
            w.save();
        }
    }

    static Object nbt(DataInputStream in, int type) throws IOException {
        switch (type) {
            case 1: return in.readByte();
            case 2: return in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: { byte[] b = new byte[in.readInt()]; in.readFully(b); return b; }
            case 8: return in.readUTF();
            case 9: { int t = in.readByte(), n = in.readInt(); List<Object> l = new ArrayList<>(); for (int i = 0; i < n; i++) l.add(nbt(in, t)); return l; }
            case 10: { Map<String, Object> m = new LinkedHashMap<>(); for (;;) { int t = in.readByte(); if (t == 0) return m; String k = in.readUTF(); m.put(k, nbt(in, t)); } }
            case 11: { int[] a = new int[in.readInt()]; for (int i = 0; i < a.length; i++) a[i] = in.readInt(); return a; }
            case 12: { long[] a = new long[in.readInt()]; for (int i = 0; i < a.length; i++) a[i] = in.readLong(); return a; }
            default: throw new IOException("nbt tag " + type);
        }
    }
}
