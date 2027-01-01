package watchhillfalls;

import java.io.File;
import java.time.Duration;
import java.util.*;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * Watchhill, chapter 6: the boat run between the Twin Kings, the drop down the Throat,
 * the shard ledge under the falls and the vision in the seat on the hill.
 * All places are in config.yml (world coordinates). Progress and best times are in records.yml:
 * players.<uuid>.{name, allowed, dropped, shard, seen, best, runs}.
 */
public final class WatchhillFalls extends JavaPlugin implements Listener {
    static final String TAG = "wh_falls", MOOR = "wh_moored";

    enum St { RIVER, DROP }

    static final class Run {
        final UUID id; St st = St.RIVER; Entity boat; long riverStart, startMs, offSince, lastHit; int gate, penalty, section = 1; boolean timed = true, thrown = true;
        Entity wLog, wFig; double lastX = Double.NaN, lastZ; int misses, reboats;
        Run(UUID id) { this.id = id; }
    }

    World world;
    final Map<UUID, Run> runs = new HashMap<>();
    final Map<UUID, Entity> seated = new HashMap<>();
    File recFile; YamlConfiguration rec;
    int tickNo, lakeFrom, currentFrom, maxMisses;

    // config
    boolean requireAllow;
    double[] boatAt, moorAt, dockAt, throwAt, throwVel, shaft, seatAt;
    double[][] gates, ledges, ledgeBoxes;
    double gateHalf, catchZ, current0, current1, mouthZ, mouthX, mouthHalf, poolY, shaftTopY, sec2Y, sec3Y, riverX, riverBendZ;
    int[] chest, seatBox;
    long limitMs, gatePenaltyMs, offBoatMs;
    boolean wretch; double wretchBehind, waterY;
    List<String> shardCmds, visionCmds, finishCmds;

    @Override public void onEnable() {
        saveDefaultConfig();
        recFile = new File(getDataFolder(), "records.yml");
        rec = YamlConfiguration.loadConfiguration(recFile);
        load();
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 40, 1);
        getLogger().info("Watchhill falls ready: " + gates.length + " gates, " + ledges.length + " ledges.");
    }

    @Override public void onDisable() {
        for (Run r : new ArrayList<>(runs.values())) end(r);
        for (Entity e : seated.values()) e.remove();
        seated.clear();
        if (world != null) for (Entity e : world.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove();
    }

    void load() {
        reloadConfig();
        var c = getConfig();
        world = Bukkit.getWorld(c.getString("world", "world"));
        requireAllow = c.getBoolean("require-allow", false);
        boatAt = arr(c, "river.boat"); moorAt = arr(c, "river.moored"); dockAt = arr(c, "river.dock");
        gateHalf = c.getDouble("river.gate-half-width", 8.5);
        sprayOn = c.getBoolean("spray.enabled", true); sprayLines = arr2(c, "spray.lines"); sprayRange = c.getDouble("spray.range", 48); roarVol = c.getDouble("spray.roar-volume", 1.0);
        gates = arr2(c, "river.gates"); lakeFrom = Math.min(gates.length, c.getInt("river.lake-from-gate", gates.length));
        currentFrom = c.getInt("river.current-from-gate", lakeFrom); maxMisses = c.getInt("river.max-misses", 0);
        mouthZ = c.getDouble("river.mouth.z"); mouthX = c.getDouble("river.mouth.x"); mouthHalf = c.getDouble("river.mouth.half-width", 6);
        limitMs = c.getLong("river.limit-seconds", 900) * 1000L; offBoatMs = c.getLong("river.off-boat-seconds", 15) * 1000L; gatePenaltyMs = c.getLong("river.gate-penalty-seconds", 5) * 1000L;
        catchZ = c.getDouble("river.catch-z", mouthZ + 14); current0 = c.getDouble("river.current-start", 0.012); current1 = c.getDouble("river.current-end", 0.03);
        riverX = c.getDouble("river.centre-x"); riverBendZ = c.getDouble("river.bend-z"); waterY = c.getDouble("river.water-y", 62);
        wretch = c.getBoolean("wretch.enabled", true); wretchBehind = c.getDouble("wretch.behind", 30);
        throwAt = arr(c, "drop.throw"); throwVel = arr(c, "drop.throw-velocity"); shaft = arr(c, "drop.shaft");
        shaftTopY = c.getDouble("drop.top-y"); poolY = c.getDouble("drop.pool-y"); sec2Y = c.getDouble("drop.section2-below-y"); sec3Y = c.getDouble("drop.section3-below-y");
        ledges = arr2(c, "drop.ledges"); ledgeBoxes = arr2(c, "drop.ledge-boxes");
        List<Integer> ch = c.getIntegerList("shard.chest"); chest = new int[] { ch.get(0), ch.get(1), ch.get(2) };
        List<Integer> sb = c.getIntegerList("seat.box"); seatBox = new int[6]; for (int i = 0; i < 6; i++) seatBox[i] = sb.get(i);
        seatAt = arr(c, "seat.sit");
        shardCmds = c.getStringList("shard.commands"); visionCmds = c.getStringList("seat.commands"); finishCmds = c.getStringList("drop.finish-commands");
    }
    static double[] arr(ConfigurationSection c, String k) { List<Double> l = c.getDoubleList(k); double[] a = new double[l.size()]; for (int i = 0; i < a.length; i++) a[i] = l.get(i); return a; }
    static double[][] arr2(ConfigurationSection c, String k) { List<?> l = c.getList(k, List.of()); double[][] a = new double[l.size()][]; for (int i = 0; i < a.length; i++) { List<?> r = (List<?>) l.get(i); a[i] = new double[r.size()]; for (int j = 0; j < a[i].length; j++) a[i][j] = ((Number) r.get(j)).doubleValue(); } return a; }
    Location loc(double[] a) { return new Location(world, a[0], a[1], a[2], a.length > 3 ? (float) a[3] : 0f, a.length > 4 ? (float) a[4] : 0f); }

    // ---------- records ----------
    String key(UUID u, String k) { return "players." + u + "." + k; }
    int flag(UUID u, String k) { return rec.getInt(key(u, k), 0); }
    void set(Player p, String k, Object v) { rec.set(key(p.getUniqueId(), k), v); rec.set(key(p.getUniqueId(), "name"), p.getName()); save(); }
    void save() { try { rec.save(recFile); } catch (Exception e) { getLogger().warning("records.yml not saved: " + e); } }

    // ---------- text ----------
    static String fmt(long ms) { long s = ms / 1000; return (s / 60) + ":" + String.format("%02d", s % 60) + "." + (ms % 1000) / 100; }
    static void title(Player p, String t, String sub, int in, int stay, int out) {
        p.showTitle(Title.title(Component.text(t), Component.text(sub), Title.Times.times(Duration.ofMillis(in * 50L), Duration.ofMillis(stay * 50L), Duration.ofMillis(out * 50L))));
    }

    // ---------- the river ----------
    double riverCentre(double z) { return z < riverBendZ ? riverX + 8 * Math.sin((z - riverBendZ) / 28.0) : riverX; }

    void start(Player p) {
        if (runs.containsKey(p.getUniqueId()) || seated.containsKey(p.getUniqueId())) return;
        if (requireAllow && flag(p.getUniqueId(), "allowed") == 0 && !p.isOp()) return;
        if (p.getGameMode() == GameMode.SPECTATOR) return;
        if (p.getVehicle() != null) p.leaveVehicle();
        Run r = new Run(p.getUniqueId());
        Location at = loc(boatAt);
        EntityType t; try { t = EntityType.valueOf("OAK_BOAT"); } catch (IllegalArgumentException e) { t = EntityType.valueOf("BOAT"); }
        r.boat = world.spawnEntity(at, t);
        r.boat.setPersistent(false); r.boat.addScoreboardTag(TAG); r.boat.setInvulnerable(true);
        r.riverStart = System.currentTimeMillis();
        runs.put(r.id, r);
        p.teleport(at.clone().add(0, 0.4, 0));
        Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline() && runs.get(r.id) == r && r.boat.isValid()) r.boat.addPassenger(p); }, 3);
        title(p, ChatColor.AQUA + "Under the Falls", ChatColor.GRAY + "Between the kings, and over.", 10, 50, 20);
        p.playSound(p.getLocation(), Sound.ENTITY_BOAT_PADDLE_WATER, 1f, 0.8f);
    }

    void end(Run r) {
        runs.remove(r.id);
        if (r.boat != null) { r.boat.eject(); r.boat.remove(); r.boat = null; }
        if (r.wLog != null) r.wLog.remove(); if (r.wFig != null) r.wFig.remove();
        r.wLog = r.wFig = null;
    }

    void backToDock(Player p, Run r) { backToDock(p, r, "unknown"); }
    void backToDock(Player p, Run r, String why) {
        getLogger().info(p.getName() + " sent back to the dock: " + why + " (gate " + r.gate + ", at " + p.getLocation().getBlockX() + " " + p.getLocation().getBlockY() + " " + p.getLocation().getBlockZ() + ")");
        end(r);
        p.setFallDistance(0); p.teleport(loc(dockAt));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 0.8f, 0.8f);
    }

    void tickRiver(Player p, Run r, long now) {
        if (r.boat == null || !r.boat.isValid()) {
            // the boat is gone (unloaded or removed): give the rider a new one where they are instead of ending the run
            if (Double.isNaN(r.lastX) || ++r.reboats > 5) { backToDock(p, r, "boat gone"); return; }
            getLogger().info(p.getName() + ": run boat was gone, respawned at " + r.lastX + " " + r.lastZ);
            EntityType t; try { t = EntityType.valueOf("OAK_BOAT"); } catch (IllegalArgumentException e) { t = EntityType.valueOf("BOAT"); }
            Location at = new Location(world, r.lastX, waterY + 0.1, r.lastZ, 0f, 0f);
            r.boat = world.spawnEntity(at, t); r.boat.setPersistent(false); r.boat.addScoreboardTag(TAG); r.boat.setInvulnerable(true);
            p.teleport(at.clone().add(0, 0.4, 0)); final Entity nb = r.boat;
            Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline() && runs.get(r.id) == r && nb.isValid()) nb.addPassenger(p); }, 3);
            r.offSince = 0; return;
        }
        if (p.getVehicle() != r.boat) {
            if (r.offSince == 0) r.offSince = now; else if (now - r.offSince > offBoatMs) { backToDock(p, r, "out of the boat " + (offBoatMs / 1000) + " s"); return; }
        } else r.offSince = 0;
        if (now - r.riverStart > limitMs) { backToDock(p, r, "river time limit"); return; }
        Location l = r.boat.getLocation();
        while (r.gate < gates.length && l.getZ() >= gates[r.gate][1]) {
            if (r.gate == 0) r.startMs = now;
            if (Math.abs(l.getX() - gates[r.gate][0]) > (gates[r.gate].length > 2 ? gates[r.gate][2] : gateHalf)) {
                r.penalty += gatePenaltyMs; r.misses++;
                if (maxMisses > 0 && r.misses >= maxMisses) { backToDock(p, r, "missed " + r.misses + " gates"); p.sendActionBar(ChatColor.RED + getConfig().getString("river.fail-line", "Too many gates missed. Back to the dock.")); return; }
                p.sendActionBar(ChatColor.RED + "Missed the gate. +" + (gatePenaltyMs / 1000) + " seconds.");
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f);
                r.lastHit = now;
            } else p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.8f, 1f + r.gate * 0.12f);
            r.gate++;
            if (r.gate == currentFrom && currentFrom < gates.length && !getConfig().getString("river.lake-line", "").isEmpty()) title(p, "", ChatColor.GRAY + getConfig().getString("river.lake-line", "The current has you."), 5, 40, 15);
        }
        // the gate in the crag, the lip of either great fall, or a boat already going over: all roads lead down the Throat
        if (r.gate >= lakeFrom && ((l.getZ() >= mouthZ && Math.abs(l.getX() - mouthX) <= mouthHalf) || l.getZ() >= catchZ || l.getY() < waterY - 2.5)) { overTheLip(p, r); return; }
        // the current: a rider's boat is moved by their own client, so the server's stored velocity is stale.
        // Take the boat's real movement since the last tick and hand it back with a push toward the falls added.
        if (r.gate >= currentFrom && p.getVehicle() == r.boat && r.boat.isInWater() && !Double.isNaN(r.lastX)) {
            double dx = l.getX() - r.lastX, dz = l.getZ() - r.lastZ;
            if (dx * dx + dz * dz < 4) {
                double z0 = gates[Math.max(0, currentFrom - 1)][1];
                double f = Math.min(1, Math.max(0, (l.getZ() - z0) / Math.max(1, mouthZ - z0)));
                r.boat.setVelocity(new Vector(dx, r.boat.getVelocity().getY(), dz + current0 + (current1 - current0) * f));
            }
        }
        r.lastX = l.getX(); r.lastZ = l.getZ();
        if (r.startMs != 0 && tickNo % 4 == 0 && now - r.lastHit > 1500)
            p.sendActionBar(ChatColor.AQUA + fmt(now - r.startMs + r.penalty) + ChatColor.GRAY + "   gate " + Math.min(r.gate + 1, gates.length) + "/" + gates.length);
        if (wretch) tickWretch(p, r, l);
    }

    void tickWretch(Player p, Run r, Location boat) {
        if (r.gate < 2) return;
        double z = Math.max(gates[0][1] - 8, boat.getZ() - wretchBehind), x = riverCentre(z) + 2.5;
        Location at = new Location(world, x, waterY + 0.55, z, 0f, 0f);
        if (r.wLog == null || !r.wLog.isValid()) {
            r.wLog = world.spawn(at, BlockDisplay.class, d -> {
                BlockData bd = Material.OAK_LOG.createBlockData("[axis=z]"); d.setBlock(bd);
                d.setTransformation(new Transformation(new Vector3f(-0.4f, -0.35f, -1.3f), new AxisAngle4f(), new Vector3f(0.8f, 0.7f, 2.6f), new AxisAngle4f()));
                d.setTeleportDuration(3); d.setPersistent(false); d.addScoreboardTag(TAG); d.setVisibleByDefault(false);
            });
            r.wFig = world.spawn(at.clone().add(0, 0.3, 0.2), ArmorStand.class, a -> {
                a.setSmall(true); a.setMarker(true); a.setGravity(false); a.setInvulnerable(true); a.setArms(true); a.setBasePlate(false);
                a.setPersistent(false); a.addScoreboardTag(TAG); a.setVisibleByDefault(false); a.setSilent(true);
                a.getEquipment().setHelmet(new ItemStack(Material.SKELETON_SKULL));
                a.setHeadPose(new EulerAngle(0.5, 0, 0)); a.setBodyPose(new EulerAngle(0.45, 0, 0));
                a.setLeftArmPose(new EulerAngle(-1.3, 0, -0.3)); a.setRightArmPose(new EulerAngle(-1.3, 0, 0.3));
                a.setLeftLegPose(new EulerAngle(-1.4, 0, -0.2)); a.setRightLegPose(new EulerAngle(-1.4, 0, 0.2));
            });
            p.showEntity(this, r.wLog); p.showEntity(this, r.wFig);
        } else {
            r.wLog.teleport(at); r.wFig.teleport(at.clone().add(0, 0.3, 0.2));
        }
    }

    // ---------- the drop ----------
    void overTheLip(Player p, Run r) {
        if (r.boat != null) { r.boat.eject(); r.boat.remove(); r.boat = null; }
        if (r.wLog != null) r.wLog.remove(); if (r.wFig != null) r.wFig.remove();
        r.wLog = r.wFig = null;
        r.st = St.DROP; r.section = 1; r.thrown = false; r.lastHit = System.currentTimeMillis();
        while (r.gate < gates.length) { r.gate++; r.penalty += gatePenaltyMs; }
        if (r.startMs == 0) r.startMs = r.lastHit;
        title(p, ChatColor.DARK_AQUA + "The Throat", ChatColor.GRAY + getConfig().getString("drop.hint-line", "Jump. Fall to the pool without touching anything."), 5, 70, 15);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline() || runs.get(r.id) != r) return;
            if (p.getVehicle() != null) p.leaveVehicle();
            p.setFallDistance(0); p.teleport(loc(throwAt)); r.thrown = true; r.lastHit = System.currentTimeMillis();
            p.setVelocity(new Vector(throwVel[0], throwVel[1], throwVel[2]));
            p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_SPLASH, 1f, 0.6f);
            p.playSound(p.getLocation(), Sound.ITEM_ELYTRA_FLYING, 0.5f, 0.8f);
        }, 1);
    }

    boolean inShaft(Location l, double extra) { double dx = l.getX() - shaft[0], dz = l.getZ() - shaft[1]; return dx * dx + dz * dz <= (shaft[2] + extra) * (shaft[2] + extra); }
    int sectionAt(double y) { return y > sec2Y ? 1 : y > sec3Y ? 2 : 3; }
    boolean onLedge(Location l) {
        for (double[] b : ledgeBoxes) if (l.getX() >= b[0] - 0.3 && l.getX() <= b[3] + 0.3 && l.getY() >= b[1] - 0.6 && l.getY() <= b[4] + 0.6 && l.getZ() >= b[2] - 0.3 && l.getZ() <= b[5] + 0.3) return true;
        return false;
    }

    void tickDrop(Player p, Run r, long now) {
        if (!r.thrown) return;
        Location l = p.getLocation();
        if (!inShaft(l, 4) || l.getY() > shaftTopY + 8 || l.getY() < poolY - 12) { end(r); return; }
        if (now - r.lastHit < 400) return;
        boolean water = p.isInWater();
        if (water && l.getY() <= poolY + 1.3) { landed(p, r, now); return; }
        if (l.getY() <= poolY + 0.5) { landed(p, r, now); return; }
        if ((p.isOnGround() || water) && !onLedge(l)) {
            int s = sectionAt(l.getY()); r.section = s; r.lastHit = now;
            p.setFallDistance(0); p.setVelocity(new Vector(0, 0, 0)); p.teleport(loc(ledges[s - 1]));
            p.sendActionBar(ChatColor.GRAY + getConfig().getString("drop.back-line", "The falls throw you back. Jump again and touch nothing."));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 0.8f, 1.2f);
        } else if (r.timed && r.startMs != 0 && tickNo % 4 == 0 && now - r.lastHit > 1500)
            p.sendActionBar(ChatColor.AQUA + fmt(now - r.startMs + r.penalty));
    }

    void landed(Player p, Run r, long now) {
        end(r);
        p.setFallDistance(0);
        UUID u = p.getUniqueId();
        boolean first = flag(u, "dropped") == 0;
        rec.set(key(u, "dropped"), 1); rec.set(key(u, "name"), p.getName());
        String sub = "";
        if (r.timed && r.startMs != 0) {
            long ms = now - r.startMs + r.penalty, best = rec.getLong(key(u, "best"), 0);
            rec.set(key(u, "runs"), rec.getInt(key(u, "runs"), 0) + 1);
            sub = ChatColor.WHITE + fmt(ms);
            if (best == 0 || ms < best) { rec.set(key(u, "best"), ms); if (best != 0) sub += ChatColor.GOLD + "  your best"; }
        }
        save();
        title(p, ChatColor.AQUA + "Under the Falls", sub, 5, 60, 20);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1f);
        if (flag(u, "shard") == 0) p.sendMessage(ChatColor.GRAY + "" + ChatColor.ITALIC + "There is a ledge behind the water.");
        if (first) for (String c : finishCmds) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
    }

    // ---------- tick ----------
    // ---------- white water: spray along the falls and a roar that grows as you come near (only for players close by) ----------
    boolean sprayOn; double[][] sprayLines = new double[0][]; double sprayRange = 48, roarVol = 1.0;
    final Random sprayRnd = new Random();
    void spray() {
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation(); double best = Double.MAX_VALUE;
            for (double[] s : sprayLines) {
                double dx = s[3] - s[0], dz = s[5] - s[2], len2 = dx * dx + dz * dz;
                double t = len2 < 1e-6 ? 0 : Math.max(0, Math.min(1, ((l.getX() - s[0]) * dx + (l.getZ() - s[2]) * dz) / len2));
                double nx = s[0] + dx * t, nz = s[2] + dz * t, d = Math.sqrt((l.getX() - nx) * (l.getX() - nx) + (l.getY() - s[1]) * (l.getY() - s[1]) + (l.getZ() - nz) * (l.getZ() - nz));
                if (d < best) best = d;
                if (d > sprayRange) continue;
                double len = Math.sqrt(len2), spread = s.length > 6 ? s[6] : 2, win = len < 1 ? 0 : Math.min(1, 24 / len);
                int n = Math.max(2, (int) Math.min(10, len / 3));
                for (int k = 0; k < n; k++) {
                    double u = Math.max(0, Math.min(1, t + (sprayRnd.nextDouble() - .5) * 2 * win));
                    double x = s[0] + dx * u + (sprayRnd.nextDouble() - .5) * spread, z = s[2] + dz * u + (sprayRnd.nextDouble() - .5) * spread * 2;
                    p.spawnParticle(Particle.CLOUD, x, s[1] + sprayRnd.nextDouble() * 2.2, z, 1, .5, .4, .5, .015);
                    p.spawnParticle(Particle.SPLASH, x, s[1] + .2, z, 4, .8, .2, .8, 0);
                }
            }
            if (best <= sprayRange && tickNo % 28 == 0) {
                float v = (float) (roarVol * Math.pow(1 - best / sprayRange, 1.5));
                if (v > .03f) { p.playSound(l, Sound.WEATHER_RAIN, SoundCategory.AMBIENT, v, .5f); p.playSound(l, Sound.WEATHER_RAIN_ABOVE, SoundCategory.AMBIENT, v * .6f, .6f); }
            }
        }
    }

    void tick() {
        tickNo++;
        if (world == null) return;
        if (sprayOn && tickNo % 4 == 0) spray();
        long now = System.currentTimeMillis();
        for (Run r : new ArrayList<>(runs.values())) {
            Player p = Bukkit.getPlayer(r.id);
            if (p == null || !p.isOnline() || p.getWorld() != world || p.isDead()) { getLogger().info("run of " + r.id + " ended: offline, dead or left the world"); end(r); continue; }
            if (r.st == St.RIVER) tickRiver(p, r, now); else tickDrop(p, r, now);
        }
        // anyone who ends up falling in the shaft without a run gets the same rules, with no clock
        if (tickNo % 5 == 0) for (Player p : world.getPlayers()) {
            if (runs.containsKey(p.getUniqueId()) || p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE) continue;
            Location l = p.getLocation();
            if (l.getY() < shaftTopY && l.getY() > poolY + 3 && inShaft(l, -0.2) && !p.isOnGround() && !p.isInWater()) {
                Run r = new Run(p.getUniqueId()); r.st = St.DROP; r.timed = false; r.section = sectionAt(l.getY()); runs.put(r.id, r);
            }
        }
        if (tickNo % 100 == 0) moored();
        if (tickNo % 10 == 0) sparkle();
    }

    void moored() {
        Location home = loc(moorAt);
        if (!world.isChunkLoaded(home.getBlockX() >> 4, home.getBlockZ() >> 4)) return;
        boolean near = false; for (Player p : world.getPlayers()) if (p.getLocation().distanceSquared(home) < 96 * 96) { near = true; break; }
        Entity boat = null;
        for (Entity e : world.getNearbyEntities(home, 24, 6, 24)) if (e.getScoreboardTags().contains(MOOR)) { if (e instanceof Vehicle && boat == null) boat = e; else if (e instanceof Vehicle) e.remove(); }
        if (!near) return;
        if (boat == null) {
            EntityType t; try { t = EntityType.valueOf("OAK_BOAT"); } catch (IllegalArgumentException e) { t = EntityType.valueOf("BOAT"); }
            Entity b = world.spawnEntity(home, t); b.setPersistent(false); b.addScoreboardTag(MOOR); b.addScoreboardTag(TAG); b.setInvulnerable(true);
            world.spawn(home.clone().add(0, 1.5, 0), TextDisplay.class, d -> { d.setText(ChatColor.YELLOW + getConfig().getString("river.moored-label", "Jory's boat")); d.setBillboard(Display.Billboard.CENTER); d.setPersistent(false); d.addScoreboardTag(TAG); d.addScoreboardTag(MOOR); });
        } else if (boat.getPassengers().isEmpty() && boat.getLocation().distanceSquared(home) > 0.5) boat.teleport(home);
    }

    void sparkle() {
        Location c = new Location(world, chest[0] + 0.5, chest[1] + 1.1, chest[2] + 0.5);
        if (!world.isChunkLoaded(chest[0] >> 4, chest[2] >> 4)) return;
        for (Player p : world.getPlayers()) {
            UUID u = p.getUniqueId();
            if (p.getLocation().distanceSquared(c) < 40 * 40 && flag(u, "dropped") == 1 && flag(u, "shard") == 0)
                p.spawnParticle(Particle.END_ROD, c, 3, 0.3, 0.25, 0.3, 0.01);
        }
    }

    // ---------- events ----------
    @EventHandler(ignoreCancelled = true) public void onEnter(VehicleEnterEvent e) {
        Set<String> tags = e.getVehicle().getScoreboardTags();
        if (!tags.contains(TAG)) return;
        if (!(e.getEntered() instanceof Player p)) { e.setCancelled(true); return; }
        if (tags.contains(MOOR)) { e.setCancelled(true); start(p); return; }
        Run r = runs.get(p.getUniqueId());
        if (r == null || r.boat != e.getVehicle()) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onBoatDamage(VehicleDamageEvent e) { if (e.getVehicle().getScoreboardTags().contains(TAG)) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onBoatBreak(VehicleDestroyEvent e) { if (e.getVehicle().getScoreboardTags().contains(TAG)) e.setCancelled(true); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true) public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || p.getWorld() != world) return;
        if (seated.containsKey(p.getUniqueId())) { e.setCancelled(true); return; }
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        Location l = p.getLocation();
        if (runs.containsKey(p.getUniqueId()) || (inShaft(l, 3) && l.getY() < shaftTopY + 8 && l.getY() > poolY - 12)) e.setCancelled(true);
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        Run r = runs.get(e.getPlayer().getUniqueId()); if (r != null) end(r);
        Entity s = seated.remove(e.getPlayer().getUniqueId()); if (s != null) { s.remove(); e.getPlayer().removePotionEffect(PotionEffectType.DARKNESS); }
    }

    @EventHandler(ignoreCancelled = true) public void onDismount(EntityDismountEvent e) {
        if (e.getEntity() instanceof Player p && seated.get(p.getUniqueId()) == e.getDismounted()) e.setCancelled(true);
    }

    @EventHandler public void onClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock(); Player p = e.getPlayer();
        if (b.getWorld() != world) return;
        UUID u = p.getUniqueId();
        if (b.getX() == chest[0] && b.getY() == chest[1] && b.getZ() == chest[2]) {
            e.setCancelled(true);
            if (flag(u, "dropped") == 0) { p.sendActionBar(ChatColor.GRAY + "It will not open. It has been closed a long time."); p.playSound(b.getLocation(), Sound.BLOCK_CHEST_LOCKED, 1f, 0.8f); return; }
            if (flag(u, "shard") == 1) return;
            set(p, "shard", 1);
            p.playSound(b.getLocation(), Sound.BLOCK_CHEST_OPEN, 1f, 0.7f);
            p.playSound(b.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.8f);
            p.sendMessage(ChatColor.GOLD + "" + ChatColor.ITALIC + "Wrapped in oilcloth, tied with a ferryman's knot: a shard of the crown.");
            for (String c : shardCmds) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
            return;
        }
        if (b.getX() >= seatBox[0] && b.getX() <= seatBox[3] && b.getY() >= seatBox[1] && b.getY() <= seatBox[4] && b.getZ() >= seatBox[2] && b.getZ() <= seatBox[5]) {
            if (seated.containsKey(u) || p.isSneaking()) return;
            e.setCancelled(true);
            if (flag(u, "shard") == 0) { p.sendActionBar(ChatColor.GRAY + "The stone is cold. It shows you nothing yet."); return; }
            vision(p);
        }
    }

    // ---------- the seat ----------
    void vision(Player p) {
        UUID u = p.getUniqueId();
        Run r = runs.get(u); if (r != null) end(r);
        if (p.getVehicle() != null) p.leaveVehicle();
        Location at = loc(seatAt);
        Entity seat = world.spawn(at, ItemDisplay.class, d -> { d.setPersistent(false); d.addScoreboardTag(TAG); });
        seated.put(u, seat);
        p.teleport(at); seat.addPassenger(p);
        List<String> lines = getConfig().getStringList("seat.lines");
        int gap = getConfig().getInt("seat.line-seconds", 6) * 20, t = 50;
        p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, t + lines.size() * gap + 60, 0, true, false, false));
        p.playSound(p.getLocation(), Sound.BLOCK_BELL_RESONATE, 0.8f, 0.6f);
        for (int i = 0; i < lines.size(); i++) {
            final String line = lines.get(i); final boolean last = i == lines.size() - 1;
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!p.isOnline() || seated.get(u) != seat) return;
                title(p, "", ChatColor.WHITE + line, 20, gap - 45, 20);
                p.sendMessage(ChatColor.GRAY + "" + ChatColor.ITALIC + line);
                if (last) { p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.7f, 0.5f); p.playSound(p.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.5f, 0.7f); }
                else p.playSound(p.getLocation(), Sound.AMBIENT_SOUL_SAND_VALLEY_MOOD, 0.8f, 0.8f);
            }, t + (long) i * gap);
        }
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (seated.get(u) != seat) return;
            seated.remove(u); seat.eject(); seat.remove();
            if (!p.isOnline()) return;
            p.removePotionEffect(PotionEffectType.DARKNESS);
            p.teleport(at.clone().add(1.2, 0.2, 0));
            if (flag(u, "seen") == 0) { set(p, "seen", 1); for (String c : visionCmds) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName())); }
        }, t + (long) lines.size() * gap + 20);
    }

    // ---------- commands ----------
    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "me" : a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("me")) {
            if (!(s instanceof Player p)) { s.sendMessage("falls top | start|reset|allow <player> | reload"); return true; }
            long best = rec.getLong(key(p.getUniqueId(), "best"), 0);
            p.sendMessage(ChatColor.AQUA + "Under the Falls: " + ChatColor.WHITE + (best == 0 ? "no time yet" : "best " + fmt(best) + ", " + rec.getInt(key(p.getUniqueId(), "runs"), 0) + " runs"));
            return true;
        }
        if (sub.equals("top")) {
            List<Map.Entry<String, Long>> l = new ArrayList<>();
            ConfigurationSection ps = rec.getConfigurationSection("players");
            if (ps != null) for (String k : ps.getKeys(false)) { long b = ps.getLong(k + ".best", 0); if (b > 0) l.add(Map.entry(ps.getString(k + ".name", "?"), b)); }
            l.sort(Map.Entry.comparingByValue());
            s.sendMessage(ChatColor.AQUA + "Under the Falls: fastest runs");
            for (int i = 0; i < Math.min(10, l.size()); i++) s.sendMessage(ChatColor.GRAY + "" + (i + 1) + ". " + ChatColor.WHITE + l.get(i).getKey() + ChatColor.GRAY + "  " + fmt(l.get(i).getValue()));
            if (l.isEmpty()) s.sendMessage(ChatColor.GRAY + "Nobody yet.");
            return true;
        }
        if (!s.hasPermission("watchhillfalls.admin")) return true;
        if (sub.equals("reload")) { load(); s.sendMessage("Watchhill falls reloaded."); return true; }
        if (a.length < 2) { s.sendMessage("falls start|reset|allow <player> [off]"); return true; }
        Player t = Bukkit.getPlayerExact(a[1]);
        if (t == null) { s.sendMessage("Player not online: " + a[1]); return true; }
        switch (sub) {
            case "start" -> { boolean ra = requireAllow; requireAllow = false; start(t); requireAllow = ra; s.sendMessage("Started " + t.getName() + "."); }
            case "allow" -> { set(t, "allowed", a.length > 2 && a[2].equalsIgnoreCase("off") ? 0 : 1); s.sendMessage("Allowed " + t.getName() + ": " + flag(t.getUniqueId(), "allowed")); }
            case "reset" -> { Run r = runs.get(t.getUniqueId()); if (r != null) end(r); rec.set("players." + t.getUniqueId(), null); save(); s.sendMessage("Reset " + t.getName() + " (the Chronicle shard is not removed)."); }
            default -> s.sendMessage("falls start|reset|allow <player> [off]");
        }
        return true;
    }
}
