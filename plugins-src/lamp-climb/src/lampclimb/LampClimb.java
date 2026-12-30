package lampclimb;

import java.io.File;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The lamp shoot: seven lamps up the great tree, one awake at a time, each shot from its own mark. */
public final class LampClimb extends JavaPlugin implements Listener {
    static final String TAG = "lampclimb";

    static final class Lamp { String name, where; int[] lamp, mark; }
    static final class Run {
        final UUID id; final String name; int idx; long startMs, endAt; boolean done;
        final List<Display> lit = new ArrayList<>(); Display glow, pad; int cycle, padFor = -1;
        Run(Player p) { id = p.getUniqueId(); name = p.getName(); }
    }

    private final List<Lamp> lamps = new ArrayList<>();
    private final Map<UUID, Run> runs = new HashMap<>();
    private final Map<UUID, Long> clickCool = new HashMap<>();
    private World world;
    private File recFile; private YamlConfiguration rec;
    private NamespacedKey KEY;
    private int tickNo;

    @Override public void onEnable() {
        saveDefaultConfig();
        KEY = new NamespacedKey(this, "lent");
        recFile = new File(getDataFolder(), "records.yml");
        rec = YamlConfiguration.loadConfiguration(recFile);
        load();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 2L);
        for (Player p : Bukkit.getOnlinePlayers()) strip(p);
    }

    @Override public void onDisable() {
        for (Run r : new ArrayList<>(runs.values())) end(r, null, true);
        if (world != null) for (Entity e : world.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove();
    }

    void load() {
        reloadConfig();
        world = Bukkit.getWorld(getConfig().getString("world", "world"));
        lamps.clear();
        for (Map<?, ?> m : getConfig().getMapList("lamps")) {
            Lamp l = new Lamp();
            l.name = String.valueOf(m.get("name")); l.where = String.valueOf(m.get("where"));
            l.lamp = ints(m.get("lamp")); l.mark = ints(m.get("mark"));
            lamps.add(l);
        }
        getLogger().info("Lamp shoot ready: " + lamps.size() + " lamps, limit " + getConfig().getInt("time-limit", 300) + "s");
    }
    static int[] ints(Object o) { List<?> l = (List<?>) o; int[] a = new int[l.size()]; for (int i = 0; i < a.length; i++) a[i] = ((Number) l.get(i)).intValue(); return a; }

    String tx(String k) { return ChatColor.translateAlternateColorCodes('&', getConfig().getString("text." + k, k)); }
    String pre() { return tx("prefix"); }
    void title(Player p, String t, String sub) { p.showTitle(net.kyori.adventure.title.Title.title(net.kyori.adventure.text.Component.text(t), net.kyori.adventure.text.Component.text(sub))); }
    static String fmt(long ms) { long s = ms / 1000; return s / 60 + ":" + String.format("%02d", s % 60) + "." + (ms % 1000) / 100; }
    Location centre(int[] b) { return new Location(world, b[0] + .5, b[1] + .5, b[2] + .5); }
    void saveRec() { try { rec.save(recFile); } catch (Exception ex) { getLogger().warning("could not save records: " + ex); } }

    // ---------- the lent bow ----------
    boolean lent(ItemStack it) { return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(KEY, PersistentDataType.BYTE); }
    ItemStack make(Material m, String name) {
        ItemStack it = new ItemStack(m); ItemMeta im = it.getItemMeta();
        im.setDisplayName(ChatColor.GOLD + name); im.setUnbreakable(true);
        im.getPersistentDataContainer().set(KEY, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(im); return it;
    }
    /** take every lent item out of a player's inventory */
    void strip(Player p) {
        ItemStack[] c = p.getInventory().getContents(); boolean ch = false;
        for (int i = 0; i < c.length; i++) if (lent(c[i])) { c[i] = null; ch = true; }
        if (ch) p.getInventory().setContents(c);
        if (lent(p.getItemOnCursor())) p.setItemOnCursor(null);
    }
    boolean equip(Player p) {
        strip(p);
        var inv = p.getInventory();
        int hot = -1; for (int i = 0; i < 9; i++) if (inv.getItem(i) == null) { hot = i; break; }
        int arrow = inv.firstEmpty() == hot ? -1 : inv.firstEmpty();
        if (hot >= 0 && arrow < 0) for (int i = 0; i < 36; i++) if (i != hot && inv.getItem(i) == null) { arrow = i; break; }
        if (hot < 0 || arrow < 0) return false;
        inv.setItem(hot, make(Material.BOW, tx("bow")));
        inv.setItem(arrow, make(Material.ARROW, tx("bow")));
        inv.setHeldItemSlot(hot);
        return true;
    }

    // ---------- a run ----------
    boolean unlocked(UUID u) { return !getConfig().getBoolean("require-unlock", true) || rec.getBoolean("players." + u + ".unlocked"); }

    void start(Player p) {
        Run old = runs.get(p.getUniqueId()); if (old != null) end(old, null, false);
        if (lamps.isEmpty() || world == null || !p.getWorld().equals(world)) return;
        if (!equip(p)) { p.sendMessage(pre() + tx("no-room")); return; }
        Run r = new Run(p); runs.put(r.id, r);
        title(p, tx("start-title"), tx("start-sub"));
        p.sendMessage(pre() + tx("start"));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 0.8f);
        wake(r, p);
    }

    Display overlay(Player p, int[] b, boolean awake) {
        Location l = new Location(world, b[0], b[1], b[2]);
        BlockDisplay d = world.spawn(l, BlockDisplay.class, x -> {
            x.setBlock(Bukkit.createBlockData("minecraft:waxed_copper_bulb[lit=true,powered=false]"));
            float s = awake ? 1.12f : 1.04f, o = (1f - s) / 2f;
            x.setTransformation(new Transformation(new Vector3f(o, o, o), new Quaternionf(), new Vector3f(s, s, s), new Quaternionf()));
            x.setBrightness(new Display.Brightness(15, 15));
            x.setViewRange(4f);
            if (awake) { x.setGlowing(true); x.setGlowColorOverride(Color.YELLOW); }
            x.setPersistent(false); x.addScoreboardTag(TAG); x.setVisibleByDefault(false);
        });
        p.showEntity(this, d);
        return d;
    }
    /** the pad of the run's current lamp: a glowing gold tile that shows through the tree */
    void padMark(Run r, Player p) {
        if (r.padFor == r.idx && r.pad != null && r.pad.isValid()) return;
        if (r.pad != null) r.pad.remove();
        int[] m = lamps.get(r.idx).mark;
        BlockDisplay d = world.spawn(new Location(world, m[0], m[1] - 1, m[2]), BlockDisplay.class, x -> {
            x.setBlock(Material.GOLD_BLOCK.createBlockData());
            x.setTransformation(new Transformation(new Vector3f(-1.02f, -0.02f, -1.02f), new Quaternionf(), new Vector3f(3.04f, 1.04f, 3.04f), new Quaternionf()));
            x.setBrightness(new Display.Brightness(15, 15)); x.setViewRange(6f);
            x.setGlowing(true); x.setGlowColorOverride(Color.YELLOW);
            x.setPersistent(false); x.addScoreboardTag(TAG); x.setVisibleByDefault(false);
        });
        p.showEntity(this, d); r.pad = d; r.padFor = r.idx;
    }
    boolean onPad(Location l, int[] m) {
        double rad = getConfig().getDouble("mark-radius", 2.6);
        return Math.hypot(l.getX() - (m[0] + .5), l.getZ() - (m[2] + .5)) <= rad && Math.abs(l.getY() - m[1]) <= 2.5;
    }
    void unglow(Run r) { if (r.glow != null) { r.glow.remove(); r.glow = null; } }
    boolean isTop(Run r) { return r.idx == lamps.size() - 1; }
    /** wake the run's current lamp */
    void wake(Run r, Player p) {
        unglow(r); r.cycle = 0; padMark(r, p);
        if (!isTop(r)) r.glow = overlay(p, lamps.get(r.idx).lamp, true);
    }
    int lead() { return getConfig().getInt("top-lamp.bell-lead", 20); }
    int litT() { return getConfig().getInt("top-lamp.lit", 40); }
    int period() { return lead() + litT() + Math.max(0, getConfig().getInt("top-lamp.dark", 80) - lead()); }
    /** is the top lamp showing (with a short grace for the arrow's flight)? */
    boolean topLit(Run r, int grace) { int t = r.cycle % period(); return t >= lead() && t < lead() + litT() + grace; }

    void tick() {
        tickNo += 2;
        long now = System.currentTimeMillis();
        int limit = getConfig().getInt("time-limit", 300);
        double leave = getConfig().getDouble("leave-distance", 110);
        for (Run r : new ArrayList<>(runs.values())) {
            Player p = Bukkit.getPlayer(r.id);
            if (p == null || p.isDead() || !p.getWorld().equals(world)) { end(r, null, true); continue; }
            if (r.done) { if (now >= r.endAt) end(r, null, true); continue; }
            Lamp first = lamps.get(0);
            if (p.getLocation().distanceSquared(centre(first.mark)) > leave * leave) { end(r, tx("left"), true); continue; }
            if (r.startMs > 0 && now - r.startMs >= limit * 1000L) {
                title(p, tx("timeout-title"), ""); p.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1f, 0.8f);
                end(r, tx("timeout"), true); continue;
            }
            Lamp l = lamps.get(r.idx);
            // the top lamp: a bell, then lit, then dark
            if (isTop(r)) {
                int t = r.cycle % period();
                if (t == 0) p.playSound(centre(l.lamp), Sound.BLOCK_BELL_USE, 4f, 1.4f);
                if (t == lead()) { unglow(r); r.glow = overlay(p, l.lamp, true); p.playSound(centre(l.lamp), Sound.BLOCK_NOTE_BLOCK_CHIME, 4f, 2f); }
                if (t == lead() + litT()) unglow(r);
                r.cycle += 2;
            }
            // sparks: round the awake lamp, and a soft column on its mark
            if (tickNo % 6 == 0) {
                if (r.glow != null) p.spawnParticle(Particle.WAX_ON, centre(l.lamp), 6, .6, .6, .6, 0, null, true);
                Location m = centre(l.mark);
                if (!onPad(p.getLocation(), l.mark)) for (double y = -.4; y <= 14; y += .45) p.spawnParticle(Particle.END_ROD, m.getX(), m.getY() + y, m.getZ(), 1, .05, .1, .05, 0, null, true);
            }
            if (tickNo % 10 == 0) {
                long left = r.startMs == 0 ? limit * 1000L : limit * 1000L - (now - r.startMs);
                p.sendActionBar(ChatColor.GOLD + "Lamp " + (r.idx + 1) + "/" + lamps.size() + ChatColor.GRAY + "  \u2022  " + (onPad(p.getLocation(), l.mark) ? ChatColor.GREEN + tx("on-pad") : ChatColor.YELLOW + tx("to-pad").replace("%where%", l.where)) + ChatColor.GRAY + "  \u2022  " + (left < 30000 ? ChatColor.RED : ChatColor.AQUA) + fmt(Math.max(0, left)).replaceAll("\\.\\d$", ""));
            }
        }
        if (tickNo % 100 == 0) board(false);
    }

    void hit(Run r, Player p) {
        Lamp l = lamps.get(r.idx);
        unglow(r);
        r.lit.add(overlay(p, l.lamp, false));
        Location c = centre(l.lamp);
        p.spawnParticle(Particle.FIREWORK, c, 40, .4, .4, .4, .08, null, true);
        p.spawnParticle(Particle.END_ROD, c, 20, .3, .3, .3, .03, null, true);
        float pitch = (float) Math.pow(2, (r.idx * 2 - 12 + 6) / 12.0);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, pitch);
        p.playSound(p.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.7f, pitch);
        r.idx++;
        if (r.idx >= lamps.size()) { win(r, p); return; }
        title(p, "", tx("lit").replace("%n%", String.valueOf(r.idx)));
        Lamp n = lamps.get(r.idx);
        p.sendMessage(pre() + tx(java.util.Arrays.equals(n.mark, l.mark) ? "next-same" : "next").replace("%where%", n.where).replace("%lamp%", Character.toLowerCase(n.name.charAt(0)) + n.name.substring(1)));
        wake(r, p);
    }

    void win(Run r, Player p) {
        r.idx = lamps.size() - 1;
        long ms = System.currentTimeMillis() - r.startMs;
        if (r.pad != null) { r.pad.remove(); r.pad = null; }
        r.done = true; r.endAt = System.currentTimeMillis() + 25000;
        strip(p);
        String base = "players." + r.id;
        long bestAll = bestTime();
        boolean pb = ms < rec.getLong(base + ".ms", Long.MAX_VALUE), record = ms < bestAll && rec.getInt("clears", 0) > 0;
        if (pb) rec.set(base + ".ms", ms);
        rec.set(base + ".name", r.name); rec.set(base + ".clears", rec.getInt(base + ".clears", 0) + 1); rec.set("clears", rec.getInt("clears", 0) + 1);
        saveRec();
        title(p, tx("win-title"), fmt(ms));
        p.sendMessage(pre() + tx("win").replace("%time%", fmt(ms)) + (pb ? " " + ChatColor.GREEN + tx("best") : ""));
        if (record) Bukkit.broadcastMessage(pre() + ChatColor.GOLD + tx("record").replace("%player%", r.name).replace("%time%", fmt(ms)));
        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.4f);
        // every lamp flares, bottom to top
        for (int i = 0; i < lamps.size(); i++) { final Location c = centre(lamps.get(i).lamp); final int k = i;
            Bukkit.getScheduler().runTaskLater(this, () -> { if (!p.isOnline()) return; p.spawnParticle(Particle.FIREWORK, c, 60, .5, .5, .5, .12, null, true); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, (float) Math.pow(2, (k * 2 - 6) / 12.0)); }, 4L + i * 4L); }
        // the bundle falls out of the crown to the shooter's feet
        final Location from = centre(lamps.get(lamps.size() - 1).lamp).add(0, -2, 0);
        final ItemDisplay bundle = world.spawn(from, ItemDisplay.class, x -> { x.setItemStack(new ItemStack(Material.BUNDLE)); x.setBillboard(Display.Billboard.CENTER); x.setBrightness(new Display.Brightness(15, 15)); x.setViewRange(4f); x.setPersistent(false); x.addScoreboardTag(TAG); x.setTeleportDuration(3); });
        final int steps = 30;
        for (int i = 1; i <= steps; i++) { final double u = i / (double) steps;
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (!bundle.isValid()) return;
                Location to = p.isOnline() ? p.getLocation().add(0, 1.0, 0) : from;
                Location at = from.clone().add(to.toVector().subtract(from.toVector()).multiply(u * u));
                bundle.teleport(at);
                if (p.isOnline()) p.spawnParticle(Particle.WAX_ON, at, 3, .2, .2, .2, 0, null, true);
            }, 36L + i * 2L); }
        Bukkit.getScheduler().runTaskLater(this, () -> {
            bundle.remove();
            if (p.isOnline()) { p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 1f, 0.8f); p.spawnParticle(Particle.END_ROD, p.getLocation().add(0, 1, 0), 30, .4, .5, .4, .05, null, true); }
            for (String c : getConfig().getStringList("finish-commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", r.name));
        }, 36L + steps * 2L + 6L);
        board(true);
    }

    void end(Run r, String why, boolean takeBow) {
        runs.remove(r.id);
        unglow(r); if (r.pad != null) r.pad.remove(); r.lit.forEach(Entity::remove); r.lit.clear();
        Player p = Bukkit.getPlayer(r.id);
        if (p != null) { if (takeBow) strip(p); if (why != null) p.sendMessage(pre() + why); }
    }

    // ---------- best times ----------
    long bestTime() {
        long b = Long.MAX_VALUE; var s = rec.getConfigurationSection("players");
        if (s != null) for (String k : s.getKeys(false)) { long v = s.getLong(k + ".ms", Long.MAX_VALUE); if (v < b) b = v; }
        return b;
    }
    List<String> top(int n) {
        List<Object[]> l = new ArrayList<>(); var s = rec.getConfigurationSection("players");
        if (s != null) for (String k : s.getKeys(false)) if (s.contains(k + ".ms")) l.add(new Object[]{s.getString(k + ".name", "?"), s.getLong(k + ".ms")});
        l.sort(Comparator.comparingLong(o -> (Long) o[1]));
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(n, l.size()); i++) out.add((i + 1) + ". " + l.get(i)[0] + "  " + fmt((Long) l.get(i)[1]));
        if (out.isEmpty()) out.add(ChatColor.GRAY + "Nobody yet");
        return out;
    }
    void board(boolean redo) {
        List<Double> d = getConfig().getDoubleList("board");
        if (d.size() < 3 || world == null) return;
        Location l = new Location(world, d.get(0), d.get(1), d.get(2));
        if (!world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;
        String text = ChatColor.GOLD + tx("board-title") + "\n" + ChatColor.YELLOW + tx("board-sub") + "\n" + ChatColor.WHITE + String.join("\n", top(5));
        List<Entity> have = new ArrayList<>();
        for (Entity e : world.getNearbyEntities(l, 2, 3, 2)) if (e instanceof TextDisplay && e.getScoreboardTags().contains("lc_board")) have.add(e);
        if (have.size() == 1) { if (redo) ((TextDisplay) have.get(0)).setText(text); return; }
        have.forEach(Entity::remove);
        world.spawn(l, TextDisplay.class, t -> { t.setText(text); t.setBillboard(Display.Billboard.CENTER); t.addScoreboardTag("lc_board"); t.addScoreboardTag(TAG); t.setPersistent(false); });
    }

    // ---------- events ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void onShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player p) || !lent(e.getBow())) return;
        e.setConsumeItem(false);
        Bukkit.getScheduler().runTask(this, p::updateInventory);
        Run r = runs.get(p.getUniqueId());
        Entity ar = e.getProjectile();
        if (ar instanceof AbstractArrow a) a.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
        if (r == null || r.done) { ar.remove(); strip(p); return; }
        if (r.startMs == 0) r.startMs = System.currentTimeMillis();
        int[] m = lamps.get(r.idx).mark; Location l = p.getLocation();
        boolean on = onPad(l, m);
        ar.addScoreboardTag(TAG); ar.addScoreboardTag(on ? "lc_on" : "lc_off"); ar.addScoreboardTag("lc_" + r.idx);
    }

    @EventHandler public void onHit(ProjectileHitEvent e) {
        Entity ar = e.getEntity();
        if (!ar.getScoreboardTags().contains(TAG)) return;
        Bukkit.getScheduler().runTaskLater(this, ar::remove, 10L);
        if (!(e.getEntity().getShooter() instanceof Player p)) return;
        Run r = runs.get(p.getUniqueId());
        if (r == null || r.done || !ar.getScoreboardTags().contains("lc_" + r.idx)) return;
        Block b = e.getHitBlock();
        Location at = ar.getLocation();
        int which = -1;
        for (int i = 0; i < lamps.size(); i++) { int[] q = lamps.get(i).lamp;
            boolean block = b != null && b.getX() == q[0] && b.getZ() == q[2] && Math.abs(b.getY() - q[1]) <= 1;
            if (block || at.distanceSquared(centre(q)) <= 1.2 * 1.2) { which = i; break; } }
        if (which < 0) return;
        if (which != r.idx) { if (which > r.idx) { title(p, "", ChatColor.RED + tx("wrong")); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f); } return; }
        if (!ar.getScoreboardTags().contains("lc_on")) { title(p, "", ChatColor.RED + tx("off-mark")); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f); return; }
        if (isTop(r) && !topLit(r, 8)) { title(p, "", ChatColor.RED + tx("dark")); p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.6f); return; }
        hit(r, p);
    }

    /** right-click the first gold mark to begin (again) */
    @EventHandler public void onClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null || lamps.isEmpty()) return;
        Block b = e.getClickedBlock(); int[] m = lamps.get(0).mark;
        if (!b.getWorld().equals(world) || b.getX() != m[0] || b.getY() != m[1] - 1 || b.getZ() != m[2]) return;
        Player p = e.getPlayer();
        if (lent(e.getItem())) return;
        long now = System.currentTimeMillis(); if (now - clickCool.getOrDefault(p.getUniqueId(), 0L) < 1500) return; clickCool.put(p.getUniqueId(), now);
        if (!unlocked(p.getUniqueId())) { p.sendMessage(pre() + tx("locked")); return; }
        start(p);
    }

    @EventHandler public void onDrop(PlayerDropItemEvent e) { if (lent(e.getItemDrop().getItemStack())) e.setCancelled(true); }
    @EventHandler public void onInv(InventoryClickEvent e) {
        boolean l = lent(e.getCurrentItem()) || lent(e.getCursor()) || (e.getHotbarButton() >= 0 && lent(e.getWhoClicked().getInventory().getItem(e.getHotbarButton())));
        if (l && e.getView().getTopInventory().getType() != InventoryType.CRAFTING) e.setCancelled(true);
    }
    @EventHandler public void onDrag(InventoryDragEvent e) { if (lent(e.getOldCursor()) && e.getView().getTopInventory().getType() != InventoryType.CRAFTING) e.setCancelled(true); }
    @EventHandler public void onSwap(PlayerSwapHandItemsEvent e) { if (lent(e.getMainHandItem()) || lent(e.getOffHandItem())) e.setCancelled(true); }
    @EventHandler public void onDeath(PlayerDeathEvent e) { e.getDrops().removeIf(this::lent); Run r = runs.get(e.getEntity().getUniqueId()); if (r != null) end(r, null, true); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { Run r = runs.get(e.getPlayer().getUniqueId()); if (r != null) end(r, null, true); strip(e.getPlayer()); }
    @EventHandler public void onJoin(PlayerJoinEvent e) { strip(e.getPlayer()); }

    // ---------- commands ----------
    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        boolean admin = s.hasPermission("lampclimb.admin");
        String op = a.length > 0 ? a[0].toLowerCase() : "";
        switch (op) {
            case "top" -> { s.sendMessage(pre() + tx("board-sub")); for (String l : top(10)) s.sendMessage(l); }
            case "leave" -> { if (s instanceof Player p) { Run r = runs.get(p.getUniqueId()); if (r != null) end(r, tx("left"), true); } }
            case "start", "unlock" -> {
                if (!admin) return true;
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : s instanceof Player p ? p : null;
                if (t == null) { s.sendMessage("player not online"); return true; }
                rec.set("players." + t.getUniqueId() + ".unlocked", true); rec.set("players." + t.getUniqueId() + ".name", t.getName()); saveRec();
                if (op.equals("start")) start(t);
                s.sendMessage(op + " ok for " + t.getName());
            }
            case "stop" -> { if (admin) { for (Run r : new ArrayList<>(runs.values())) end(r, tx("left"), true); s.sendMessage("stopped"); } }
            case "reload" -> { if (admin) { for (Run r : new ArrayList<>(runs.values())) end(r, tx("left"), true); load(); board(true); s.sendMessage("reloaded"); } }
            case "status" -> { if (admin) { s.sendMessage(lamps.size() + " lamps, " + runs.size() + " shooting"); for (Run r : runs.values()) s.sendMessage(r.name + " lamp " + (r.idx + 1) + (r.done ? " done" : "")); } }
            default -> {
                if (s instanceof Player p) {
                    Run r = runs.get(p.getUniqueId());
                    if (r != null && !r.done) p.sendMessage(pre() + "Lamp " + (r.idx + 1) + " of " + lamps.size() + ": " + lamps.get(r.idx).name + ", from the pad on " + lamps.get(r.idx).where + ".  /lamps leave");
                    else { long ms = rec.getLong("players." + p.getUniqueId() + ".ms", 0); p.sendMessage(pre() + (ms > 0 ? "Your best climb: " + fmt(ms) + ". " : "") + "Right-click the first gold pad on the first flet of the great tree to shoot.  /lamps top"); }
                } else s.sendMessage("lamps start|unlock <player>, stop, reload, status, top");
            }
        }
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        if (a.length == 1) { List<String> o = new ArrayList<>(List.of("leave", "top")); if (s.hasPermission("lampclimb.admin")) o.addAll(List.of("start", "unlock", "stop", "reload", "status")); o.removeIf(x -> !x.startsWith(a[0].toLowerCase())); return o; }
        return null;
    }
}
