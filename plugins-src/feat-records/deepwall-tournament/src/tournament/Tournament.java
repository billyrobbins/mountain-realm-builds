package tournament;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.sign.Side;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Piglin;
import org.bukkit.entity.PiglinBrute;
import org.bukkit.entity.Pillager;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * DeepwallTournament: a solo five-round mob tournament that teaches the Deepwall kits (rounds 1-4 in the four duel pits,
 * round 5 a champion in the Crucible), plus a permanent crowd of spectators in the Crucible stands that reacts to the
 * tournament and to real duels.
 */
public final class Tournament extends JavaPlugin implements Listener {

    // ------------------------------------------------------------------ state
    private World world;
    private final Random rnd = new Random();
    private final NamespacedKey crowdKey = new NamespacedKey("deepwalltournament", "crowd");
    private final NamespacedKey mobKey = new NamespacedKey("deepwalltournament", "mob");
    private boolean spawning = false;

    // crucible geometry (model coordinates of the build: see gen.js)
    private static final double SCX = -10035, SCZ = -3215, CZ = -25, CA = 46, CB = 34;
    private double cenX, cenZ, floorY;
    private double[] crucBox; // minX,minY,minZ,maxX,maxY,maxZ

    // crowd
    private final List<double[]> seats = new ArrayList<>(); // x,y,z,yaw,type(0 villager,1 banner stand)
    private final Map<Integer, UUID> crowd = new HashMap<>();
    private double hype = 0;
    private int lastBoxCount = 0;
    private int tickNo = 0;

    // runs
    private final Map<UUID, Run> runs = new HashMap<>();
    private final Map<String, UUID> pitOwner = new HashMap<>();
    private File saveDir;
    private YamlConfiguration records;
    private File recordsFile;
    private List<Round> rounds = new ArrayList<>();

    private enum State { WAITING, COUNTDOWN, FIGHT, DONE }

    private static final class Round {
        String key, title, tip, pit;
        double[] player;          // x,y,z,yaw
        double[] mobBase;         // x,y,z
        double[] box;             // minX,minY,minZ,maxX,maxY,maxZ
        double spreadX, spreadZ;  // how to spread several mobs
    }

    private final class Run {
        Player p;
        int round = 0;           // index into rounds
        State state = State.WAITING;
        int count = 0;           // countdown or fight seconds
        long startMs;
        final List<UUID> mobs = new ArrayList<>();
        UUID champion;
        boolean phase2;
        double hurt;             // health lost in the current round
        BossBar bar;
        BukkitTask task;
        boolean waitingMsg;
        int waitSecs;
    }

    // ------------------------------------------------------------------ lifecycle
    @Override
    public void onEnable() {
        saveDefaultConfig();
        world = Bukkit.getWorld(getConfig().getString("world", "world"));
        if (world == null) { getLogger().severe("World not found"); setEnabled(false); return; }
        saveDir = new File(getDataFolder(), "saved");
        saveDir.mkdirs();
        recordsFile = new File(getDataFolder(), "records.yml");
        records = YamlConfiguration.loadConfiguration(recordsFile);
        loadSettings();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::crowdTick, 40L, 10L);
        Bukkit.getScheduler().runTaskTimer(this, this::ensureCrowd, 100L, 100L);
        getLogger().info("DeepwallTournament: " + rounds.size() + " rounds, " + seats.size() + " seats");
    }

    @Override
    public void onDisable() {
        for (Run r : new ArrayList<>(runs.values())) endRun(r, false);
        removeCrowd();
    }

    private void loadSettings() {
        reloadConfig();
        cenX = getConfig().getDouble("crucible.center-x");
        cenZ = getConfig().getDouble("crucible.center-z");
        floorY = getConfig().getDouble("crucible.floor-y");
        crucBox = box(getConfig().getDoubleList("crucible.box"));
        rounds.clear();
        ConfigurationSection rs = getConfig().getConfigurationSection("rounds");
        if (rs != null) for (String k : rs.getKeys(false)) {
            ConfigurationSection s = rs.getConfigurationSection(k);
            Round r = new Round();
            r.key = k; r.title = s.getString("title"); r.tip = s.getString("tip", ""); r.pit = s.getString("pit");
            r.player = arr(s.getDoubleList("player")); r.mobBase = arr(s.getDoubleList("mob"));
            r.box = box(s.getDoubleList("box"));
            r.spreadX = s.getDouble("spread-x", 0); r.spreadZ = s.getDouble("spread-z", 0);
            rounds.add(r);
        }
        loadSeats();
    }

    private static double[] arr(List<Double> l) { double[] a = new double[l.size()]; for (int i = 0; i < a.length; i++) a[i] = l.get(i); return a; }
    private static double[] box(List<Double> l) {
        double[] a = arr(l);
        return new double[]{Math.min(a[0], a[3]), Math.min(a[1], a[4]), Math.min(a[2], a[5]), Math.max(a[0], a[3]) + 1, Math.max(a[1], a[4]) + 1, Math.max(a[2], a[5]) + 1};
    }
    private static boolean in(double[] b, Location l, double pad) {
        return l.getX() >= b[0] - pad && l.getX() <= b[3] + pad && l.getY() >= b[1] - pad && l.getY() <= b[4] + 6 + pad && l.getZ() >= b[2] - pad && l.getZ() <= b[5] + pad;
    }

    private static Component txt(String s) { return LegacyComponentSerializer.legacyAmpersand().deserialize(s); }
    private void tell(Player p, String s) { p.sendMessage(txt("&6[Tournament] &f" + s)); }

    // ------------------------------------------------------------------ crowd: seats
    private double cdist(double mx, double mz) {
        double dx = mx, dz = mz - CZ, r = Math.hypot(dx, dz);
        if (r < .01) return -CB;
        double c = dx / r, s = dz / r;
        return r - CA * CB / Math.hypot(CB * c, CA * s);
    }

    private void loadSeats() {
        seats.clear();
        File f = new File(getDataFolder(), "seats.yml");
        if (!f.exists()) generateSeats(f);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        for (String s : y.getStringList("seats")) {
            String[] p = s.split(",");
            seats.add(new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]), Double.parseDouble(p[4])});
        }
    }

    private void generateSeats(File f) {
        Random r = new Random(1234);
        List<double[]> cand = new ArrayList<>();
        for (int wx = (int) cenX - 40; wx <= cenX + 40; wx++) for (int wz = (int) cenZ - 55; wz <= cenZ + 55; wz++) {
            double mx = SCZ - wz, mz = wx - SCX;               // model x, z (north = -z, east = +x)
            double d = cdist(mx, mz);
            if (d < 4.5 || d >= 28) continue;
            int row = (int) Math.floor(d);
            if ((row - 4) % getConfig().getInt("crowd.row-step", 2) != 0) continue;
            double dzm = mz - CZ, rr = Math.hypot(mx, dzm);
            double au = (Math.atan2(dzm, mx) + Math.PI) / (2 * Math.PI) * 16;
            if (Math.abs(au - Math.round(au)) * (2 * Math.PI / 16) * rr < 2.6) continue;    // aisle stairs
            if ((Math.abs(mx) <= 5 && Math.abs(dzm) > 20) || (Math.abs(dzm) <= 5 && Math.abs(mx) > 20)) continue; // gates
            Block b = world.getHighestBlockAt(wx, wz);
            int expect = 60 + ((row - 3) >> 1) + 32;
            if (b.getY() < expect - 2 || b.getY() > expect + 3) continue;
            double y = b.getY() + 1;
            if (b.getBlockData() instanceof Slab sl && sl.getType() == Slab.Type.BOTTOM) y = b.getY() + 0.5;
            cand.add(new double[]{wx + 0.5, y, wz + 0.5});
        }
        Collections.shuffle(cand, r);
        int target = getConfig().getInt("crowd.count", 300);
        double minGap = getConfig().getDouble("crowd.min-gap", 2.3);
        List<double[]> pick = new ArrayList<>();
        for (double[] c : cand) {
            if (pick.size() >= target) break;
            boolean ok = true;
            for (double[] q : pick) if (Math.abs(q[0] - c[0]) < minGap && Math.abs(q[2] - c[2]) < minGap) { ok = false; break; }
            if (ok) pick.add(c);
        }
        List<String> out = new ArrayList<>();
        int i = 0;
        int bannerEvery = getConfig().getInt("crowd.banner-every", 14);
        for (double[] c : pick) {
            double yaw = Math.toDegrees(Math.atan2(-(cenX - c[0]), (cenZ - c[2])));
            int type = (bannerEvery > 0 && i % bannerEvery == bannerEvery - 1) ? 1 : 0;
            out.add(c[0] + "," + c[1] + "," + c[2] + "," + yaw + "," + type);
            i++;
        }
        YamlConfiguration y = new YamlConfiguration();
        y.set("seats", out);
        try { y.save(f); } catch (IOException e) { getLogger().warning("seats save: " + e); }
        getLogger().info("Generated " + out.size() + " crowd seats from " + cand.size() + " candidates");
    }

    // ------------------------------------------------------------------ crowd: entities
    private void ensureCrowd() {
        boolean near = false;
        for (Player p : world.getPlayers()) if (p.getLocation().distanceSquared(new Location(world, cenX, floorY, cenZ)) < 150 * 150) { near = true; break; }
        if (!near) return;
        // strays
        java.util.Set<UUID> known = new java.util.HashSet<>(crowd.values());
        for (int cx = ((int) cenX - 60) >> 4; cx <= ((int) cenX + 60) >> 4; cx++) for (int cz = ((int) cenZ - 70) >> 4; cz <= ((int) cenZ + 70) >> 4; cz++) {
            if (!world.isChunkLoaded(cx, cz)) continue;
            for (Entity e : world.getChunkAt(cx, cz).getEntities())
                if (e.getPersistentDataContainer().has(crowdKey, PersistentDataType.BYTE) && !known.contains(e.getUniqueId())) e.remove();
        }
        for (int i = 0; i < seats.size(); i++) {
            double[] s = seats.get(i);
            UUID u = crowd.get(i);
            if (u != null) { Entity e = Bukkit.getEntity(u); if (e != null && e.isValid()) continue; }
            if (!world.isChunkLoaded((int) Math.floor(s[0]) >> 4, (int) Math.floor(s[2]) >> 4)) continue;
            Entity e = spawnSeat(s);
            if (e != null) crowd.put(i, e.getUniqueId()); else crowd.remove(i);
        }
    }

    private static final Villager.Profession[] PROFS = {Villager.Profession.ARMORER, Villager.Profession.BUTCHER, Villager.Profession.CARTOGRAPHER, Villager.Profession.CLERIC,
            Villager.Profession.FARMER, Villager.Profession.FISHERMAN, Villager.Profession.FLETCHER, Villager.Profession.LEATHERWORKER, Villager.Profession.LIBRARIAN,
            Villager.Profession.MASON, Villager.Profession.SHEPHERD, Villager.Profession.TOOLSMITH, Villager.Profession.WEAPONSMITH, Villager.Profession.NITWIT, Villager.Profession.NONE};
    private static final Villager.Type[] TYPES = {Villager.Type.PLAINS, Villager.Type.DESERT, Villager.Type.SAVANNA, Villager.Type.SNOW, Villager.Type.TAIGA, Villager.Type.SWAMP, Villager.Type.JUNGLE};

    private Entity spawnSeat(double[] s) {
        Location l = new Location(world, s[0], s[1], s[2], (float) s[3], 12f);
        spawning = true;
        try {
            if (s[4] == 0) {
                return world.spawn(l, Villager.class, v -> {
                    v.setAI(false); v.setSilent(true); v.setInvulnerable(true); v.setPersistent(false); v.setRemoveWhenFarAway(false);
                    v.setCollidable(false); v.setGravity(false);
                    v.setProfession(PROFS[rnd.nextInt(PROFS.length)]);
                    v.setVillagerType(TYPES[rnd.nextInt(TYPES.length)]);
                    if (rnd.nextInt(9) == 0) v.setBaby();
                    v.getPersistentDataContainer().set(crowdKey, PersistentDataType.BYTE, (byte) 1);
                });
            }
            return world.spawn(l, ArmorStand.class, a -> {
                a.setArms(true); a.setBasePlate(false); a.setInvulnerable(true); a.setGravity(false); a.setPersistent(false);
                boolean red = rnd.nextBoolean();
                Color col = red ? Color.fromRGB(0xB02E26) : Color.fromRGB(0x3C44AA);
                a.getEquipment().setChestplate(leather(Material.LEATHER_CHESTPLATE, col));
                a.getEquipment().setLeggings(leather(Material.LEATHER_LEGGINGS, col));
                a.getEquipment().setHelmet(leather(Material.LEATHER_HELMET, col));
                a.getEquipment().setItemInMainHand(new ItemStack(red ? Material.RED_BANNER : Material.BLUE_BANNER));
                a.setRightArmPose(new org.bukkit.util.EulerAngle(Math.toRadians(-150), 0, Math.toRadians(-10)));
                a.setLeftArmPose(new org.bukkit.util.EulerAngle(Math.toRadians(-20), 0, Math.toRadians(10)));
                a.getPersistentDataContainer().set(crowdKey, PersistentDataType.BYTE, (byte) 1);
            });
        } finally { spawning = false; }
    }

    private static ItemStack leather(Material m, Color c) {
        ItemStack it = new ItemStack(m);
        LeatherArmorMeta lm = (LeatherArmorMeta) it.getItemMeta();
        lm.setColor(c); it.setItemMeta(lm);
        return it;
    }

    private void removeCrowd() {
        for (UUID u : crowd.values()) { Entity e = Bukkit.getEntity(u); if (e != null) e.remove(); }
        crowd.clear();
    }

    private List<Entity> liveCrowd() {
        List<Entity> out = new ArrayList<>();
        for (UUID u : crowd.values()) { Entity e = Bukkit.getEntity(u); if (e != null && e.isValid()) out.add(e); }
        return out;
    }

    // ------------------------------------------------------------------ crowd: reactions
    private boolean playersNear(double dist) {
        Location c = new Location(world, cenX, floorY, cenZ);
        for (Player p : world.getPlayers()) if (p.getLocation().distanceSquared(c) < dist * dist) return true;
        return false;
    }

    private Location focus() {
        double sx = 0, sz = 0, sy = 0; int n = 0;
        for (Player p : world.getPlayers()) if (in(crucBox, p.getLocation(), 0)) { sx += p.getX(); sy += p.getY(); sz += p.getZ(); n++; }
        for (Run r : runs.values()) if (r.state == State.FIGHT && r.round == rounds.size() - 1)
            for (UUID u : r.mobs) { Entity e = Bukkit.getEntity(u); if (e != null && e.isValid()) { sx += e.getX(); sy += e.getY(); sz += e.getZ(); n++; } }
        if (n == 0) return new Location(world, cenX, floorY + 1, cenZ);
        return new Location(world, sx / n, sy / n + 1, sz / n);
    }

    private int boxPlayers() {
        int n = 0;
        for (Player p : world.getPlayers()) if (p.getGameMode() != org.bukkit.GameMode.SPECTATOR && in(crucBox, p.getLocation(), 0)) n++;
        return n;
    }

    private void crowdTick() {
        tickNo++;
        hype = Math.max(0, hype - 2.2);
        if (!playersNear(110)) return;
        int n = boxPlayers();
        int mobsIn = 0;
        for (Run r : runs.values()) if (r.state == State.FIGHT && r.round == rounds.size() - 1) mobsIn++;
        n += mobsIn;
        if (n >= 2 && lastBoxCount < 2) roar();
        lastBoxCount = n;
        List<Entity> all = liveCrowd();
        if (all.isEmpty()) return;
        Location f = focus();
        boolean fighting = n >= 1 && (n >= 2 || hype > 5);
        int budget = 22;
        for (Entity e : all) {
            Location el = e.getLocation();
            if (fighting && (tickNo % 2 == 0 || rnd.nextInt(3) == 0)) {
                Vector v = f.toVector().subtract(el.toVector());
                float yaw = (float) Math.toDegrees(Math.atan2(-v.getX(), v.getZ()));
                float pitch = (float) Math.toDegrees(-Math.atan2(v.getY(), Math.hypot(v.getX(), v.getZ())));
                if (e instanceof ArmorStand) e.setRotation(yaw, 0f);
                else { e.setRotation(yaw, Math.max(-20f, Math.min(35f, pitch))); if (e instanceof LivingEntity le) le.setBodyYaw(yaw); }
            }
            if (budget > 0 && hype > 18 && rnd.nextDouble() < hype / 520.0) {
                budget--;
                cheerAt(e, hype > 55);
            }
            if (budget > 0 && hype <= 5 && tickNo % 8 == 0 && rnd.nextInt(60) == 0 && playersNear(70)) {
                budget--;
                world.playSound(el, Sound.ENTITY_VILLAGER_AMBIENT, SoundCategory.NEUTRAL, 0.35f, 0.8f + rnd.nextFloat() * 0.5f);
            }
            if (e instanceof ArmorStand as && hype > 30 && rnd.nextInt(4) == 0)
                as.setRightArmPose(new org.bukkit.util.EulerAngle(Math.toRadians(-150 + rnd.nextInt(50)), 0, Math.toRadians(-20 + rnd.nextInt(30))));
        }
    }

    private void cheerAt(Entity e, boolean big) {
        Location l = e.getLocation().add(0, e instanceof ArmorStand ? 1.8 : 1.9, 0);
        if (e instanceof Villager) world.playSound(l, big && rnd.nextInt(3) == 0 ? Sound.ENTITY_VILLAGER_CELEBRATE : Sound.ENTITY_VILLAGER_YES, SoundCategory.NEUTRAL, 0.7f, 0.85f + rnd.nextFloat() * 0.4f);
        world.spawnParticle(Particle.HAPPY_VILLAGER, l, 3, 0.25, 0.2, 0.25, 0);
        if (big && rnd.nextInt(3) == 0) world.spawnParticle(Particle.NOTE, l.add(0, 0.4, 0), 1, 0.3, 0.1, 0.3, rnd.nextDouble());
    }

    private void burst(double add, double portion, boolean sound) {
        hype = Math.min(100, hype + add);
        if (!playersNear(110)) return;
        int budget = 60;
        for (Entity e : liveCrowd()) {
            if (budget <= 0) break;
            if (rnd.nextDouble() < portion) { budget--; cheerAt(e, true); }
        }
        if (sound) world.playSound(new Location(world, cenX, floorY + 12, cenZ), Sound.ENTITY_VILLAGER_CELEBRATE, SoundCategory.NEUTRAL, 3f, 0.9f);
    }

    private void roar() { burst(35, 0.35, true); fireworks(2); }
    private void killCheer() { burst(30, 0.45, true); fireworks(2); }
    private void megaCheer() {
        burst(100, 1.0, true);
        fireworks(10);
        Bukkit.getScheduler().runTaskLater(this, () -> fireworks(8), 40L);
        Bukkit.getScheduler().runTaskLater(this, () -> burst(80, 0.8, true), 50L);
    }
    private void boo() {
        hype = Math.max(hype, 10);
        int budget = 40;
        for (Entity e : liveCrowd()) if (budget > 0 && e instanceof Villager && rnd.nextInt(3) == 0) {
            budget--;
            world.playSound(e.getLocation(), Sound.ENTITY_VILLAGER_NO, SoundCategory.NEUTRAL, 0.8f, 0.8f + rnd.nextFloat() * 0.3f);
        }
    }

    private void fireworks(int n) {
        if (!playersNear(110)) return;
        Color[] cols = {Color.RED, Color.ORANGE, Color.YELLOW, Color.WHITE, Color.AQUA, Color.fromRGB(0xFFD700)};
        for (int i = 0; i < n; i++) {
            double a = rnd.nextDouble() * Math.PI * 2;
            double x = cenX + Math.cos(a) * (CB + 16), z = cenZ + Math.sin(a) * (CA + 16);
            Location l = new Location(world, x, floorY + 24, z);
            Color c = cols[rnd.nextInt(cols.length)];
            Firework fw = world.spawn(l, Firework.class, w -> {
                FireworkMeta m = w.getFireworkMeta();
                m.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE).withColor(c).withFade(Color.WHITE).flicker(true).trail(true).build());
                m.setPower(0);
                w.setFireworkMeta(m);
                w.setSilent(false);
            });
            Bukkit.getScheduler().runTaskLater(this, fw::detonate, 3L + rnd.nextInt(10));
        }
    }

    // ------------------------------------------------------------------ crowd: events
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSpawn(CreatureSpawnEvent e) {
        if (spawning && e.isCancelled()) e.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAnyDamage(EntityDamageEvent e) {
        Entity v = e.getEntity();
        if (!(v instanceof LivingEntity le)) return;
        if (!in(crucBox, v.getLocation(), 0)) return;
        if (!(v instanceof Player) && !v.getPersistentDataContainer().has(mobKey, PersistentDataType.STRING)) return;
        hype = Math.min(100, hype + Math.min(9, e.getFinalDamage() * 1.3));
        if (le.getHealth() - e.getFinalDamage() <= 0) killCheer();
    }

    // ------------------------------------------------------------------ tournament: gear
    private ItemStack it(Material m, int n, Object... ench) {
        ItemStack s = new ItemStack(m, n);
        ItemMeta meta = s.getItemMeta();
        for (int i = 0; i + 1 < ench.length; i += 2) meta.addEnchant((Enchantment) ench[i], (Integer) ench[i + 1], true);
        meta.setUnbreakable(true);
        s.setItemMeta(meta);
        return s;
    }

    private void giveKit(Player p, int round) {
        var inv = p.getInventory();
        inv.clear();
        inv.setArmorContents(new ItemStack[4]);
        Enchantment prot = Enchantment.PROTECTION, sharp = Enchantment.SHARPNESS, power = Enchantment.POWER;
        switch (round) {
            case 0 -> { // Sword Pit
                inv.setArmorContents(new ItemStack[]{it(Material.IRON_BOOTS, 1), it(Material.IRON_LEGGINGS, 1), it(Material.IRON_CHESTPLATE, 1), it(Material.IRON_HELMET, 1)});
                inv.setItem(0, it(Material.IRON_SWORD, 1));
                inv.setItem(1, it(Material.GOLDEN_CARROT, 24));
                inv.setItemInOffHand(it(Material.SHIELD, 1));
            }
            case 1 -> { // Archery Pit
                inv.setArmorContents(new ItemStack[]{it(Material.CHAINMAIL_BOOTS, 1), it(Material.IRON_LEGGINGS, 1), it(Material.IRON_CHESTPLATE, 1), it(Material.IRON_HELMET, 1)});
                inv.setItem(0, it(Material.BOW, 1, power, 2));
                inv.setItem(1, it(Material.STONE_SWORD, 1));
                inv.setItem(2, new ItemStack(Material.GOLDEN_CARROT, 24));
                inv.setItem(8, new ItemStack(Material.ARROW, 64));
                inv.setItemInOffHand(it(Material.SHIELD, 1));
            }
            case 2 -> { // Mace Pit
                inv.setArmorContents(new ItemStack[]{it(Material.DIAMOND_BOOTS, 1, prot, 2), it(Material.DIAMOND_LEGGINGS, 1, prot, 2), it(Material.DIAMOND_CHESTPLATE, 1, prot, 2), it(Material.DIAMOND_HELMET, 1, prot, 2)});
                inv.setItem(0, it(Material.MACE, 1));
                inv.setItem(1, it(Material.DIAMOND_SWORD, 1));
                inv.setItem(2, new ItemStack(Material.WIND_CHARGE, 24));
                inv.setItem(3, new ItemStack(Material.GOLDEN_CARROT, 24));
                inv.setItemInOffHand(it(Material.SHIELD, 1));
            }
            case 3 -> { // Netherite Pit
                inv.setArmorContents(new ItemStack[]{it(Material.NETHERITE_BOOTS, 1, prot, 3), it(Material.NETHERITE_LEGGINGS, 1, prot, 3), it(Material.NETHERITE_CHESTPLATE, 1, prot, 3), it(Material.NETHERITE_HELMET, 1, prot, 3)});
                inv.setItem(0, it(Material.NETHERITE_SWORD, 1, sharp, 3));
                inv.setItem(1, new ItemStack(Material.GOLDEN_APPLE, 6));
                inv.setItemInOffHand(it(Material.SHIELD, 1));
            }
            default -> { // Crucible final
                inv.setArmorContents(new ItemStack[]{it(Material.NETHERITE_BOOTS, 1, prot, 4), it(Material.NETHERITE_LEGGINGS, 1, prot, 4), it(Material.NETHERITE_CHESTPLATE, 1, prot, 4), it(Material.NETHERITE_HELMET, 1, prot, 4)});
                inv.setItem(0, it(Material.NETHERITE_SWORD, 1, sharp, 4));
                inv.setItem(1, it(Material.BOW, 1, power, 4));
                inv.setItem(2, new ItemStack(Material.GOLDEN_APPLE, 8));
                inv.setItem(3, new ItemStack(Material.ENDER_PEARL, 2));
                inv.setItem(8, new ItemStack(Material.ARROW, 64));
                inv.setItemInOffHand(it(Material.SHIELD, 1));
            }
        }
        inv.setHeldItemSlot(0);
        p.updateInventory();
    }

    // ------------------------------------------------------------------ tournament: inventory save
    private void saveInv(Player p) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("contents", p.getInventory().getContents());
        y.set("armor", p.getInventory().getArmorContents());
        y.set("offhand", p.getInventory().getItemInOffHand());
        y.set("gamemode", p.getGameMode().name());
        try { y.save(new File(saveDir, p.getUniqueId() + ".yml")); } catch (IOException e) { getLogger().warning("inv save " + e); }
    }

    private boolean restoreInv(Player p) {
        File f = new File(saveDir, p.getUniqueId() + ".yml");
        if (!f.exists()) return false;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        var inv = p.getInventory();
        inv.clear();
        List<?> c = y.getList("contents"); List<?> a = y.getList("armor");
        if (c != null) inv.setContents(c.toArray(new ItemStack[0]));
        if (a != null) inv.setArmorContents(a.toArray(new ItemStack[0]));
        ItemStack off = y.getItemStack("offhand");
        inv.setItemInOffHand(off == null ? new ItemStack(Material.AIR) : off);
        p.updateInventory();
        f.delete();
        return true;
    }

    // ------------------------------------------------------------------ tournament: flow
    private Location hall() {
        return new Location(world, getConfig().getDouble("hall.x"), getConfig().getDouble("hall.y"), getConfig().getDouble("hall.z"), (float) getConfig().getDouble("hall.yaw"), 0f);
    }

    private void startRun(Player p) {
        if (runs.containsKey(p.getUniqueId())) { tell(p, "&cYou are already in the tournament. /tournament quit to leave."); return; }
        if (p.getGameMode() != org.bukkit.GameMode.SURVIVAL && !p.isOp()) { tell(p, "&cSurvival mode only."); return; }
        if (rounds.size() < 2) { tell(p, "&cThe tournament is not set up."); return; }
        if (!pitFree(rounds.get(0).pit, p)) { tell(p, "&eThe first pit is busy right now. Try again in a minute."); return; }
        Run r = new Run();
        r.p = p; r.startMs = System.currentTimeMillis();
        saveInv(p);
        runs.put(p.getUniqueId(), r);
        incr("runs." + p.getUniqueId());
        records.set("name." + p.getUniqueId(), p.getName());
        saveRecords();
        p.setGameMode(org.bukkit.GameMode.SURVIVAL);
        r.bar = BossBar.bossBar(txt("&6Deepwall Tournament"), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
        p.showBossBar(r.bar);
        tell(p, "&aWelcome to the Deepwall Tournament. Five rounds, each harder. Lose a round and you start again from round 1.");
        r.task = Bukkit.getScheduler().runTaskTimer(this, () -> runTick(r), 20L, 20L);
        r.round = 0;
        beginRound(r);
    }

    private boolean pitFree(String pit, Player me) {
        UUID o = pitOwner.get(pit);
        if (o != null && !o.equals(me.getUniqueId()) && runs.containsKey(o)) return false;
        if (pit.equals("Crucible")) {
            for (Player q : world.getPlayers()) if (!q.equals(me) && !runs.containsKey(q.getUniqueId()) && in(crucBox, q.getLocation(), 0) && q.getGameMode() != org.bukkit.GameMode.SPECTATOR) return false;
        }
        return true;
    }

    private void beginRound(Run r) {
        Round rd = rounds.get(r.round);
        Player p = r.p;
        // wait for pit
        if (!pitFree(rd.pit, p)) {
            r.state = State.WAITING; r.waitSecs = 0;
            if (!r.waitingMsg) { tell(p, "&eThe " + rd.pit + " is busy. Hold on, you will go in as soon as it is free."); r.waitingMsg = true; }
            return;
        }
        r.waitingMsg = false;
        // release the previous pit
        pitOwner.values().removeIf(u -> u.equals(p.getUniqueId()));
        pitOwner.put(rd.pit, p.getUniqueId());
        r.state = State.COUNTDOWN; r.count = 5;
        for (UUID u : r.mobs) { Entity e = Bukkit.getEntity(u); if (e != null) e.remove(); }
        r.mobs.clear(); r.champion = null; r.phase2 = false; r.hurt = 0;
        Location pl = new Location(world, rd.player[0], rd.player[1], rd.player[2], (float) rd.player[3], 0f);
        p.teleport(pl);
        giveKit(p, r.round);
        heal(p);
        String head = r.round == rounds.size() - 1 ? "FINAL" : "Round " + (r.round + 1);
        p.showTitle(Title.title(txt("&6" + head), txt("&f" + rd.title), Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofSeconds(3), java.time.Duration.ofMillis(500))));
        if (!rd.tip.isEmpty()) tell(p, "&7Tip: " + rd.tip);
        r.bar.name(txt("&6" + head + " &f- " + rd.title)); r.bar.progress(1f); r.bar.color(BossBar.Color.YELLOW);
        if (r.round == rounds.size() - 1) { roar(); }
    }

    private void heal(Player p) {
        AttributeInstance mh = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(mh == null ? 20 : mh.getValue());
        p.setFoodLevel(20); p.setSaturation(20f); p.setFireTicks(0); p.setFallDistance(0);
        for (PotionEffect pe : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
    }

    private void runTick(Run r) {
        Player p = r.p;
        if (!p.isOnline()) { endRun(r, false); return; }
        Round rd = rounds.get(r.round);
        switch (r.state) {
            case WAITING -> {
                r.waitSecs++;
                if (pitFree(rd.pit, p)) beginRound(r);
                else if (r.waitSecs % 20 == 0) tell(p, "&eStill waiting for the " + rd.pit + "...");
            }
            case COUNTDOWN -> {
                if (r.count > 0) { p.sendActionBar(txt("&eFight starts in " + r.count)); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1.2f); r.count--; }
                else { spawnMobs(r); r.state = State.FIGHT; r.count = 0; p.playSound(p.getLocation(), Sound.EVENT_RAID_HORN, SoundCategory.MASTER, 1f, 1f); }
            }
            case FIGHT -> {
                r.count++;
                if (!in(rd.box, p.getLocation(), 3)) { p.teleport(new Location(world, rd.player[0], rd.player[1], rd.player[2], (float) rd.player[3], 0f)); tell(p, "&cStay inside the arena."); }
                int limit = getConfig().getInt("round-time-seconds", 300);
                if (r.count > limit) { tell(p, "&cOut of time."); defeat(r); return; }
                double hp = 0, max = 0; int alive = 0;
                for (UUID u : r.mobs) {
                    Entity e = Bukkit.getEntity(u);
                    if (e instanceof Mob m && m.isValid() && !m.isDead()) {
                        alive++; hp += m.getHealth();
                        AttributeInstance mh = m.getAttribute(Attribute.MAX_HEALTH); max += mh == null ? 20 : mh.getValue();
                        if (m.getTarget() == null || !m.getTarget().equals(p)) m.setTarget(p);
                    }
                }
                if (r.champion != null) championLogic(r);
                boolean championDead = r.champion != null && !(Bukkit.getEntity(r.champion) instanceof LivingEntity ce && ce.isValid() && !ce.isDead());
                if (max > 0) r.bar.progress((float) Math.max(0, Math.min(1, hp / max)));
                if (alive == 0 || championDead) roundCleared(r);
            }
            default -> { }
        }
    }

    private void championLogic(Run r) {
        Entity e = Bukkit.getEntity(r.champion);
        if (!(e instanceof Mob m) || !m.isValid()) return;
        AttributeInstance mh = m.getAttribute(Attribute.MAX_HEALTH);
        double max = mh == null ? 100 : mh.getValue();
        if (!r.phase2 && m.getHealth() < max * 0.5) {
            r.phase2 = true;
            r.bar.color(BossBar.Color.RED);
            r.p.showTitle(Title.title(txt("&4The Champion rages!"), txt("&7Two guards join the fight"), Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofSeconds(2), java.time.Duration.ofMillis(400))));
            m.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 600, 1, false, true));
            m.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 20 * 600, 0, false, true));
            world.playSound(m.getLocation(), Sound.ENTITY_WITHER_SPAWN, SoundCategory.HOSTILE, 1.2f, 1.2f);
            Round rd = rounds.get(r.round);
            for (int i = 0; i < 2; i++) {
                Location l = new Location(world, rd.mobBase[0] + (i == 0 ? -6 : 6), rd.mobBase[1], rd.mobBase[2] - 3);
                spawnMob(r, org.bukkit.entity.Husk.class, l, "&cChampion's Guard", 40, 1, 0.3, h -> {
                    gear(h, Material.IRON_HELMET, Material.IRON_CHESTPLATE, null, null, null);
                });
            }
            burst(60, 0.6, true);
        }
    }

    private void roundCleared(Run r) {
        Player p = r.p;
        for (UUID u : r.mobs) { Entity e = Bukkit.getEntity(u); if (e != null) e.remove(); }
        r.mobs.clear();
        r.state = State.DONE;
        boolean last = r.round == rounds.size() - 1;
        if (last) { victory(r); return; }
        p.showTitle(Title.title(txt("&aRound " + (r.round + 1) + " cleared"), txt("&7Next: " + rounds.get(r.round + 1).title), Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofSeconds(2), java.time.Duration.ofMillis(400))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        set("best." + p.getUniqueId(), Math.max(records.getInt("best." + p.getUniqueId(), 0), r.round + 1));
        heal(p);
        r.bar.progress(1f);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!runs.containsKey(p.getUniqueId()) || runs.get(p.getUniqueId()) != r || !p.isOnline()) return;
            r.round++;
            beginRound(r);
        }, 80L);
    }

    private void victory(Run r) {
        Player p = r.p;
        long secs = (System.currentTimeMillis() - r.startMs) / 1000;
        String id = p.getUniqueId().toString();
        incr("wins." + id);
        if (r.hurt < 2.0) set("wallwarden." + id, true);
        set("best." + id, rounds.size());
        long prev = records.getLong("time." + id, Long.MAX_VALUE);
        boolean first = records.getInt("wins." + id) == 1;
        if (secs < prev) set("time." + id, secs);
        saveRecords();
        p.showTitle(Title.title(txt("&6&lChampion of Deepwall"), txt("&fTime " + secs / 60 + "m " + secs % 60 + "s"), Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofSeconds(5), java.time.Duration.ofSeconds(1))));
        Bukkit.broadcast(txt("&6[Deepwall] &f" + p.getName() + " has won the Deepwall Tournament in " + secs / 60 + "m " + secs % 60 + "s!"));
        megaCheer();
        for (String c : getConfig().getStringList("win-commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
        if (first) for (String c : getConfig().getStringList("first-win-commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
        Bukkit.getScheduler().runTaskLater(this, () -> { if (runs.get(p.getUniqueId()) == r) endRun(r, true); }, 20L * 8);
    }

    private void defeat(Run r) {
        Player p = r.p;
        boolean last = r.round == rounds.size() - 1;
        p.showTitle(Title.title(txt("&cDefeated"), txt("&7You fell in " + (last ? "the final" : "round " + (r.round + 1)) + ". Start again from round 1."), Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofSeconds(3), java.time.Duration.ofMillis(500))));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_DEATH, 1f, 0.7f);
        if (last) boo();
        endRun(r, false);
    }

    private void endRun(Run r, boolean won) {
        runs.remove(r.p.getUniqueId());
        pitOwner.values().removeIf(u -> u.equals(r.p.getUniqueId()));
        if (r.task != null) r.task.cancel();
        for (UUID u : r.mobs) { Entity e = Bukkit.getEntity(u); if (e != null) e.remove(); }
        r.mobs.clear();
        Player p = r.p;
        if (r.bar != null) p.hideBossBar(r.bar);
        if (p.isOnline()) {
            p.setFireTicks(0);
            for (PotionEffect pe : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
            restoreInv(p);
            heal(p);
            p.teleport(hall());
        }
        r.state = State.DONE;
    }

    // ------------------------------------------------------------------ tournament: mobs
    private <T extends Mob> T spawnMob(Run r, Class<T> cls, Location l, String name, double health, double damage, double speed, Consumer<T> extra) {
        spawning = true;
        try {
            T m = world.spawn(l, cls, e -> {
                e.setPersistent(false); e.setRemoveWhenFarAway(false); e.setCanPickupItems(false);
                e.customName(txt(name)); e.setCustomNameVisible(true);
                e.getPersistentDataContainer().set(mobKey, PersistentDataType.STRING, r.p.getUniqueId().toString());
                attr(e, Attribute.MAX_HEALTH, health);
                e.setHealth(health);
                attr(e, Attribute.ATTACK_DAMAGE, damage);
                attr(e, Attribute.MOVEMENT_SPEED, speed);
                attr(e, Attribute.FOLLOW_RANGE, 64);
                if (extra != null) extra.accept(e);
            });
            if (m != null) { r.mobs.add(m.getUniqueId()); m.setTarget(r.p); }
            return m;
        } finally { spawning = false; }
    }

    private static void attr(LivingEntity e, Attribute a, double v) {
        AttributeInstance ai = e.getAttribute(a);
        if (ai != null) ai.setBaseValue(v);
    }

    private ItemStack mobItem(Material m, Object... ench) {
        ItemStack s = new ItemStack(m);
        ItemMeta meta = s.getItemMeta();
        for (int i = 0; i + 1 < ench.length; i += 2) meta.addEnchant((Enchantment) ench[i], (Integer) ench[i + 1], true);
        meta.setUnbreakable(true);
        s.setItemMeta(meta);
        return s;
    }

    private void gear(Mob m, Material helm, Material chest, Material legs, Material boots, Material hand) {
        var eq = m.getEquipment();
        if (helm != null) eq.setHelmet(mobItem(helm));
        if (chest != null) eq.setChestplate(mobItem(chest));
        if (legs != null) eq.setLeggings(mobItem(legs));
        if (boots != null) eq.setBoots(mobItem(boots));
        if (hand != null) eq.setItemInMainHand(mobItem(hand));
        eq.setHelmetDropChance(0); eq.setChestplateDropChance(0); eq.setLeggingsDropChance(0); eq.setBootsDropChance(0);
        eq.setItemInMainHandDropChance(0); eq.setItemInOffHandDropChance(0);
    }

    private Location mobLoc(Round rd, int i, int n) {
        double t = n <= 1 ? 0 : (i - (n - 1) / 2.0);
        return new Location(world, rd.mobBase[0] + rd.spreadX * t, rd.mobBase[1], rd.mobBase[2] + rd.spreadZ * t, 0f, 0f);
    }

    private void spawnMobs(Run r) {
        Round rd = rounds.get(r.round);
        double hm = getConfig().getDouble("difficulty", 1.0);
        switch (r.round) {
            case 0 -> { for (int i = 0; i < 2; i++) spawnMob(r, org.bukkit.entity.Husk.class, mobLoc(rd, i, 2), "&cZombie Brute", 28 * hm, 5, 0.27, h -> gear(h, Material.IRON_HELMET, Material.CHAINMAIL_CHESTPLATE, null, null, null)); }
            case 1 -> { for (int i = 0; i < 2; i++) spawnMob(r, org.bukkit.entity.Skeleton.class, mobLoc(rd, i, 2), "&cSkeleton Archer", 24 * hm, 2, 0.25, s -> {
                gear(s, Material.IRON_HELMET, Material.IRON_CHESTPLATE, Material.CHAINMAIL_LEGGINGS, null, Material.BOW);
                s.getEquipment().setItemInMainHand(mobItem(Material.BOW, Enchantment.POWER, 1));
            }); }
            case 2 -> { for (int i = 0; i < 3; i++) spawnMob(r, Pillager.class, mobLoc(rd, i, 3), "&cPillager", 24 * hm, 3, 0.3, p -> {
                gear(p, Material.IRON_HELMET, null, null, null, Material.CROSSBOW);
                p.setCanJoinRaid(false); p.setPatrolLeader(false);
            }); }
            case 3 -> spawnMob(r, org.bukkit.entity.Vindicator.class, mobLoc(rd, 0, 1), "&cVindicator Duelist", 70 * hm, 1, 0.4, v -> {
                gear(v, Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS, Material.NETHERITE_SWORD);
                v.setJohnny(false); v.setCanJoinRaid(false); v.setPatrolLeader(false);
                attr(v, Attribute.KNOCKBACK_RESISTANCE, 0.3);
            });
            default -> {
                PiglinBrute c = spawnMob(r, PiglinBrute.class, mobLoc(rd, 0, 1), "&6&lThe Champion of Deepwall", 160 * hm, 1.5, 0.38, b -> {
                    gear(b, Material.NETHERITE_HELMET, Material.NETHERITE_CHESTPLATE, Material.NETHERITE_LEGGINGS, Material.NETHERITE_BOOTS, Material.NETHERITE_SWORD);
                    b.setImmuneToZombification(true);
                    attr(b, Attribute.KNOCKBACK_RESISTANCE, 0.6);
                });
                if (c != null) r.champion = c.getUniqueId();
            }
        }
        for (UUID u : r.mobs) { Entity e = Bukkit.getEntity(u); if (e instanceof Mob m) m.setTarget(r.p); }
    }

    // ------------------------------------------------------------------ tournament: events
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Run r = runs.get(p.getUniqueId());
        if (r == null) return;
        if (r.state != State.FIGHT) { e.setCancelled(true); return; }
        if (p.getHealth() - e.getFinalDamage() <= 0.5) { e.setCancelled(true); defeat(r); }
        else if (!e.isCancelled()) r.hurt += e.getFinalDamage();
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onMobHit(EntityDamageByEntityEvent e) {
        String owner = e.getEntity().getPersistentDataContainer().get(mobKey, PersistentDataType.STRING);
        if (owner == null) return;
        Entity d = e.getDamager();
        if (d instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Entity s) d = s;
        if (d instanceof Player pl && !pl.getUniqueId().toString().equals(owner)) e.setCancelled(true);
        else if (!(d instanceof Player) && d.getPersistentDataContainer().has(mobKey, PersistentDataType.STRING)) e.setCancelled(true); // mobs do not hurt each other
    }

    @EventHandler
    public void onMobTarget(EntityTargetEvent e) {
        String owner = e.getEntity().getPersistentDataContainer().get(mobKey, PersistentDataType.STRING);
        if (owner == null || e.getTarget() == null) return;
        if (!(e.getTarget() instanceof Player p) || !p.getUniqueId().toString().equals(owner)) e.setCancelled(true);
    }

    @EventHandler
    public void onMobDeath(EntityDeathEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(mobKey, PersistentDataType.STRING)) { e.getDrops().clear(); e.setDroppedExp(0); }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!runs.containsKey(p.getUniqueId()) || p.isOp()) return;
        String c = e.getMessage().toLowerCase().substring(1).split(" ")[0];
        if (c.contains(":")) c = c.substring(c.indexOf(':') + 1);
        if (getConfig().getStringList("allowed-commands").contains(c)) return;
        e.setCancelled(true);
        tell(p, "&cYou can only use /tournament quit while you are in the tournament.");
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) { if (runs.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) { if (runs.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) { if (runs.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Run r = runs.get(e.getPlayer().getUniqueId());
        if (r != null) endRun(r, false);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (new File(saveDir, p.getUniqueId() + ".yml").exists() && !runs.containsKey(p.getUniqueId())) {
            Bukkit.getScheduler().runTaskLater(this, () -> { if (restoreInv(p)) { heal(p); p.teleport(hall()); tell(p, "Your items are back."); } }, 20L);
        }
    }

    @EventHandler
    public void onSign(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getHand() != EquipmentSlot.HAND) return;
        if (!(e.getClickedBlock().getState() instanceof Sign s)) return;
        String l = LegacyComponentSerializer.legacySection().serialize(s.getSide(Side.FRONT).line(0)).replaceAll("\u00a7.", "").trim();
        if (!l.equalsIgnoreCase("[Tournament]")) return;
        e.setCancelled(true);
        startRun(e.getPlayer());
    }

    // ------------------------------------------------------------------ records
    private void incr(String k) { records.set(k, records.getInt(k, 0) + 1); saveRecords(); }
    private void set(String k, Object v) { records.set(k, v); saveRecords(); }
    private void saveRecords() { try { records.save(recordsFile); } catch (IOException e) { getLogger().warning("records " + e); } }

    // ------------------------------------------------------------------ commands
    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "help" : a[0].toLowerCase();
        boolean op = s.hasPermission("deepwall.admin");
        switch (sub) {
            case "start" -> { if (s instanceof Player p) startRun(p); else s.sendMessage("players only"); }
            case "quit", "leave" -> {
                if (s instanceof Player p) { Run r = runs.get(p.getUniqueId()); if (r == null) tell(p, "You are not in the tournament."); else { tell(p, "You left the tournament."); endRun(r, false); } }
            }
            case "top" -> top(s);
            case "me", "stats" -> {
                if (s instanceof Player p) {
                    String id = p.getUniqueId().toString();
                    tell(p, "Wins " + records.getInt("wins." + id) + ", attempts " + records.getInt("runs." + id) + ", furthest round " + records.getInt("best." + id)
                            + (records.contains("time." + id) ? ", best time " + records.getLong("time." + id) / 60 + "m " + records.getLong("time." + id) % 60 + "s" : ""));
                }
            }
            case "reload" -> { if (!op) return deny(s); loadSettings(); s.sendMessage("reloaded"); }
            case "stop" -> {
                if (!op) return deny(s);
                if (a.length < 2) { s.sendMessage("/tournament stop <player>"); return true; }
                Player t = Bukkit.getPlayerExact(a[1]);
                Run r = t == null ? null : runs.get(t.getUniqueId());
                if (r == null) s.sendMessage("not running"); else { endRun(r, false); s.sendMessage("stopped"); }
            }
            case "crowd" -> {
                if (!op) return deny(s);
                String m = a.length > 1 ? a[1].toLowerCase() : "";
                switch (m) {
                    case "regen" -> { removeCrowd(); new File(getDataFolder(), "seats.yml").delete(); loadSeats(); ensureCrowd(); s.sendMessage("seats " + seats.size()); }
                    case "respawn" -> { removeCrowd(); ensureCrowd(); s.sendMessage("crowd " + crowd.size()); }
                    case "remove" -> { removeCrowd(); s.sendMessage("removed"); }
                    case "cheer" -> { killCheer(); s.sendMessage("cheer"); }
                    case "roar" -> { roar(); s.sendMessage("roar"); }
                    case "boo" -> { boo(); s.sendMessage("boo"); }
                    case "win" -> { megaCheer(); s.sendMessage("mega cheer"); }
                    case "hype" -> { hype = a.length > 2 ? Double.parseDouble(a[2]) : 50; s.sendMessage("hype " + hype); }
                    default -> s.sendMessage("seats " + seats.size() + ", live " + liveCrowd().size() + ", hype " + (int) hype + ". /tournament crowd regen|respawn|remove|cheer|roar|boo|win|hype <n>");
                }
            }
            case "sign" -> {
                if (!op) return deny(s);
                if (a.length < 4) { s.sendMessage("/tournament sign <x> <y> <z>  (an existing sign block)"); return true; }
                Block b = world.getBlockAt(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                if (!(b.getState() instanceof Sign sg)) { s.sendMessage("no sign there"); return true; }
                var side = sg.getSide(Side.FRONT);
                side.line(0, txt("&0[Tournament]")); side.line(1, txt("&6Deepwall")); side.line(2, txt("&0Right-click")); side.line(3, txt("&0to begin"));
                // the first line must read [Tournament] in plain text, colours are fine
                sg.setWaxed(true); sg.update();
                s.sendMessage("sign set");
            }
            case "status" -> {
                s.sendMessage("runs " + runs.size() + ", crowd " + liveCrowd().size() + "/" + seats.size() + ", hype " + (int) hype);
                for (Run r : runs.values()) s.sendMessage(" " + r.p.getName() + " round " + (r.round + 1) + " " + r.state);
            }
            default -> s.sendMessage("/tournament start | quit | top | me" + (op ? " | stop <player> | crowd | sign x y z | status | reload" : ""));
        }
        return true;
    }

    private boolean deny(CommandSender s) { s.sendMessage("Operators only."); return true; }

    private void top(CommandSender s) {
        List<String> ids = new ArrayList<>();
        ConfigurationSection w = records.getConfigurationSection("wins");
        if (w != null) ids.addAll(w.getKeys(false));
        ids.sort((x, y) -> {
            int c = Integer.compare(records.getInt("wins." + y), records.getInt("wins." + x));
            return c != 0 ? c : Long.compare(records.getLong("time." + x, Long.MAX_VALUE), records.getLong("time." + y, Long.MAX_VALUE));
        });
        s.sendMessage(txt("&6Deepwall Tournament, champions"));
        if (ids.isEmpty()) s.sendMessage(txt("&7Nobody has won yet."));
        for (int i = 0; i < Math.min(10, ids.size()); i++) {
            String id = ids.get(i); long t = records.getLong("time." + id, 0);
            s.sendMessage(txt("&e" + (i + 1) + ". &f" + records.getString("name." + id, id) + " &7- " + records.getInt("wins." + id) + " wins, best " + t / 60 + "m " + t % 60 + "s"));
        }
    }
}
