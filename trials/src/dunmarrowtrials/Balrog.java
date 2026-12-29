package dunmarrowtrials;

import java.io.File;
import java.util.*;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SmallFireball;
import org.bukkit.entity.WitherSkeleton;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Dunmar's Bane, the beast of Dunmarrow. One fight at a time on the Narrow Span over the Great Chasm.
 * Finishing stage 5 of the Trials unlocks it; beating it earns the Dunmarrow Shard. Dying only retries the fight.
 */
public class Balrog implements Listener {
    static final String BPRE = "\u00a74[Dunmar's Bane] \u00a7f";
    static final String TAG = "dmbalrog";

    final DunmarrowTrials pl;
    // all of this can be overridden under "balrog:" in config.yml; these are the built-in values
    double cx = -8999.5, bridgeY = 124.0;                 // centre line of the Span and the floor height a player stands at
    double landZ = 3646.5, brinkZ = 3562;                 // King's Landing (players) and the far end where the beast rises
    double zMin = 3535, zMax = 3664, xMin = -9026, xMax = -8974, yLow = 117; // arena box; below yLow = in the chasm
    double baseHealth = 260, perPlayer = 0.6;
    int timeLimit = 20 * 60 * 14;
    String world;

    World w;
    boolean active;
    int phase, age, nextAttack, stunUntil, busyUntil;
    long startMs;
    WitherSkeleton boss;
    BossBar bar;
    double maxHp;
    Location lastPos; int lastPosAge;
    final Set<UUID> in = new LinkedHashSet<>(), all = new LinkedHashSet<>();
    final Map<Long, BlockData> bridgeSave = new LinkedHashMap<>();
    org.bukkit.scheduler.BukkitTask task;
    final Random rnd = new Random();
    File backup;
    boolean skinOn = true;
    Skin skin; org.bukkit.scheduler.BukkitTask skinTask;

    Balrog(DunmarrowTrials pl) {
        this.pl = pl;
        org.bukkit.configuration.ConfigurationSection c = pl.getConfig().getConfigurationSection("balrog");
        if (c != null) {
            cx = c.getDouble("center-x", cx); bridgeY = c.getDouble("floor-y", bridgeY);
            landZ = c.getDouble("landing-z", landZ); brinkZ = c.getDouble("rise-z", brinkZ);
            baseHealth = c.getDouble("health", baseHealth); perPlayer = c.getDouble("health-per-extra-player", perPlayer);
            timeLimit = c.getInt("time-limit-seconds", timeLimit / 20) * 20;
            skinOn = c.getBoolean("skin", true);
        }
        world = pl.worldName;
        backup = new File(pl.getDataFolder(), "bridge-backup.yml");
    }

    void enable() {
        w = Bukkit.getWorld(world);
        Bukkit.getPluginManager().registerEvents(this, pl);
        // a crash in the middle of the finale would leave a hole in the Span: put it back
        if (backup.exists() && w != null) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(backup);
            for (String s : y.getStringList("cells")) {
                String[] p = s.split("\\|");
                String[] q = p[0].split(",");
                try { w.getBlockAt(Integer.parseInt(q[0]), Integer.parseInt(q[1]), Integer.parseInt(q[2])).setBlockData(Bukkit.createBlockData(p[1]), false); } catch (Exception ignored) { }
            }
            backup.delete();
            pl.getLogger().info("Restored the Span from bridge-backup.yml");
        }
        // players should never keep full knockback resistance after a crash
        for (Player p : Bukkit.getOnlinePlayers()) resetKb(p);
    }
    void disable() {
        if (active) { removeBoss(); }
        restoreBridge();
        for (UUID id : new ArrayList<>(all)) { Player p = Bukkit.getPlayer(id); if (p != null) { resetKb(p); if (bar != null) p.hideBossBar(bar); } }
        in.clear(); all.clear(); active = false;
    }

    // ---------- helpers ----------
    static Component txt(String s) { return LegacyComponentSerializer.legacySection().deserialize(s); }
    Location onSpan(double z) { return new Location(w, cx, bridgeY, z); }
    Location landing() { return new Location(w, cx, bridgeY, landZ, 180f, 0f); }
    Player player(UUID id) { return Bukkit.getPlayer(id); }
    List<Player> players() { List<Player> l = new ArrayList<>(); for (UUID id : in) { Player p = player(id); if (p != null && p.isOnline()) l.add(p); } return l; }
    Player nearest() {
        Player best = null; double bd = 1e9;
        for (Player p : players()) { double d = p.getLocation().distanceSquared(boss.getLocation()); if (d < bd) { bd = d; best = p; } }
        return best;
    }
    void resetKb(Player p) {
        AttributeInstance a = p.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (a != null && a.getBaseValue() >= 1.0) a.setBaseValue(0.0);
    }
    void titleAll(String big, String small) {
        for (Player p : players()) p.showTitle(Title.title(txt(big), txt(small), Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofSeconds(3), java.time.Duration.ofMillis(500))));
    }
    void msgAll(String s) { for (Player p : players()) p.sendMessage(BPRE + s); }
    void soundAll(Sound s, float vol, float pitch) { for (Player p : players()) p.playSound(p.getLocation(), s, vol, pitch); }
    boolean inArena(Location l) { return l.getX() >= xMin && l.getX() <= xMax && l.getZ() >= zMin && l.getZ() <= zMax && l.getY() >= yLow - 30 && l.getY() <= bridgeY + 40; }
    boolean unlocked(Player p) { return pl.done(p.getUniqueId()) >= pl.missionStage; }
    private final java.util.Set<UUID> fallen = new java.util.HashSet<>();   // died or fell in this fight
    boolean hasShard(UUID id) { return pl.rec.getBoolean("players." + id + ".shard", false); }
    double ratio() { return boss == null ? 0 : boss.getHealth() / maxHp; }

    // ---------- joining ----------
    void tryStart(Player p) {
        if (!unlocked(p)) { p.sendMessage(BPRE + "\u00a7cThe bridge is not yours yet. \u00a7fBeat stage " + pl.missionStage + " of the Trials of Dunmarrow first."); return; }
        GameMode g = p.getGameMode();
        if (g != GameMode.SURVIVAL && g != GameMode.ADVENTURE) { p.sendMessage(BPRE + "\u00a7cSurvival mode only."); return; }
        if (p.isFlying() || p.isGliding() || p.isInsideVehicle()) { p.sendMessage(BPRE + "\u00a7cNo flying, gliding or riding on the bridge."); return; }
        if (!p.getWorld().getName().equals(world) || !inArena(p.getLocation())) { p.sendMessage(BPRE + "\u00a7cStand at King's Landing to face it."); return; }
        if (in.contains(p.getUniqueId())) { p.sendMessage(BPRE + "You are already in the fight."); return; }
        if (active && phase >= 4) { p.sendMessage(BPRE + "\u00a77The beast is falling. Wait a moment."); return; }
        pl.runs.remove(p.getUniqueId());
        if (!active) begin();
        join(p);
    }
    void join(Player p) {
        in.add(p.getUniqueId()); all.add(p.getUniqueId());
        AttributeInstance a = p.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (a != null) a.setBaseValue(1.0);
        p.setHealth(Math.min(p.getMaxHealth(), p.getMaxHealth())); p.setFoodLevel(20); p.setSaturation(10f); p.setFireTicks(0);
        pl.tp(p, landing());
        supply(p);
        p.showBossBar(bar);
        p.sendMessage(BPRE + "You stand at King's Landing. \u00a77Falling or dying only sends you back here and your gear is safe. Jump the flame waves, block the fireballs with a shield.");
        if (boss != null && boss.isValid() && in.size() > 1) {
            double add = baseHealth * perPlayer;
            AttributeInstance mh = boss.getAttribute(Attribute.MAX_HEALTH);
            maxHp += add; mh.setBaseValue(maxHp); boss.setHealth(Math.min(maxHp, boss.getHealth() + add));
        }
    }
    void supply(Player p) {
        int pots = 0, arrows = 0; boolean bow = false;
        for (ItemStack it : p.getInventory().getContents()) {
            if (it == null) continue;
            if (it.getType() == Material.SPLASH_POTION && it.getItemMeta() instanceof PotionMeta pm && pm.getBasePotionType() == PotionType.HEALING) pots += it.getAmount();
            if (it.getType() == Material.ARROW) arrows += it.getAmount();
            if (it.getType() == Material.BOW || it.getType() == Material.CROSSBOW) bow = true;
        }
        if (pots < 3) {
            ItemStack s = new ItemStack(Material.SPLASH_POTION, 3 - pots);
            PotionMeta pm = (PotionMeta) s.getItemMeta(); pm.setBasePotionType(PotionType.HEALING); pm.displayName(txt("\u00a7cDunmar's Bane Supply: Healing")); s.setItemMeta(pm);
            p.getInventory().addItem(s).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
        }
        if (bow && arrows < 32) p.getInventory().addItem(new ItemStack(Material.ARROW, 32 - arrows)).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
    }
    void leave(Player p, boolean tpBack, String msg) {
        in.remove(p.getUniqueId());
        resetKb(p);
        if (bar != null) p.hideBossBar(bar);
        p.setFireTicks(0);
        if (tpBack) { p.setFallDistance(0f); pl.tp(p, landing()); }
        if (msg != null) p.sendMessage(BPRE + msg);
    }
    void defeat(Player p, String why) {
        fallen.add(p.getUniqueId());
        p.setHealth(p.getMaxHealth()); p.setFoodLevel(20); p.setFireTicks(0); p.setFallDistance(0f);
        for (org.bukkit.potion.PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) if (e.getType() == PotionEffectType.WITHER) p.removePotionEffect(e.getType());
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_DEATH, 0.7f, 0.9f);
        leave(p, true, "\u00a7c" + why + " \u00a7fBack at the Landing, your gear is safe. Click the sign to face it again.");
        supply(p);
        if (in.isEmpty() && active) reset("The beast sinks back into the dark. Click the sign to try again.");
    }

    // ---------- begin and end ----------
    void begin() {
        w = Bukkit.getWorld(world);
        active = true; phase = 1; age = 0; stunUntil = 0; busyUntil = 0; nextAttack = 100; startMs = System.currentTimeMillis();
        in.clear(); all.clear(); fallen.clear();
        pl.getLogger().info("[Bane] fight started");
        maxHp = baseHealth;
        bar = BossBar.bossBar(txt("\u00a74\u00a7lDunmar's Bane"), 1f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        Location sp = onSpan(brinkZ); sp.setYaw(0f);
        boss = w.spawn(sp, WitherSkeleton.class, b -> {
            b.setPersistent(false); b.setRemoveWhenFarAway(false); b.setCanPickupItems(false);
            b.customName(txt("\u00a74\u00a7lDunmar's Bane")); b.setCustomNameVisible(false);
            b.addScoreboardTag(TAG);
            set(b, Attribute.SCALE, 3.0); set(b, Attribute.MAX_HEALTH, maxHp); set(b, Attribute.ATTACK_DAMAGE, 9.0);
            set(b, Attribute.MOVEMENT_SPEED, 0.27); set(b, Attribute.FOLLOW_RANGE, 120.0); set(b, Attribute.KNOCKBACK_RESISTANCE, 1.0);
            b.setHealth(maxHp);
            if (skinOn) { b.setInvisible(true); b.setVisualFire(false); b.getEquipment().setItemInMainHand(new ItemStack(Material.AIR)); }
            else { b.getEquipment().setItemInMainHand(new ItemStack(Material.NETHERITE_AXE)); b.getEquipment().setItemInMainHandDropChance(0f); b.setVisualFire(true); }
            b.setFireTicks(0);
        });
        if (skinOn) {
            skin = new Skin(); skin.build(boss);
            if (skinTask != null) skinTask.cancel();
            skinTask = Bukkit.getScheduler().runTaskTimer(pl, () -> { if (skin != null) skin.update(); }, 1L, 2L);
        }
        w.playSound(sp, Sound.ENTITY_ENDER_DRAGON_GROWL, 6f, 0.5f);
        w.playSound(sp, Sound.ENTITY_GENERIC_EXPLODE, 6f, 0.6f);
        w.spawnParticle(Particle.LAVA, sp.clone().add(0, 2, 0), 120, 1.5, 2, 1.5, 0.1);
        w.spawnParticle(Particle.FLAME, sp.clone().add(0, 2, 0), 200, 1.5, 3, 1.5, 0.08);
        lastPos = sp.clone(); lastPosAge = 0;
        if (task != null) task.cancel();
        task = Bukkit.getScheduler().runTaskTimer(pl, this::tick, 20L, 2L);
        Bukkit.getScheduler().runTaskLater(pl, () -> { if (active && phase == 1) titleAll("\u00a74\u00a7lDUNMAR'S BANE", "\u00a77Hold the bridge"); }, 25L);
    }
    static void set(LivingEntity e, Attribute a, double v) { AttributeInstance i = e.getAttribute(a); if (i != null) i.setBaseValue(v); }

    void removeBoss() {
        if (skinTask != null) { skinTask.cancel(); skinTask = null; }
        if (skin != null) { skin.remove(); skin = null; }
        if (w != null) for (BlockDisplay bd : w.getEntitiesByClass(BlockDisplay.class)) if (bd.getScoreboardTags().contains(TAG)) bd.remove();
        if (boss != null && boss.isValid()) boss.remove();
        boss = null;
        if (w != null) for (org.bukkit.entity.Entity en : w.getEntitiesByClass(WitherSkeleton.class)) if (en.getScoreboardTags().contains(TAG)) en.remove();
    }
    void reset(String msg) {
        if (active) pl.getLogger().info("[Bane] fight ended without a kill: phase " + phase + ", " + ((System.currentTimeMillis() - startMs) / 1000) + " s in, players " + all.size() + ", reason: " + msg);
        for (Player p : players()) { leave(p, true, msg); }
        for (UUID id : new ArrayList<>(all)) { Player p = player(id); if (p != null) { resetKb(p); if (bar != null) p.hideBossBar(bar); } }
        removeBoss(); restoreBridge();
        in.clear(); all.clear(); active = false; phase = 0;
        if (task != null) { task.cancel(); task = null; }
    }

    // ---------- main tick (every 2 ticks) ----------
    void tick() {
        if (!active) return;
        age += 2;
        if (phase >= 4) return;                          // the finale runs on its own scheduler
        if (boss == null || !boss.isValid() || boss.isDead()) { reset("The beast is gone."); return; }
        if (age > timeLimit) { reset("The beast withdraws into the deep. The hour has passed."); return; }
        for (Player p : players()) {
            Location l = p.getLocation();
            if (!p.getWorld().getName().equals(world) || !inArena(l)) { leave(p, false, "You left the fight."); continue; }
            if (l.getY() < yLow || l.getBlock().getType() == Material.LAVA) { defeat(p, "You fell into the chasm."); continue; }
            if (p.getFireTicks() > 40) p.setFireTicks(40);
        }
        for (UUID id : new ArrayList<>(in)) { Player p = player(id); if (p == null || !p.isOnline()) in.remove(id); }
        if (in.isEmpty()) { reset("The beast sinks back into the dark."); return; }
        // boss bar and clamps
        bar.progress((float) Math.max(0, Math.min(1, ratio())));
        Location bl = boss.getLocation();
        if (bl.getY() < bridgeY - 2 || bl.getZ() < brinkZ - 12 || (bl.getZ() > cz(3552) && bl.getZ() < cz(3642) && Math.abs(bl.getX() - cx) > 2.2)) {
            Location f = onSpan(Math.max(brinkZ - 4, Math.min(landZ - 2, bl.getZ()))); f.setYaw(bl.getYaw()); boss.teleport(f);
        }
        // phases
        double r = ratio();
        if (phase == 1 && r <= 0.70) { phase = 2; pl.getLogger().info("[Bane] phase 2 at " + ((System.currentTimeMillis() - startMs) / 1000) + " s"); bar.color(BossBar.Color.PURPLE); titleAll("\u00a76The deep stirs", "\u00a77Flame rolls along the bridge"); soundAll(Sound.ENTITY_ENDER_DRAGON_GROWL, 2f, 0.6f); boss.setVisualFire(true); }
        if (phase == 2 && r <= 0.40) { stun(); return; }
        if (phase == 3 && r <= 0.15) { finale(); return; }
        boolean stunned = age < stunUntil;
        if (phase == 3 && !stunned && !boss.hasAI()) { boss.setAI(true); if (skin != null) skin.glow(false); boss.setGlowing(false); set(boss, Attribute.MOVEMENT_SPEED, 0.34); set(boss, Attribute.ATTACK_DAMAGE, 11.0); bar.color(BossBar.Color.RED); }
        if (stunned) return;
        // targeting and the stuck fallback
        if (age % 10 == 0) { Player t = nearest(); if (t != null) boss.setTarget(t); }
        if (age - lastPosAge >= 60) {
            Player t = nearest();
            if (t != null && lastPos != null && lastPos.getWorld() == boss.getWorld() && lastPos.distance(boss.getLocation()) < 0.6 && t.getLocation().distance(boss.getLocation()) > 7) {
                double dz = Math.signum(t.getLocation().getZ() - bl.getZ());
                Location f = onSpan(Math.max(brinkZ - 4, Math.min(landZ - 2, bl.getZ() + dz * 3))); f.setYaw(dz > 0 ? 0f : 180f); boss.teleport(f);
            }
            lastPos = boss.getLocation(); lastPosAge = age;
        }
        // attacks
        if (age >= nextAttack && age >= busyUntil) attack();
    }
    static double cz(double z) { return z; }

    // ---------- attacks ----------
    void attack() {
        Player t = nearest(); if (t == null) return;
        double d = t.getLocation().distance(boss.getLocation());
        List<Integer> opts = new ArrayList<>();      // 0 breath, 1 volley, 2 stomp, 3 wave
        if (d < 12) opts.add(0); if (d > 6) { opts.add(1); }
        if (phase >= 2) { opts.add(3); if (d < 8) opts.add(2); }
        if (phase >= 3) { opts.add(3); opts.add(1); }
        if (opts.isEmpty()) opts.add(1);
        int pick = opts.get(rnd.nextInt(opts.size()));
        int gap = phase == 1 ? 130 : phase == 2 ? 100 : 70;
        switch (pick) {
            case 0 -> breath();
            case 1 -> volley();
            case 2 -> stomp();
            default -> wave();
        }
        nextAttack = age + gap + busyFor(pick);
    }
    int busyFor(int pick) { return pick == 0 ? 45 : pick == 1 ? 30 : pick == 2 ? 30 : 60; }

    void breath() {
        busyUntil = age + 45;
        w.playSound(boss.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 4f, 0.5f);
        new BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                if (!active || boss == null || !boss.isValid() || phase >= 4 || n >= 8) { cancel(); return; }
                n++;
                Player t = nearest(); if (t == null) { cancel(); return; }
                Location o = boss.getLocation().add(0, 3.2, 0);
                Vector dir = t.getLocation().toVector().subtract(o.toVector()); dir.setY(0);
                if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 1);
                dir.normalize();
                for (double dd = 2; dd <= 11; dd += 0.7) {
                    Location pt = o.clone().add(dir.clone().multiply(dd)); pt.setY(o.getY() - dd * 0.12);
                    w.spawnParticle(Particle.FLAME, pt, 4, 0.1 + dd * 0.07, 0.1 + dd * 0.05, 0.1 + dd * 0.07, 0.01);
                    if (dd > 6) w.spawnParticle(Particle.LAVA, pt, 1, 0.3, 0.2, 0.3, 0);
                }
                for (Player p : players()) {
                    Vector v = p.getLocation().toVector().subtract(o.toVector()); double dist = Math.hypot(v.getX(), v.getZ());
                    if (dist < 2 || dist > 11.5) continue; v.setY(0);
                    if (v.normalize().dot(dir) < 0.88) continue;
                    p.damage(2.5, boss); p.setFireTicks(20);
                }
            }
        }.runTaskTimer(pl, 0L, 5L);
    }

    void volley() {
        busyUntil = age + 30;
        int count = phase == 1 ? 3 : phase == 2 ? 4 : 5;
        w.playSound(boss.getLocation(), Sound.ENTITY_GHAST_WARN, 4f, 0.6f);
        new BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                if (!active || boss == null || !boss.isValid() || phase >= 4 || n >= count) { cancel(); return; }
                n++;
                Player t = nearest(); if (t == null) { cancel(); return; }
                Location o = boss.getLocation().add(0, 3.4, 0);
                Vector dir = t.getEyeLocation().toVector().subtract(o.toVector()).normalize();
                double ang = Math.toRadians((rnd.nextDouble() - 0.5) * 16);
                double cs = Math.cos(ang), sn = Math.sin(ang);
                Vector d2 = new Vector(dir.getX() * cs - dir.getZ() * sn, dir.getY() + (rnd.nextDouble() - 0.5) * 0.04, dir.getX() * sn + dir.getZ() * cs).normalize();
                o.add(d2.clone().multiply(2.5));
                w.spawn(o, SmallFireball.class, f -> { f.setShooter(boss); f.setIsIncendiary(false); f.setYield(0f); f.setDirection(d2); f.setVelocity(d2.clone().multiply(1.1)); });
                w.playSound(o, Sound.ENTITY_BLAZE_SHOOT, 3f, 0.7f);
            }
        }.runTaskTimer(pl, 10L, 6L);
    }

    void stomp() {
        busyUntil = age + 34;
        final Location c = boss.getLocation();
        w.playSound(c, Sound.ENTITY_RAVAGER_ROAR, 4f, 0.5f);
        new BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                if (!active || boss == null || !boss.isValid() || phase >= 4) { cancel(); return; }
                n++;
                Location b = boss.getLocation();
                if (n <= 6) {
                    for (int a = 0; a < 36; a++) { double t = a * Math.PI / 18; w.spawnParticle(Particle.FLAME, b.getX() + Math.cos(t) * 6, b.getY() + 0.15, b.getZ() + Math.sin(t) * 6, 1, 0, 0, 0, 0); }
                    w.spawnParticle(Particle.LAVA, b.clone().add(0, 0.2, 0), 3, 3, 0, 3, 0);
                } else {
                    w.playSound(b, Sound.ENTITY_GENERIC_EXPLODE, 4f, 0.7f);
                    w.spawnParticle(Particle.EXPLOSION, b.clone().add(0, 0.5, 0), 6, 3, 0.2, 3, 0);
                    w.spawnParticle(Particle.FLAME, b.clone().add(0, 0.3, 0), 120, 3, 0.2, 3, 0.15);
                    for (Player p : players()) {
                        Location l = p.getLocation();
                        if (Math.hypot(l.getX() - b.getX(), l.getZ() - b.getZ()) <= 6.5 && l.getY() - b.getY() < 0.9) p.damage(6.0, boss);
                    }
                    cancel();
                }
            }
        }.runTaskTimer(pl, 0L, 4L);
    }

    void wave() {
        busyUntil = age + 70;
        final double dirZ = (nearest() != null && nearest().getLocation().getZ() < boss.getLocation().getZ()) ? -1 : 1;
        final double startZ = boss.getLocation().getZ() + dirZ * 2.5;
        final double endZ = dirZ > 0 ? landZ + 8 : brinkZ - 8;
        w.playSound(boss.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 4f, 0.4f);
        msgAll("\u00a76Flame rolls down the bridge, jump!");
        new BukkitRunnable() {
            int n = 0; double z = startZ; final Set<UUID> hit = new HashSet<>();
            @Override public void run() {
                if (!active || boss == null || !boss.isValid() || phase >= 4) { cancel(); return; }
                n++;
                if (n <= 14) {                           // warning: embers along the whole path
                    for (double zz = startZ; dirZ > 0 ? zz < endZ : zz > endZ; zz += dirZ * 3) for (double x = -1.2; x <= 1.2; x += 1.2) w.spawnParticle(Particle.SMOKE, cx + x, bridgeY + 0.2, zz, 1, 0.1, 0.05, 0.1, 0);
                    if (n % 4 == 1) w.playSound(boss.getLocation(), Sound.BLOCK_FIRE_AMBIENT, 4f, 0.5f);
                    return;
                }
                z += dirZ * 1.9;
                if (dirZ > 0 ? z > endZ : z < endZ) { cancel(); return; }
                for (double x = -2.2; x <= 2.2; x += 0.55) {
                    w.spawnParticle(Particle.FLAME, cx + x, bridgeY + 0.3, z, 2, 0.05, 0.1, 0.4, 0.01);
                    w.spawnParticle(Particle.FLAME, cx + x, bridgeY + 0.75, z, 1, 0.05, 0.1, 0.3, 0.01);
                }
                w.spawnParticle(Particle.LAVA, cx, bridgeY + 0.5, z, 2, 1.2, 0.2, 0.3, 0);
                if (n % 3 == 0) w.playSound(new Location(w, cx, bridgeY, z), Sound.ENTITY_BLAZE_BURN, 2f, 0.6f);
                for (Player p : players()) {
                    Location l = p.getLocation();
                    if (hit.contains(p.getUniqueId()) || Math.abs(l.getZ() - z) > 1.5 || Math.abs(l.getX() - cx) > 3.5) continue;
                    if (l.getY() < bridgeY + 0.95) { hit.add(p.getUniqueId()); p.damage(5.0, boss); p.setFireTicks(20); }
                }
            }
        }.runTaskTimer(pl, 0L, 2L);
    }

    // ---------- the "You shall not pass" moment ----------
    void stun() {
        pl.getLogger().info("[Bane] phase 3 (stun) at " + ((System.currentTimeMillis() - startMs) / 1000) + " s"); phase = 3; stunUntil = age + 170; bar.color(BossBar.Color.WHITE);
        boss.setAI(false); if (skin != null) skin.glow(true); else boss.setGlowing(true); boss.setTarget(null);
        Location from = boss.getLocation();
        Location back = onSpan(Math.max(brinkZ - 2, from.getZ() - 8)); back.setYaw(0f);
        boss.teleport(back);
        titleAll("\u00a76\u00a7lTHE BANE REELS", "\u00a7eIt reels back. Strike now!");
        soundAll(Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 2f, 1f);
        soundAll(Sound.BLOCK_BEACON_ACTIVATE, 2f, 1.3f);
        for (Player p : players()) {
            Location l = p.getLocation().add(0, 1, 0);
            w.spawnParticle(Particle.END_ROD, l, 80, 1.5, 1.2, 1.5, 0.15);
            p.addPotionEffect(new org.bukkit.potion.PotionEffect(PotionEffectType.RESISTANCE, 160, 0, false, false, true));
        }
        w.spawnParticle(Particle.END_ROD, back.clone().add(0, 3, 0), 200, 3, 3, 3, 0.2);
        msgAll("\u00a7eThe beast is stunned for a moment, it takes double damage!");
    }

    // ---------- the fall ----------
    void finale() {
        phase = 4;
        boss.setAI(false); boss.setInvulnerable(true); boss.setGlowing(false); if (skin != null) skin.glow(false); boss.setTarget(null);
        bar.name(txt("\u00a74\u00a7lDunmar's Bane falls...")); bar.color(BossBar.Color.YELLOW); bar.progress(0.15f);
        final double fz = Math.min(boss.getLocation().getZ(), landZ - 22);
        Location at = onSpan(fz); at.setYaw(0f); boss.teleport(at);
        for (Player p : players()) { p.setFallDistance(0f); pl.tp(p, landing()); p.addPotionEffect(new org.bukkit.potion.PotionEffect(PotionEffectType.RESISTANCE, 400, 4, false, false, false)); p.setFireTicks(0); }
        titleAll("\u00a76The bridge breaks", "\u00a77A golden light carries you to the Landing");
        soundAll(Sound.ENTITY_ENDER_DRAGON_GROWL, 3f, 0.4f);
        new BukkitRunnable() {
            int n = 0; boolean cracked = false;
            @Override public void run() {
                n++;
                if (boss == null || !boss.isValid()) { cancel(); finish(); return; }
                Location b = boss.getLocation();
                if (n < 40) {
                    if (n % 4 == 0) { w.playSound(b, Sound.BLOCK_STONE_BREAK, 4f, 0.5f); w.spawnParticle(Particle.LARGE_SMOKE, b.clone().add(0, 0.3, 0), 20, 2.5, 0.2, 2.5, 0.02); w.spawnParticle(Particle.FLAME, b.clone().add(0, 3, 0), 30, 1.5, 2, 1.5, 0.05); }
                    return;
                }
                if (!cracked) { cracked = true; breakBridge(fz); w.playSound(b, Sound.ENTITY_GENERIC_EXPLODE, 6f, 0.5f); soundAll(Sound.ENTITY_WITHER_BREAK_BLOCK, 3f, 0.6f); }
                b.setY(b.getY() - 0.9); boss.teleport(b);
                w.spawnParticle(Particle.FLAME, b.clone().add(0, 3, 0), 30, 1.2, 2.5, 1.2, 0.06);
                w.spawnParticle(Particle.LAVA, b.clone().add(0, 2, 0), 4, 1, 1.5, 1, 0);
                if (n % 6 == 0) w.playSound(b, Sound.ENTITY_BLAZE_DEATH, 4f, 0.4f);
                if (b.getY() < 48) { w.playSound(b, Sound.ENTITY_GENERIC_EXPLODE, 8f, 0.4f); w.spawnParticle(Particle.EXPLOSION, b, 8, 2, 1, 2, 0); boss.remove(); boss = null; cancel(); finish(); }
            }
        }.runTaskTimer(pl, 0L, 1L);
    }

    void breakBridge(double fz) {
        bridgeSave.clear();
        List<String> cells = new ArrayList<>();
        for (int x = (int) Math.floor(cx) - 3; x <= (int) Math.floor(cx) + 3; x++) for (int y = (int) bridgeY - 6; y <= (int) bridgeY + 3; y++) for (int z = (int) Math.floor(fz) - 3; z <= (int) Math.floor(fz) + 3; z++) {
            Block b = w.getBlockAt(x, y, z);
            if (b.getType() == Material.AIR || b.getType() == Material.LAVA) continue;
            bridgeSave.put(DunmarrowTrials.key(x, y, z), b.getBlockData());
            cells.add(x + "," + y + "," + z + "|" + b.getBlockData().getAsString());
        }
        YamlConfiguration y = new YamlConfiguration(); y.set("cells", cells);
        try { y.save(backup); } catch (Exception e) { pl.getLogger().warning("Could not write the bridge backup: " + e); }
        for (String s : cells) { String[] q = s.split("\\|")[0].split(","); w.getBlockAt(Integer.parseInt(q[0]), Integer.parseInt(q[1]), Integer.parseInt(q[2])).setType(Material.AIR, false); }
        w.spawnParticle(Particle.EXPLOSION, cx, bridgeY, fz, 10, 2.5, 0.5, 3, 0);
    }
    void restoreBridge() {
        if (bridgeSave.isEmpty() && !backup.exists()) return;
        if (w == null) w = Bukkit.getWorld(world);
        if (w == null) return;
        if (!bridgeSave.isEmpty()) {
            for (Map.Entry<Long, BlockData> en : bridgeSave.entrySet()) {
                long k = en.getKey(); int x = (int) (k >> 38), z = (int) (k << 26 >> 38), y = (int) (k & 0xFFF);
                w.getBlockAt(x, y, z).setBlockData(en.getValue(), false);
            }
            bridgeSave.clear();
            w.playSound(onSpan(landZ - 22), Sound.BLOCK_STONE_PLACE, 3f, 0.6f);
        } else if (backup.exists()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(backup);
            for (String s : y.getStringList("cells")) {
                String[] p = s.split("\\|"); String[] q = p[0].split(",");
                try { w.getBlockAt(Integer.parseInt(q[0]), Integer.parseInt(q[1]), Integer.parseInt(q[2])).setBlockData(Bukkit.createBlockData(p[1]), false); } catch (Exception ignored) { }
            }
        }
        backup.delete();
    }

    void finish() {
        long ms = System.currentTimeMillis() - startMs;
        List<Player> winners = players();
        String names = "";
        pl.getLogger().info("[Bane] killed in " + DunmarrowTrials.fmt(ms) + " by " + winners.stream().map(Player::getName).toList() + ", fell during the fight: " + fallen.size());
        for (Player p : winners) {
            String base = "players." + p.getUniqueId();
            pl.rec.set(base + ".name", p.getName());
            long old = pl.rec.getLong(base + ".balrog", 0L);
            boolean pb = old <= 0 || ms < old;
            if (pb) pl.rec.set(base + ".balrog", ms);
            pl.rec.set(base + ".balrogkills", pl.rec.getInt(base + ".balrogkills", 0) + 1);
            if (!fallen.contains(p.getUniqueId())) pl.rec.set(base + ".unburnt", true);
            boolean firstShard = !hasShard(p.getUniqueId());
            if (firstShard) {
                pl.rec.set(base + ".shard", true);
                for (String c : pl.getConfig().getStringList("rewards.balrog")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
            }
            p.showTitle(Title.title(txt("\u00a76\u00a7lVICTORY"), txt(firstShard ? "\u00a7bThe Bane has fallen. The Shard is yours." : "\u00a77The Bane has fallen  " + "\u00a7e" + DunmarrowTrials.fmt(ms)), Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofSeconds(6), java.time.Duration.ofSeconds(1))));
            p.sendMessage(BPRE + "The beast falls into the deep. Time \u00a7e" + DunmarrowTrials.fmt(ms) + (pb && old > 0 ? " \u00a7anew best" : "") + (firstShard ? "\u00a7f. You hold the \u00a7bDunmarrow Shard\u00a7f." : ""));
            names += (names.isEmpty() ? "" : ", ") + p.getName();
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        }
        if (!names.isEmpty()) Bukkit.broadcastMessage(BPRE + "\u00a76" + names + "\u00a7f felled \u00a74Dunmar's Bane\u00a7f on the Narrow Span in \u00a7e" + DunmarrowTrials.fmt(ms) + "\u00a7f.");
        pl.saveRec(); pl.tickBoards();
        for (int i = 0; i < 6; i++) {
            final int k = i;
            Bukkit.getScheduler().runTaskLater(pl, () -> {
                Location l = landing().add((k % 3 - 1) * 4, 2, -2 + (k / 3) * 3);
                Firework fw = (Firework) w.spawnEntity(l, EntityType.FIREWORK_ROCKET);
                FireworkMeta m = fw.getFireworkMeta();
                m.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE).withColor(Color.ORANGE, Color.RED).withFade(Color.YELLOW).flicker(true).build());
                m.setPower(1); fw.setFireworkMeta(m);
            }, 10L + i * 8L);
        }
        // the bridge comes back after a few seconds and everyone is released
        Bukkit.getScheduler().runTaskLater(pl, () -> {
            for (Player p : players()) { p.removePotionEffect(PotionEffectType.RESISTANCE); }
            reset(null);
        }, 200L);
    }

    // ---------- events ----------
    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        if (!active) return;
        if (e.getEntity() instanceof Player p && in.contains(p.getUniqueId())) {
            if (phase >= 4) { e.setCancelled(true); return; }
            switch (e.getCause()) {
                case LAVA -> { e.setCancelled(true); defeat(p, "You fell into the chasm."); return; }
                case FALL -> { e.setCancelled(true); return; }
                default -> { }
            }
            if (p.getHealth() - e.getFinalDamage() <= 0.5) { e.setCancelled(true); defeat(p, "The beast bested you."); }
            return;
        }
        if (boss != null && e.getEntity().equals(boss)) {
            if (phase >= 4) { e.setCancelled(true); return; }
            switch (e.getCause()) { case LAVA, FIRE, FIRE_TICK, HOT_FLOOR, DROWNING, FALL, SUFFOCATION -> { e.setCancelled(true); return; } default -> { } }
            if (age < stunUntil) e.setDamage(e.getDamage() * 2.0);
            double floor = (phase <= 2 ? 0.385 : 0.145) * maxHp;
            double h = boss.getHealth();
            if (h - e.getFinalDamage() < floor) e.setDamage(Math.max(0.0001, h - floor));
        }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!active || !(e.getEntity() instanceof Player p) || !in.contains(p.getUniqueId())) return;
        Bukkit.getScheduler().runTaskLater(pl, () -> p.removePotionEffect(PotionEffectType.WITHER), 1L);
    }
    @EventHandler public void onDeath(EntityDeathEvent e) {
        if (e.getEntity().getScoreboardTags().contains(TAG)) { e.getDrops().clear(); e.setDroppedExp(0); }
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer(); resetKb(p);
        if (in.remove(p.getUniqueId()) && active && in.isEmpty()) reset(null);
    }
    @EventHandler public void onJoin(PlayerJoinEvent e) { resetKb(e.getPlayer()); }
    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || !(e.getClickedBlock().getState() instanceof Sign s)) return;
        for (int i = 0; i < 4; i++) {
            String line = LegacyComponentSerializer.legacySection().serialize(s.getSide(Side.FRONT).line(i)).replaceAll("\u00a7.", "");
            if (line.toLowerCase().contains("balrog") || line.toLowerCase().contains("durin") || line.toLowerCase().contains("dunmar's bane")) { e.setCancelled(true); tryStart(e.getPlayer()); return; }
        }
    }


    // ---------- the look: block displays that follow the (invisible) giant wither skeleton ----------
    class Skin {
        static final float K = 0.7f;                      // the figure is drawn at 70% so it fits the skeleton's hitbox (scale 3)
        class Part { BlockDisplay d; float w, h, dp, cx, cy, cz, px, py, pz; int kind, idx; boolean glow; }
        static final int ST = 0, WING_L = 1, WING_R = 2, LEG_L = 3, LEG_R = 4, ARM_L = 5, ARM_R = 6, WHIP = 7;
        final List<Part> parts = new ArrayList<>();
        Location last; float lastYaw = 999f, walkPh = 0, walkAmp = 0; boolean glowing; int calls = 0;
        final Random r2 = new Random();

        Part add(Material m, float wd, float h, float dp, float x, float y, float z, int kind, float px, float py, float pz, boolean glow) {
            Part p = new Part(); p.w = wd; p.h = h; p.dp = dp; p.cx = x; p.cy = y; p.cz = z; p.kind = kind; p.px = px; p.py = py; p.pz = pz; p.glow = glow;
            p.d = Balrog.this.w.spawn(boss.getLocation(), BlockDisplay.class, d -> {
                d.setBlock(Bukkit.createBlockData(m)); d.setPersistent(false); d.addScoreboardTag(TAG);
                d.setBrightness(glow ? new Display.Brightness(15, 15) : new Display.Brightness(5, 9));
                d.setViewRange(3f); d.setShadowRadius(0f); d.setInterpolationDuration(3); d.setTeleportDuration(3);
            });
            parts.add(p); return p;
        }
        Part box(Material m, float wd, float h, float dp, float x, float y, float z) { return add(m, wd, h, dp, x, y, z, ST, 0, 0, 0, false); }
        Part hot(Material m, float wd, float h, float dp, float x, float y, float z) { return add(m, wd, h, dp, x, y, z, ST, 0, 0, 0, true); }

        void build(WitherSkeleton b) {
            Material BS = Material.BLACKSTONE, BP = Material.POLISHED_BLACKSTONE, OB = Material.OBSIDIAN, MG = Material.MAGMA_BLOCK, GS = Material.GLOWSTONE;
            for (int s = -1; s <= 1; s += 2) {
                int k = s < 0 ? LEG_L : LEG_R; float hx = s * 1.1f, hy = 4.8f;
                add(BS, 1.5f, 3.2f, 1.5f, hx, 1.6f, 0, k, hx, hy, 0, false); add(OB, 1.7f, .7f, 2.2f, hx, .35f, .3f, k, hx, hy, 0, false); add(BP, 1.3f, 2.2f, 1.3f, s * 1.2f, 3.8f, -.1f, k, hx, hy, 0, false);
            }
            box(OB, 3.6f, 1.2f, 2f, 0, 5.2f, 0); box(BS, 4.2f, 3.4f, 2.4f, 0, 7.2f, 0);
            for (int i = 0; i < 9; i++) hot(MG, .3f, .9f, .2f, (i % 3 - 1) * 1.1f, 6.2f + (i / 3) * 1.1f, 1.25f);
            box(BP, 5.6f, 1.2f, 2.8f, 0, 9.2f, 0);
            for (int s = -1; s <= 1; s += 2) { box(BS, 1.4f, 1.6f, 1.4f, s * 3.2f, 9.4f, 0); box(OB, .5f, 1.4f, .5f, s * 3.5f, 10.8f, 0); box(OB, .35f, .9f, .35f, s * 3.6f, 11.8f, 0); }
            box(OB, 2f, 2f, 2f, 0, 10.8f, .2f); box(BS, 1.8f, .7f, 1f, 0, 9.9f, 1.2f);
            hot(GS, .5f, .3f, .2f, -.55f, 11.1f, 1.25f); hot(GS, .5f, .3f, .2f, .55f, 11.1f, 1.25f);
            for (int s = -1; s <= 1; s += 2) { float x = s * 1.1f, y = 11.6f; for (int i = 0; i < 6; i++) { box(i % 2 == 1 ? BP : OB, .55f, .55f, .55f, x, y, .2f - i * .05f); x += s * (.45f - i * .02f); y += .55f - i * .05f; } }
            // right arm with the axe
            float ax = -3.4f, ay = 9.2f;
            add(BS, 1.2f, 3f, 1.2f, ax, 7.7f, 0, ARM_R, ax, ay, 0, false); add(BP, 1.1f, 2.6f, 1.1f, ax, 5.2f, .6f, ARM_R, ax, ay, 0, false); add(OB, .5f, .5f, .5f, ax, 3.6f, 1.2f, ARM_R, ax, ay, 0, false);
            add(OB, .35f, 6f, .35f, ax, 3.6f, 1.6f, ARM_R, ax, ay, 0, false); add(Material.DEEPSLATE_TILES, .25f, 2.4f, .25f, ax, 1.8f, 1.6f, ARM_R, ax, ay, 0, false);
            add(Material.DEEPSLATE_TILES, 2.2f, 1.6f, .4f, ax - .9f, 5.8f, 1.6f, ARM_R, ax, ay, 0, false);
            for (int i = 0; i < 3; i++) add(MG, .2f, 1.4f - i * .3f, .45f, ax - 1.9f - i * .2f, 5.8f, 1.6f, ARM_R, ax, ay, 0, true);
            // left arm (holds the whip)
            float lx = 3.4f;
            add(BS, 1.2f, 3f, 1.2f, lx, 7.7f, 0, ARM_L, lx, ay, 0, false); add(BP, 1.1f, 2.6f, 1.1f, lx, 5.2f, .7f, ARM_L, lx, ay, 0, false);
            // wings
            for (int s = -1; s <= 1; s += 2) {
                int k = s < 0 ? WING_L : WING_R; float px = s * 1.8f, py = 9.6f, pz = -1.4f;
                for (int f = 0; f < 5; f++) { float len = 4 + f * 1.3f; add(f % 2 == 1 ? Material.RED_STAINED_GLASS : Material.ORANGE_STAINED_GLASS, len, .45f, .5f, px + s * len / 2, py - f * .65f, pz - .4f * f, k, px, py, pz, true); }
                add(OB, 1f, 5f, .6f, px + s * 1.2f, py + 2f, pz, k, px, py, pz, false); add(OB, .5f, 3f, .5f, px + s * 6.5f, py + 3f, pz - .4f, k, px, py, pz, false);
            }
            for (int i = 0; i < 14; i++) add(i % 3 == 0 ? GS : MG, .5f, .5f, .5f, 0, 0, 0, WHIP, 0, 0, 0, true).idx = i;
            last = b.getLocation(); lastYaw = 999f; apply(true, 0.0);
        }

        void glow(boolean on) {
            glowing = on;
            for (Part p : parts) { p.d.setGlowing(on); if (on) p.d.setGlowColorOverride(Color.fromRGB(255, 220, 90)); }
        }
        void remove() { for (Part p : parts) if (p.d != null && p.d.isValid()) p.d.remove(); parts.clear(); }

        void update() {
            if (boss == null || !boss.isValid() || parts.isEmpty()) return;
            calls++;
            Location l = boss.getLocation();
            boolean moved = last == null || last.getWorld() != l.getWorld() || last.distanceSquared(l) > 0.0004;
            if (moved) { Location t = l.clone(); t.setYaw(0f); t.setPitch(0f); for (Part p : parts) p.d.teleport(t); }
            boolean yawChanged = Math.abs(((l.getYaw() - lastYaw + 540) % 360) - 180) > 5 || lastYaw == 999f;
            // legs swing while it walks
            if (moved && last != null && last.getWorld() == l.getWorld() && Math.hypot(last.getX() - l.getX(), last.getZ() - l.getZ()) > 0.03) { walkPh += 0.7f; walkAmp = 0.55f; } else walkAmp *= 0.75f;
            last = l.clone();
            if (calls % 2 == 0 || yawChanged) apply(yawChanged, age / 20.0);
            // flames licking off the body
            if (calls % 2 == 0) {
                double th = -Math.toRadians(l.getYaw()), cs = Math.cos(th), sn = Math.sin(th);
                double[][] pts = { {0, 8.0, 0}, {0, 5.4, 0}, {-2.2, 6.6, 0}, {2.2, 6.6, 0}, {0, 7.5, -1.2}, {-4, 7, -1.2}, {4, 7, -1.2} };
                for (double[] q : pts) { double x = q[0] * cs + q[2] * sn, z = -q[0] * sn + q[2] * cs; w.spawnParticle(Particle.FLAME, l.getX() + x, l.getY() + q[1], l.getZ() + z, 2, 0.5, 0.5, 0.5, 0.01); }
                if (r2.nextInt(3) == 0) w.spawnParticle(Particle.LAVA, l.getX(), l.getY() + 5, l.getZ(), 1, 1.0, 1.5, 1.0, 0);
            }
        }

        void apply(boolean all, double T) {
            Location l = boss.getLocation();
            float yawRad = (float) -Math.toRadians(l.getYaw());
            float flap = (float) (Math.sin(T * 1.6) * .35);
            float step = (float) Math.sin(walkPh) * walkAmp;
            for (Part p : parts) {
                if (p.kind == ST && !all) continue;
                Vector3f c = new Vector3f(p.cx, p.cy, p.cz); Quaternionf qr = new Quaternionf(); float w2 = p.w, h2 = p.h, d2 = p.dp;
                switch (p.kind) {
                    case WING_L, WING_R -> { int sg = p.kind == WING_L ? -1 : 1; qr.rotationZ(sg * (.25f + flap * .6f)); rotAbout(c, p, qr); }
                    case LEG_L -> { qr.rotationX(step); rotAbout(c, p, qr); }
                    case LEG_R -> { qr.rotationX(-step); rotAbout(c, p, qr); }
                    case ARM_R -> { qr.rotationX((float) (-.15 + Math.sin(T * 1.2) * .07) + step * .5f); rotAbout(c, p, qr); }
                    case ARM_L -> { qr.rotationX((float) (-.35 + Math.sin(T * 1.6) * .1) - step * .5f); rotAbout(c, p, qr); }
                    case WHIP -> {
                        int i = p.idx; float t = i / 14f; float sw = (float) Math.sin(T * 2.2 - i * .35);
                        c.set(3.4f + t * 9f + (float) Math.sin(i * .3 + T) * .2f, 4.6f + (float) Math.sin(t * 3.14) * 3.2f - t * 3.5f + sw * .5f * t, 1.9f + (float) Math.cos(T * 2.2 - i * .35) * 1.6f * t + t * 3f);
                        float sz = .6f * (1 - t * .4f); w2 = sz; h2 = sz; d2 = sz;
                    }
                    default -> { }
                }
                Quaternionf ry = new Quaternionf().rotationY(yawRad);
                Quaternionf L = new Quaternionf(ry).mul(qr);
                Vector3f ck = new Vector3f(c).mul(K).rotate(ry);
                Vector3f half = new Vector3f(w2 * K / 2, h2 * K / 2, d2 * K / 2).rotate(L);
                Vector3f tr = ck.sub(half);
                p.d.setInterpolationDelay(0); p.d.setInterpolationDuration(3);
                p.d.setTransformation(new Transformation(tr, L, new Vector3f(w2 * K, h2 * K, d2 * K), new Quaternionf()));
            }
            lastYaw = l.getYaw();
        }
        void rotAbout(Vector3f c, Part p, Quaternionf q) { Vector3f pv = new Vector3f(p.px, p.py, p.pz); c.sub(pv).rotate(q).add(pv); }
    }

    // ---------- /balrog ----------
    boolean command(CommandSender sender, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        boolean admin = sender.hasPermission("dunmarrowtrials.admin");
        switch (sub) {
            case "start", "" -> { if (sender instanceof Player p) tryStart(p); else sender.sendMessage("Players only."); }
            case "top" -> {
                List<Object[]> t = pl.top(-2);
                sender.sendMessage(BPRE + "\u00a76Fastest kills of Dunmar's Bane");
                if (t.isEmpty()) sender.sendMessage(" \u00a78no kills yet");
                for (int i = 0; i < Math.min(10, t.size()); i++) sender.sendMessage(" \u00a7f" + (i + 1) + ". " + pl.nameOf((String) t.get(i)[0]) + "  \u00a7e" + DunmarrowTrials.fmt((Long) t.get(i)[1]));
            }
            case "status" -> sender.sendMessage(BPRE + (active ? "Fight running: phase " + phase + ", " + in.size() + " players, boss " + (boss == null ? "none" : String.format("%.0f/%.0f", boss.getHealth(), maxHp)) : "No fight running.") + " Bridge saved cells: " + bridgeSave.size());
            case "stop", "reset" -> { if (!admin) return true; if (active) reset("The fight was stopped."); else restoreBridge(); sender.sendMessage(BPRE + "Stopped and bridge restored."); }
            case "sign" -> {
                if (!admin || a.length < 4) { sender.sendMessage("/bane sign x y z (fills an existing sign)"); return true; }
                Block b = Bukkit.getWorld(world).getBlockAt(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                if (!(b.getState() instanceof Sign s)) { sender.sendMessage(BPRE + "No sign at that block."); return true; }
                var front = s.getSide(Side.FRONT);
                front.line(0, txt("\u00a74[Dunmar's Bane]")); front.line(1, txt("\u00a70Face the")); front.line(2, txt("\u00a74beast")); front.line(3, txt("\u00a78Right-click"));
                s.update(); sender.sendMessage(BPRE + "Sign filled.");
            }
            case "give" -> { if (admin && a.length > 1) { Player t = Bukkit.getPlayerExact(a[1]); if (t != null) supply(t); } }
            default -> sender.sendMessage(BPRE + "/bane start, /bane top, /bane status");
        }
        return true;
    }
}
