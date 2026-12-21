package realmhomes;

import java.io.File;
import java.io.InputStreamReader;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Lantern;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

public final class RealmHomes extends JavaPlugin implements Listener {
    static final class Plot {
        Cap cap; int n; String size;
        int[] door, min, max;     // min/max already widened to include the door cells
        int nx, nz;               // outward direction from the house to its door
        UUID owner; String ownerName; long since;
        final Set<UUID> friends = new LinkedHashSet<>();
        final List<int[]> marks = new ArrayList<>();   // the two gate lamps
        int[] hook;               // fixed lamp spot from the plot data (Crossway), else null
        int[] legacy;             // old single lamp from 1.0/1.1, removed on first sync
        final Set<String> placed = new HashSet<>();
        boolean has(int x, int y, int z) { return x >= min[0] && x <= max[0] && y >= min[1] && y <= max[1] && z >= min[2] && z <= max[2]; }
        boolean isDoor(int x, int y, int z) { return x == door[0] && z == door[2] && (y == door[1] || y == door[1] + 1); }
        boolean member(UUID u) { return u.equals(owner) || friends.contains(u); }
    }
    static final class Cap {
        String id, name; boolean enabled; int percent = 25; Material marker = Material.LANTERN; int lampForward = 3, lampUp = 1; boolean strip = false;
        final Map<String, Integer> price = new HashMap<>();
        final List<Plot> plots = new ArrayList<>();
        int[] bmin = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, bmax = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        int[] ledger;
        boolean near(int x, int y, int z) { return x >= bmin[0] && x <= bmax[0] && y >= bmin[1] && y <= bmax[1] && z >= bmin[2] && z <= bmax[2]; }
    }

    private final Map<String, Cap> caps = new LinkedHashMap<>();
    private World world;
    private YamlConfiguration defCfg;
    private File dataFile; private YamlConfiguration data;
    private List<String> decor = List.of(), locked = List.of();
    private final Map<UUID, Long> infoAt = new HashMap<>();
    private final Map<UUID, Long> warnAt = new HashMap<>();
    private final Map<String, Long> seen = new HashMap<>();

    @Override public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "homes.yml");
        reload();
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTask(this, () -> { if (world != null) for (org.bukkit.Chunk ch : world.getLoadedChunks()) syncChunk(ch.getX(), ch.getZ()); });
    }

    private static Component t(String s, NamedTextColor c) { return Component.text(s, c); }
    private static final Component PFX = Component.text("[Homes] ", NamedTextColor.GOLD);
    private void say(CommandSender p, Component c) { p.sendMessage(PFX.append(c)); }
    private void say(CommandSender p, String s) { say(p, Component.text(s, NamedTextColor.WHITE)); }
    private void err(CommandSender p, String s) { say(p, Component.text(s, NamedTextColor.RED)); }
    private static Component button(String label, String cmd, String hover, NamedTextColor col) {
        return Component.text("[" + label + "]", col, TextDecoration.BOLD).clickEvent(ClickEvent.runCommand(cmd)).hoverEvent(HoverEvent.showText(Component.text(hover)));
    }

    // ---------- load / save ----------
    private void reload() {
        reloadConfig();
        caps.clear();
        defCfg = null;
        try {   // capitals added in newer versions are copied into an existing config.yml
            var in0 = getResource("config.yml");
            if (in0 != null) {
                YamlConfiguration def = YamlConfiguration.loadConfiguration(new InputStreamReader(in0)); defCfg = def;
                ConfigurationSection dc = def.getConfigurationSection("capitals"); boolean ch = false;
                ConfigurationSection uc = getConfig().getConfigurationSection("capitals");
                if (dc != null) for (String id0 : dc.getKeys(false)) if (uc == null || !uc.getKeys(false).contains(id0)) {
                    for (String k0 : dc.getConfigurationSection(id0).getKeys(true)) { Object v0 = dc.get(id0 + "." + k0); if (!(v0 instanceof ConfigurationSection)) getConfig().set("capitals." + id0 + "." + k0, v0); }
                    ch = true;
                }
                if (ch) saveConfig();
            }
        } catch (Exception ex) { getLogger().warning("Config merge failed: " + ex); }
        world = Bukkit.getWorld(getConfig().getString("world", "world"));
        decor = getConfig().getStringList("decor").stream().map(String::toUpperCase).toList();
        locked = getConfig().getStringList("locked").stream().map(String::toUpperCase).toList();
        data = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection cs = getConfig().getConfigurationSection("capitals");
        if (cs != null) for (String id : cs.getKeys(false)) {
            ConfigurationSection c = cs.getConfigurationSection(id);
            Cap cap = new Cap(); cap.id = id; cap.name = defCfg != null ? defCfg.getString("capitals." + id + ".name", c.getString("name", id)) : c.getString("name", id); cap.enabled = c.getBoolean("enabled", false); cap.percent = c.getInt("sale-percent", 25);
            Material m = Material.matchMaterial(c.getString("marker", "LANTERN"));
            cap.marker = m != null ? m : Material.LANTERN;
            cap.lampForward = c.getInt("lamp-forward", 3); cap.lampUp = c.getInt("lamp-up", 1); cap.strip = c.getBoolean("strip-builtin-lamps", id.equals("hollowmere") || id.equals("crossway") || id.equals("bywater"));
            ConfigurationSection pr = c.getConfigurationSection("price");
            if (pr != null) for (String k : pr.getKeys(false)) cap.price.put(k, pr.getInt(k));
            var in = getResource("capitals/" + id + ".yml");
            if (in == null) { getLogger().warning("No plot file for " + id); continue; }
            YamlConfiguration y = YamlConfiguration.loadConfiguration(new InputStreamReader(in));
            ConfigurationSection ps = y.getConfigurationSection("plots");
            for (String k : ps.getKeys(false)) {
                ConfigurationSection p = ps.getConfigurationSection(k);
                Plot pl = new Plot(); pl.cap = cap; pl.n = Integer.parseInt(k); pl.size = p.getString("size", "m");
                List<Integer> d = p.getIntegerList("door"), a = p.getIntegerList("min"), b = p.getIntegerList("max");
                pl.door = new int[]{d.get(0), d.get(1), d.get(2)};
                pl.min = new int[]{a.get(0), a.get(1), a.get(2)}; pl.max = new int[]{b.get(0), b.get(1), b.get(2)};
                List<Integer> hk = p.getIntegerList("lamp"); if (hk.size() == 3) pl.hook = new int[]{hk.get(0), hk.get(1), hk.get(2)};
                // which side the door is on
                if (pl.door[2] > pl.max[2]) { pl.nz = 1; } else if (pl.door[2] < pl.min[2]) { pl.nz = -1; }
                else if (pl.door[0] > pl.max[0]) { pl.nx = 1; } else if (pl.door[0] < pl.min[0]) { pl.nx = -1; }
                else {   // door inside the box: the nearest face is the front
                    int[] dd = {pl.door[0] - pl.min[0], pl.max[0] - pl.door[0], pl.door[2] - pl.min[2], pl.max[2] - pl.door[2]};
                    int bi = 0; for (int i = 1; i < 4; i++) if (dd[i] < dd[bi]) bi = i;
                    if (bi == 0) pl.nx = -1; else if (bi == 1) pl.nx = 1; else if (bi == 2) pl.nz = -1; else pl.nz = 1;
                }
                if (pl.hook != null) { for (int i = 0; i < 3; i++) { pl.min[i] = Math.min(pl.min[i], pl.hook[i]); pl.max[i] = Math.max(pl.max[i], pl.hook[i]); } }
                // widen to include the door cells and the lintel above
                pl.min[0] = Math.min(pl.min[0], pl.door[0]); pl.max[0] = Math.max(pl.max[0], pl.door[0]);
                pl.min[2] = Math.min(pl.min[2], pl.door[2]); pl.max[2] = Math.max(pl.max[2], pl.door[2]);
                pl.min[1] = Math.min(pl.min[1], pl.door[1]); pl.max[1] = Math.max(pl.max[1], pl.door[1] + 3);
                for (int i = 0; i < 3; i++) { cap.bmin[i] = Math.min(cap.bmin[i], pl.min[i] - 3); cap.bmax[i] = Math.max(cap.bmax[i], pl.max[i] + 3); }
                String base = id + "." + k;
                if (data.contains(base + ".owner")) {
                    pl.owner = UUID.fromString(data.getString(base + ".owner")); pl.ownerName = data.getString(base + ".name", "?");
                    pl.since = data.getLong(base + ".since");
                    for (String f : data.getStringList(base + ".friends")) pl.friends.add(UUID.fromString(f));
                    List<Integer> mk = data.getIntegerList(base + ".mark");
                    if (mk.size() == 3) pl.legacy = new int[]{mk.get(0), mk.get(1), mk.get(2)};
                    for (String m2 : data.getStringList(base + ".marks")) { String[] q = m2.split(","); pl.marks.add(new int[]{Integer.parseInt(q[0]), Integer.parseInt(q[1]), Integer.parseInt(q[2])}); }
                    pl.placed.addAll(data.getStringList(base + ".placed"));
                }
                cap.plots.add(pl);
            }
            List<Integer> lg = data.getIntegerList("ledger." + id);
            if (lg.size() == 3) cap.ledger = new int[]{lg.get(0), lg.get(1), lg.get(2)};
            caps.put(id, cap);
        }
        int owned = 0; for (Cap c : caps.values()) for (Plot p : c.plots) if (p.owner != null) owned++;
        getLogger().info("Loaded " + caps.size() + " capitals, " + owned + " homes owned");
    }

    private void save(Plot p) {
        String base = p.cap.id + "." + p.n;
        if (p.owner == null) { data.set(base, null); }
        else {
            data.set(base + ".owner", p.owner.toString()); data.set(base + ".name", p.ownerName); data.set(base + ".since", p.since);
            data.set(base + ".friends", p.friends.stream().map(UUID::toString).toList());
            data.set(base + ".mark", p.legacy == null ? null : List.of(p.legacy[0], p.legacy[1], p.legacy[2]));
            data.set(base + ".marks", p.marks.stream().map(m -> m[0] + "," + m[1] + "," + m[2]).toList());
            data.set(base + ".placed", new ArrayList<>(p.placed));
        }
        flush();
    }
    private void flush() { try { data.save(dataFile); } catch (Exception e) { getLogger().warning("Could not save homes.yml: " + e); } }

    // ---------- lookups ----------
    private Plot plotAt(Block b) {
        if (b.getWorld() != world) return null;
        int x = b.getX(), y = b.getY(), z = b.getZ();
        for (Cap c : caps.values()) { if (!c.enabled || !c.near(x, y, z)) continue; for (Plot p : c.plots) if (p.has(x, y, z)) return p; }
        return null;
    }
    private Plot plotAtDoor(Block b) {
        if (b.getWorld() != world) return null;
        int x = b.getX(), y = b.getY(), z = b.getZ();
        for (Cap c : caps.values()) { if (!c.enabled || !c.near(x, y, z)) continue; for (Plot p : c.plots) if (p.isDoor(x, y, z)) return p; }
        return null;
    }
    private Cap cap(String id) { return id == null ? null : caps.get(id.toLowerCase()); }
    private Plot plot(Cap c, String n) { try { int k = Integer.parseInt(n); for (Plot p : c.plots) if (p.n == k) return p; } catch (Exception ignored) { } return null; }
    private List<Plot> homesOf(UUID u) { List<Plot> r = new ArrayList<>(); for (Cap c : caps.values()) for (Plot p : c.plots) if (u.equals(p.owner)) r.add(p); return r; }
    private boolean matches(String name, List<String> words) {
        for (String w : words) if (name.equals(w) || name.endsWith("_" + w)) return true;
        return false;
    }
    private boolean admin(Player p) { return p.hasPermission("realmhomes.admin"); }
    private int owned(Cap c) { int n = 0; for (Plot p : c.plots) if (p.owner != null) n++; return n; }
    private int limit(Cap c) { return Math.min(c.plots.size(), (int) Math.ceil(c.plots.size() * c.percent / 100.0)); }
    private boolean soldOut(Cap c) { return owned(c) >= limit(c); }
    private int price(Plot p) { return p.cap.price.getOrDefault(p.size, 32); }
    private static String sizeName(String s) { return s.equals("s") ? "small" : s.equals("l") ? "large" : "medium"; }

    // ---------- the lit lamp ----------
    private boolean isLamp(Material m) { return m.name().endsWith("LANTERN"); }
    private int[][] lampSpots(Plot p) {
        if (p.hook != null) return new int[][]{p.hook};
        int fw = p.cap.lampForward, up = p.cap.lampUp;
        int sx = p.nz, sz = p.nx;   // sideways, perpendicular to the door direction
        return new int[][]{
            {p.door[0] + p.nx * fw + sx, p.door[1] + up, p.door[2] + p.nz * fw + sz},
            {p.door[0] + p.nx * fw - sx, p.door[1] + up, p.door[2] + p.nz * fw - sz}};
    }
    /** Lit lanterns on the gate posts: they appear when a home is bought. */
    private void placeMarker(Plot p) {
        p.marks.clear();
        for (int[] o : lampSpots(p)) {
            Block b = world.getBlockAt(o[0], o[1], o[2]);
            if (p.hook != null) {
                b.setType(p.cap.marker, false);
                if (b.getBlockData() instanceof Lantern l) { l.setHanging(true); b.setBlockData(l, false); }
                p.marks.add(new int[]{o[0], o[1], o[2]});
                continue;
            }
            Block below = b.getRelative(0, -1, 0);
            if (!(b.getType().isAir() || isLamp(b.getType()) || b.isReplaceable())) continue;
            if (!below.getType().isSolid() && !below.getType().name().endsWith("FENCE")) continue;
            b.setType(p.cap.marker, false);
            if (b.getBlockData() instanceof Lantern l) { l.setHanging(false); b.setBlockData(l, false); }
            p.marks.add(new int[]{o[0], o[1], o[2]});
        }
        if (p.marks.isEmpty()) getLogger().warning("No spot for the gate lamps at " + p.cap.id + " home " + p.n);
    }
    private void removeMarker(Plot p) {
        for (int[] m : p.marks) { Block b = world.getBlockAt(m[0], m[1], m[2]); if (isLamp(b.getType())) b.setType(Material.AIR, false); }
        p.marks.clear();
    }
    private void stripUnsold(Plot p) {
        if (!p.cap.strip) return;
        for (int[] o : lampSpots(p)) { Block b = world.getBlockAt(o[0], o[1], o[2]); if (isLamp(b.getType())) b.setType(Material.AIR, false); }
    }
    private boolean isMark(Plot p, Block b) {
        for (int[] m : p.marks) if (b.getX() == m[0] && b.getY() == m[1] && b.getZ() == m[2]) return true;
        return false;
    }
    /** Bring a home's lamps in line with its owner state; runs as its chunk loads. */
    private void sync(Plot p) {
        if (p.legacy != null) {
            Block b = world.getBlockAt(p.legacy[0], p.legacy[1], p.legacy[2]);
            if (isLamp(b.getType())) b.setType(Material.AIR, false);
            p.legacy = null;
            if (p.owner != null) { placeMarker(p); }
            save(p);
            return;
        }
        if (p.owner == null) { stripUnsold(p); return; }
        if (p.marks.isEmpty()) { placeMarker(p); save(p); return; }
        for (int[] m : p.marks) { Block b = world.getBlockAt(m[0], m[1], m[2]); if (b.getType().isAir()) { b.setType(p.cap.marker, false); } }
    }
    private void syncChunk(int cx, int cz) {
        for (Cap c : caps.values()) { if (!c.enabled) continue; for (Plot p : c.plots) if ((p.door[0] >> 4) == cx && (p.door[2] >> 4) == cz && world.isChunkLoaded(cx, cz)) sync(p); }
    }
    @EventHandler public void onChunk(org.bukkit.event.world.ChunkLoadEvent e) {
        if (e.getWorld() != world) return;
        int cx = e.getChunk().getX(), cz = e.getChunk().getZ();
        Bukkit.getScheduler().runTask(this, () -> syncChunk(cx, cz));
    }

    // ---------- money ----------
    private int count(Player pl, Material m) { int n = 0; for (ItemStack i : pl.getInventory().getStorageContents()) if (i != null && i.getType() == m) n += i.getAmount(); return n; }
    private void take(Player pl, Material m, int amount) {
        ItemStack[] c = pl.getInventory().getStorageContents();
        for (int i = 0; i < c.length && amount > 0; i++) {
            ItemStack s = c[i]; if (s == null || s.getType() != m) continue;
            int k = Math.min(amount, s.getAmount()); amount -= k;
            if (k == s.getAmount()) c[i] = null; else s.setAmount(s.getAmount() - k);
        }
        pl.getInventory().setStorageContents(c);
    }
    private void give(Player pl, Material m, int amount) {
        while (amount > 0) {
            int k = Math.min(amount, 64); amount -= k;
            for (ItemStack left : pl.getInventory().addItem(new ItemStack(m, k)).values()) pl.getWorld().dropItem(pl.getLocation(), left);
        }
    }
    private boolean pay(Player pl, int price) {
        int d = count(pl, Material.DIAMOND), b = count(pl, Material.DIAMOND_BLOCK);
        if (d + 9 * b < price) return false;
        int useD = Math.min(d, price), rem = price - useD, useB = (rem + 8) / 9;
        take(pl, Material.DIAMOND, useD); take(pl, Material.DIAMOND_BLOCK, useB);
        give(pl, Material.DIAMOND, useB * 9 - rem);
        return true;
    }

    // ---------- buying ----------
    private void buy(Player pl, Plot p) {
        if (!p.cap.enabled) { err(pl, "Homes in " + p.cap.name + " are not open yet."); return; }
        if (p.owner != null) { err(pl, "Home No. " + p.n + " already has an owner."); return; }
        if (soldOut(p.cap) && !admin(pl)) { err(pl, "All " + limit(p.cap) + " homes open for sale in " + p.cap.name + " are taken for now. More open as the realm grows."); return; }
        int max = getConfig().getInt("max-homes-per-capital", 1), have = 0;
        for (Plot o : homesOf(pl.getUniqueId())) if (o.cap == p.cap) have++;
        if (have >= max && !admin(pl)) { err(pl, "You already own a home in " + p.cap.name + "."); return; }
        int price = price(p);
        if (!pay(pl, price)) { err(pl, "You need " + price + " diamonds (diamond blocks count as 9). Keep them in your inventory."); return; }
        p.owner = pl.getUniqueId(); p.ownerName = pl.getName(); p.since = System.currentTimeMillis() / 1000; p.friends.clear(); p.placed.clear();
        placeMarker(p); save(p);
        Location l = pl.getLocation();
        pl.playSound(l, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
        pl.spawnParticle(Particle.HAPPY_VILLAGER, l.add(0, 1, 0), 30, .6, .6, .6);
        say(pl, t("Home No. " + p.n + " in " + p.cap.name + " is yours for " + price + " diamonds. ", NamedTextColor.GREEN).append(t("Only you and friends can open its doors and chests. /homes friend add <name>", NamedTextColor.WHITE)));
        if (getConfig().getBoolean("broadcast-buy", true)) Bukkit.broadcast(PFX.append(t(pl.getName() + " bought a home in " + p.cap.name + "!", NamedTextColor.YELLOW)));
        for (String c : getConfig().getStringList("on-buy-commands"))
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", pl.getName()).replace("%capital%", p.cap.id).replace("%home%", String.valueOf(p.n)));
    }
    private void release(Plot p) {
        removeMarker(p);
        p.owner = null; p.ownerName = null; p.friends.clear(); p.placed.clear();
        save(p);
    }

    // ---------- listings ----------
    private void listFree(CommandSender s, Cap c, String size, int page) {
        List<Plot> free = new ArrayList<>();
        for (Plot p : c.plots) if (p.owner == null && (size == null || p.size.equals(size))) free.add(p);
        int per = 10, pages = Math.max(1, (free.size() + per - 1) / per);
        page = Math.max(1, Math.min(page, pages));
        if (soldOut(c)) { say(s, t(c.name + ": all " + limit(c) + " homes open for sale are taken for now. More open as the realm grows.", NamedTextColor.YELLOW)); return; }
        say(s, t(c.name + ": " + (limit(c) - owned(c)) + " homes can still be bought" + (size != null ? " (showing " + sizeName(size) + " only)" : "") + ", page " + page + "/" + pages, NamedTextColor.GOLD));
        for (int i = (page - 1) * per; i < Math.min(free.size(), page * per); i++) {
            Plot p = free.get(i);
            Component line = t("  No. " + p.n + " " + sizeName(p.size) + " " + price(p) + " diamonds  (/homes buy " + c.id + " " + p.n + ") ", NamedTextColor.WHITE);
            if (s instanceof Player) line = line.append(button("Visit", "/homes visit " + c.id + " " + p.n, "Walk to its door", NamedTextColor.AQUA)).append(Component.text(" ")).append(button("Buy", "/homes buy " + c.id + " " + p.n, "Buy for " + price(p) + " diamonds", NamedTextColor.GREEN));
            s.sendMessage(line);
        }
        if (page < pages) s.sendMessage(button("Next page", "/homes free " + c.id + " " + (size == null ? "all" : size) + " " + (page + 1), "More homes", NamedTextColor.GOLD));
    }
    private void listMine(Player pl) {
        List<Plot> h = homesOf(pl.getUniqueId());
        if (h.isEmpty()) { say(pl, "You own no homes yet. Click a round door to see its price, or /homes free."); return; }
        for (Plot p : h) say(pl, t(p.cap.name + " No. " + p.n + " (" + sizeName(p.size) + "), door at " + p.door[0] + " " + p.door[1] + " " + p.door[2] + ", friends: " + p.friends.size(), NamedTextColor.WHITE));
    }

    // ---------- commands ----------
    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0) {
            say(s, t("/homes free <capital>   /homes buy <capital> <no>   /homes visit <capital> <no>", NamedTextColor.WHITE));
            say(s, t("/homes mine   /homes friend add|remove|list <name> [capital]   /homes abandon <capital> confirm", NamedTextColor.WHITE));
            StringBuilder sb = new StringBuilder("Open capitals: ");
            for (Cap c : caps.values()) if (c.enabled) sb.append(c.id).append(' ');
            say(s, sb.toString().trim());
            return true;
        }
        String sub = a[0].toLowerCase();
        if (sub.equals("admin")) { admin(s, a); return true; }
        switch (sub) {
            case "free" -> {
                Cap c = a.length > 1 ? cap(a[1]) : null;
                if (c == null) {
                    for (Cap k : caps.values()) if (k.enabled) { int f = 0; for (Plot p : k.plots) if (p.owner == null) f++; say(s, t(k.name + " (" + k.id + "): " + f + " free of " + k.plots.size(), NamedTextColor.WHITE)); }
                    say(s, "Use /homes free <capital> to see them.");
                    return true;
                }
                if (!c.enabled) { err(s, "Homes in " + c.name + " are not open yet."); return true; }
                String size = a.length > 2 && a[2].length() == 1 ? a[2].toLowerCase() : null; int page = 1;
                try { page = Integer.parseInt(a[a.length - 1]); } catch (Exception ignored) { }
                if (a.length > 2 && a[2].equalsIgnoreCase("all")) size = null;
                listFree(s, c, size, page); return true;
            }
            case "mine", "list" -> { if (s instanceof Player pl) listMine(pl); return true; }
        }
        if (!(s instanceof Player pl)) { s.sendMessage("Players only."); return true; }
        switch (sub) {
            case "buy" -> {
                Cap c = a.length > 1 ? cap(a[1]) : null; Plot p = c != null && a.length > 2 ? plot(c, a[2]) : null;
                if (p == null) { err(pl, "Use /homes buy <capital> <number>."); return true; }
                buy(pl, p);
            }
            case "visit" -> {
                Cap c = a.length > 1 ? cap(a[1]) : null; Plot p = c != null && a.length > 2 ? plot(c, a[2]) : null;
                if (p == null || !p.cap.enabled) { err(pl, "Use /homes visit <capital> <number>."); return true; }
                if (p.owner != null && !p.member(pl.getUniqueId()) && !admin(pl)) { err(pl, "That home has an owner."); return true; }
                Location l = new Location(world, p.door[0] + p.nx * 2 + .5, p.door[1], p.door[2] + p.nz * 2 + .5);
                l.setDirection(new org.bukkit.util.Vector(-p.nx, 0, -p.nz));
                pl.teleport(l);
            }
            case "friend" -> friend(pl, a);
            case "abandon" -> {
                Cap c = a.length > 1 ? cap(a[1]) : null; Plot mine = null;
                for (Plot p : homesOf(pl.getUniqueId())) if (c == null || p.cap == c) { mine = p; break; }
                if (mine == null) { err(pl, "You own no home there."); return true; }
                int refund = price(mine) * getConfig().getInt("refund-percent", 50) / 100;
                if (a.length < 3 || !a[2].equalsIgnoreCase("confirm")) {
                    say(pl, t("Give up " + mine.cap.name + " No. " + mine.n + "? You get " + refund + " diamonds back. Friends lose access, your stuff stays inside. ", NamedTextColor.YELLOW).append(button("Confirm", "/homes abandon " + mine.cap.id + " confirm", "Give up this home", NamedTextColor.RED)));
                    return true;
                }
                release(mine); give(pl, Material.DIAMOND, refund);
                say(pl, "Home released, " + refund + " diamonds returned.");
            }
            default -> err(pl, "Unknown. Type /homes for help.");
        }
        return true;
    }

    private void friend(Player pl, String[] a) {
        if (a.length < 2) { err(pl, "Use /homes friend add|remove|list <name> [capital]."); return; }
        String act = a[1].toLowerCase();
        String capArg = a.length > 3 ? a[3] : (act.equals("list") && a.length > 2 ? a[2] : null);
        Plot mine = null;
        for (Plot p : homesOf(pl.getUniqueId())) if (capArg == null || p.cap.id.equalsIgnoreCase(capArg)) { if (mine == null) mine = p; else { err(pl, "You own several: add the capital name at the end."); return; } }
        if (mine == null) { err(pl, "You own no home" + (capArg != null ? " there" : "") + "."); return; }
        if (act.equals("list")) { StringBuilder sb = new StringBuilder("Friends: "); for (UUID u : mine.friends) sb.append(Bukkit.getOfflinePlayer(u).getName()).append(' '); say(pl, sb.toString().trim()); return; }
        if (a.length < 3) { err(pl, "Give a player name."); return; }
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(a[2]);
        if (op == null) { err(pl, "I do not know a player called " + a[2] + " (they must have joined before)."); return; }
        if (act.equals("add")) {
            if (op.getUniqueId().equals(pl.getUniqueId())) { err(pl, "You already own it."); return; }
            if (mine.friends.size() >= 8) { err(pl, "Up to 8 friends."); return; }
            mine.friends.add(op.getUniqueId()); save(mine); say(pl, t(op.getName() + " can now use your home.", NamedTextColor.GREEN));
        } else if (act.equals("remove")) {
            mine.friends.remove(op.getUniqueId()); save(mine); say(pl, op.getName() + " no longer has access.");
        } else err(pl, "Use add, remove or list.");
    }

    private void admin(CommandSender s, String[] a) {
        if (!s.hasPermission("realmhomes.admin")) { err(s, "Ops only."); return; }
        String act = a.length > 1 ? a[1].toLowerCase() : "";
        switch (act) {
            case "reload" -> { reload(); say(s, "Reloaded."); }
            case "reset" -> { Cap c = a.length > 2 ? cap(a[2]) : null; Plot p = c != null && a.length > 3 ? plot(c, a[3]) : null; if (p == null) { err(s, "reset <capital> <no>"); return; } release(p); say(s, "Home freed."); }
            case "setowner" -> {
                Cap c = a.length > 2 ? cap(a[2]) : null; Plot p = c != null && a.length > 3 ? plot(c, a[3]) : null; OfflinePlayer op = a.length > 4 ? Bukkit.getOfflinePlayerIfCached(a[4]) : null;
                if (p == null || op == null) { err(s, "setowner <capital> <no> <player>"); return; }
                if (p.owner == null) { p.friends.clear(); p.placed.clear(); p.owner = op.getUniqueId(); p.ownerName = op.getName(); p.since = System.currentTimeMillis() / 1000; placeMarker(p); }
                else { p.owner = op.getUniqueId(); p.ownerName = op.getName(); }
                save(p); say(s, "Owner set.");
            }
            case "marker" -> { Cap c = a.length > 2 ? cap(a[2]) : null; Plot p = c != null && a.length > 3 ? plot(c, a[3]) : null; if (p == null || p.owner == null) { err(s, "marker <capital> <no> (home must be owned)"); return; } removeMarker(p); placeMarker(p); save(p); say(s, p.marks.isEmpty() ? "No spot found." : p.marks.size() + " lamps placed"); }
            case "setledger" -> {
                if (!(s instanceof Player pl)) return;
                Cap c = a.length > 2 ? cap(a[2]) : null; Block b = pl.getTargetBlockExact(6);
                if (c == null || b == null) { err(s, "Look at the block (a lectern, say) and use setledger <capital>."); return; }
                data.set("ledger." + c.id, List.of(b.getX(), b.getY(), b.getZ())); flush(); c.ledger = new int[]{b.getX(), b.getY(), b.getZ()};
                say(s, "Right-clicking that block now lists free " + c.name + " homes.");
            }
            case "limit" -> {
                Cap c = a.length > 2 ? cap(a[2]) : null; int pct = -1;
                try { pct = Integer.parseInt(a[3].replace("%", "")); } catch (Exception ignored) { }
                if (c == null || pct < 0 || pct > 100) { err(s, "limit <capital> <percent 0-100>"); return; }
                c.percent = pct; getConfig().set("capitals." + c.id + ".sale-percent", pct); saveConfig();
                say(s, c.name + ": " + limit(c) + " of " + c.plots.size() + " homes can be bought (" + owned(c) + " sold).");
            }
            case "info" -> { int tot = 0; for (Cap c : caps.values()) { int o = 0; for (Plot p : c.plots) if (p.owner != null) o++; say(s, c.id + (c.enabled ? "" : " (off)") + ": " + o + " sold, limit " + limit(c) + " (" + c.percent + "%) of " + c.plots.size()); tot += o; } }
            default -> say(s, "admin: reload | limit <cap> <percent> | reset <cap> <no> | setowner <cap> <no> <player> | marker <cap> <no> | setledger <cap> | info");
        }
    }

    @Override public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> r = new ArrayList<>();
        if (a.length == 1) r.addAll(List.of("free", "buy", "visit", "mine", "friend", "abandon", "admin"));
        else if (a.length == 2 && List.of("free", "buy", "visit", "abandon").contains(a[0].toLowerCase())) r.addAll(caps.keySet());
        else if (a.length == 2 && a[0].equalsIgnoreCase("friend")) r.addAll(List.of("add", "remove", "list"));
        else if (a.length == 3 && a[0].equalsIgnoreCase("friend")) for (Player p : Bukkit.getOnlinePlayers()) r.add(p.getName());
        String last = a[a.length - 1].toLowerCase();
        r.removeIf(x -> !x.toLowerCase().startsWith(last));
        return r;
    }

    // ---------- events ----------
    private boolean cool(Map<UUID, Long> m, Player p, long ms) {
        long now = System.currentTimeMillis(); Long at = m.get(p.getUniqueId());
        if (at != null && now - at < ms) return false;
        m.put(p.getUniqueId(), now); return true;
    }
    private void showInfo(Player pl, Plot p) {
        if (!cool(infoAt, pl, 2500)) return;
        if (!p.cap.enabled) return;
        if (p.owner == null && soldOut(p.cap)) {
            pl.sendMessage(PFX.append(t("Home No. " + p.n + " is not for sale yet. All " + limit(p.cap) + " homes open for sale in " + p.cap.name + " are taken. More open as the realm grows.", NamedTextColor.YELLOW)));
        } else if (p.owner == null) {
            pl.sendMessage(PFX.append(t("Home No. " + p.n + ", " + sizeName(p.size) + ". For sale: " + price(p) + " diamonds, once, no rent. ", NamedTextColor.WHITE)).append(button("Buy", "/homes buy " + p.cap.id + " " + p.n, "Pay " + price(p) + " diamonds", NamedTextColor.GREEN)));
            pl.sendMessage(PFX.append(t("To buy: CROUCH (sneak) and right-click this door. Or type /homes buy " + p.cap.id + " " + p.n, NamedTextColor.YELLOW)));
        } else if (!p.member(pl.getUniqueId())) {
            pl.sendActionBar(t("This is the home of " + p.ownerName + ".", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Block b = e.getClickedBlock(); if (b == null) return;
        Player pl = e.getPlayer();
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            for (Cap c : caps.values()) if (c.enabled && c.ledger != null && b.getX() == c.ledger[0] && b.getY() == c.ledger[1] && b.getZ() == c.ledger[2] && b.getWorld() == world) {
                if (cool(infoAt, pl, 1500)) listFree(pl, c, null, 1);
                e.setCancelled(true); return;
            }
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.LEFT_CLICK_BLOCK) return;
        Plot door = plotAtDoor(b);
        if (door != null && e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            if (door.owner == null) {
                String key = door.cap.id + ":" + door.n; long now = System.currentTimeMillis();
                if (pl.isSneaking()) {
                    Long at = seen.get(pl.getUniqueId() + key);
                    e.setCancelled(true);
                    if (at != null && now - at < 90000) { seen.remove(pl.getUniqueId() + key); buy(pl, door); }
                    else { seen.put(pl.getUniqueId() + key, now); infoAt.remove(pl.getUniqueId()); showInfo(pl, door); }
                    return;
                }
                seen.put(pl.getUniqueId() + key, now);
                showInfo(pl, door); return;
            }
            if (!door.member(pl.getUniqueId()) && !admin(pl)) { e.setCancelled(true); showInfo(pl, door); }
            return;
        }
        Plot p = plotAt(b);
        if (p == null || p.owner == null || p.member(pl.getUniqueId()) || admin(pl)) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && matches(b.getType().name(), locked)) {
            e.setCancelled(true);
            if (cool(warnAt, pl, 2000)) pl.sendActionBar(t("This is the home of " + p.ownerName + ".", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player pl)) return;
        Location l = e.getInventory().getLocation(); if (l == null) return;
        Plot p = plotAt(l.getBlock());
        if (p == null || p.owner == null || p.member(pl.getUniqueId()) || admin(pl)) return;
        e.setCancelled(true);
        pl.sendActionBar(t("This is the home of " + p.ownerName + ".", NamedTextColor.RED));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent e) {
        Plot p = plotAt(e.getBlock()); if (p == null || p.owner == null) return;
        Player pl = e.getPlayer();
        if (p.member(pl.getUniqueId())) {
            if (isMark(p, e.getBlock())) { e.setCancelled(true); return; }
            e.setCancelled(false);
            p.placed.add(key(e.getBlock())); save(p);
        } else if (!admin(pl)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent e) {
        Plot p = plotAt(e.getBlock()); if (p == null || p.owner == null) return;
        Player pl = e.getPlayer(); Block b = e.getBlock();
        if (isMark(p, b) && !admin(pl)) { e.setCancelled(true); return; }
        if (admin(pl)) return;
        if (p.member(pl.getUniqueId())) {
            String k = key(b);
            if (p.placed.contains(k) || matches(b.getType().name(), decor)) { e.setCancelled(false); if (p.placed.remove(k)) save(p); }
            else { e.setCancelled(true); if (cool(warnAt, pl, 2000)) pl.sendActionBar(t("The walls belong to the village. You can change what you added and the furnishings.", NamedTextColor.YELLOW)); }
        } else e.setCancelled(true);
    }
    private static String key(Block b) { return b.getX() + "," + b.getY() + "," + b.getZ(); }

    private boolean hangingProtected(Entity ent, Player pl) {
        Plot p = plotAt(ent.getLocation().getBlock());
        return p != null && p.owner != null && !p.member(pl.getUniqueId()) && !admin(pl);
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Entity en = e.getRightClicked();
        if ((en instanceof Hanging || en instanceof ArmorStand) && hangingProtected(en, e.getPlayer())) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onStand(PlayerArmorStandManipulateEvent e) { if (hangingProtected(e.getRightClicked(), e.getPlayer())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHangBreak(HangingBreakByEntityEvent e) {
        if (e.getRemover() instanceof Player pl) {
            Plot p = plotAt(e.getEntity().getLocation().getBlock());
            if (p == null || p.owner == null || admin(pl)) return;
            e.setCancelled(!p.member(pl.getUniqueId()));
        }
    }
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHangPlace(HangingPlaceEvent e) {
        if (e.getPlayer() == null) return;
        Plot p = plotAt(e.getEntity().getLocation().getBlock());
        if (p == null || p.owner == null) return;
        e.setCancelled(!p.member(e.getPlayer().getUniqueId()) && !admin(e.getPlayer()));
    }
    @EventHandler(priority = EventPriority.HIGH)
    public void onHit(EntityDamageByEntityEvent e) {
        if ((e.getEntity() instanceof Hanging || e.getEntity() instanceof ArmorStand) && e.getDamager() instanceof Player pl && hangingProtected(e.getEntity(), pl)) e.setCancelled(true);
    }
}
