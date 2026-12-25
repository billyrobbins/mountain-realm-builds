package deep;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Powerable;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The run under Duskspire (story chapter 12). One party at a time goes down the stair in the Drowned Cistern:
 * the Six Fires, the Broken Span, the Long Dark, the Weaver's tunnels, then the hall of the Three.
 * Everything is driven by where the party's players are, so stragglers can catch up through what is already open.
 * All coordinates in this file are MODEL coordinates (world = model + offset from config.yml).
 */
public class DuskspireDeep extends JavaPlugin implements Listener {
    static final String TAG = "dsdeep";
    int OX, OY, OZ;
    World w;
    YamlConfiguration spots, rec;
    File recFile;
    NamespacedKey FLARE;
    final Random rnd = new Random();

    // ---- places (model coordinates) ----
    List<int[]> fireBr, frieze, levers, spans, lamps, forks, hallBr, three;
    String[] signs;
    int[] fireDoor, webBox, shardAt, stairTop;
    final Map<String, int[]> nodes = new HashMap<>();
    final Map<String, List<String>> adj = new HashMap<>();
    String cutA, cutB;
    static final int FX0 = 85, FX1 = 97, FZ0 = -35, FZ1 = 9;          // the Long Dark: every walkable tile between the walls
    static final double[] TOP = {-9.5, 77, -49.0};                       // head of the stair in the Cistern
    static final double[][] STATION = {{-10.5, 77, -47.5, 200}, {15.5, 59, -50.5, 90}, {41.5, 59, -47.5, 120}, {50.5, 59, -54.5, -90}, {78.5, 59, -48.5, 90}, {91.5, 59, 11.5, 0}, {88.5, 59, 22.5, -90}};

    Run run;
    int tick;
    final List<ArmorStand> stands = new ArrayList<>();
    boolean standsKneel;
    Figure idleWretch;
    final Map<UUID, double[]> respawnAt = new HashMap<>();
    final Map<UUID, Long> said = new HashMap<>();

    // ================= set-up =================
    @Override public void onEnable() {
        saveDefaultConfig();
        FLARE = new NamespacedKey(this, "flare");
        List<Integer> off = getConfig().getIntegerList("offset"); OX = off.get(0); OY = off.get(1); OZ = off.get(2);
        w = Bukkit.getWorld(getConfig().getString("world", "world"));
        try (Reader r = new InputStreamReader(getResource("spots.yml"), StandardCharsets.UTF_8)) { spots = YamlConfiguration.loadConfiguration(r); } catch (IOException e) { throw new RuntimeException(e); }
        fireBr = pts("fires.braziers"); frieze = pts("fires.frieze"); signs = spots.getStringList("fires.signs").toArray(new String[0]); fireDoor = arr("fires.door");
        levers = pts("span.levers"); spans = pts("span.spans"); lamps = pts("dark.lamps");
        forks = pts("maze.forks"); webBox = arr("maze.web"); hallBr = pts("hall.braziers"); three = pts("hall.three"); shardAt = arr("hall.shard"); stairTop = arr("hall.stairTop");
        for (String k : spots.getConfigurationSection("maze.nodes").getKeys(false)) { nodes.put(k, arr("maze.nodes." + k)); adj.put(k, new ArrayList<>()); }
        for (int[] l : pts("maze.links")) link(l[0] + "," + l[1], l[2] + "," + l[3]);
        List<int[]> cut = pts("maze.cut"); cutA = cut.get(0)[0] + "," + cut.get(0)[1]; cutB = cut.get(1)[0] + "," + cut.get(1)[1];
        recFile = new File(getDataFolder(), "records.yml"); rec = YamlConfiguration.loadConfiguration(recFile);
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, () -> { try { tick(); } catch (Throwable t) { getLogger().warning("tick: " + t); t.printStackTrace(); } }, 40L, 2L);
        getLogger().info("Under Duskspire ready: " + nodes.size() + " chambers, " + forks.size() + " forks, pasted=" + rec.getBoolean("pasted"));
    }
    @Override public void onDisable() { if (run != null) endRun(false); clearStands(); if (idleWretch != null) idleWretch.remove(); idleWretch = null; }

    void link(String a, String b) { if (!adj.get(a).contains(b)) adj.get(a).add(b); if (!adj.get(b).contains(a)) adj.get(b).add(a); }
    void unlink(String a, String b) { adj.get(a).remove(b); adj.get(b).remove(a); }
    @SuppressWarnings("unchecked") List<int[]> pts(String path) { List<int[]> out = new ArrayList<>(); for (Object o : spots.getList(path)) { List<Object> l = (List<Object>) o; int[] a = new int[l.size()]; for (int i = 0; i < a.length; i++) a[i] = ((Number) l.get(i)).intValue(); out.add(a); } return out; }
    int[] arr(String path) { List<Integer> l = spots.getIntegerList(path); int[] a = new int[l.size()]; for (int i = 0; i < a.length; i++) a[i] = l.get(i); return a; }
    Block blk(int x, int y, int z) { return w.getBlockAt(x + OX, y + OY, z + OZ); }
    Block blk(int[] p) { return blk(p[0], p[1], p[2]); }
    Location loc(double x, double y, double z) { return new Location(w, x + OX, y + OY, z + OZ); }
    Location loc(double x, double y, double z, float yaw) { return new Location(w, x + OX, y + OY, z + OZ, yaw, 0f); }
    Location mid(int[] p) { return loc(p[0] + .5, p[1], p[2] + .5); }
    double mx(Entity e) { return e.getLocation().getX() - OX; }
    double my(Entity e) { return e.getLocation().getY() - OY; }
    double mz(Entity e) { return e.getLocation().getZ() - OZ; }
    boolean here(Entity e) { return e.getWorld() == w; }
    boolean inUnder(Entity e) { if (!here(e)) return false; double x = mx(e), y = my(e), z = mz(e); return y >= 40 && y <= 73.5 && x >= -9 && x <= 100 && z >= -66 && z <= 62 && !(x < 9 && (z < -52 || z > -49)); }
    boolean inHall(Entity e) { if (!here(e)) return false; double x = mx(e), y = my(e), z = mz(e); return x >= 35 && x <= 70 && z >= -37 && z <= -3 && y >= 86.5 && y <= 93.5; }
    boolean inMaze(Entity e) { if (!here(e)) return false; double x = mx(e), y = my(e), z = mz(e); return x >= 33 && x <= 95 && z >= 19.5 && z <= 62 && y >= 50 && y <= 66; }
    String line(String k) { return getConfig().getString("lines." + k, ""); }
    void guide(Player p, String k) { p.sendMessage(line("guide") + line(k)); }
    void bar(Player p, String k) { p.sendActionBar(Component.text(line(k), NamedTextColor.GRAY)); }
    void sound(Location l, Sound s, float v, float pitch) { try { w.playSound(l, s, v, pitch); } catch (Throwable ignored) { } }
    void saveRec() { try { rec.save(recFile); } catch (IOException e) { getLogger().warning("records: " + e); } }
    int stageOf(UUID u) { return Math.max(1, rec.getInt("stage." + u, 1)); }
    void stage(Player p, int s) { if (stageOf(p.getUniqueId()) < s) { rec.set("stage." + p.getUniqueId(), s); saveRec(); } }
    boolean lit(Block b) { return b.getBlockData() instanceof Lightable l && l.isLit(); }
    void setLit(Block b, boolean on) { if (b.getBlockData() instanceof Lightable l && l.isLit() != on) { l.setLit(on); b.setBlockData(l, false); } }
    void fill(int x0, int y0, int z0, int x1, int y1, int z1, Material m) { for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) blk(x, y, z).setType(m, false); }
    boolean storyFlag(Player p, String flag) {
        if (flag == null || flag.isEmpty()) return true;
        File f = new File(getDataFolder().getParentFile(), getConfig().getString("story-players", "").replace("{uuid}", p.getUniqueId().toString()));
        return f.isFile() && YamlConfiguration.loadConfiguration(f).getStringList("flags").contains(flag);
    }

    // ================= the guide: a small crouched figure made of block displays =================
    final class Figure {
        final List<BlockDisplay> parts = new ArrayList<>(); final List<double[]> off = new ArrayList<>();
        Interaction click; double x, y, z; float yaw;
        Figure(double x, double y, double z, float yaw, boolean clickable) {
            this.x = x; this.y = y; this.z = z; this.yaw = yaw;
            add(Material.MUSHROOM_STEM, 0, .22, 0, .44, .36, .6, 7);          // back
            add(Material.MUSHROOM_STEM, 0, .52, .3, .36, .34, .36, 8);        // head
            add(Material.SEA_LANTERN, .09, .66, .475, .09, .09, .03, 15); add(Material.SEA_LANTERN, -.09, .66, .475, .09, .09, .03, 15);   // eyes
            add(Material.MUSHROOM_STEM, .27, 0, .2, .1, .42, .1, 7); add(Material.MUSHROOM_STEM, -.27, 0, .2, .1, .42, .1, 7);              // arms
            add(Material.MUSHROOM_STEM, .17, 0, -.22, .13, .26, .3, 7); add(Material.MUSHROOM_STEM, -.17, 0, -.22, .13, .26, .3, 7);        // legs
            add(Material.BROWN_WOOL, 0, .2, -.2, .46, .14, .28, 6);           // rag
            if (clickable) click = w.spawn(loc(x, y, z), Interaction.class, i -> { i.setInteractionWidth(1.2f); i.setInteractionHeight(1.1f); i.setPersistent(false); i.addScoreboardTag(TAG); });
        }
        void add(Material m, double ox, double oy, double oz, double sx, double sy, double sz, int light) {
            double a = Math.toRadians(yaw), c = Math.cos(a), s = Math.sin(a);
            BlockDisplay d = w.spawn(loc(x + ox * c - oz * s, y + oy, z + ox * s + oz * c, yaw), BlockDisplay.class, e -> { e.setPersistent(false); e.addScoreboardTag(TAG); e.setBlock(m.createBlockData());
                e.setTransformation(new Transformation(new Vector3f((float) (-sx / 2), 0f, (float) (-sz / 2)), new AxisAngle4f(), new Vector3f((float) sx, (float) sy, (float) sz), new AxisAngle4f()));
                e.setBrightness(new Display.Brightness(light, light)); e.setTeleportDuration(6); });
            parts.add(d); off.add(new double[]{ox, oy, oz});
        }
        void move(double nx, double ny, double nz, float nyaw) {
            x = nx; y = ny; z = nz; yaw = nyaw; double a = Math.toRadians(yaw), c = Math.cos(a), s = Math.sin(a);
            for (int i = 0; i < parts.size(); i++) { double[] o = off.get(i); Location l = loc(x + o[0] * c - o[2] * s, y + o[1], z + o[0] * s + o[2] * c, yaw); parts.get(i).teleport(l); }
            if (click != null) click.teleport(loc(x, y, z));
        }
        void puff() { try { w.spawnParticle(Particle.SMOKE, loc(x, y + .4, z), 14, .25, .25, .25, .01); } catch (Throwable ignored) { } }
        void remove() { for (BlockDisplay d : parts) d.remove(); parts.clear(); if (click != null) click.remove(); }
    }

    // ================= one run =================
    final class Run {
        final Set<UUID> party = new LinkedHashSet<>(), awarded = new HashSet<>(), left = new HashSet<>();
        final long start = System.currentTimeMillis();
        int emptyTicks;
        // the Six Fires
        int[] order; int fireNext, fireFails; boolean fireSolved;
        // the Broken Span
        boolean[] sp = new boolean[5]; int[] leverOf = {0, 1, 2, 3}; boolean spanSolved;
        // the Long Dark
        final List<int[]> path = new ArrayList<>(); final Set<Long> safe = new HashSet<>(); final Map<UUID, Integer> darkIdx = new HashMap<>(); int lead;
        // the tunnels
        final Set<UUID> caught = new HashSet<>();
        final Map<UUID, Integer> forkIdx = new HashMap<>(); final Set<UUID> flared = new HashSet<>(), notWarned = new HashSet<>(); boolean wretchLeft, webCut; int forkSaid = -1, webTick = -1;
        final Map<Long, BlockData> webSave = new HashMap<>();
        Spider weaver; String at, to, prev, target; double wx, wy, wz; int rest; final List<Object[]> flares = new ArrayList<>();
        // the hall
        int hall, sceneTick, round, nextSnuff, hallEmpty; boolean sceneSeen; WitherSkeleton boss; BossBar bbar; ItemDisplay shard; int shardTicks;
        // the guide
        Figure wretch; int station;
        List<Player> players() { List<Player> l = new ArrayList<>(); for (UUID u : party) { Player p = Bukkit.getPlayer(u); if (p != null && p.isOnline()) l.add(p); } return l; }
    }

    boolean pasted() { return rec.getBoolean("pasted"); }
    /** The story plugin's companies (plugins/RealmStory/companies.yml, members.<uuid>). A player with no company goes alone. */
    Set<UUID> companyOf(UUID u) {
        Set<UUID> out = new LinkedHashSet<>(); out.add(u);
        try { File f = new File(getDataFolder().getParentFile(), getConfig().getString("companies-file", "RealmStory/companies.yml")); if (!f.isFile()) return out;
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f); Object o = y.get("members." + u);
            if (o instanceof List<?> l) { for (Object m : l) out.add(UUID.fromString(String.valueOf(m))); }
            else if (o != null && y.getConfigurationSection("members") != null) { for (String k : y.getConfigurationSection("members").getKeys(false)) if (String.valueOf(o).equals(String.valueOf(y.get("members." + k)))) out.add(UUID.fromString(k)); }
        } catch (Exception ignored) { }
        return out;
    }

    void startRun(Player lead) {
        if (!pasted()) { lead.sendMessage("\u00a77The way down is not open yet."); return; }
        if (run != null) { bar(lead, "busy"); return; }
        String need = getConfig().getString("require-flag", "");
        if (!storyFlag(lead, need)) { bar(lead, "not-yet"); return; }
        Run r = new Run(); r.party.add(lead.getUniqueId());
        double rad = getConfig().getDouble("party-radius", 12); int max = getConfig().getInt("max-party", 4);
        for (UUID u : companyOf(lead.getUniqueId())) { Player p = Bukkit.getPlayer(u); if (p != null && p != lead && here(p) && r.party.size() < max && p.getLocation().distance(lead.getLocation()) <= rad && storyFlag(p, need)) r.party.add(u); }
        run = r; resetBlocks(); setUpPuzzles(r);
        int st = 9; for (Player p : r.players()) st = Math.min(st, stageOf(p.getUniqueId()));
        if (idleWretch != null) { idleWretch.remove(); idleWretch = null; }
        r.wretch = new Figure(STATION[0][0], STATION[0][1], STATION[0][2], (float) STATION[0][3], false);
        for (Player p : r.players()) { guide(p, "unlock"); p.playSound(p.getLocation(), Sound.ENTITY_FOX_SNIFF, 1f, .6f); }
        final int stg = st;
        Bukkit.getScheduler().runTaskLater(this, () -> { if (run != r) return; station(r, 1);
            if (stg >= 2) { // came back after leaving: open what was already done and put the party at that part's door
                double[] at = stg == 2 ? new double[]{50.5, 59, -50.5, -90} : stg == 3 ? new double[]{91.5, 59, -36.5, 0} : stg == 4 ? new double[]{91.5, 59, 17.5, 0} : new double[]{43.5, 59, 10.5, 180};
                for (Player p : r.players()) p.teleport(loc(at[0], at[1], at[2], (float) at[3]));
                if (stg >= 2) openFires(r, false); if (stg >= 3) { for (int i = 0; i < 5; i++) r.sp[i] = true; drawSpans(r); r.spanSolved = true; }
                station(r, stg == 2 ? 3 : stg == 3 ? 5 : 6); if (stg >= 5) { r.wretchLeft = true; if (r.wretch != null) { r.wretch.remove(); r.wretch = null; } }
            } }, 40L);
        getLogger().info("Run started: " + r.players().stream().map(Player::getName).toList() + " from stage " + st);
    }
    void station(Run r, int n) { if (r.wretch == null || n <= r.station) return; r.station = n; r.wretch.puff(); double[] s = STATION[n]; r.wretch.move(s[0], s[1], s[2], (float) s[3]); r.wretch.puff(); sound(loc(s[0], s[1], s[2]), Sound.ENTITY_FOX_SNIFF, .8f, .5f); }

    void endRun(boolean message) {
        Run r = run; if (r == null) return; run = null;
        if (r.weaver != null) r.weaver.remove(); if (r.boss != null) r.boss.remove(); if (r.wretch != null) r.wretch.remove(); if (r.shard != null) r.shard.remove();
        if (r.bbar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(r.bbar);
        for (Object[] f : r.flares) clearFlare(f);
        if (pasted()) { for (Map.Entry<Long, BlockData> e : r.webSave.entrySet()) { long k = e.getKey(); blk((int) (k >> 40) - 4096, (int) ((k >> 20) & 0xfffff) - 4096, (int) (k & 0xfffff) - 4096).setBlockData(e.getValue(), false); } if (r.webCut) unlink(cutA, cutB); resetBlocks(); }
        clearStands();
        getLogger().info("Run ended.");
    }

    /** Everything the game moves goes back to how the paste left it. */
    void resetBlocks() {
        if (!pasted()) return;
        for (int[] b : fireBr) setLit(blk(b), false); for (int[] b : hallBr) setLit(blk(b), false);
        for (int k = 0; k < frieze.size(); k++) blk(frieze.get(k)).setBlockData(Bukkit.createBlockData("minecraft:" + signs[(k * 5 + 2) % 6]), false);
        fill(fireDoor[0], fireDoor[1], fireDoor[2], fireDoor[3], fireDoor[4], fireDoor[5], Material.IRON_BARS);
        for (int[] s : spans) fill(s[0], s[1], s[2], s[3], s[4], s[5], Material.AIR);
        for (int[] l : levers) { Block b = blk(l); if (b.getBlockData() instanceof Powerable p && p.isPowered()) { p.setPowered(false); b.setBlockData(p, false); } }
        for (int[] l : lamps) setLit(blk(l), false);
    }

    void setUpPuzzles(Run r) {
        // fires: a fresh order, shown on the frieze left to right
        List<Integer> o = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5)); Collections.shuffle(o, rnd); r.order = o.stream().mapToInt(Integer::intValue).toArray();
        for (int k = 0; k < 6; k++) blk(frieze.get(k)).setBlockData(Bukkit.createBlockData("minecraft:" + signs[r.order[k]]), false);
        // span: lever n moves spans pair[n] and pair[n]+1; scrambled from the solved bridge so it can always be done
        List<Integer> lv = new ArrayList<>(List.of(0, 1, 2, 3)); Collections.shuffle(lv, rnd); for (int i = 0; i < 4; i++) r.leverOf[i] = lv.get(i);
        Arrays.fill(r.sp, true); int mask; do { mask = 1 + rnd.nextInt(15); } while (Integer.bitCount(mask) < 2);
        for (int i = 0; i < 4; i++) if ((mask >> i & 1) == 1) { r.sp[i] ^= true; r.sp[i + 1] ^= true; }
        drawSpans(r);
        // dark: one winding line of safe tiles
        int col = 6; r.path.clear(); r.safe.clear();
        for (int row = 0; row <= FZ1 - FZ0; row++) {
            r.path.add(new int[]{col, row});
            if (row % 3 == 2 && row < FZ1 - FZ0 - 1) { int nc; do { nc = 2 + rnd.nextInt(9); } while (Math.abs(nc - col) < 2 || Math.abs(nc - col) > 5); int d = Integer.signum(nc - col); while (col != nc) { col += d; r.path.add(new int[]{col, row}); } }
        }
        for (int[] c : r.path) r.safe.add((long) c[0] << 16 | c[1]);
        for (int[] l : lamps) setLit(blk(l), true);
        // tunnels: remember the web wall so it can be put back
        for (int x = webBox[0]; x <= webBox[3]; x++) for (int y = webBox[1]; y <= webBox[4]; y++) for (int z = webBox[2]; z <= webBox[5]; z++) r.webSave.put((long) (x + 4096) << 40 | (long) (y + 4096) << 20 | (z + 4096), blk(x, y, z).getBlockData());
    }
    void drawSpans(Run r) { for (int i = 0; i < 5; i++) { int[] s = spans.get(i); fill(s[0], s[1], s[2], s[3], s[4], s[5], r.sp[i] ? Material.QUARTZ_BRICKS : Material.AIR); } }
    void openFires(Run r, boolean fanfare) {
        r.fireSolved = true; for (int[] b : fireBr) setLit(blk(b), true);
        fill(fireDoor[0], fireDoor[1], fireDoor[2], fireDoor[3], fireDoor[4], fireDoor[5], Material.AIR);
        if (fanfare) { sound(mid(fireBr.get(0)), Sound.BLOCK_IRON_DOOR_OPEN, 1.5f, .5f); for (Player p : r.players()) { bar(p, "fires-done"); stage(p, 2); } station(r, 3); }
    }

    // ================= clicks =================
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getHand() != EquipmentSlot.HAND) { Block ob = e.getClickedBlock(); if (ob != null && ob.getWorld() == w) { int x = ob.getX() - OX, y = ob.getY() - OY, z = ob.getZ() - OZ; if (index(fireBr, x, y, z) >= 0 || index(hallBr, x, y, z) >= 0 || index(levers, x, y, z) >= 0) e.setCancelled(true); } return; }
        ItemStack it = e.getItem();
        if (it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(FLARE, PersistentDataType.BYTE) && (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK)) { e.setCancelled(true); useFlare(p, it); return; }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getClickedBlock().getWorld() != w) return;
        Block b = e.getClickedBlock(); int x = b.getX() - OX, y = b.getY() - OY, z = b.getZ() - OZ; Run r = run;
        int fi = index(fireBr, x, y, z), hi = index(hallBr, x, y, z), li = index(levers, x, y, z);
        if (fi < 0 && hi < 0 && li < 0) return;
        if (r == null || !r.party.contains(p.getUniqueId())) { e.setCancelled(true); return; }
        if (fi >= 0) { e.setCancelled(true); if (r.fireSolved || lit(b)) return;
            if (r.order[r.fireNext] == fi) { setLit(b, true); sound(b.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1f, .7f + r.fireNext * .1f); if (++r.fireNext == 6) openFires(r, true); }
            else { for (int[] q : fireBr) setLit(blk(q), false); r.fireNext = 0; sound(b.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 1f, .6f); for (Player q : r.players()) bar(q, "fires-wrong"); if (++r.fireFails % 3 == 0) for (Player q : r.players()) guide(q, "fires-hint"); }
            return; }
        if (hi >= 0) { e.setCancelled(true); if (r.hall != 2 || lit(b)) return; setLit(b, true); sound(b.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1f, .8f); return; }
        if (r.spanSolved) { e.setCancelled(true); return; }
        int n = r.leverOf[li]; r.sp[n] ^= true; r.sp[n + 1] ^= true; drawSpans(r); sound(b.getLocation(), Sound.BLOCK_PISTON_EXTEND, 1f, .6f);
        boolean all = true; for (boolean s : r.sp) all &= s;
        if (all) { r.spanSolved = true; sound(b.getLocation(), Sound.BLOCK_BELL_RESONATE, 1f, .7f); for (Player q : r.players()) bar(q, "span-done"); station(r, 4); }
    }
    int index(List<int[]> l, int x, int y, int z) { for (int i = 0; i < l.size(); i++) { int[] a = l.get(i); if (a[0] == x && a[1] == y && a[2] == z) return i; } return -1; }

    @EventHandler public void onClickEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (idleWretch != null && e.getRightClicked().equals(idleWretch.click)) { e.setCancelled(true); startRun(e.getPlayer()); }
    }
    @EventHandler public void onStand(PlayerArmorStandManipulateEvent e) { if (e.getRightClicked().getScoreboardTags().contains(TAG)) e.setCancelled(true); }

    // ================= flares =================
    ItemStack flareItem(int n) { ItemStack s = new ItemStack(Material.GLOWSTONE_DUST, n); ItemMeta m = s.getItemMeta(); m.displayName(Component.text("Pale flare", NamedTextColor.AQUA)); m.lore(List.of(Component.text("Right-click in the tunnels.", NamedTextColor.GRAY), Component.text("She does not like the light.", NamedTextColor.GRAY))); m.getPersistentDataContainer().set(FLARE, PersistentDataType.BYTE, (byte) 1); s.setItemMeta(m); return s; }
    void useFlare(Player p, ItemStack it) {
        Run r = run; if (r == null || !r.party.contains(p.getUniqueId()) || !inMaze(p)) { p.sendActionBar(Component.text("Not here.", NamedTextColor.GRAY)); return; }
        it.setAmount(it.getAmount() - 1); Block b = p.getLocation().getBlock(); boolean placed = false;
        if (b.getType() == Material.AIR) { b.setType(Material.LIGHT, false); placed = true; }
        r.flares.add(new Object[]{nodeOf(mx(p), mz(p)), b.getLocation().add(.5, .3, .5), tick + getConfig().getInt("weaver.flare-seconds", 25) * 10, placed});
        sound(p.getLocation(), Sound.ITEM_FIRECHARGE_USE, 1f, 1.6f);
    }
    void clearFlare(Object[] f) { Location l = (Location) f[1]; if ((Boolean) f[3] && l.getBlock().getType() == Material.LIGHT) l.getBlock().setType(Material.AIR, false); }

    // ================= the tick (every 2 game ticks) =================
    void tick() {
        tick++;
        if (w == null) return;
        if (tick % 10 == 0) { ambient(); bounce(); }
        Run r = run; if (r == null) return;
        List<Player> ps = r.players();
        // nobody left below or in the hall for three minutes, or out of time: close it up
        boolean any = false; for (Player p : ps) if (inUnder(p) || inHall(p) || (here(p) && p.getLocation().distance(loc(TOP[0], TOP[1], TOP[2])) < 20)) any = true;
        r.emptyTicks = any ? 0 : r.emptyTicks + 1;
        if (r.emptyTicks > 1800 || System.currentTimeMillis() - r.start > getConfig().getLong("time-limit-minutes", 90) * 60000L) { endRun(true); return; }
        for (Player p : ps) {
            if (!here(p) || p.isDead()) continue; double x = mx(p), y = my(p), z = mz(p);
            if (inUnder(p)) {
                if (r.station < 2 && x >= 20) station(r, 2);
                if (x >= 75 && z < -40) { stage(p, 3); }
                if (x >= 84 && z < -30) station(r, 5);
                if (z >= FZ0 - .3 && z <= FZ1 + 1.3 && x >= FX0 && x <= FX1 + 1 && y < 62) dark(r, p, x, y, z);
                if (z > FZ1 + 2 && x >= 84 && z < 20) { stage(p, 4); station(r, 6); }
                if (inMaze(p)) maze(r, p, x, z);
                if (z < 16 && z > -9 && x >= 41 && x <= 45 && y < 64) { stage(p, 5); tunnelsDone(r, p); }
            }
            if (inHall(p)) { stage(p, 5); if (r.hall == 0 && x >= 40.9 && Math.hypot(x - (stairTop[0] + .5), z - (stairTop[2] + .5)) > 2.5) { r.hall = 1; r.sceneTick = 0; } }
            if (r.awarded.contains(p.getUniqueId()) && !r.left.contains(p.getUniqueId()) && here(p) && x < 36.5 && x > 28 && Math.abs(z + 20) < 4 && y > 86) { r.left.add(p.getUniqueId());
                p.sendMessage(line("three") + line("leave1")); Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) p.sendMessage(line("three") + line("leave2")); }, 50L); }
        }
        // lamps go out behind the one who is furthest along
        if (tick % 5 == 0) for (int[] l : lamps) if (l[2] - FZ0 < r.lead - 2) setLit(blk(l), false);
        weaver(r, ps); flares(r); hall(r, ps);
        if (r.wretch != null && r.station == 6 && !r.wretchLeft) for (Player p : ps) if (inUnder(p) && Math.hypot(mx(p) - 91.5, mz(p) - 22.5) < 5) { r.wretchLeft = true; r.forkSaid = tick; for (Player q : ps) { guide(q, "fork"); if (r.flared.add(q.getUniqueId())) { q.getInventory().addItem(flareItem(getConfig().getInt("weaver.flares", 3))); bar(q, "flare-given"); } } break; }
        if (r.wretch != null && r.wretchLeft && r.forkSaid > 0 && tick - r.forkSaid > 30 && r.webTick < 0) { r.wretch.puff(); r.wretch.remove(); r.wretch = null; r.forkSaid = -1; }
        // the web wall: he comes back once for someone who warned him
        if (!r.webCut && r.wretchLeft && tick % 10 == 0) for (Player p : ps) if (inMaze(p) && Math.hypot(mx(p) - 68, mz(p) - 22.5) < 6 && !r.notWarned.contains(p.getUniqueId())) {
            int warned = 0; for (Player q : ps) if (storyFlag(q, getConfig().getString("warned-flag", "pool_warned"))) warned++;   // the company's choice: at least half warned him
            if (warned == 0 || warned * 2 < ps.size()) { for (Player q : ps) r.notWarned.add(q.getUniqueId()); break; }
            r.webCut = true; r.webTick = tick; if (r.wretch != null) r.wretch.remove(); r.wretch = new Figure(66.5, 59, 22.5, 90, false); r.wretch.puff(); for (Player q : ps) guide(q, "cut"); break; }
        if (r.webTick > 0 && tick - r.webTick == 20) { fill(webBox[0], webBox[1], webBox[2], webBox[3], webBox[4], webBox[5], Material.AIR); link(cutA, cutB); sound(loc(64, 60, 22.5), Sound.ENTITY_SHEEP_SHEAR, 1.4f, .6f); try { w.spawnParticle(Particle.CLOUD, loc(64, 60.5, 22.5), 40, .6, 1, 1, .02); } catch (Throwable ignored) { } }
        if (r.webTick > 0 && tick - r.webTick == 50 && r.wretch != null) { r.wretch.puff(); r.wretch.remove(); r.wretch = null; r.webTick = -2; }
    }

    /** Townsfolk never see the dark. Anyone who is not in the party below is put back at the head of the stair. */
    void bounce() {
        for (Player p : w.getPlayers()) {
            if (!inUnder(p) || p.getGameMode() == GameMode.SPECTATOR || (p.getGameMode() == GameMode.CREATIVE && p.hasPermission("deep.admin"))) continue;
            if (run != null && run.party.contains(p.getUniqueId())) continue;
            p.teleport(loc(TOP[0], TOP[1], TOP[2], 90)); bar(p, "pushed");
        }
    }

    /** The guide waiting by the stair, and the Three standing in their hall, whenever somebody is near. */
    void ambient() {
        boolean nearTop = false, nearHall = false; Location top = loc(TOP[0], TOP[1], TOP[2]), hc = loc(52, 88, -20);
        for (Player p : w.getPlayers()) { double d = p.getLocation().distance(top); if (d < 40) nearTop = true; if (p.getLocation().distance(hc) < 56) nearHall = true; }
        if (pasted() && run == null && nearTop && idleWretch == null) idleWretch = new Figure(STATION[0][0], STATION[0][1], STATION[0][2], (float) STATION[0][3], true);
        if (idleWretch != null && (!nearTop || run != null)) { idleWretch.remove(); idleWretch = null; }
        if (nearHall && stands.isEmpty() && pasted()) spawnStands(run != null && run.hall >= 1, run != null && run.hall == 2);
        if (!nearHall && !stands.isEmpty() && (run == null || run.hall == 0)) clearStands();
    }

    // ================= the Long Dark =================
    void dark(Run r, Player p, double x, double y, double z) {
        p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, true, false, false));
        UUID u = p.getUniqueId(); int idx = r.darkIdx.getOrDefault(u, -1);
        boolean on = p.isOnGround(), ok = false, inField = false;
        for (double dx = -.3; dx <= .3; dx += .6) for (double dz = -.3; dz <= .3; dz += .6) {
            int col = (int) Math.floor(x + dx) - FX0, row = (int) Math.floor(z + dz) - FZ0;
            if (row < 0 || row > FZ1 - FZ0) { ok = true; continue; } inField = true;
            if (r.safe.contains((long) col << 16 | row)) { ok = true; for (int i = Math.max(0, idx); i < r.path.size() && i <= idx + 12; i++) { int[] c = r.path.get(i); if (c[0] == col && c[1] == row) { idx = i; } } }
        }
        if (on && inField && !ok) { r.darkIdx.remove(u); p.teleport(loc(91.5, 59, -36.5, 0)); bar(p, "dark-fall"); p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1f, .6f);
            int lead = 0; for (int v : r.darkIdx.values()) if (v >= 0) lead = Math.max(lead, r.path.get(v)[1]); r.lead = lead; if (lead == 0) for (int[] l : lamps) setLit(blk(l), true); return; }
        r.darkIdx.put(u, idx); if (idx >= 0) r.lead = Math.max(r.lead, r.path.get(idx)[1]);
        if (tick % 3 == 0) { int n = getConfig().getInt("dark.show-steps", 4); Particle.DustOptions wet = new Particle.DustOptions(Color.fromRGB(150, 225, 240), 1.1f);
            for (int i = idx + 1; i <= idx + n && i < r.path.size(); i++) { int[] c = r.path.get(i); p.spawnParticle(Particle.DUST, loc(FX0 + c[0] + .5, 59.08, FZ0 + c[1] + .5), 4, .13, 0, .13, 0, wet); } }
    }

    // ================= the Weaver's tunnels =================
    String nodeOf(double x, double z) { int i = (int) Math.max(0, Math.min(9, Math.round((x - 37.5) / 6))), j = (int) Math.max(0, Math.min(6, Math.round((z - 22.5) / 6))); return i + "," + j; }
    Map<String, Integer> dist(String from, Set<String> blocked) { Map<String, Integer> d = new HashMap<>(); d.put(from, 0); ArrayDeque<String> q = new ArrayDeque<>(); q.add(from); while (!q.isEmpty()) { String c = q.poll(); for (String n : adj.get(c)) if (!d.containsKey(n) && !blocked.contains(n)) { d.put(n, d.get(c) + 1); q.add(n); } } return d; }
    void maze(Run r, Player p, double x, double z) {
        UUID u = p.getUniqueId(); int fi = r.forkIdx.getOrDefault(u, 0);
        for (int k = fi + 1; k < forks.size(); k++) { int[] f = forks.get(k); if (Math.hypot(x - (f[0] + .5), z - (f[2] + .5)) < 2.5) { r.forkIdx.put(u, k); p.sendActionBar(Component.text("A fork. You would know it again.", NamedTextColor.GRAY)); p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, .7f); } }
        if (!r.forkIdx.containsKey(u)) r.forkIdx.put(u, 0);
    }
    void tunnelsDone(Run r, Player p) {
        UUID u = p.getUniqueId();
        if (r.forkIdx.containsKey(u) && !r.caught.contains(u) && !rec.getBoolean("clean." + u)) { rec.set("clean." + u, true); saveRec(); }
    }
    void weaver(Run r, List<Player> ps) {
        List<Player> in = new ArrayList<>(); for (Player p : ps) if (!p.isDead() && inMaze(p) && p.getGameMode() != GameMode.SPECTATOR) in.add(p);
        if (in.isEmpty() || !r.wretchLeft) { if (r.weaver != null && in.isEmpty()) { r.weaver.remove(); r.weaver = null; } return; }
        if (r.weaver == null || r.weaver.isDead() || !r.weaver.isValid()) {
            r.at = "4,3"; r.to = null; r.prev = null; r.target = null; int[] n = nodes.get(r.at); r.wx = n[0] + .5; r.wy = n[1]; r.wz = n[2] + .5; r.rest = 30;
            r.weaver = w.spawn(loc(r.wx, r.wy, r.wz), Spider.class, s -> { s.setPersistent(false); s.addScoreboardTag(TAG); s.setAI(false); s.setInvulnerable(true); s.setRemoveWhenFarAway(false); s.customName(Component.text("The Great Weaver", NamedTextColor.DARK_GREEN)); s.setCustomNameVisible(false);
                AttributeInstance a = s.getAttribute(Attribute.SCALE); if (a != null) a.setBaseValue(getConfig().getDouble("weaver.scale", 2.0)); });
        }
        Set<String> blocked = new HashSet<>(); for (Object[] f : r.flares) { String k = (String) f[0]; blocked.add(k); blocked.addAll(adj.get(k)); }
        // hearing, twice a second
        if (tick % 5 == 0) { Map<String, Integer> d = dist(r.at, Set.of()); int best = 99; String heard = null;
            for (Player p : in) { String k = nodeOf(mx(p), mz(p)); int dd = d.getOrDefault(k, 99); Vector v = p.getVelocity(); boolean moving = Math.hypot(v.getX(), v.getZ()) > .02 || !p.isOnGround();
                int rad = p.isSprinting() ? getConfig().getInt("weaver.hear-sprint", 6) : p.isSneaking() || !moving ? getConfig().getInt("weaver.hear-sneak", 1) : getConfig().getInt("weaver.hear-walk", 3);
                if (dd <= rad && dd < best && !blocked.contains(k)) { best = dd; heard = k; } }
            if (heard != null) { if (r.target == null) sound(loc(r.wx, r.wy, r.wz), Sound.ENTITY_SPIDER_AMBIENT, 2f, .5f); r.target = heard; } }
        if (r.rest > 0) { r.rest--; return; }
        if (r.to == null) {
            if (r.target != null && r.target.equals(r.at)) r.target = null;
            List<String> nb = new ArrayList<>(); for (String n : adj.get(r.at)) if (!blocked.contains(n)) nb.add(n);
            if (blocked.contains(r.at)) { nb = new ArrayList<>(adj.get(r.at)); }
            if (nb.isEmpty()) return;
            if (r.target != null && !blocked.contains(r.target)) { Map<String, Integer> d = dist(r.target, blocked); String bestN = null; int bd = 999; for (String n : nb) { int dd = d.getOrDefault(n, 998); if (dd < bd) { bd = dd; bestN = n; } } if (bd >= 998) r.target = null; else r.to = bestN; }
            if (r.to == null) { List<String> fwd = new ArrayList<>(nb); if (fwd.size() > 1) fwd.remove(r.prev); r.to = fwd.get(rnd.nextInt(fwd.size())); }
        }
        int[] a = nodes.get(r.at), b = nodes.get(r.to); double tx = b[0] + .5, tz = b[2] + .5, dx = tx - r.wx, dz = tz - r.wz, dl = Math.hypot(dx, dz);
        double step = (r.target != null ? getConfig().getDouble("weaver.hunt-speed", 4.8) : getConfig().getDouble("weaver.patrol-speed", 2.4)) / 10.0;
        if (dl <= step) { r.wx = tx; r.wz = tz; r.wy = b[1]; r.prev = r.at; r.at = r.to; r.to = null; }
        else { r.wx += dx / dl * step; r.wz += dz / dl * step; double full = Math.hypot(b[0] - a[0], b[2] - a[2]); r.wy = full < .01 ? b[1] : b[1] + (a[1] - b[1]) * Math.min(1, dl / full); }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)); r.weaver.teleport(loc(r.wx, r.wy, r.wz, dl > .01 ? yaw : r.weaver.getLocation().getYaw()));
        if (tick % 40 == 0) sound(loc(r.wx, r.wy, r.wz), Sound.ENTITY_SPIDER_STEP, 1.5f, .5f);
        double cd = getConfig().getDouble("weaver.catch-distance", 2.3);
        for (Player p : in) if (p.getLocation().distance(r.weaver.getLocation()) < cd) {
            int[] f = forks.get(r.forkIdx.getOrDefault(p.getUniqueId(), 0)); p.teleport(loc(f[0] + .5, f[1], f[2] + .5, p.getLocation().getYaw()));
            r.caught.add(p.getUniqueId()); if (rec.getBoolean("clean." + p.getUniqueId())) { rec.set("clean." + p.getUniqueId(), null); saveRec(); }
            p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 50, 0, true, false, false)); p.playSound(p.getLocation(), Sound.ENTITY_SPIDER_DEATH, 1f, .5f); bar(p, "caught");
            r.target = null; r.to = null; r.at = "4,3"; int[] n = nodes.get(r.at); r.wx = n[0] + .5; r.wy = n[1]; r.wz = n[2] + .5; r.weaver.teleport(loc(r.wx, r.wy, r.wz)); r.rest = getConfig().getInt("weaver.rest-seconds", 6) * 10; break; }
    }
    void flares(Run r) {
        for (Iterator<Object[]> it = r.flares.iterator(); it.hasNext(); ) { Object[] f = it.next(); Location l = (Location) f[1];
            if (tick >= (Integer) f[2]) { clearFlare(f); it.remove(); continue; }
            if (tick % 3 == 0) try { w.spawnParticle(Particle.END_ROD, l, 3, .15, .2, .15, .01); } catch (Throwable ignored) { } }
    }

    // ================= the hall of the Three =================
    ItemStack dyed(Material m) { ItemStack s = new ItemStack(m); if (s.getItemMeta() instanceof LeatherArmorMeta l) { l.setColor(Color.fromRGB(0x14, 0x14, 0x1a)); s.setItemMeta(l); } return s; }
    void gear(EntityEquipment eq) { if (eq == null) return; eq.setHelmet(new ItemStack(Material.NETHERITE_HELMET)); eq.setChestplate(dyed(Material.LEATHER_CHESTPLATE)); eq.setLeggings(dyed(Material.LEATHER_LEGGINGS)); eq.setBoots(dyed(Material.LEATHER_BOOTS)); eq.setItemInMainHand(new ItemStack(Material.IRON_SWORD)); }
    void spawnStands(boolean kneel, boolean middleGone) {
        clearStands(); standsKneel = kneel;
        for (int i = 0; i < three.size(); i++) { if (i == 1 && middleGone) { stands.add(null); continue; } stands.add(stand(three.get(i), kneel)); }
    }
    ArmorStand stand(int[] t, boolean kneel) {
        ArmorStand as = w.spawn(loc(t[0] + .5, t[1] - (kneel ? .55 : 0), t[2] + .5, 90), ArmorStand.class, s -> { s.setPersistent(false); s.addScoreboardTag(TAG); s.setGravity(false); s.setInvulnerable(true); s.setArms(true); s.setBasePlate(false);
            for (EquipmentSlot sl : EquipmentSlot.values()) try { s.addDisabledSlots(sl); } catch (Throwable ignored) { }
            gear(s.getEquipment()); AttributeInstance a = s.getAttribute(Attribute.SCALE); if (a != null) a.setBaseValue(getConfig().getDouble("boss.scale", 1.35)); });
        pose(as, kneel); return as;
    }
    void pose(ArmorStand s, boolean kneel) {
        s.setHeadPose(new EulerAngle(kneel ? .55 : 0, 0, 0)); s.setRightArmPose(new EulerAngle(kneel ? -.9 : -.25, 0, kneel ? .1 : 0)); s.setLeftArmPose(new EulerAngle(kneel ? -.3 : 0, 0, 0));
        s.setRightLegPose(new EulerAngle(kneel ? -1.5 : 0, 0, 0)); s.setLeftLegPose(new EulerAngle(kneel ? .25 : 0, 0, 0)); s.setBodyPose(new EulerAngle(kneel ? .15 : 0, 0, 0));
    }
    void kneel(boolean down) { standsKneel = down; for (int i = 0; i < stands.size(); i++) { ArmorStand s = stands.get(i); if (s == null || !s.isValid()) continue; int[] t = three.get(i); s.teleport(loc(t[0] + .5, t[1] - (down ? .55 : 0), t[2] + .5, 90)); pose(s, down); } }
    void clearStands() { for (ArmorStand s : stands) if (s != null) s.remove(); stands.clear(); }
    int litCount() { int n = 0; for (int[] b : hallBr) if (lit(blk(b))) n++; return n; }

    void hall(Run r, List<Player> ps) {
        if (r.hall == 0) return;
        List<Player> in = new ArrayList<>(); for (Player p : ps) if (inHall(p) && !p.isDead()) in.add(p);
        if (r.hall == 1) {
            int t = r.sceneTick++;
            if (t == 0) { if (stands.isEmpty()) spawnStands(false, false); kneel(true); sound(loc(59, 88, -20), Sound.BLOCK_BELL_RESONATE, 2f, .5f);
                if (!r.sceneSeen) { if (r.wretch != null) r.wretch.remove(); r.wretch = new Figure(stairTop[0] + .5, stairTop[1], stairTop[2] + .5, -70, false); } }
            if (t == 35 && r.wretch != null) r.wretch.move(r.wretch.x, r.wretch.y, r.wretch.z, 110);
            if (t == 60 && r.wretch != null) { r.wretch.puff(); r.wretch.remove(); r.wretch = null; }
            int rise = r.sceneSeen ? 20 : 75;
            if (t == rise) { ArmorStand m = stands.size() > 1 ? stands.get(1) : null; if (m != null) { int[] q = three.get(1); m.teleport(loc(q[0] + .5, q[1], q[2] + .5, 90)); pose(m, false); } sound(loc(59, 88, -20), Sound.ENTITY_WITHER_SKELETON_AMBIENT, 2f, .5f); }
            if (t == rise + 15) { r.sceneSeen = true; startFight(r, Math.max(1, ps.size())); }
            return;
        }
        if (r.hall == 2) {
            if (r.boss == null || !r.boss.isValid() || r.boss.isDead()) { if (r.boss != null && r.boss.isDead()) return; resetFight(r); return; }
            r.hallEmpty = in.isEmpty() ? r.hallEmpty + 1 : 0; if (r.hallEmpty > 100) { resetFight(r); return; }
            if (!inHall(r.boss)) r.boss.teleport(loc(52.5, 87, -19.5));
            int lit = litCount(), need = getConfig().getInt("boss.fires-needed", 2); boolean open = lit >= need;
            double max = r.boss.getAttribute(Attribute.MAX_HEALTH).getValue(), frac = r.boss.getHealth() / max; int round = frac > .667 ? 1 : frac > .334 ? 2 : 3;
            if (round != r.round) { r.round = round; if (round > 1) { for (int[] b : hallBr) setLit(blk(b), false); sound(r.boss.getLocation(), Sound.ENTITY_PHANTOM_DEATH, 2f, .5f);
                for (Player p : in) { Vector v = p.getLocation().toVector().subtract(r.boss.getLocation().toVector()).setY(0); if (v.lengthSquared() > .01) p.setVelocity(v.normalize().multiply(1.1).setY(.4)); p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, true, false, false)); } }
                r.nextSnuff = tick + snuffTicks(round); }
            if (lit > 0 && tick >= r.nextSnuff) { int[] best = null; double bd = 1e9; for (int[] b : hallBr) if (lit(blk(b))) { double d = mid(b).distance(r.boss.getLocation()); if (d < bd) { bd = d; best = b; } }
                if (best != null) { setLit(blk(best), false); Location a = r.boss.getLocation().add(0, 1.6, 0), b = mid(best).add(0, .5, 0); Vector v = b.toVector().subtract(a.toVector()); int n = (int) (v.length() * 2);
                    for (int i = 0; i <= n; i++) try { w.spawnParticle(Particle.SOUL, a.clone().add(v.clone().multiply(i / (double) Math.max(1, n))), 1, 0, 0, 0, 0); } catch (Throwable ignored) { }
                    sound(b, Sound.BLOCK_FIRE_EXTINGUISH, 1.5f, .6f); }
                r.nextSnuff = tick + snuffTicks(round); }
            if (lit == 0) r.nextSnuff = Math.max(r.nextSnuff, tick + snuffTicks(round) / 2);
            if (!open && tick % 4 == 0) try { w.spawnParticle(Particle.LARGE_SMOKE, r.boss.getLocation().add(0, 1.2, 0), 6, .35, .7, .35, .01); } catch (Throwable ignored) { }
            if (!open && tick % 40 == 0) for (Player p : in) bar(p, "dark-hint");
            if (r.bbar != null) { r.bbar.progress((float) Math.max(0, Math.min(1, frac))); r.bbar.color(open ? BossBar.Color.WHITE : BossBar.Color.PURPLE); for (Player p : ps) { if (inHall(p)) p.showBossBar(r.bbar); else p.hideBossBar(r.bbar); } }
            return;
        }
        if (r.hall == 3) {
            if (r.shard != null && r.shard.isValid()) { r.shard.setRotation((tick * 4) % 360, 0);
                for (Player p : in) if (!r.awarded.contains(p.getUniqueId()) && p.getLocation().distance(mid(shardAt)) < 1.8) award(r, p); }
            boolean all = true; for (Player p : ps) if (!r.awarded.contains(p.getUniqueId())) all = false;
            if (all && r.shard != null) { r.shard.remove(); r.shard = null; r.shardTicks = tick; }
            if (r.shard == null && tick - r.shardTicks > 1800) endRun(false);       // three minutes to walk out, then it all resets
        }
    }
    int snuffTicks(int round) { List<Integer> l = getConfig().getIntegerList("boss.snuff-seconds"); int s = l.size() >= round ? l.get(round - 1) : 7; return s * 10; }
    void startFight(Run r, int n) {
        r.hall = 2; r.round = 1; r.hallEmpty = 0; r.nextSnuff = tick + snuffTicks(1) + 40;
        ArmorStand m = stands.size() > 1 ? stands.get(1) : null; if (m != null) { m.remove(); stands.set(1, null); }
        int[] q = three.get(1); double hp = getConfig().getDouble("boss.health", 160) * (1 + getConfig().getDouble("boss.per-extra-player", .5) * (n - 1));
        r.boss = w.spawn(loc(q[0] + .5, q[1], q[2] + .5, 90), WitherSkeleton.class, s -> { s.setPersistent(false); s.addScoreboardTag(TAG); s.setRemoveWhenFarAway(false); s.customName(Component.text("One of the Three", NamedTextColor.DARK_PURPLE)); s.setCustomNameVisible(false);
            gear(s.getEquipment()); EntityEquipment eq = s.getEquipment(); if (eq != null) { eq.setHelmetDropChance(0); eq.setChestplateDropChance(0); eq.setLeggingsDropChance(0); eq.setBootsDropChance(0); eq.setItemInMainHandDropChance(0); }
            AttributeInstance a = s.getAttribute(Attribute.SCALE); if (a != null) a.setBaseValue(getConfig().getDouble("boss.scale", 1.35));
            AttributeInstance h = s.getAttribute(Attribute.MAX_HEALTH); if (h != null) { h.setBaseValue(hp); s.setHealth(hp); }
            AttributeInstance d = s.getAttribute(Attribute.ATTACK_DAMAGE); if (d != null) d.setBaseValue(getConfig().getDouble("boss.damage", 7));
            AttributeInstance f = s.getAttribute(Attribute.FOLLOW_RANGE); if (f != null) f.setBaseValue(48); });
        if (r.bbar == null) r.bbar = BossBar.bossBar(Component.text("One of the Three", NamedTextColor.WHITE), 1f, BossBar.Color.PURPLE, BossBar.Overlay.NOTCHED_6);
        r.bbar.progress(1f);
    }
    void resetFight(Run r) {
        if (r.boss != null) r.boss.remove(); r.boss = null; if (r.bbar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(r.bbar);
        for (int[] b : hallBr) setLit(blk(b), false); r.hall = 0; r.hallEmpty = 0; spawnStands(true, false);
    }
    void award(Run r, Player p) {
        r.awarded.add(p.getUniqueId()); rec.set("done." + p.getUniqueId(), true); rec.set("stage." + p.getUniqueId(), null);
        if (rec.getBoolean("clean." + p.getUniqueId())) rec.set("unseen." + p.getUniqueId(), true);
        rec.set("clean." + p.getUniqueId(), null); rec.set("time." + p.getUniqueId(), (System.currentTimeMillis() - r.start) / 1000); saveRec();
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), getConfig().getString("shard-command", "").replace("{player}", p.getName()));
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1f); getLogger().info(p.getName() + " took the Duskspire shard.");
    }

    // ================= fights, deaths, comings and goings =================
    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        Run r = run; if (r == null) return;
        if (e.getEntity() == r.boss && r.hall == 2) {
            Player by = null; if (e instanceof EntityDamageByEntityEvent ee) { if (ee.getDamager() instanceof Player p) by = p; else if (ee.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p) by = p; }
            if (by == null || !r.party.contains(by.getUniqueId()) || litCount() < getConfig().getInt("boss.fires-needed", 2)) { e.setCancelled(true); if (by != null) { sound(r.boss.getLocation(), Sound.BLOCK_ANVIL_LAND, .6f, 1.8f); bar(by, "dark-hint"); } }
        }
    }
    @EventHandler public void onTarget(EntityTargetLivingEntityEvent e) { Run r = run; if (r != null && e.getEntity() == r.boss && !(e.getTarget() instanceof Player p && r.party.contains(p.getUniqueId()))) e.setCancelled(true); }
    @EventHandler public void onEffect(EntityPotionEffectEvent e) { Run r = run; if (r != null && e.getEntity() instanceof Player p && r.party.contains(p.getUniqueId()) && e.getCause() == EntityPotionEffectEvent.Cause.ATTACK && e.getNewEffect() != null && e.getNewEffect().getType().equals(PotionEffectType.WITHER) && inHall(p)) e.setCancelled(true); }
    @EventHandler public void onDeath(EntityDeathEvent e) {
        Run r = run; if (r == null) return;
        if (e.getEntity() == r.boss) { e.getDrops().clear(); e.setDroppedExp(0); r.hall = 3; if (r.bbar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(r.bbar);
            for (int[] b : hallBr) setLit(blk(b), true); spawnStands(true, false);
            r.shard = w.spawn(mid(shardAt).add(0, .6, 0), ItemDisplay.class, d -> { d.setPersistent(false); d.addScoreboardTag(TAG); d.setItemStack(new ItemStack(Material.AMETHYST_SHARD)); d.setGlowing(true); d.setBrightness(new Display.Brightness(15, 15)); d.setTeleportDuration(2);
                d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.3f, 1.3f, 1.3f), new AxisAngle4f())); });
            sound(mid(shardAt), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 2f, .6f); for (Player p : r.players()) bar(p, "shard"); }
    }
    @EventHandler public void onPlayerDeath(PlayerDeathEvent e) {
        Run r = run; Player p = e.getEntity(); if (r == null || !r.party.contains(p.getUniqueId()) || !(inUnder(p) || inHall(p))) return;
        e.setKeepInventory(true); e.getDrops().clear(); e.setKeepLevel(true); e.setDroppedExp(0);
        if (inHall(p) && r.hall == 2) { boolean other = false; for (Player q : r.players()) if (q != p && !q.isDead() && inHall(q)) other = true; if (!other) Bukkit.getScheduler().runTask(this, () -> { if (run == r && r.hall == 2) resetFight(r); }); }
        double[] at; if (inHall(p)) at = new double[]{stairTop[0] + .5, stairTop[1], stairTop[2] + .5, -90};
        else if (inMaze(p)) { int[] f = forks.get(r.forkIdx.getOrDefault(p.getUniqueId(), 0)); at = new double[]{f[0] + .5, f[1], f[2] + .5, 90}; }
        else { double x = mx(p); at = x < 46 ? new double[]{15.5, 59, -50.5, -90} : x < 84 ? new double[]{50.5, 59, -50.5, -90} : new double[]{91.5, 59, -36.5, 0}; }
        respawnAt.put(p.getUniqueId(), at);
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void onRespawn(PlayerRespawnEvent e) { double[] at = respawnAt.remove(e.getPlayer().getUniqueId()); if (at != null && run != null) e.setRespawnLocation(loc(at[0], at[1], at[2], (float) at[3])); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { Run r = run; if (r != null && r.bbar != null) e.getPlayer().hideBossBar(r.bbar); }

    // ================= putting the dungeon into the world (and taking it out again) =================
    void paste(CommandSender s, boolean undo) {
        File uf = new File(getDataFolder(), "undo.txt.gz"); List<String> lines = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new GZIPInputStream(undo ? new FileInputStream(uf) : getResource("fills.txt.gz")), StandardCharsets.UTF_8))) { String l; while ((l = br.readLine()) != null) if (!l.isBlank()) lines.add(l); }
        catch (Exception ex) { s.sendMessage("Cannot read: " + ex); return; }
        if (run != null) endRun(false);
        int cx0 = Integer.MAX_VALUE, cx1 = Integer.MIN_VALUE, cz0 = Integer.MAX_VALUE, cz1 = Integer.MIN_VALUE; final List<Object[]> jobs = new ArrayList<>(); Map<String, BlockData> cache = new HashMap<>();
        for (String l : lines) { String[] a = l.split(" ", 7); int[] c = new int[6]; for (int i = 0; i < 6; i++) c[i] = Integer.parseInt(a[i]);
            BlockData d; try { d = cache.computeIfAbsent(a[6], Bukkit::createBlockData); } catch (Exception ex) { s.sendMessage("Bad block " + a[6]); return; }
            jobs.add(new Object[]{c, d}); cx0 = Math.min(cx0, c[0] >> 4); cx1 = Math.max(cx1, c[3] >> 4); cz0 = Math.min(cz0, c[2] >> 4); cz1 = Math.max(cz1, c[5] >> 4); }
        final int fx0 = cx0, fx1 = cx1, fz0 = cz0, fz1 = cz1; for (int x = fx0; x <= fx1; x++) for (int z = fz0; z <= fz1; z++) w.addPluginChunkTicket(x, z, this);
        final boolean keepUndo = !undo && !uf.exists(); final StringBuilder ub = new StringBuilder(); final int[] pos = {0}; final long t0 = System.currentTimeMillis();
        s.sendMessage((undo ? "Taking out " : "Pasting ") + jobs.size() + " fills over " + (fx1 - fx0 + 1) * (fz1 - fz0 + 1) + " chunks...");
        Bukkit.getScheduler().runTaskTimer(this, task -> {
            int n = 0; while (pos[0] < jobs.size() && n < 2500) { Object[] j = jobs.get(pos[0]++); int[] c = (int[]) j[0]; BlockData d = (BlockData) j[1];
                for (int x = c[0]; x <= c[3]; x++) for (int y = c[1]; y <= c[4]; y++) for (int z = c[2]; z <= c[5]; z++) { Block b = w.getBlockAt(x, y, z); if (keepUndo) ub.append(x).append(' ').append(y).append(' ').append(z).append(' ').append(x).append(' ').append(y).append(' ').append(z).append(' ').append(b.getBlockData().getAsString()).append('\n'); b.setBlockData(d, false); n++; } }
            if (pos[0] < jobs.size()) return; task.cancel();
            for (int x = fx0; x <= fx1; x++) for (int z = fz0; z <= fz1; z++) w.removePluginChunkTicket(x, z, this);
            if (keepUndo) { getDataFolder().mkdirs(); try (Writer wr = new OutputStreamWriter(new GZIPOutputStream(new FileOutputStream(uf)), StandardCharsets.UTF_8)) { wr.write(ub.toString()); } catch (IOException ex) { getLogger().warning("undo file: " + ex); } }
            rec.set("pasted", !undo); saveRec(); if (!undo) resetBlocks();
            String msg = (undo ? "Dungeon taken out" : "Dungeon pasted") + " in " + (System.currentTimeMillis() - t0) + " ms"; getLogger().info(msg); s.sendMessage(msg);
        }, 1L, 1L);
    }

    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!s.hasPermission("deep.admin")) { s.sendMessage("Speak to the guide by the stair in the Drowned Cistern."); return true; }
        String sub = a.length > 0 ? a[0].toLowerCase() : "";
        Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
        switch (sub) {
            case "paste" -> paste(s, false);
            case "unpaste" -> { if (!new File(getDataFolder(), "undo.txt.gz").exists()) s.sendMessage("Nothing to undo."); else paste(s, true); }
            case "start" -> { if (t == null && s instanceof Player p) t = p; if (t == null) s.sendMessage("/deep start <player>"); else { if (a.length > 2) { rec.set("stage." + t.getUniqueId(), Integer.parseInt(a[2])); saveRec(); } String keep = getConfig().getString("require-flag"); getConfig().set("require-flag", ""); startRun(t); getConfig().set("require-flag", keep); s.sendMessage(run != null ? "Started." : "Not started."); } }
            case "stop" -> { endRun(true); s.sendMessage("Stopped and reset."); }
            case "stage" -> { if (t == null || a.length < 3) s.sendMessage("/deep stage <player> <1-5>"); else { rec.set("stage." + t.getUniqueId(), Integer.parseInt(a[2])); saveRec(); s.sendMessage("ok"); } }
            case "reset" -> { if (t == null) s.sendMessage("/deep reset <player>"); else { rec.set("stage." + t.getUniqueId(), null); rec.set("done." + t.getUniqueId(), null); rec.set("clean." + t.getUniqueId(), null); rec.set("unseen." + t.getUniqueId(), null); saveRec(); s.sendMessage("ok"); } }
            case "win" -> { Run r = run; if (r != null && r.boss != null) r.boss.setHealth(0); else s.sendMessage("No fight."); }
            case "reload" -> { reloadConfig(); s.sendMessage("Config reloaded."); }
            default -> { Run r = run; s.sendMessage("DuskspireDeep: pasted=" + pasted() + (r == null ? ", no run" : ", run: " + r.players().stream().map(Player::getName).toList() + " fires=" + r.fireSolved + " order=" + Arrays.toString(r.order) + " span=" + Arrays.toString(r.sp) + " levers=" + Arrays.toString(r.leverOf) + " hall=" + r.hall + " weaver=" + (r.weaver != null ? r.at : "-")));
                s.sendMessage("/deep paste | unpaste | start <player> [stage] | stop | stage <player> <n> | reset <player> | win | reload"); }
        }
        return true;
    }
}
