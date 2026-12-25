package ashmar;

import java.io.File;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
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
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Chapter 13. One raid at a time: the Ashen Gate, three war camps, the Dread Tower, the Iron Bridge, the climb,
 * the Brink (the Wretch), the Hollow Crown, the reveal, the High King, and one of two endings.
 * Dying never loses anything: players keep their items and come back at the start of the part they were in.
 */
public class AshmarRaid extends JavaPlugin implements Listener {
    static final String PRE = "\u00a76[Ashmar] \u00a7f", TAG = "ashraid", VOICE = "\u00a75\u00a7o", WR = "\u00a77The Wretch: \u00a7f", KG = "\u00a76The High King: \u00a7f";
    static final int IDLE = 0, GATE = 1, CAMPS = 2, TOWER = 3, CLIMB = 4, BRINK = 5, HOLLOW = 6, REVEAL = 7, KING = 8, ENDING = 9, DONE = 10;
    static final String[] ACT = {"idle", "gate", "camps", "tower", "climb", "brink", "hollow", "reveal", "king", "ending", "done"};

    World w;
    int act = IDLE, age, actAge;
    long startMs;
    final Set<UUID> party = new LinkedHashSet<>();
    final Map<UUID, Integer> checkpoint = new HashMap<>();
    final Set<UUID> atDoor = new HashSet<>(), frozen = new HashSet<>();
    final Random rnd = new Random();
    BossBar bar;
    BukkitTask task;
    File dataFile; YamlConfiguration data;
    double scale = 1;
    // the last fight (the Brink to the ending): who began it, who died in it, and whether an admin jumped acts
    final java.util.Set<java.util.UUID> stood = new java.util.HashSet<>(), fell = new java.util.HashSet<>(); boolean jumped;

    // gate
    double winchN, winchS; int gateRows;
    // camps and tower
    final boolean[] campOn = new boolean[3], campDone = new boolean[3]; final LivingEntity[] captain = new LivingEntity[3];
    boolean hallOn; final List<LivingEntity> hallGuards = new ArrayList<>(); boolean throneSaid;
    final Set<Integer> voiceSaid = new HashSet<>(); int doorTimer = -1;
    // the Brink
    LivingEntity wretch; Skin wretchSkin; double wretchX; int drives, wretchNext, wretchWind = -1;
    // the Hollow Crown
    LivingEntity hollow; Skin hollowSkin; int piece; double pieceHp, pieceMax; int slamAt, exposedUntil, hollowState; long lastClang;
    static final String[] PIECES = {"shield", "greaves", "breast", "helm"}, PIECE_NAMES = {"the shield", "the greaves", "the breastplate", "the helm"};
    // the High King
    LivingEntity king; Skin kingSkin; double kingMax; int kingPhase, nextWalk, walkUntil, nextStand, standUntil, standHits, nextKneel, ringStart = -1; UUID standFree; int standTurn; Location ringAt;
    final Map<Long, BlockData> ringSave = new LinkedHashMap<>(); boolean warnedEnding;
    // the reveal and the ending
    final List<Display> props = new ArrayList<>(); Skin actor; Interaction crownClick;

    // ---------------------------------------------------------------- setup
    @Override public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "data.yml"); data = YamlConfiguration.loadConfiguration(dataFile);
        w = Bukkit.getWorld(getConfig().getString("world", "world"));
        Bukkit.getPluginManager().registerEvents(this, this);
        if (w != null) Bukkit.getScheduler().runTaskLater(this, this::cleanWorld, 40L);
        for (Player p : Bukkit.getOnlinePlayers()) unfreeze(p);
        getLogger().info("Ashmar raid ready" + (w == null ? " (world missing!)" : ""));
    }
    @Override public void onDisable() { if (act != IDLE) stop(null); }

    /** After a crash: no bars left in the gate, no hole left in the dais, no stray figures. */
    void cleanWorld() {
        for (String s : data.getStringList("ring-backup")) { String[] p = s.split("\\|"), q = p[0].split(","); try { w.getBlockAt(Integer.parseInt(q[0]), Integer.parseInt(q[1]), Integer.parseInt(q[2])).setBlockData(Bukkit.createBlockData(p[1]), false); } catch (Exception ignored) { } }
        if (data.contains("ring-backup")) { data.set("ring-backup", null); saveData(); getLogger().info("Restored the dais ring after a crash"); }
        if (data.getBoolean("gate-shut")) { gate(false, 999); data.set("gate-shut", null); saveData(); }
    }
    void saveData() { try { data.save(dataFile); } catch (Exception e) { getLogger().warning("data.yml: " + e.getMessage()); } }

    // ---------------------------------------------------------------- config helpers
    ConfigurationSection cs(String path) { return getConfig().getConfigurationSection(path); }
    Location loc(String path) { ConfigurationSection c = cs(path); return c == null ? null : new Location(w, c.getDouble("x"), c.getDouble("y"), c.getDouble("z")); }
    Location loc(Map<?, ?> m) { return new Location(w, num(m.get("x")), num(m.get("y")), num(m.get("z"))); }
    static double num(Object o) { return o instanceof Number n ? n.doubleValue() : 0; }
    double d(String k, double def) { return getConfig().getDouble("difficulty." + k, def); }
    String line(String k) { return getConfig().getString("lines." + k, k); }
    List<String> lines(String k) { return getConfig().getStringList("lines." + k); }
    Location centre() { return loc("crater.centre"); }
    double radius() { return getConfig().getDouble("crater.radius", 15); }
    double inner() { return getConfig().getDouble("crater.inner-radius", 10.4); }
    Location hallSpot() { Location l = loc("crater.hall"); l.setYaw(90f); return l; }

    // ---------------------------------------------------------------- party helpers
    List<Player> players() { List<Player> l = new ArrayList<>(); for (UUID id : party) { Player p = Bukkit.getPlayer(id); if (p != null && p.isOnline()) l.add(p); } return l; }
    List<Player> alive() { List<Player> l = players(); l.removeIf(p -> p.isDead() || p.getWorld() != w); return l; }
    boolean in(Entity e) { return e instanceof Player p && party.contains(p.getUniqueId()); }
    void tell(String s) { for (Player p : players()) p.sendMessage(s); }
    void title(String t, String s, int stay) { for (Player p : players()) p.sendTitle(t, s, 8, stay, 12); }
    void sound(Sound s, float vol, float pitch) { for (Player p : players()) p.playSound(p.getLocation(), s, vol, pitch); }
    void goal(String key, BarColor c) { if (bar == null) { bar = Bukkit.createBossBar("", c, BarStyle.SOLID); } bar.setTitle("\u00a7f" + line(key)); bar.setColor(c); bar.setProgress(1); for (Player p : players()) bar.addPlayer(p); }
    void progress(double v) { if (bar != null) bar.setProgress(Math.max(0, Math.min(1, v))); }
    Player nearest(Location l, double max) { Player b = null; double bd = max * max; for (Player p : alive()) { double q = p.getLocation().distanceSquared(l); if (q < bd) { bd = q; b = p; } } return b; }
    static double hd(Location a, Location b) { return Math.hypot(a.getX() - b.getX(), a.getZ() - b.getZ()); }
    static void set(LivingEntity e, Attribute a, double v) { AttributeInstance i = e.getAttribute(a); if (i != null) i.setBaseValue(v); }
    void freeze(Player p) { frozen.add(p.getUniqueId()); set(p, Attribute.MOVEMENT_SPEED, 0); set(p, Attribute.JUMP_STRENGTH, 0); }
    void unfreeze(Player p) { frozen.remove(p.getUniqueId()); AttributeInstance a = p.getAttribute(Attribute.MOVEMENT_SPEED); if (a != null && a.getBaseValue() < 0.05) a.setBaseValue(0.1); a = p.getAttribute(Attribute.JUMP_STRENGTH); if (a != null && a.getBaseValue() < 0.2) a.setBaseValue(0.42); }
    Set<String> storyFlags(UUID id) { File f = new File(getDataFolder().getParentFile(), "RealmStory/players/" + id + ".yml"); return f.exists() ? new HashSet<>(YamlConfiguration.loadConfiguration(f).getStringList("flags")) : new HashSet<>(); }

    // ---------------------------------------------------------------- start and stop
    /** The player's RealmStory company (plugins/RealmStory/companies.yml, members.<uuid> = list of member uuids) as one string, or null when they have none. */
    String companyId(java.util.UUID id) {
        if (!getConfig().getBoolean("use-companies", true)) return null;
        try { java.io.File f = new java.io.File(getDataFolder().getParentFile(), "RealmStory/companies.yml"); if (!f.isFile()) return null;
            java.util.List<String> v = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(f).getStringList("members." + id); return v.isEmpty() ? null : String.join(",", v);
        } catch (Exception e) { return null; }
    }

    String start(Player leader, boolean force) {
        if (w == null) return "The world is not loaded.";
        if (act != IDLE) return "A raid is already on the mountain. Stand in the camp and type /raid join.";
        Location camp = loc("camp"); double r = getConfig().getDouble("camp.radius", 48);
        if (!force && (leader.getWorld() != w || hd(leader.getLocation(), camp) > r)) return "Start the raid from the camp before the Ashen Gate.";
        String need = getConfig().getString("require-flag", "");
        if (!force && !need.isEmpty() && !storyFlags(leader.getUniqueId()).contains(need)) return "You are not ready for this yet.";
        party.clear(); checkpoint.clear(); atDoor.clear(); voiceSaid.clear();
        int cap = Math.max(1, getConfig().getInt("max-players", 4)); party.add(leader.getUniqueId());
        String mine = companyId(leader.getUniqueId());   // RealmStory company, if the leader has one: only its members come along
        for (Player p : w.getPlayers()) if (p != leader && party.size() < cap && hd(p.getLocation(), camp) <= r && (mine == null || mine.contains(p.getUniqueId().toString()))) party.add(p.getUniqueId());
        scale = 1 + d("per-extra-player", 0.6) * (party.size() - 1);
        Arrays.fill(campOn, false); Arrays.fill(campDone, false); hallOn = false; throneSaid = false; doorTimer = -1; hallGuards.clear();
        startMs = System.currentTimeMillis(); age = 0; stood.clear(); fell.clear(); jumped = false;
        for (Player p : players()) supply(p);
        title("\u00a76A Crown Wants a Head", "\u00a77Ashmar", 60);
        tell("\u00a7eBram: \u00a7f" + line("start"));
        sound(Sound.EVENT_RAID_HORN, 1f, 0.8f);
        setAct(GATE);
        task = Bukkit.getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
        return null;
    }
    void supply(Player p) {
        long day = System.currentTimeMillis() / 86400000L; String k = "supplied." + p.getUniqueId();
        if (data.getLong(k, -1) == day) return;
        data.set(k, day); saveData();
        for (String s : getConfig().getStringList("supplies")) {
            String[] q = s.split("\\*"); int n = q.length > 1 ? Integer.parseInt(q[1]) : 1; ItemStack it;
            if (q[0].equals("SPLASH_HEALING")) { it = new ItemStack(Material.SPLASH_POTION, n); PotionMeta m = (PotionMeta) it.getItemMeta(); m.setBasePotionType(PotionType.STRONG_HEALING); it.setItemMeta(m); }
            else { Material m = Material.matchMaterial(q[0]); if (m == null) continue; it = new ItemStack(m, n); }
            for (ItemStack left : p.getInventory().addItem(it).values()) w.dropItem(p.getLocation(), left);
        }
        p.sendMessage(PRE + "Supplies from the camp are in your pack.");
    }
    void stop(String why) {
        if (task != null) { task.cancel(); task = null; }
        clearMobs(); removeFight();
        gate(false, 999); restoreRing();
        if (bar != null) { bar.removeAll(); bar = null; }
        for (Player p : players()) { unfreeze(p); p.setInvulnerable(false); if (why != null) p.sendMessage(PRE + why); }
        party.clear(); frozen.clear(); act = IDLE;
    }
    void clearMobs() { if (w == null) return; for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove(); for (int i = 0; i < 3; i++) captain[i] = null; hallGuards.clear(); }
    void removeFight() {
        for (Skin s : new Skin[] {wretchSkin, hollowSkin, kingSkin, actor}) if (s != null) s.remove();
        wretchSkin = hollowSkin = kingSkin = actor = null;
        for (LivingEntity e : new LivingEntity[] {wretch, hollow, king}) if (e != null && e.isValid()) e.remove();
        wretch = hollow = king = null;
        for (Display d : props) if (d.isValid()) d.remove(); props.clear();
        if (crownClick != null && crownClick.isValid()) crownClick.remove(); crownClick = null;
        for (Player p : players()) { unfreeze(p); p.setInvulnerable(false); }
        standFree = null; standUntil = 0; walkUntil = 0; ringStart = -1;
    }

    Location respawnPoint(Player p) {
        switch (act) {
            case GATE: return loc("camp");
            case CAMPS: return loc("gate.inside");
            case TOWER: return loc("tower.gate");
            case CLIMB: { Integer c = checkpoint.get(p.getUniqueId()); List<Map<?, ?>> cps = getConfig().getMapList("mountain.checkpoints"); return c == null || c < 0 || c >= cps.size() ? loc("mountain.foot") : loc(cps.get(c)); }
            case IDLE: case DONE: return loc("camp");
            default: return hallSpot();
        }
    }

    void setAct(int a) {
        act = a; actAge = 0;
        switch (a) {
            case GATE -> { winchN = winchS = 0; gate(true, 999); goal("goal-gate", BarColor.RED); progress(0); if (party.size() == 1) tell(PRE + line("solo-winch")); }
            case CAMPS -> { goal("goal-camps", BarColor.YELLOW); progress(0); }
            case TOWER -> goal("goal-tower", BarColor.PURPLE);
            case CLIMB -> goal("goal-bridge", BarColor.YELLOW);
            case BRINK -> { stood.clear(); fell.clear(); for (Player p : players()) stood.add(p.getUniqueId()); startBrink(); }
            case HOLLOW -> { removeFight(); offDais = 0; goal("goal-hollow", BarColor.YELLOW); }
            case REVEAL -> startReveal();
            case KING -> startKing();
            default -> { }
        }
    }

    // ---------------------------------------------------------------- the main tick
    void tick() {
        age++; actAge++;
        List<Player> on = players();
        if (on.isEmpty()) { if (age % 20 == 0 && ++emptySeconds > 300) stop(null); return; }
        emptySeconds = 0;
        try {
            switch (act) {
                case GATE -> tickGate();
                case CAMPS -> tickCamps();
                case TOWER -> tickTower();
                case CLIMB -> tickClimb();
                case BRINK -> tickBrink();
                case HOLLOW -> tickHollow();
                case REVEAL -> tickReveal();
                case KING -> tickKing();
                case ENDING -> tickEnding();
                default -> { }
            }
            if (act >= BRINK && act <= ENDING) tickCrater();
            if (act >= CAMPS && act <= CLIMB && age % 10 == 0) tickBarriers();
        } catch (Exception ex) { getLogger().warning("tick: " + ex); ex.printStackTrace(); stop("The raid stopped because of an error. Tell Billy."); }
    }
    int emptySeconds;

    // ---------------------------------------------------------------- hollow armour
    LivingEntity armour(Location l, int kind) {
        // kind 0 guard (sword), 1 archer, 2 captain, 3 hall guard
        Location at = l.clone(); at.setY(groundY(at));
        w.spawnParticle(Particle.LARGE_SMOKE, at.clone().add(0, 1, 0), 20, 0.3, 0.8, 0.3, 0.01);
        Class<? extends Mob> c = kind == 1 ? Skeleton.class : Zombie.class;
        return w.spawn(at, c, m -> {
            m.addScoreboardTag(TAG); m.setPersistent(false); m.setRemoveWhenFarAway(false); m.setCanPickupItems(false); m.setInvisible(true); m.setSilent(false);
            if (m instanceof Zombie z) { z.setAdult(); z.setShouldBurnInDay(false); }
            if (m instanceof Skeleton s) s.setShouldBurnInDay(false);
            m.customName(net.kyori.adventure.text.Component.text(kind == 2 ? "Hollow Captain" : kind == 3 ? "Hollow Guard" : kind == 1 ? "Hollow Archer" : "Hollow Armour")); m.setCustomNameVisible(kind >= 2);
            EntityEquipment q = m.getEquipment();
            boolean gold = kind == 2, dark = kind == 3;
            q.setHelmet(new ItemStack(gold ? Material.GOLDEN_HELMET : dark ? Material.NETHERITE_HELMET : Material.IRON_HELMET));
            q.setChestplate(new ItemStack(gold || dark ? Material.NETHERITE_CHESTPLATE : kind == 1 ? Material.CHAINMAIL_CHESTPLATE : Material.IRON_CHESTPLATE));
            q.setLeggings(new ItemStack(dark ? Material.NETHERITE_LEGGINGS : kind == 1 ? Material.CHAINMAIL_LEGGINGS : Material.IRON_LEGGINGS));
            q.setBoots(new ItemStack(dark ? Material.NETHERITE_BOOTS : Material.IRON_BOOTS));
            q.setItemInMainHand(new ItemStack(kind == 1 ? Material.BOW : kind == 2 ? Material.NETHERITE_AXE : kind == 3 ? Material.NETHERITE_SWORD : Material.IRON_SWORD));
            if (kind >= 2) q.setItemInOffHand(new ItemStack(Material.SHIELD));
            q.setHelmetDropChance(0); q.setChestplateDropChance(0); q.setLeggingsDropChance(0); q.setBootsDropChance(0); q.setItemInMainHandDropChance(0); q.setItemInOffHandDropChance(0);
            double hp = (kind == 2 ? d("captain-health", 70) : kind == 3 ? d("guard-health", 90) : d("armour-health", 24)) * (kind >= 2 ? scale : 1);
            set(m, Attribute.MAX_HEALTH, hp); m.setHealth(hp);
            if (kind >= 2) { set(m, Attribute.SCALE, kind == 2 ? 1.3 : 1.4); set(m, Attribute.ATTACK_DAMAGE, kind == 2 ? 7 : 8); set(m, Attribute.KNOCKBACK_RESISTANCE, 0.6); }
            set(m, Attribute.FOLLOW_RANGE, 40);
            Player t = nearest(at, 60); if (t != null) m.setTarget(t);
        });
    }
    double groundY(Location l) { Block b = w.getBlockAt(l.getBlockX(), (int) Math.floor(l.getY()) + 3, l.getBlockZ()); for (int i = 0; i < 12 && b.isPassable(); i++) b = b.getRelative(0, -1, 0); return b.getY() + 1; }
    int count(Location c, double r) { int n = 0; for (Entity e : w.getNearbyEntities(c, r, 24, r)) if (e instanceof Mob && e.getScoreboardTags().contains(TAG)) n++; return n; }
    Location around(Location c, double r0, double r1) { double a = rnd.nextDouble() * Math.PI * 2, r = r0 + rnd.nextDouble() * (r1 - r0); return c.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r); }

    // ---------------------------------------------------------------- act 1: the Ashen Gate
    void gate(boolean shut, int rowsFromBottomToKeepOpen) {
        ConfigurationSection g = cs("gate"); if (g == null || w == null) return;
        int x = g.getInt("plane-x"), z0 = g.getInt("z-min"), z1 = g.getInt("z-max"), y0 = g.getInt("y-min"), y1 = g.getInt("y-max");
        for (int z = z0; z <= z1; z++) for (int y = y0; y <= y1; y++) {
            Block b = w.getBlockAt(x, y, z);
            if (shut && y - y0 >= (rowsFromBottomToKeepOpen == 999 ? 0 : rowsFromBottomToKeepOpen)) { if (b.getType().isAir()) b.setType(Material.IRON_BARS, true); }
            else if (b.getType() == Material.IRON_BARS) b.setType(Material.AIR, true);
        }
        if (shut && rowsFromBottomToKeepOpen == 999) { data.set("gate-shut", true); saveData(); } else if (!shut) { if (data.contains("gate-shut")) { data.set("gate-shut", null); saveData(); } }
    }
    void tickGate() {
        Location n = loc("gate.winch-north"), s = loc("gate.winch-south"); double need = d("winch-seconds", 60);
        if (winchN >= need && winchS >= need) {               // the bars go up, a row at a time
            if (actAge % 3 == 0) { gateRows++; gate(true, gateRows); w.playSound(loc("gate.spawn"), Sound.BLOCK_CHAIN_PLACE, 3f, 0.5f); }
            if (gateRows > cs("gate").getInt("y-max") - cs("gate").getInt("y-min") + 1) { gate(false, 999); title("\u00a76The Ashen Gate is open", "", 50); sound(Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1f, 0.5f); setAct(CAMPS); }
            return;
        }
        gateRows = 0;
        if (age % 4 == 0) for (Location c : new Location[] {n, s}) { boolean done = (c == n ? winchN : winchS) >= need; for (int i = 0; i < 6; i++) { double a = (age / 12.0) + i * Math.PI / 3; w.spawnParticle(done ? Particle.HAPPY_VILLAGER : Particle.FLAME, c.clone().add(Math.cos(a) * 3.2, 0.2, Math.sin(a) * 3.2), 1, 0, 0, 0, 0); } }
        if (age % 20 == 0) {
            boolean solo = party.size() == 1, atN = false, atS = false;
            for (Player p : alive()) { if (p.getLocation().distance(n) <= 3.6) atN = true; if (p.getLocation().distance(s) <= 3.6) atS = true; }
            if (solo) { if (atN && winchN < need) { winchN++; winchS = Math.min(need, winchS + 1); } else if (atS && winchS < need) { winchS++; winchN = Math.min(need, winchN + 1); } }
            else { if (atN) winchN = Math.min(need, winchN + 1); if (atS) winchS = Math.min(need, winchS + 1); }
            if (atN || atS) w.playSound(atN ? n : s, Sound.BLOCK_CHAIN_STEP, 2f, 0.6f);
            progress((winchN + winchS) / (2 * need));
            for (Player p : alive()) if (p.getLocation().distance(n) <= 3.6 || p.getLocation().distance(s) <= 3.6) p.sendActionBar(net.kyori.adventure.text.Component.text("North winch " + (int) (100 * winchN / need) + "%   South winch " + (int) (100 * winchS / need) + "%"));
            if (winchN >= need && winchS >= need) { actAge = 0; for (Entity e : w.getNearbyEntities(loc("gate.spawn"), 60, 30, 60)) if (e instanceof Mob m && e.getScoreboardTags().contains(TAG)) m.damage(1000); }
        }
        int every = (int) d("wave-seconds", 12) * 20;
        if (actAge % every == 40) { Location sp = loc("gate.spawn"); int cap = (int) (3 + 2 * scale), have = count(sp, 40), make = Math.min(cap - have, (int) Math.round(1 + scale));
            for (int i = 0; i < make; i++) armour(around(sp, 6, 14), i % 3 == 2 ? 1 : 0); }
    }

    // ---------------------------------------------------------------- act 2: the three camps
    void tickCamps() {
        if (age % 10 != 0) return;
        List<Map<?, ?>> cps = getConfig().getMapList("camps"); int done = 0;
        for (int i = 0; i < 3 && i < cps.size(); i++) {
            if (campDone[i]) { done++; continue; }
            Location c = loc(cps.get(i));
            if (!campOn[i]) { if (nearest(c, 24) != null) { campOn[i] = true; captain[i] = armour(around(c, 3, 5), 2); int g = (int) Math.round(2 + scale); for (int k = 0; k < g; k++) armour(around(c, 5, 10), k % 3 == 2 ? 1 : 0); sound(Sound.EVENT_RAID_HORN, 0.7f, 1.2f); } }
            else if (captain[i] == null || !captain[i].isValid() || captain[i].isDead()) {
                if (nearest(c, 60) == null) { campOn[i] = false; for (Entity e : w.getNearbyEntities(c, 30, 20, 30)) if (e.getScoreboardTags().contains(TAG)) e.remove(); continue; }   // everyone left or died: the camp refills
                campDone[i] = true; done++; tell(PRE + "\u00a7eA tower key. " + done + " of 3."); sound(Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 0.6f + done * 0.2f);
            }
        }
        progress(done / 3.0);
        if (done >= 3) { title("\u00a76Three keys", "\u00a77The Dread Tower", 50); setAct(TOWER); }
    }

    // ---------------------------------------------------------------- act 3: the Dread Tower
    void tickTower() {
        if (age % 10 != 0) return;
        Location hall = loc("tower.hall");
        if (!hallOn) {
            if (nearest(hall, 16) != null) { hallOn = true; hallGuards.clear();
                if (!throneSaid) { throneSaid = true; tell("\u00a77\u00a7o" + line("throne")); }
                for (int i = 0; i < 4; i++) { double a = Math.PI / 4 + i * Math.PI / 2; hallGuards.add(armour(hall.clone().add(Math.cos(a) * 9, 0, Math.sin(a) * 9), 3)); }
                sound(Sound.ENTITY_WITHER_SPAWN, 0.6f, 0.6f); }
            return;
        }
        int left = 0; for (LivingEntity e : hallGuards) if (e.isValid() && !e.isDead()) left++;
        progress(left / 4.0);
        if (nearest(hall, 70) == null) { hallOn = false; for (LivingEntity e : hallGuards) e.remove(); hallGuards.clear(); return; }
        if (left == 0) { title("\u00a76The hall is yours", "\u00a77The Iron Bridge stands open", 60); sound(Sound.BLOCK_IRON_DOOR_OPEN, 1f, 0.5f); setAct(CLIMB); }
    }
    /** Players who skip ahead are turned back: the tower needs the keys, the mountain door needs the tower. */
    void tickBarriers() {
        Location tg = loc("tower.gate"), door = loc("mountain.door");
        for (Player p : alive()) {
            if (act == CAMPS && p.getLocation().distance(tg) < 7) { p.setVelocity(new Vector(-1.1, 0.35, 0)); p.sendMessage(PRE + line("no-keys")); }
            if (act < CLIMB && p.getLocation().distance(door) < 7) { p.teleport(loc("mountain.foot")); p.sendMessage(PRE + line("no-hall")); }
        }
    }

    // ---------------------------------------------------------------- acts 4 and 5: the bridge and the climb
    void tickClimb() {
        if (age % 5 != 0) return;
        List<Map<?, ?>> cps = getConfig().getMapList("mountain.checkpoints"); List<String> voice = lines("voice");
        Location foot = loc("mountain.foot"), door = loc("mountain.door");
        int best = -1;
        for (Player p : alive()) {
            UUID id = p.getUniqueId(); int cur = checkpoint.getOrDefault(id, -1);
            if (cur < 0 && p.getLocation().distance(foot) < 6) { checkpoint.put(id, -1); if (bar != null && voiceSaid.add(-1)) goal("goal-climb", BarColor.RED); }
            for (int i = cur + 1; i < cps.size(); i++) if (p.getLocation().distance(loc(cps.get(i))) < 3.2) {
                checkpoint.put(id, i); p.playSound(p.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1f, 0.8f + i * 0.1f); p.sendActionBar(net.kyori.adventure.text.Component.text("Checkpoint " + (i + 1) + " of " + cps.size()));
                if (i < voice.size()) { p.sendMessage(VOICE + voice.get(i)); p.sendTitle("", VOICE + voice.get(i), 10, 60, 20); }
            }
            best = Math.max(best, checkpoint.getOrDefault(id, -1));
            if (p.getLocation().distance(door) < 6 && atDoor.add(id)) { if (doorTimer < 0) { doorTimer = (int) d("door-wait-seconds", 90) * 20; if (alive().size() > 1) tell(PRE + p.getName() + " has reached the door at the top. It opens when everyone is up."); } }
        }
        progress((best + 1) / (double) (cps.size() + 1));
        if (doorTimer >= 0) {
            doorTimer -= 5; boolean all = true; for (Player p : alive()) if (!atDoor.contains(p.getUniqueId())) all = false;
            if (all || doorTimer <= 0) { for (Player p : alive()) if (!atDoor.contains(p.getUniqueId())) p.teleport(hallSpot()); setAct(BRINK); }
        }
    }

    // ---------------------------------------------------------------- the crater: falling
    void tickCrater() {
        double fy = getConfig().getDouble("crater.fall-y", 216); Location c = centre();
        for (Player p : alive()) {
            if (p.getLocation().getY() < fy && hd(p.getLocation(), c) < 40) {
                p.setFallDistance(0); p.setFireTicks(0); p.setVelocity(new Vector());
                boolean dais = act == HOLLOW || act == KING || act == ENDING;
                Location to = dais ? c.clone().add(rnd.nextDouble() * 4 - 2, 0.2, rnd.nextDouble() * 4 - 2) : hallSpot();
                p.teleport(to); p.playSound(to, Sound.ENTITY_GENERIC_BURN, 1f, 1f);
                if (dais && !p.isInvulnerable()) p.damage(6);
                if (act == BRINK) { wretchX = Math.min(cfgD("crater.brink-east-x") - 2.5, wretchX + 2); p.sendMessage(PRE + "You climb back out of the fire."); }
            }
        }
    }
    double cfgD(String k) { return getConfig().getDouble(k); }

    // ---------------------------------------------------------------- act 6: the Brink
    void startBrink() {
        removeFight(); goal("goal-brink", BarColor.WHITE); drives = 0; wretchWind = -1;
        double z = cfgD("crater.brink-z"), y = centre().getY(); wretchX = (cfgD("crater.brink-east-x") + cfgD("crater.brink-west-x")) / 2;
        Location l = new Location(w, wretchX, y, z, -90f, 0f);
        wretch = w.spawn(l, Zombie.class, m -> { m.addScoreboardTag(TAG); m.setPersistent(false); m.setRemoveWhenFarAway(false); m.setInvisible(true); m.setSilent(true); m.setAI(false); m.setBaby(); m.setShouldBurnInDay(false); m.getEquipment().clear(); m.setCollidable(false);
            set(m, Attribute.MAX_HEALTH, 200); m.setHealth(200); m.customName(net.kyori.adventure.text.Component.text("The Wretch")); m.setCustomNameVisible(true); });
        wretchSkin = new Skin(Figures.WRETCH, 1f, () -> wretch.getLocation()); wretchSkin.spawn();
        wretchNext = 60;
        tell(WR + line("wretch-start")); sound(Sound.ENTITY_FOX_SCREECH, 0.8f, 0.6f);
    }
    void tickBrink() {
        if (wretch == null || !wretch.isValid()) { startBrink(); return; }
        double east = cfgD("crater.brink-east-x"), west = cfgD("crater.brink-west-x"), z = cfgD("crater.brink-z"), y = centre().getY();
        int need = (int) d("wretch-drives", 3);
        if (wretchX <= west) {                                 // driven back to the dais
            drives++; List<String> ls = lines("wretch-driven"); if (!ls.isEmpty()) tell(WR + ls.get(Math.min(drives - 1, ls.size() - 1)));
            w.playSound(wretch.getLocation(), Sound.ENTITY_FOX_HURT, 1.5f, 0.6f);
            if (drives >= need) { wretchSkin.remove(); wretchSkin = null; wretch.remove(); wretch = null; setAct(HOLLOW); return; }
            wretchX = (east + west) / 2 + 1.5; w.spawnParticle(Particle.CLOUD, wretch.getLocation().add(0, 0.5, 0), 20, 0.3, 0.3, 0.3, 0.05);
        }
        Player t = nearest(wretch.getLocation(), 30);
        if (wretchWind < 0 && wretchX < east - 2.5 && t != null && t.getLocation().getX() > wretchX) wretchX += 0.035 + drives * 0.012;   // he creeps toward you
        Location l = new Location(w, wretchX, y, z + Math.sin(age / 9.0) * 1.2, -90f, 0f);
        if (t != null) { Vector v = t.getLocation().toVector().subtract(l.toVector()); l.setYaw((float) Math.toDegrees(Math.atan2(-v.getX(), v.getZ()))); }
        wretch.teleport(l); if (age % 2 == 0) wretchSkin.update(wretchWind >= 0 ? -0.25f : (float) Math.abs(Math.sin(age / 5.0)) * 0.12f);
        for (Player p : alive()) if (p.getLocation().getX() < wretchX - 0.9 && hd(p.getLocation(), centre()) < 40) { p.setVelocity(new Vector(1.0, 0.35, 0)); if (age % 20 == 0) p.sendMessage(PRE + "He will not let you pass."); }
        progress(1 - drives / (double) need);
        if (wretchWind >= 0) {                                 // the lunge lands
            if (--wretchWind == 0) { wretchWind = -1; w.playSound(l, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.5f, 0.7f); w.spawnParticle(Particle.SWEEP_ATTACK, l.clone().add(0.8, 0.6, 0), 3, 0.5, 0.2, 0.8, 0);
                for (Player p : alive()) if (p.getLocation().distance(l) < 3.3) { p.damage(1); p.setVelocity(new Vector(1.25, 0.45, (rnd.nextDouble() - 0.5) * 1.2)); } }
        } else if (--wretchNext <= 0 && t != null && t.getLocation().distance(l) < 4.2) { wretchWind = 9; wretchNext = Math.max(22, 44 - drives * 9); w.playSound(l, Sound.ENTITY_FOX_AGGRO, 1.2f, 0.7f); w.spawnParticle(Particle.ANGRY_VILLAGER, l.clone().add(0, 1.1, 0), 1, 0, 0, 0, 0); }
    }

    // ---------------------------------------------------------------- act 7: the Hollow Crown
    void startHollow() {
        removeFight(); offDais = 0; piece = 0; pieceMax = d("hollow-piece-health", 90) * scale; pieceHp = pieceMax; hollowState = 0; slamAt = 140; exposedUntil = 0;
        Location c = centre();
        hollow = w.spawn(c.clone().add(-4, 0, 0), Husk.class, m -> { m.addScoreboardTag(TAG); m.setPersistent(false); m.setRemoveWhenFarAway(false); m.setInvisible(true); m.setAdult(); m.getEquipment().clear(); m.setCanPickupItems(false);
            set(m, Attribute.SCALE, 3.6); set(m, Attribute.MAX_HEALTH, 1000); m.setHealth(1000); set(m, Attribute.ATTACK_DAMAGE, 9); set(m, Attribute.KNOCKBACK_RESISTANCE, 1); set(m, Attribute.MOVEMENT_SPEED, 0.2); set(m, Attribute.FOLLOW_RANGE, 48); });
        hollowSkin = new Skin(Figures.HOLLOW, 1f, () -> hollow.getLocation()); hollowSkin.spawn();
        goal("goal-hollow", BarColor.YELLOW);
        title("\u00a76The Hollow Crown", "\u00a77Nobody is wearing it", 60); sound(Sound.ENTITY_IRON_GOLEM_DAMAGE, 1f, 0.4f);
    }
    void tickHollow() {
        if (hollow == null || !hollow.isValid()) { if (anyOnDais()) startHollow(); return; }
        offDais = anyOnDais() ? 0 : offDais + 1;
        if (offDais > 60) { hollowSkin.remove(); hollowSkin = null; hollow.remove(); hollow = null; goal("goal-hollow", BarColor.YELLOW); return; }   // everyone fell: it resets and waits
        keepOnDais(hollow, 12.5);
        Location l = hollow.getLocation();
        if (age % 2 == 0) hollowSkin.update(hollowState == 1 ? 0.45f : hollowState == 2 ? -0.12f : 0f);
        if (age % 40 == 0 && hollowState == 0 && hollow instanceof Mob m) { Player t = nearest(l, 50); if (t != null) m.setTarget(t); }
        if (bar != null) { bar.setTitle("\u00a7fThe Hollow Crown: " + PIECE_NAMES[piece] + (hollowState == 2 ? " \u00a7e(open!)" : "")); progress(pieceHp / pieceMax); }
        if (hollowState == 0 && actAge >= slamAt) { hollowState = 1; slamAt = actAge + 30; ((Mob) hollow).setAI(false); w.playSound(l, Sound.ENTITY_RAVAGER_ROAR, 2f, 0.5f); }
        else if (hollowState == 1) {
            for (int i = 0; i < 16; i++) { double a = i * Math.PI / 8 + age * 0.05; w.spawnParticle(Particle.FLAME, l.clone().add(Math.cos(a) * 6.5, 0.15, Math.sin(a) * 6.5), 1, 0, 0, 0, 0); }
            if (actAge >= slamAt) { hollowState = 2; exposedUntil = actAge + 110; w.playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 2f, 0.6f); w.spawnParticle(Particle.EXPLOSION, l.clone().add(0, 0.5, 0), 8, 3, 0.2, 3, 0);
                for (Player p : alive()) if (hd(p.getLocation(), l) < 6.5 && Math.abs(p.getLocation().getY() - l.getY()) < 3) { p.damage(9); Vector v = p.getLocation().toVector().subtract(l.toVector()).setY(0); if (v.lengthSquared() < 0.01) v = new Vector(1, 0, 0); p.setVelocity(v.normalize().multiply(0.9).setY(0.6)); }
                hollowSkin.glow(PIECES[piece], true); }
        } else if (hollowState == 2 && actAge >= exposedUntil) { hollowState = 0; slamAt = actAge + Math.max(90, 170 - piece * 25); hollowSkin.glow(PIECES[piece], false); ((Mob) hollow).setAI(true); }
    }
    void hitHollow(Player p, double dmg) {
        if (hollowState != 2) { long now = System.currentTimeMillis(); w.playSound(hollow.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.6f, 1.6f); if (now - lastClang > 6000) { lastClang = now; p.sendMessage(PRE + line("clang")); } return; }
        pieceHp -= dmg; w.playSound(hollow.getLocation(), Sound.ENTITY_IRON_GOLEM_DAMAGE, 1.2f, 1.2f);
        if (pieceHp > 0) return;
        hollowSkin.breakGroup(PIECES[piece]); if (piece == 2) hollowSkin.breakGroup("arms");
        w.playSound(hollow.getLocation(), Sound.ENTITY_ITEM_BREAK, 2f, 0.5f); w.playSound(hollow.getLocation(), Sound.BLOCK_ANVIL_DESTROY, 2f, 0.6f);
        tell(PRE + "\u00a7e" + Character.toUpperCase(PIECE_NAMES[piece].charAt(0)) + PIECE_NAMES[piece].substring(1) + " breaks.");
        piece++; hollowState = 0; slamAt = actAge + 100; ((Mob) hollow).setAI(true);
        if (piece >= PIECES.length) { hollowSkin.remove(); hollowSkin = null; hollow.remove(); hollow = null; setAct(REVEAL); return; }
        pieceHp = pieceMax; set(hollow, Attribute.MOVEMENT_SPEED, 0.2 + piece * 0.025);
    }
    int offDais;
    boolean anyOnDais() { Location c = centre(); for (Player p : alive()) if (hd(p.getLocation(), c) <= radius() + 1 && p.getLocation().getY() > c.getY() - 2) return true; return false; }
    void keepOnDais(LivingEntity e, double r) { Location c = centre(), l = e.getLocation(); if (hd(l, c) > r || l.getY() < c.getY() - 1.5) { Location t = c.clone(); t.setYaw(l.getYaw()); e.teleport(t); } }

    // ---------------------------------------------------------------- the reveal
    Location actorAt; float actorScale = 1f; int revealLine;
    void startReveal() {
        removeFight(); goal("goal-king", BarColor.WHITE); progress(1); revealLine = 0;
        for (Player p : alive()) { p.setInvulnerable(true); freeze(p); p.setHealth(Math.min(p.getHealth() + 10, p.getAttribute(Attribute.MAX_HEALTH).getValue())); }
        Location c = centre();
        // thirteen shards leave your hands and turn above the stone
        for (int i = 0; i < 13; i++) { final int k = i; props.add(w.spawn(c.clone(), BlockDisplay.class, d -> { d.setBlock(Bukkit.createBlockData(k % 2 == 0 ? Material.SEA_LANTERN : Material.GOLD_BLOCK)); d.setPersistent(false); d.addScoreboardTag(TAG); d.setBrightness(new Display.Brightness(15, 15)); d.setInterpolationDuration(4); d.setTeleportDuration(4); d.setGlowing(true); d.setGlowColorOverride(Color.fromRGB(255, 230, 150)); })); }
        actorAt = new Location(w, cfgD("crater.brink-west-x") - 2, c.getY(), cfgD("crater.brink-z"), 90f, 0f);
        actor = new Skin(Figures.WRETCH, 1f, () -> actorAt); actor.spawn();
        sound(Sound.BLOCK_BEACON_ACTIVATE, 1f, 0.6f); title("", "\u00a7eThe crown comes together", 50);
    }
    void tickReveal() {
        Location c = centre(); List<String> ls = lines("reveal");
        double rr = Math.max(0.55, 5 - actAge * 0.05), yy = 3.2 - Math.min(0.9, actAge * 0.004);
        if (actAge % 2 == 0) for (int i = 0; i < props.size(); i++) { double a = i * Math.PI * 2 / 13 + actAge * 0.04; Display d = props.get(i); d.setTransformation(new Transformation(new Vector3f((float) (Math.cos(a) * rr) - .11f, (float) yy, (float) (Math.sin(a) * rr) - .11f), new Quaternionf(), new Vector3f(.22f, i % 2 == 0 ? .34f : .22f, .22f), new Quaternionf())); }
        // he walks past you to the stone
        if (actAge > 60 && actor != null) { Vector v = c.toVector().add(new Vector(1.2, 0, 0)).subtract(actorAt.toVector()); v.setY(0); if (v.length() > 0.3) { actorAt.add(v.normalize().multiply(0.07)); actorAt.setYaw((float) Math.toDegrees(Math.atan2(-v.getX(), v.getZ()))); } else actorAt.setYaw(-90f); if (actAge % 2 == 0) actor.update(0f); }
        int t0 = 150, gap = 85;
        if (actAge >= t0 && (actAge - t0) % gap == 0 && revealLine < ls.size()) { String s = ls.get(revealLine++); tell(WR + s); title("", "\u00a7f" + s, 70);
            if (revealLine == 1 && actor != null) { actor.remove(); actor = new Skin(Figures.KING, 1f, () -> actorAt); actor.hide("crown"); actor.spawn(); w.spawnParticle(Particle.CLOUD, actorAt.clone().add(0, 1, 0), 30, 0.3, 0.8, 0.3, 0.02); } }   // he stands up straight
        if (actAge == t0 + gap * ls.size() + 40) { sound(Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1f, 0.6f); w.strikeLightningEffect(c); for (Display d : props) d.remove(); props.clear(); if (actor != null) { actor.remove(); actor = null; } setAct(KING); }
    }

    // ---------------------------------------------------------------- act 8: the High King
    void startKing() {
        for (Player p : alive()) { unfreeze(p); p.setInvulnerable(false); }
        Location c = centre(); kingMax = d("king-health", 320) * scale; kingPhase = 1; nextWalk = 200; nextStand = 0; nextKneel = 0; standFree = null; warnedEnding = false; warnedCache = majorityWarned(); offDais = 0;
        if (king == null || !king.isValid()) {
            king = w.spawn(c.clone().add(1.2, 0, 0), Husk.class, m -> { m.addScoreboardTag(TAG); m.setPersistent(false); m.setRemoveWhenFarAway(false); m.setInvisible(true); m.setAdult(); m.getEquipment().clear(); m.setCanPickupItems(false);
                set(m, Attribute.SCALE, 1.38); set(m, Attribute.MAX_HEALTH, kingMax); m.setHealth(kingMax); set(m, Attribute.ATTACK_DAMAGE, 7); set(m, Attribute.KNOCKBACK_RESISTANCE, 0.85); set(m, Attribute.MOVEMENT_SPEED, 0.27); set(m, Attribute.FOLLOW_RANGE, 48); });
            kingSkin = new Skin(Figures.KING, 1f, () -> king.getLocation()); kingSkin.spawn();
        }
        goal("goal-king", BarColor.RED); title("\u00a76The High King", "\u00a77crowned", 60); sound(Sound.ENTITY_WITHER_SPAWN, 1f, 0.7f);
    }
    void tickKing() {
        if (king == null || !king.isValid()) { if (anyOnDais() && actAge > 60) { restoreRing(); startKing(); actAge = 0; } return; }
        offDais = anyOnDais() ? 0 : offDais + 1;
        if (offDais > 60) { kingSkin.remove(); kingSkin = null; king.remove(); king = null; restoreRing(); for (Player p : players()) unfreeze(p); standFree = null; actAge = 0; return; }
        keepOnDais(king, kingPhase == 3 ? inner() - 1.5 : 12.5);
        Location l = king.getLocation(), c = centre(); double hp = king.getHealth() / kingMax;
        if (age % 2 == 0) kingSkin.update(walkUntil > actAge || standUntil > actAge ? 0.3f : 0f);
        if (bar != null) { bar.setTitle("\u00a7fThe High King" + (kingPhase == 1 ? "" : kingPhase == 2 ? " \u00a77(he will not be struck)" : " \u00a7c(the floor is failing)")); progress(hp); }
        if (age % 40 == 0 && king instanceof Mob m) { Player t = standFree != null ? Bukkit.getPlayer(standFree) : nearest(l, 50); if (t != null) m.setTarget(t); }
        // the two-ending fork: with a sliver left, a warned king stops
        if (warnedCache && hp <= 0.12) { beginEnding(true); return; }
        if (kingPhase == 1 && hp <= 0.66) { kingPhase = 2; nextStand = actAge + 60; sound(Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.7f, 0.7f); }
        if (kingPhase == 2 && hp <= 0.33) { kingPhase = 3; dropRing(); nextKneel = actAge + 80; set(king, Attribute.MOVEMENT_SPEED, 0.31); }
        // WALK: everyone is made to walk to the edge; crouching resists
        if (actAge >= nextWalk && standUntil <= actAge) { nextWalk = actAge + (kingPhase == 1 ? 340 : 520); walkUntil = actAge + 100; title("\u00a74" + line("walk"), "\u00a77Crouch to resist", 40); sound(Sound.ENTITY_WARDEN_SONIC_CHARGE, 1f, 0.6f); }
        if (walkUntil > actAge) for (Player p : alive()) { if (p.isSneaking() || hd(p.getLocation(), c) > radius() + 2) continue; Vector out = p.getLocation().toVector().subtract(c.toVector()).setY(0); if (out.lengthSquared() < 0.04) out = new Vector(1, 0, 0); out.normalize().multiply(0.21); Vector v = p.getVelocity(); p.setVelocity(new Vector(out.getX(), v.getY(), out.getZ())); }
        // STAND: all but one are held; the free one must strike the crown three times
        if (kingPhase >= 2 && standUntil <= actAge && actAge >= nextStand && walkUntil <= actAge) {
            List<Player> a = alive(); a.removeIf(p -> hd(p.getLocation(), c) > radius() + 1); if (!a.isEmpty()) {
                Player free = a.get(standTurn++ % a.size()); standFree = free.getUniqueId(); standHits = 0; standUntil = actAge + 240; nextStand = actAge + 240 + (kingPhase == 2 ? 300 : 420);
                title("\u00a74" + line("stand"), "", 40); sound(Sound.BLOCK_BELL_RESONATE, 1f, 0.6f); kingSkin.glow("crown", true);
                for (Player p : a) { if (p != free || a.size() == 1) freeze(p); }
                free.sendMessage(PRE + (a.size() == 1 ? "\u00a7eYour legs will not move. Strike the crown three times when he comes." : "\u00a7eYou are the only one who can move. Strike the crown three times.")); }
        }
        if (standFree != null && (standHits >= 3 || standUntil <= actAge)) {
            boolean broke = standHits >= 3; for (Player p : players()) { unfreeze(p); if (!broke && !p.isDead() && hd(p.getLocation(), c) <= radius() + 1) p.damage(6); }
            kingSkin.glow("crown", false); standFree = null; standUntil = 0; sound(broke ? Sound.BLOCK_GLASS_BREAK : Sound.ENTITY_WARDEN_SONIC_BOOM, 1f, broke ? 0.7f : 1f);
            if (broke) { king.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 3)); tell(PRE + "The hold breaks."); }
        }
        // KNEEL: a ring runs along the floor; jump it
        if (kingPhase == 3 && actAge >= nextKneel && standUntil <= actAge) { nextKneel = actAge + 190; ringStart = actAge; ringAt = l.clone(); title("\u00a74" + line("kneel"), "\u00a77Jump the ring", 30); sound(Sound.ENTITY_WARDEN_SONIC_BOOM, 0.8f, 0.6f); }
        if (ringStart >= 0) { double r = (actAge - ringStart) * 0.42 + 1; if (r > 24) ringStart = -1; else {
            int n = (int) (r * 5); for (int i = 0; i < n; i++) { double a = i * Math.PI * 2 / n; w.spawnParticle(Particle.SOUL_FIRE_FLAME, ringAt.getX() + Math.cos(a) * r, c.getY() + 0.15, ringAt.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0); }
            for (Player p : alive()) { double pd = hd(p.getLocation(), ringAt); if (Math.abs(pd - r) < 0.45 && p.getLocation().getY() - c.getY() < 0.35 && p.getNoDamageTicks() < 5) { p.damage(7); p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 3)); } } } }
    }
    boolean warnedCache;
    boolean majorityWarned() { String f = getConfig().getString("warned-flag", "pool_warned"); int yes = 0, n = 0; for (Player p : players()) { n++; if (storyFlags(p.getUniqueId()).contains(f)) yes++; } return n > 0 && yes * 2 > n; }
    void dropRing() {
        Location c = centre(); int cx = c.getBlockX(), cz = c.getBlockZ(), fy = c.getBlockY() - 1; double R = radius() + 1.5, in = inner();
        List<String> bk = new ArrayList<>();
        for (int x = cx - 18; x <= cx + 18; x++) for (int z = cz - 18; z <= cz + 18; z++) { double dd = Math.hypot(x + 0.5 - c.getX(), z + 0.5 - c.getZ()); if (dd <= in || dd > R) continue;
            for (int y = fy - 11; y <= fy + 7; y++) { Block b = w.getBlockAt(x, y, z); if (b.getType().isAir() || b.getType() == Material.LAVA) continue; long key = ((long) (x + 30000000) << 36) | ((long) (z + 30000000) << 10) | (y + 64); ringSave.put(key, b.getBlockData()); bk.add(x + "," + y + "," + z + "|" + b.getBlockData().getAsString()); } }
        data.set("ring-backup", bk); saveData();
        for (long key : ringSave.keySet()) { int x = (int) (key >> 36) - 30000000, z = (int) ((key >> 10) & 0x3FFFFFF) - 30000000, y = (int) (key & 0x3FF) - 64; Block b = w.getBlockAt(x, y, z); if (y == fy && rnd.nextInt(6) == 0) w.spawnParticle(Particle.LAVA, b.getLocation().add(0.5, 1, 0.5), 2, 0.2, 0.2, 0.2, 0); b.setType(Material.AIR, false); }
        sound(Sound.ENTITY_GENERIC_EXPLODE, 1f, 0.5f); title("", "\u00a7cThe outer ring falls into the fire", 50);
        for (Player p : alive()) if (hd(p.getLocation(), c) > in - 0.5 && hd(p.getLocation(), c) < R + 2) p.teleport(c.clone().add(rnd.nextDouble() * 6 - 3, 0.2, rnd.nextDouble() * 6 - 3));
    }
    void restoreRing() {
        if (ringSave.isEmpty() || w == null) return;
        for (Map.Entry<Long, BlockData> e : ringSave.entrySet()) { long key = e.getKey(); int x = (int) (key >> 36) - 30000000, z = (int) ((key >> 10) & 0x3FFFFFF) - 30000000, y = (int) (key & 0x3FF) - 64; w.getBlockAt(x, y, z).setBlockData(e.getValue(), false); }
        ringSave.clear(); data.set("ring-backup", null); saveData();
    }

    // ---------------------------------------------------------------- the two endings
    void beginEnding(boolean warned) {
        warnedEnding = warned; endStep = -1; Location c = centre(); Location kl = king != null ? king.getLocation() : c;
        for (Player p : players()) { unfreeze(p); p.setInvulnerable(true); }
        if (kingSkin != null) { kingSkin.remove(); kingSkin = null; } if (king != null && king.isValid()) king.remove(); king = null; standFree = null; walkUntil = 0; ringStart = -1;
        clearStray(); restoreRing(); act = ENDING; actAge = 0;
        if (warned) { actorAt = kl.clone(); actorAt.setY(c.getY()); actor = new Skin(Figures.KING, 1f, () -> actorAt); actor.spawn(); goal("goal-king", BarColor.WHITE); }
        else { crownProp(c.clone().add(0, 1.05, 0)); crownClick = w.spawn(c.clone().add(0, 0.9, 0), Interaction.class, i -> { i.setInteractionWidth(1.6f); i.setInteractionHeight(1.4f); i.setPersistent(false); i.addScoreboardTag(TAG); i.setResponsive(true); });
            tell("\u00a77\u00a7o" + line("fought")); goal("goal-crown", BarColor.YELLOW); title("", "\u00a7eRight-click the crown on the stone", 80); sound(Sound.BLOCK_ANVIL_LAND, 1f, 0.5f); }
    }
    void clearStray() { for (Entity e : w.getNearbyEntities(centre(), 40, 30, 40)) if (e instanceof Projectile) e.remove(); }
    void crownProp(Location at) {
        for (int i = 0; i < 14; i++) { final int k = i; props.add(w.spawn(at, BlockDisplay.class, d -> { d.setBlock(Bukkit.createBlockData(k == 13 ? Material.GOLD_BLOCK : k % 2 == 0 ? Material.GOLD_BLOCK : Material.SEA_LANTERN)); d.setPersistent(false); d.addScoreboardTag(TAG); d.setBrightness(new Display.Brightness(15, 15)); d.setInterpolationDuration(6);
            double a = k * Math.PI * 2 / 13; d.setTransformation(k == 13 ? new Transformation(new Vector3f(-.3f, 0, -.3f), new Quaternionf(), new Vector3f(.6f, .1f, .6f), new Quaternionf()) : new Transformation(new Vector3f((float) Math.cos(a) * .27f - .035f, .1f, (float) Math.sin(a) * .27f - .035f), new Quaternionf(), new Vector3f(.07f, .17f, .07f), new Quaternionf())); })); }
    }
    void shatterCrown() {
        Location c = centre(); w.playSound(c, Sound.BLOCK_GLASS_BREAK, 2f, 0.5f); w.playSound(c, Sound.BLOCK_ANVIL_DESTROY, 2f, 0.7f); w.spawnParticle(Particle.END_ROD, c.clone().add(0, 1.3, 0), 80, 0.3, 0.3, 0.3, 0.25);
        for (Display d : props) d.remove(); props.clear(); if (crownClick != null) { crownClick.remove(); crownClick = null; }
    }
    int endStep = -1;
    void tickEnding() {
        Location c = centre();
        if (warnedEnding) {
            List<String> ls = lines("warned");
            if (actAge == 40 && ls.size() > 0) { tell(KG + ls.get(0)); title("", "\u00a7f" + ls.get(0), 70); }
            if (actAge > 100 && actAge < 180 && actor != null) { Vector v = c.toVector().add(new Vector(1.1, 0, 0)).subtract(actorAt.toVector()); v.setY(0); if (v.length() > 0.25) { actorAt.add(v.normalize().multiply(0.1)); actorAt.setYaw((float) Math.toDegrees(Math.atan2(-v.getX(), v.getZ()))); } if (actAge % 2 == 0) actor.update(0f); }
            if (actAge == 180 && actor != null) { actor.breakGroup("crown"); crownProp(c.clone().add(0, 1.05, 0)); }
            if (actAge == 215) shatterCrown();
            if (actAge == 250 && ls.size() > 1) { tell(KG + ls.get(1)); title("", "\u00a7f" + ls.get(1), 80); }
            if (actAge == 350 && actor != null) { actorAt.add(0, -0.75, 0); actor.update(0f); }     // he sits down
            if (actAge == 430 && actor != null) { w.spawnParticle(Particle.CLOUD, actorAt.clone().add(0, 1.2, 0), 40, 0.3, 0.6, 0.3, 0.01); actor.remove(); actor = null; }
            if (actAge == 470) finish();
        } else if (endStep >= 0) { if (actAge - endStep == 60) finish(); }
        else if (actAge % 20 == 0) w.spawnParticle(Particle.END_ROD, c.clone().add(0, 1.4, 0), 3, 0.3, 0.2, 0.3, 0.01);
    }
    void finish() {
        act = DONE; long secs = (System.currentTimeMillis() - startMs) / 1000; String need = getConfig().getString("require-flag", "");
        tell("\u00a76" + line("telling")); title("\u00a76The crown is broken", "\u00a77" + (warnedEnding ? "He broke it himself" : "You broke it"), 100); sound(Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        List<String> names = new ArrayList<>();
        for (Player p : players()) {
            names.add(p.getName()); boolean earns = need.isEmpty() || storyFlags(p.getUniqueId()).contains(need);
            for (String c : getConfig().getStringList(earns ? "finish-commands" : "helper-commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("{player}", p.getName()));
            for (String c : earns ? getConfig().getStringList("helper-commands") : List.<String>of()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("{player}", p.getName()));
            data.set("finished." + p.getUniqueId() + ".name", p.getName()); if (!data.contains("finished." + p.getUniqueId() + ".first")) data.set("finished." + p.getUniqueId() + ".first", System.currentTimeMillis());
            if (!jumped && stood.contains(p.getUniqueId()) && !fell.contains(p.getUniqueId())) data.set("finished." + p.getUniqueId() + ".unbowed", true);
            data.set("finished." + p.getUniqueId() + ".ending", warnedEnding ? "warned" : "fought");
        }
        List<String> runs = data.getStringList("runs"); runs.add(System.currentTimeMillis() + "|" + secs + "|" + (warnedEnding ? "warned" : "fought") + "|" + String.join(",", names)); data.set("runs", runs); saveData();
        getLogger().info("Raid finished in " + secs + " s by " + names + ", ending " + (warnedEnding ? "warned" : "fought"));
        Bukkit.getScheduler().runTaskLater(this, () -> { Location camp = loc("camp"); for (Player p : players()) { p.teleport(camp); p.sendMessage(PRE + line("end")); } stop(null); }, 300L);
    }

    // ---------------------------------------------------------------- events
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (act == IDLE) return;
        Entity en = e.getEntity();
        if (in(en)) {
            Player p = (Player) en; EntityDamageEvent.DamageCause c = e.getCause();
            if (act == REVEAL || act == ENDING || act == DONE) { e.setCancelled(true); return; }
            boolean fire = c == EntityDamageEvent.DamageCause.LAVA || c == EntityDamageEvent.DamageCause.FIRE || c == EntityDamageEvent.DamageCause.FIRE_TICK || c == EntityDamageEvent.DamageCause.HOT_FLOOR;
            if (act == CLIMB && c == EntityDamageEvent.DamageCause.LAVA) { e.setCancelled(true); p.setFireTicks(0); p.setFallDistance(0); Location to = respawnPoint(p); p.teleport(to); p.playSound(to, Sound.ENTITY_GENERIC_BURN, 1f, 1f); Bukkit.getScheduler().runTaskLater(this, () -> p.setFireTicks(0), 2L); return; }
            if (act >= BRINK && (fire || c == EntityDamageEvent.DamageCause.FALL)) { e.setCancelled(true); p.setFireTicks(0); }
            return;
        }
        if (en == wretch) { e.setCancelled(true); return; }
        if (en == hollow) { e.setCancelled(true); return; }
        if (en == king && (frozenAttack(e) || act != KING)) e.setCancelled(true);
    }
    boolean frozenAttack(EntityDamageEvent e) { if (!(e instanceof EntityDamageByEntityEvent b)) return true; Player p = attacker(b); return p == null || (standFree != null && !p.getUniqueId().equals(standFree) && players().size() > 1); }
    Player attacker(EntityDamageByEntityEvent e) { Entity d = e.getDamager(); if (d instanceof Player p) return p; if (d instanceof Projectile pr && pr.getShooter() instanceof Player p) return p; return null; }

    @EventHandler(priority = EventPriority.LOW)
    public void onHit(EntityDamageByEntityEvent e) {
        if (act == IDLE) return;
        Player p = attacker(e); if (p == null || !party.contains(p.getUniqueId())) return;
        Entity en = e.getEntity();
        if (frozen.contains(p.getUniqueId()) && !(standFree != null && p.getUniqueId().equals(standFree)) && act == KING && players().size() > 1) { e.setCancelled(true); return; }
        if (en == wretch && act == BRINK) { e.setCancelled(true); if (age - lastPush < 8) return; lastPush = age; wretchX -= e.getDamager() instanceof Projectile ? 1.0 : 2.0; wretchWind = -1; wretchNext = Math.max(wretchNext, 14); w.playSound(wretch.getLocation(), Sound.ENTITY_FOX_HURT, 1f, 0.8f); w.spawnParticle(Particle.CRIT, wretch.getLocation().add(0, 0.6, 0), 8, 0.2, 0.2, 0.2, 0.1); }
        else if (en == hollow && act == HOLLOW) { e.setCancelled(true); hitHollow(p, e.getDamage()); if (e.getDamager() instanceof AbstractArrow a) a.remove(); }
        else if (en == king && act == KING && standFree != null && p.getUniqueId().equals(standFree)) { standHits++; w.playSound(king.getLocation(), Sound.BLOCK_BELL_USE, 1.5f, 1.4f); }
    }
    int lastPush;

    @EventHandler public void onDeath(EntityDeathEvent e) {
        if (e.getEntity().getScoreboardTags().contains(TAG)) { e.getDrops().clear(); e.setDroppedExp(0); }
        if (e.getEntity() == king && act == KING) beginEnding(warnedCache);
    }
    @EventHandler public void onPlayerDeath(PlayerDeathEvent e) {
        if (act == IDLE || !in(e.getEntity())) return;
        if (act >= BRINK) fell.add(e.getEntity().getUniqueId());
        e.setKeepInventory(true); e.getDrops().clear(); e.setKeepLevel(true); e.setDroppedExp(0); unfreeze(e.getEntity());
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void onRespawn(PlayerRespawnEvent e) {
        if (act == IDLE || !in(e.getPlayer())) return;
        Location l = respawnPoint(e.getPlayer()); if (l != null) e.setRespawnLocation(l);
        Player p = e.getPlayer(); Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) { unfreeze(p); p.sendMessage(PRE + "You are back. Nothing was lost."); } }, 5L);
    }
    @EventHandler public void onClick(PlayerInteractEntityEvent e) { if (act == ENDING && !warnedEnding && endStep < 0 && e.getRightClicked() == crownClick && in(e.getPlayer())) breakCrown(e.getPlayer()); }
    @EventHandler public void onPunch(EntityDamageByEntityEvent e) { if (act == ENDING && !warnedEnding && endStep < 0 && e.getEntity() == crownClick && e.getDamager() instanceof Player p && in(p)) breakCrown(p); }
    void breakCrown(Player p) { endStep = actAge; shatterCrown(); tell(PRE + "\u00a7e" + p.getName() + " breaks the crown."); }
    @EventHandler public void onTarget(EntityTargetEvent e) { if (act != IDLE && e.getEntity().getScoreboardTags().contains(TAG) && e.getTarget() != null && !(e.getTarget() instanceof Player)) e.setCancelled(true); }
    @EventHandler public void onCombust(EntityCombustEvent e) { if (e.getEntity().getScoreboardTags().contains(TAG)) e.setCancelled(true); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { unfreeze(e.getPlayer()); e.getPlayer().setInvulnerable(false); if (bar != null) bar.removePlayer(e.getPlayer()); if (standFree != null && standFree.equals(e.getPlayer().getUniqueId())) standUntil = 0; }
    @EventHandler public void onJoin(PlayerJoinEvent e) { Player p = e.getPlayer(); unfreeze(p); if (act != IDLE && party.contains(p.getUniqueId())) { if (bar != null) bar.addPlayer(p); Bukkit.getScheduler().runTaskLater(this, () -> { Location l = respawnPoint(p); if (l != null && p.isOnline()) p.teleport(l); }, 10L); } }

    // ---------------------------------------------------------------- /raid
    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "status" : a[0].toLowerCase(); boolean admin = s.hasPermission("ashmarraid.admin");
        switch (sub) {
            case "status" -> s.sendMessage(PRE + (act == IDLE ? "No raid is running. It starts from the camp before the Ashen Gate." : "Raid running: " + ACT[act] + ", " + players().size() + " players, " + (System.currentTimeMillis() - startMs) / 60000 + " min."));
            case "join" -> { if (!(s instanceof Player p)) return true; if (act == IDLE || act >= ENDING) { p.sendMessage(PRE + "There is no raid to join."); return true; }
                if (hd(p.getLocation(), loc("camp")) > getConfig().getDouble("camp.radius", 48) && !admin) { p.sendMessage(PRE + "Join from the camp before the Ashen Gate."); return true; }
                if (!party.contains(p.getUniqueId()) && party.size() >= Math.max(1, getConfig().getInt("max-players", 4))) { p.sendMessage(PRE + "The raid is full."); return true; }
                party.add(p.getUniqueId()); if (bar != null) bar.addPlayer(p); supply(p); p.teleport(respawnPoint(p)); tell(PRE + p.getName() + " joins the raid."); }
            case "leave" -> { if (s instanceof Player p && party.remove(p.getUniqueId())) { unfreeze(p); p.setInvulnerable(false); if (bar != null) bar.removePlayer(p); p.teleport(loc("camp")); p.sendMessage(PRE + "You leave the raid."); if (party.isEmpty()) stop(null); } }
            case "start" -> { if (!admin) return true; Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : s instanceof Player p ? p : null; if (t == null) { s.sendMessage("raid start <player> [force]"); return true; }
                String err = start(t, a.length > 2 && a[2].equalsIgnoreCase("force")); if (err != null) { t.sendMessage(PRE + err); s.sendMessage(err); } else s.sendMessage("Raid started with " + party.size() + " players."); }
            case "stop" -> { if (admin) { stop("The raid was stopped."); s.sendMessage("Stopped."); } }
            case "act" -> { if (!admin || a.length < 2 || act == IDLE) { s.sendMessage("raid act <gate|camps|tower|climb|brink|hollow|reveal|king> (a raid must be running)"); return true; }
                int n = Arrays.asList(ACT).indexOf(a[1].toLowerCase()); if (n < GATE || n > KING) return true; jumped = true; clearMobs(); removeFight(); gate(false, 999); restoreRing();
                if (n == KING) { for (Player p : players()) p.teleport(centre().clone().add(4, 0, 0)); } setAct(n); Player p = s instanceof Player q ? q : null; if (p != null && in(p) && n != KING) p.teleport(respawnPoint(p)); s.sendMessage("Act: " + ACT[n]); }
            case "warned" -> { if (admin) s.sendMessage("Majority warned: " + majorityWarned()); }
            case "names" -> { if (!admin) return true; ConfigurationSection f = data.getConfigurationSection("finished"); if (f == null) { s.sendMessage("Nobody yet."); return true; } for (String k : f.getKeys(false)) s.sendMessage(f.getString(k + ".name") + " (" + f.getString(k + ".ending") + ")"); }
            case "reload" -> { if (admin && act == IDLE) { reloadConfig(); w = Bukkit.getWorld(getConfig().getString("world", "world")); s.sendMessage("Reloaded."); } }
            default -> s.sendMessage(PRE + "/raid status, /raid join, /raid leave");
        }
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        if (a.length == 1) return s.hasPermission("ashmarraid.admin") ? List.of("status", "join", "leave", "start", "stop", "act", "warned", "names", "reload") : List.of("status", "join", "leave");
        if (a.length == 2 && a[0].equalsIgnoreCase("act")) return List.of("gate", "camps", "tower", "climb", "brink", "hollow", "reveal", "king");
        return null;
    }

    // ---------------------------------------------------------------- figures made of block displays
    interface Where { Location get(); }
    class Skin {
        class Part { BlockDisplay d; String group; Material m; float cx, cy, cz, w, h, dp, rot; boolean hidden; }
        final List<Part> parts = new ArrayList<>(); final float k; final Where where; float lastYaw = 999f; float lastLean = 99f;
        Skin(Object[][] fig, float scale, Where where) {
            k = scale; this.where = where;
            for (Object[] o : fig) { Part p = new Part(); p.group = (String) o[0]; p.m = Material.valueOf((String) o[1]); p.cx = (Float) o[2]; p.cy = (Float) o[3]; p.cz = (Float) o[4]; p.w = (Float) o[5]; p.h = (Float) o[6]; p.dp = (Float) o[7]; p.rot = (Float) o[8]; parts.add(p); }
        }
        void hide(String group) { for (Part p : parts) if (p.group.equals(group)) p.hidden = true; }
        void spawn() {
            Location at = flat(where.get());
            for (Part p : parts) { if (p.hidden) continue; boolean hot = p.m == Material.MAGMA_BLOCK || p.m == Material.SEA_LANTERN || p.m == Material.GOLD_BLOCK;
                p.d = w.spawn(at, BlockDisplay.class, d -> { d.setBlock(Bukkit.createBlockData(p.m)); d.setPersistent(false); d.addScoreboardTag(TAG); d.setBrightness(hot ? new Display.Brightness(15, 15) : new Display.Brightness(8, 10)); d.setViewRange(3f); d.setShadowRadius(0f); d.setInterpolationDuration(3); d.setTeleportDuration(3); }); }
            update(0f);
        }
        Location flat(Location l) { Location t = l.clone(); t.setYaw(0f); t.setPitch(0f); return t; }
        /** lean = forward tilt in radians of everything above the knees (a wind-up or a bow). */
        void update(float lean) {
            Location l = where.get(), t = flat(l);
            boolean turn = Math.abs(((l.getYaw() - lastYaw + 540) % 360) - 180) > 4 || lastYaw == 999f || Math.abs(lean - lastLean) > 0.01f;
            for (Part p : parts) if (p.d != null && p.d.isValid()) p.d.teleport(t);
            if (!turn) return;
            lastYaw = l.getYaw(); lastLean = lean; Quaternionf ry = new Quaternionf().rotationY((float) -Math.toRadians(l.getYaw()));
            float pivot = parts.isEmpty() ? 0 : height() * 0.42f;
            for (Part p : parts) { if (p.d == null || !p.d.isValid()) continue;
                Vector3f c = new Vector3f(p.cx, p.cy, p.cz); Quaternionf qr = new Quaternionf().rotationZ((float) Math.toRadians(p.rot));
                if (lean != 0 && p.cy > pivot) { Quaternionf qx = new Quaternionf().rotationX(lean); c.sub(0, pivot, 0).rotate(qx).add(0, pivot, 0); qr = new Quaternionf(qx).mul(qr); }
                Quaternionf L = new Quaternionf(ry).mul(qr);
                Vector3f ck = new Vector3f(c).mul(k).rotate(ry), half = new Vector3f(p.w * k / 2, p.h * k / 2, p.dp * k / 2).rotate(L);
                p.d.setInterpolationDelay(0); p.d.setInterpolationDuration(3);
                p.d.setTransformation(new Transformation(ck.sub(half), L, new Vector3f(p.w * k, p.h * k, p.dp * k), new Quaternionf())); }
        }
        float height() { float h = 0; for (Part p : parts) h = Math.max(h, p.cy + p.h / 2); return h; }
        void glow(String group, boolean on) { for (Part p : parts) if (p.d != null && p.d.isValid() && p.group.equals(group)) { p.d.setGlowing(on); if (on) p.d.setGlowColorOverride(Color.fromRGB(255, 215, 80)); } }
        void breakGroup(String group) { for (Part p : parts) if (p.d != null && p.group.equals(group)) { if (p.d.isValid()) { w.spawnParticle(Particle.BLOCK, p.d.getLocation().add(0, p.cy * k, 0), 12, p.w / 2, p.h / 2, p.dp / 2, Bukkit.createBlockData(p.m)); p.d.remove(); } p.d = null; } }
        void remove() { for (Part p : parts) if (p.d != null && p.d.isValid()) p.d.remove(); }
    }
}
