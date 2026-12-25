package chronicle;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.util.*;

/**
 * Chronicle: one menu for a player's whole journey (shards, relics, the Wretch, fishing, records, rank)
 * plus Relic Stands and Fish Plaques that show a player's finds inside their home.
 * It only READS the other plugins' data files, so the other plugins need no changes.
 */
public class Chronicle extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    static final LegacyComponentSerializer LEG = LegacyComponentSerializer.legacySection();
    static final String[] TAB_NAMES = {"Shards", "Relics", "The Wretch", "Fishing", "Records", "Rank and honours"};
    static final Material[] TAB_ICONS = {Material.ECHO_SHARD, Material.AMETHYST_SHARD, Material.GOLD_NUGGET, Material.FISHING_ROD, Material.CLOCK, Material.GOLDEN_HELMET};

    NamespacedKey itemKey, standKey;
    YamlConfiguration data;
    File dataFile, standFile;
    YamlConfiguration standData;
    final Map<String, Stand> stands = new LinkedHashMap<>();
    final Map<String, Object[]> extCache = new HashMap<>();

    static class Stand { String id, type, world, sig = ""; UUID owner; int x, y, z; String face; }

    static class Holder implements InventoryHolder {
        int tab; Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    // ------------------------------------------------------------ setup
    @Override public void onEnable() {
        saveDefaultConfig();
        itemKey = new NamespacedKey(this, "item");
        standKey = new NamespacedKey(this, "stand");
        dataFile = new File(getDataFolder(), "data.yml");
        standFile = new File(getDataFolder(), "stands.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        standData = YamlConfiguration.loadConfiguration(standFile);
        loadStands();
        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("chronicle").setExecutor(this);
        getCommand("chronicle").setTabCompleter(this);
        Bukkit.getScheduler().runTaskTimer(this, this::refreshStands, 100L, 400L);
        getLogger().info("Chronicle loaded: " + cfgList("shards").size() + " shards, " + cfgList("relics").size() + " relics, " + stands.size() + " stands");
    }

    void saveData() { try { data.save(dataFile); } catch (Exception e) { getLogger().warning("data.yml: " + e); } }

    @SuppressWarnings("unchecked")
    List<Map<String, Object>> cfgList(String path) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<?, ?> m : getConfig().getMapList(path)) out.add((Map<String, Object>) m);
        return out;
    }
    static String s(Map<String, Object> m, String k) { Object o = m.get(k); return o == null ? "" : String.valueOf(o); }
    static int i(Map<String, Object> m, String k) { try { return Integer.parseInt(s(m, k)); } catch (Exception e) { return 0; } }
    static boolean b(Map<String, Object> m, String k) { return "true".equals(s(m, k)); }

    /** Another plugin's yml, re-read at most every 5 seconds. */
    YamlConfiguration ext(String plugin, String file) {
        String key = plugin + "/" + file;
        Object[] c = extCache.get(key);
        long now = System.currentTimeMillis();
        if (c != null && now - (Long) c[0] < 5000) return (YamlConfiguration) c[1];
        File f = new File(new File(getDataFolder().getParentFile(), plugin), file);
        YamlConfiguration y = f.exists() ? YamlConfiguration.loadConfiguration(f) : new YamlConfiguration();
        extCache.put(key, new Object[]{now, y});
        return y;
    }

    // ------------------------------------------------------------ progress queries
    boolean shardDone(UUID u, Map<String, Object> sh) {
        String id = s(sh, "id");
        if (data.getBoolean("players." + u + ".shards." + id)) return true;
        if (id.equals("dunmarrow")) return ext("DunmarrowTrials", "records.yml").getBoolean("players." + u + ".shard");
        if (id.equals("deepwall")) return ext("DeepwallTournament", "records.yml").getInt("wins." + u) >= 1;
        return false;
    }
    int shardCount(UUID u) { int n = 0; for (Map<String, Object> sh : cfgList("shards")) if (shardDone(u, sh)) n++; return n; }
    boolean relicFound(UUID u, Map<String, Object> r) {
        if (data.getBoolean("players." + u + ".relics." + s(r, "id"))) return true;
        String key = s(r, "key");
        return !key.isEmpty() && ext("EasterEggs", "records.yml").getBoolean(u + "." + key);
    }
    int relicCount(UUID u) { int n = 0; for (Map<String, Object> r : cfgList("relics")) if (relicFound(u, r)) n++; return n; }
    boolean wretchDone(UUID u, int n) {
        if (data.getBoolean("players." + u + ".wretch." + n + ".done")) return true;
        return n == 1 && ext("EasterEggs", "records.yml").getBoolean(u + ".gollum");
    }
    String rankOf(int shards) {
        String best = "Wanderer";
        for (Map<String, Object> r : cfgList("ranks")) if (shards >= i(r, "min")) best = s(r, "name");
        return best;
    }

    // ------------------------------------------------------------ fishing data
    record FishInfo(String id, String name, String tier, String spotId, String spotName, boolean hidden) {}
    List<FishInfo> fishList(boolean activeOnly) {
        List<FishInfo> out = new ArrayList<>();
        ConfigurationSection sp = ext("RealmFishing", "config.yml").getConfigurationSection("spots");
        if (sp == null) return out;
        for (String id : sp.getKeys(false)) {
            ConfigurationSection c = sp.getConfigurationSection(id);
            if (activeOnly && !c.getBoolean("active", true)) continue;
            for (Map<?, ?> m : c.getMapList("fish"))
                out.add(new FishInfo(String.valueOf(m.get("id")), String.valueOf(m.get("name")), String.valueOf(m.get("tier")), id, c.getString("name", id), c.getBoolean("hidden", false)));
        }
        return out;
    }
    YamlConfiguration fishPlayer(UUID u) { return ext("RealmFishing", "players/" + u + ".yml"); }

    // ------------------------------------------------------------ item helpers
    ItemStack icon(Material m, String name, List<String> lore, boolean glow) {
        ItemStack it = new ItemStack(m);
        ItemMeta im = it.getItemMeta();
        im.displayName(LEG.deserialize(name).decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (String x : lore) l.add(LEG.deserialize(x).decoration(TextDecoration.ITALIC, false));
        im.lore(l);
        if (glow) im.setEnchantmentGlintOverride(true);
        im.addItemFlags(org.bukkit.inventory.ItemFlag.values());
        it.setItemMeta(im);
        return it;
    }
    ItemStack icon(Material m, String name, boolean glow, List<String> lore) { return icon(m, name, lore, glow); }
    ItemStack icon(Material m, String name, boolean glow, String... lore) { return icon(m, name, Arrays.asList(lore), glow); }
    ItemStack pane() { return icon(Material.BLACK_STAINED_GLASS_PANE, " ", false); }
    static String fmtMs(long ms) { return String.format("%d:%02d.%03d", ms / 60000, (ms / 1000) % 60, ms % 1000); }
    static String fmtSec(long s) { return (s / 60) + "m " + (s % 60) + "s"; }
    static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }
    static String tierColor(String t) { return switch (t) { case "common" -> "\u00a7f"; case "uncommon" -> "\u00a7a"; case "rare" -> "\u00a79"; default -> "\u00a76"; }; }

    // ------------------------------------------------------------ the menu
    void open(Player p, int tab) {
        Holder h = new Holder(); h.tab = tab;
        h.inv = Bukkit.createInventory(h, 54, LEG.deserialize("\u00a78Your Chronicle - " + TAB_NAMES[tab]));
        render(h, p);
        p.openInventory(h.inv);
    }

    void render(Holder h, Player p) {
        Inventory inv = h.inv; inv.clear();
        for (int k = 0; k < 54; k++) inv.setItem(k, pane());
        for (int t = 0; t < 6; t++) {
            boolean sel = t == h.tab;
            inv.setItem(1 + t, icon(TAB_ICONS[t], (sel ? "\u00a7a" : "\u00a77") + TAB_NAMES[t], sel, sel ? "\u00a78You are here" : "\u00a78Click to open"));
        }
        for (int k = 18; k < 54; k++) inv.setItem(k, null);
        switch (h.tab) {
            case 0 -> tabShards(inv, p);
            case 1 -> tabRelics(inv, p);
            case 2 -> tabWretch(inv, p);
            case 3 -> tabFishing(inv, p);
            case 4 -> tabRecords(inv, p);
            default -> tabRank(inv, p);
        }
        for (int k = 18; k < 54; k++) if (inv.getItem(k) == null) inv.setItem(k, icon(Material.GRAY_STAINED_GLASS_PANE, " ", false));
    }

    void tabShards(Inventory inv, Player p) {
        UUID u = p.getUniqueId();
        List<Map<String, Object>> sh = cfgList("shards");
        int done = shardCount(u);
        inv.setItem(13, icon(Material.NETHER_STAR, "\u00a76Crown shards: " + done + " / " + sh.size(), done == sh.size(),
            "\u00a77Rank: \u00a7f" + rankOf(done), "\u00a78Each capital's challenge earns one shard.", "\u00a78All of them open the road to Ashmar."));
        int[][] rows = {{19, 20, 21}, {28, 29, 30, 31}, {37, 38, 39, 40, 41}, {49}};
        String[] actNames = {"\u00a7eAct I", "\u00a7eAct II", "\u00a7eAct III", "\u00a7cThe Finale"};
        int[] labelSlots = {18, 27, 36, 45};
        for (int a = 0; a < 4; a++) inv.setItem(labelSlots[a], icon(Material.PAPER, actNames[a], false));
        boolean nextShown = false;
        int[] idx = new int[4];
        for (Map<String, Object> m : sh) {
            int act = Math.max(1, Math.min(4, i(m, "act"))) - 1;
            if (idx[act] >= rows[act].length) continue;
            int slot = rows[act][idx[act]++];
            if (shardDone(u, m)) {
                inv.setItem(slot, icon(Material.ECHO_SHARD, "\u00a7b" + s(m, "name") + " Shard", true, "\u00a7aEarned", "\u00a78" + s(m, "challenge")));
            } else if (!nextShown) {
                nextShown = true;
                inv.setItem(slot, icon(Material.YELLOW_DYE, "\u00a7e" + s(m, "name"), false, "\u00a77Next on the road", "\u00a7f" + s(m, "challenge"), "\u00a77" + s(m, "hint")));
            } else {
                inv.setItem(slot, icon(Material.GRAY_DYE, "\u00a77" + s(m, "name"), false, "\u00a78Not yet earned", "\u00a78The challenge here is still a secret."));
            }
        }
    }

    void tabRelics(Inventory inv, Player p) {
        UUID u = p.getUniqueId();
        List<Map<String, Object>> rl = cfgList("relics");
        int n = relicCount(u);
        inv.setItem(13, icon(Material.AMETHYST_SHARD, "\u00a7dRelics found: " + n + " / " + rl.size(), n == rl.size() && n > 0,
            "\u00a77Hidden in the hidden corners of the realm.", "\u00a78Found relics go on your Relic Stand at home."));
        int[] slots = new int[21]; int q = 0;
        for (int row : new int[]{19, 28, 37}) for (int c = 0; c < 7; c++) slots[q++] = row + c;
        for (int k = 0; k < rl.size() && k < slots.length; k++) {
            Map<String, Object> r = rl.get(k);
            Material mat = Material.matchMaterial(s(r, "item")); if (mat == null) mat = Material.PAPER;
            if (relicFound(u, r)) inv.setItem(slots[k], icon(mat, "\u00a7d" + s(r, "name"), true, "\u00a7aFound"));
            else inv.setItem(slots[k], icon(Material.GRAY_DYE, "\u00a78???", false, "\u00a77" + s(r, "clue")));
        }
    }

    void tabWretch(Inventory inv, Player p) {
        UUID u = p.getUniqueId();
        List<Map<String, Object>> ws = cfgList("wretch");
        int n = 0; for (Map<String, Object> w : ws) if (wretchDone(u, i(w, "n"))) n++;
        inv.setItem(13, icon(Material.GOLD_NUGGET, "\u00a76The Wretch: " + n + " / " + ws.size() + " moments", n == ws.size(),
            "\u00a77He follows. He asks. He remembers what you chose."));
        int[] slots = {20, 22, 24, 29, 31, 33};
        for (int k = 0; k < ws.size() && k < slots.length; k++) {
            Map<String, Object> w = ws.get(k);
            int num = i(w, "n");
            if (wretchDone(u, num)) {
                String choice = data.getString("players." + u + ".wretch." + num + ".choice", "");
                List<String> lore = new ArrayList<>(); lore.add("\u00a77" + s(w, "where"));
                if (!choice.isEmpty()) lore.add("\u00a77You chose: \u00a7f" + choice);
                inv.setItem(slots[k], icon(Material.GOLD_NUGGET, "\u00a76" + s(w, "name"), true, lore));
            } else {
                inv.setItem(slots[k], icon(Material.COAL, "\u00a78???", false, "\u00a77" + s(w, "hint")));
            }
        }
    }

    void tabFishing(Inventory inv, Player p) {
        UUID u = p.getUniqueId();
        YamlConfiguration y = fishPlayer(u);
        List<FishInfo> all = fishList(true);
        int caught = 0, legend = 0, legendTotal = 0;
        for (FishInfo f : all) {
            boolean c = y.getInt("caught." + f.id() + ".count") > 0;
            if (c) caught++;
            if (f.tier().equals("legendary")) { legendTotal++; if (c) legend++; }
        }
        ConfigurationSection sp = ext("RealmFishing", "config.yml").getConfigurationSection("spots");
        List<String> spotIds = new ArrayList<>();
        if (sp != null) for (String id : sp.getKeys(false)) if (sp.getBoolean(id + ".active", true)) spotIds.add(id);
        int spotsDone = 0; for (String id : spotIds) if (y.getBoolean("done." + id)) spotsDone++;
        inv.setItem(13, icon(Material.FISHING_ROD, "\u00a73Fishing journal: " + caught + " / " + all.size() + " fish", y.getBoolean("grand"),
            "\u00a77Pages complete: \u00a7f" + spotsDone + " / " + spotIds.size(), "\u00a77Legendary fish: \u00a76" + legend + " / " + legendTotal,
            "\u00a78Legendary catches hang on your Fish Plaque.", "\u00a78Click here to open the full journal."));
        int[] slots = new int[24]; int q = 0;
        for (int row : new int[]{18, 27, 36}) for (int c = 0; c < 8; c++) slots[q++] = row + c;
        for (int k = 0; k < spotIds.size() && k < slots.length; k++) {
            String id = spotIds.get(k);
            boolean hidden = sp.getBoolean(id + ".hidden", false);
            boolean found = !hidden || y.getBoolean("discovered." + id);
            List<String> lore = new ArrayList<>();
            int got = 0, tot = 0;
            for (FishInfo f : all) if (f.spotId().equals(id)) {
                tot++;
                boolean c = y.getInt("caught." + f.id() + ".count") > 0;
                if (c) got++;
                if (!found) lore.add("\u00a78???");
                else if (c) lore.add("\u00a7a\u2714 " + tierColor(f.tier()) + f.name() + " \u00a77" + y.getDouble("caught." + f.id() + ".best") + " cm");
                else lore.add("\u00a78\u2718 ??? \u00a78(" + f.tier() + ")");
            }
            if (!found) inv.setItem(slots[k], icon(Material.GRAY_DYE, "\u00a78Hidden waters", false, lore));
            else {
                Material m = got == tot && tot > 0 ? Material.COD_BUCKET : got > 0 ? Material.COD : Material.GRAY_DYE;
                inv.setItem(slots[k], icon(m, "\u00a7b" + sp.getString(id + ".name", id) + " \u00a77" + got + "/" + tot, got == tot && tot > 0, lore));
            }
        }
    }

    void tabRecords(Inventory inv, Player p) {
        UUID u = p.getUniqueId();
        inv.setItem(13, icon(Material.CLOCK, "\u00a7eYour records", false, "\u00a77Best times and wins from every game in the realm."));
        // races
        YamlConfiguration races = ext("RealmRaces", "records.yml"), rcfg = ext("RealmRaces", "config.yml");
        List<String> rl = new ArrayList<>();
        ConfigurationSection best = races.getConfigurationSection("best");
        if (best != null) for (String course : best.getKeys(false)) {
            ConfigurationSection cs = best.getConfigurationSection(course);
            if (cs == null || !cs.contains(u + ".ms")) continue;
            long mine = cs.getLong(u + ".ms"); int rank = 1;
            for (String k : cs.getKeys(false)) if (cs.getLong(k + ".ms") < mine) rank++;
            rl.add("\u00a7f" + rcfg.getString("courses." + course + ".title", course) + ": \u00a7e" + fmtMs(mine) + " \u00a77(#" + rank + ")");
        }
        if (rl.isEmpty()) rl.add("\u00a78No races finished yet.");
        rl.add(0, "\u00a77Races run: \u00a7f" + races.getInt("runs." + u) + "   \u00a77Head-to-head wins: \u00a7f" + races.getInt("wins." + u));
        inv.setItem(20, icon(Material.SADDLE, "\u00a7eRacing", false, rl));
        // dunmarrow
        YamlConfiguration dun = ext("DunmarrowTrials", "records.yml");
        List<String> dl = new ArrayList<>();
        int stages = 7;
        for (int s = 1; s <= stages; s++) {
            long t = dun.getLong("players." + u + ".best." + s, 0);
            dl.add((t > 0 ? "\u00a7a\u2714 \u00a7fStage " + s + ": \u00a7e" + fmtMs(t) : "\u00a78\u2718 Stage " + s));
        }
        if (dun.getBoolean("players." + u + ".legend")) dl.add(0, "\u00a76Legend of Dunmarrow");
        inv.setItem(22, icon(Material.LAVA_BUCKET, "\u00a7cTrials of Dunmarrow", dun.getBoolean("players." + u + ".legend"), dl));
        // tournament
        YamlConfiguration tr = ext("DeepwallTournament", "records.yml");
        List<String> tl = new ArrayList<>();
        tl.add("\u00a77Runs: \u00a7f" + tr.getInt("runs." + u));
        tl.add("\u00a77Wins: \u00a7f" + tr.getInt("wins." + u));
        tl.add("\u00a77Furthest round: \u00a7f" + tr.getInt("best." + u) + " of 5");
        if (tr.contains("time." + u)) tl.add("\u00a77Fastest win: \u00a7e" + fmtSec(tr.getLong("time." + u)));
        inv.setItem(24, icon(Material.IRON_SWORD, "\u00a76Deepwall Tournament", tr.getInt("wins." + u) > 0, tl));
        // valcrest
        YamlConfiguration vg = ext("ValcrestGames", "records.yml");
        List<String> vl = new ArrayList<>();
        ConfigurationSection w = vg.getConfigurationSection("wins");
        if (w != null) for (String g : w.getKeys(false)) vl.add("\u00a7f" + cap(g) + ": \u00a7e" + vg.getInt("wins." + g + "." + u) + " wins" + (vg.getInt("tier." + g + "." + u) > 0 ? " \u00a77(tier " + vg.getInt("tier." + g + "." + u) + ")" : ""));
        if (vl.isEmpty()) vl.add("\u00a78No games won yet.");
        if (vg.getBoolean("seal." + u)) vl.add(0, "\u00a7bValcrest Seal earned");
        inv.setItem(31, icon(Material.TNT, "\u00a7dValcrest games", vg.getBoolean("seal." + u), vl));
    }

    void tabRank(Inventory inv, Player p) {
        UUID u = p.getUniqueId();
        int shards = shardCount(u);
        String mine = rankOf(shards);
        inv.setItem(13, icon(Material.GOLDEN_HELMET, "\u00a76Rank: " + mine, true, "\u00a77Shards: \u00a7f" + shards + " / " + cfgList("shards").size(), "\u00a78Rank comes only from shards."));
        int[] slots = {19, 21, 23, 25, 31};
        List<Map<String, Object>> rk = cfgList("ranks");
        for (int k = 0; k < rk.size() && k < slots.length; k++) {
            Map<String, Object> r = rk.get(k);
            boolean cur = s(r, "name").equals(mine), reached = shards >= i(r, "min");
            inv.setItem(slots[k], icon(reached ? Material.GOLD_INGOT : Material.IRON_NUGGET, (reached ? "\u00a76" : "\u00a77") + s(r, "name"), cur,
                "\u00a77Needs " + i(r, "min") + " shards", cur ? "\u00a7aYou are here" : reached ? "\u00a78Passed" : "\u00a78Locked"));
        }
        List<String> hon = new ArrayList<>();
        YamlConfiguration dun = ext("DunmarrowTrials", "records.yml");
        String trail = dun.getString("players." + u + ".trail", "");
        if (!trail.isEmpty()) hon.add("\u00a7fDunmarrow " + cap(trail) + " Trail");
        if (dun.getBoolean("players." + u + ".legend")) hon.add("\u00a76Legend of Dunmarrow crown");
        if (ext("ValcrestGames", "records.yml").getBoolean("seal." + u)) hon.add("\u00a7bValcrest Seal");
        YamlConfiguration fy = fishPlayer(u);
        if (fy.getBoolean("grand")) hon.add("\u00a73Grand Angler");
        int pages = 0; ConfigurationSection dn = fy.getConfigurationSection("done"); if (dn != null) pages = dn.getKeys(false).size();
        if (pages > 0) hon.add("\u00a7f" + pages + " fishing journal pages complete");
        hon.add("\u00a7f" + relicCount(u) + " relics found");
        if (hon.size() == 1 && relicCount(u) == 0) hon.add(0, "\u00a78Nothing earned yet. The road is long.");
        inv.setItem(40, icon(Material.NETHER_STAR, "\u00a7eHonours and cosmetics earned", false, hon));
    }

    // ------------------------------------------------------------ menu clicks
    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        int slot = e.getRawSlot();
        if (slot >= 1 && slot <= 6) { int t = slot - 1; if (t != h.tab) { h.tab = t; render(h, p); } p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, .6f, 1.3f); return; }
        if (h.tab == 3 && slot == 13) { p.closeInventory(); Bukkit.dispatchCommand(p, "journal"); }
    }
    @EventHandler public void onDrag(InventoryDragEvent e) { if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true); }

    // ------------------------------------------------------------ stands: items and homes
    ItemStack standItem(String type) {
        boolean relic = type.equals("relic_stand");
        ItemStack it = icon(relic ? Material.LECTERN : Material.DARK_OAK_SIGN, relic ? "\u00a7dRelic Stand" : "\u00a73Fish Plaque", true,
            relic ? "\u00a77Right-click the top of a block inside your home." : "\u00a77Right-click a wall inside your home.",
            relic ? "\u00a77The relics you have found will stand on it." : "\u00a77Your legendary catches will hang on it.",
            "\u00a78Sneak + right-click it to pick it up again.");
        ItemMeta im = it.getItemMeta(); im.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, type); it.setItemMeta(im);
        return it;
    }
    String itemType(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return "";
        String t = it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
        return t == null ? "" : t;
    }
    void give(Player p, ItemStack it) { for (ItemStack r : p.getInventory().addItem(it).values()) p.getWorld().dropItemNaturally(p.getLocation(), r); }

    boolean ownsHome(UUID u) {
        YamlConfiguration h = ext("RealmHomes", "homes.yml");
        for (String cap : h.getKeys(false)) {
            if (cap.equals("ledger")) continue;
            ConfigurationSection c = h.getConfigurationSection(cap); if (c == null) continue;
            for (String k : c.getKeys(false)) if (u.toString().equals(c.getString(k + ".owner"))) return true;
        }
        return false;
    }
    int placed(UUID u, String type) { int n = 0; for (Stand st : stands.values()) if (st.owner.equals(u) && st.type.equals(type)) n++; return n; }
    boolean has(Player p, String type) { for (ItemStack it : p.getInventory().getContents()) if (itemType(it).equals(type)) return true; return false; }

    void giveStands(Player p, boolean force) {
        boolean any = false;
        for (String t : new String[]{"relic_stand", "fish_plaque"}) {
            if (force || (placed(p.getUniqueId(), t) == 0 && !has(p, t))) { give(p, standItem(t)); any = true; }
        }
        if (any) p.sendMessage(LEG.deserialize("\u00a76[Chronicle] \u00a7fA Relic Stand and a Fish Plaque are in your pack. Place them inside your home."));
        data.set("players." + p.getUniqueId() + ".stands-given", true); saveData();
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            // the stands are taken out of the Post Bag now (RealmStory bag-buttons); only hand them out here if that plugin is missing
            if (Bukkit.getPluginManager().getPlugin("RealmStory") == null && !data.getBoolean("players." + p.getUniqueId() + ".stands-given") && ownsHome(p.getUniqueId())) giveStands(p, false);
        }, 80L);
    }

    // ------------------------------------------------------------ stands: placing
    private final java.util.Map<UUID, Long> hintAt = new java.util.HashMap<>();
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        String type = itemType(e.getItem());
        if (type.isEmpty()) return;
        Player p = e.getPlayer();
        Block cl = e.getClickedBlock(); BlockFace face = e.getBlockFace();
        // a door, chest, button and so on: let it work as if the hand were empty, and say nothing
        if (cl != null && cl.getType().isInteractable() && !p.isSneaking()) { e.setUseItemInHand(org.bukkit.event.Event.Result.DENY); return; }
        e.setCancelled(true);
        if (cl == null || cl.getType().isInteractable()) return;
        Long lastHint = hintAt.get(p.getUniqueId()); long nowMs = System.currentTimeMillis();
        boolean quiet = lastHint != null && nowMs - lastHint < 4000;
        if (placed(p.getUniqueId(), type) >= 3) { if (!quiet) { hintAt.put(p.getUniqueId(), nowMs); p.sendMessage(LEG.deserialize("\u00a7c[Chronicle] You already have three of those out.")); } return; }
        Stand st = new Stand(); st.id = UUID.randomUUID().toString().substring(0, 8); st.type = type; st.owner = p.getUniqueId(); st.world = cl.getWorld().getName();
        if (type.equals("relic_stand")) {
            if (face != BlockFace.UP) { if (!quiet) { hintAt.put(p.getUniqueId(), nowMs); p.sendMessage(LEG.deserialize("\u00a7e[Chronicle] Click the top of a block, like a floor or a table.")); } return; }
            Block a = cl.getRelative(BlockFace.UP);
            if (!a.getType().isAir() || !a.getRelative(BlockFace.UP).getType().isAir()) { if (!quiet) { hintAt.put(p.getUniqueId(), nowMs); p.sendMessage(LEG.deserialize("\u00a7e[Chronicle] There is no room there.")); } return; }
            BlockFace f = p.getFacing().getOppositeFace(); if (f == BlockFace.SELF || f.getModY() != 0) f = BlockFace.SOUTH;
            st.x = a.getX(); st.y = a.getY(); st.z = a.getZ(); st.face = f.name();
        } else {
            if (face.getModY() != 0) { p.sendMessage(LEG.deserialize("\u00a7e[Chronicle] Click a wall, not the floor.")); return; }
            Block a = cl.getRelative(face);
            if (!a.getType().isAir()) { if (!quiet) { hintAt.put(p.getUniqueId(), nowMs); p.sendMessage(LEG.deserialize("\u00a7e[Chronicle] There is no room there.")); } return; }
            st.x = a.getX(); st.y = a.getY(); st.z = a.getZ(); st.face = face.name();
        }
        stands.put(st.id, st); saveStands();
        e.getItem().setAmount(e.getItem().getAmount() - 1);
        build(st);
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1f);
    }

    // ------------------------------------------------------------ stands: building
    void loadStands() {
        stands.clear();
        ConfigurationSection c = standData.getConfigurationSection("stands");
        if (c == null) return;
        for (String id : c.getKeys(false)) {
            Stand s = new Stand(); s.id = id; s.type = c.getString(id + ".type"); s.owner = UUID.fromString(c.getString(id + ".owner"));
            s.world = c.getString(id + ".world"); s.x = c.getInt(id + ".x"); s.y = c.getInt(id + ".y"); s.z = c.getInt(id + ".z"); s.face = c.getString(id + ".face"); s.sig = c.getString(id + ".sig", "");
            stands.put(id, s);
        }
    }
    void saveStands() {
        standData.set("stands", null);
        for (Stand s : stands.values()) {
            String b = "stands." + s.id;
            standData.set(b + ".type", s.type); standData.set(b + ".owner", s.owner.toString()); standData.set(b + ".world", s.world);
            standData.set(b + ".x", s.x); standData.set(b + ".y", s.y); standData.set(b + ".z", s.z); standData.set(b + ".face", s.face); standData.set(b + ".sig", s.sig);
        }
        try { standData.save(standFile); } catch (Exception e) { getLogger().warning("stands.yml: " + e); }
    }

    Location standLoc(Stand s) { World w = Bukkit.getWorld(s.world); return w == null ? null : new Location(w, s.x + .5, s.y, s.z + .5); }

    List<Entity> standEntities(Stand s) {
        Location l = standLoc(s); List<Entity> out = new ArrayList<>(); if (l == null) return out;
        for (Entity en : l.getWorld().getNearbyEntities(l, 5, 4, 5))
            if (s.id.equals(en.getPersistentDataContainer().get(standKey, PersistentDataType.STRING))) out.add(en);
        return out;
    }
    void clearStand(Stand s) { for (Entity en : standEntities(s)) en.remove(); }

    String signature(Stand s) {
        StringBuilder sb = new StringBuilder();
        if (s.type.equals("relic_stand")) {
            for (Map<String, Object> r : cfgList("relics")) sb.append(relicFound(s.owner, r) ? s(r, "id") + "," : "");
        } else {
            YamlConfiguration y = fishPlayer(s.owner);
            for (FishInfo f : fishList(true)) if (f.tier().equals("legendary") && y.getInt("caught." + f.id() + ".count") > 0) sb.append(f.id()).append(',');
        }
        return sb.toString();
    }

    void refreshStands() {
        for (Stand s : new ArrayList<>(stands.values())) {
            Location l = standLoc(s); if (l == null || !l.getWorld().isChunkLoaded(s.x >> 4, s.z >> 4)) continue;
            String sig = signature(s);
            if (!sig.equals(s.sig) || standEntities(s).isEmpty()) { build(s); }
        }
    }

    void tag(Entity en, Stand s) { en.getPersistentDataContainer().set(standKey, PersistentDataType.STRING, s.id); en.setPersistent(true); }

    void box(World w, Stand s, double minX, double minY, double minZ, double sx, double sy, double sz, Material m) {
        w.spawn(new Location(w, minX, minY, minZ), BlockDisplay.class, d -> {
            d.setBlock(m.createBlockData());
            d.setTransformation(new Transformation(new Vector3f(0, 0, 0), new AxisAngle4f(), new Vector3f((float) sx, (float) sy, (float) sz), new AxisAngle4f()));
            d.setViewRange(.6f);
            tag(d, s);
        });
    }
    void showItem(World w, Stand s, double x, double y, double z, ItemStack it, float scale) {
        w.spawn(new Location(w, x, y, z), ItemDisplay.class, d -> {
            d.setItemStack(it);
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            d.setBillboard(Display.Billboard.VERTICAL);
            d.setTransformation(new Transformation(new Vector3f(0, 0, 0), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
            d.setViewRange(.5f);
            tag(d, s);
        });
    }
    void hitbox(World w, Stand s, double x, double y, double z, float width, float height) {
        w.spawn(new Location(w, x, y, z), Interaction.class, d -> { d.setInteractionWidth(width); d.setInteractionHeight(height); d.setResponsive(true); tag(d, s); });
    }

    void build(Stand s) {
        Location base = standLoc(s); if (base == null) return;
        clearStand(s);
        World w = base.getWorld();
        s.sig = signature(s); saveStands();
        BlockFace f = BlockFace.valueOf(s.face);
        if (s.type.equals("relic_stand")) buildShelf(w, s, base, f); else buildPlaque(w, s, base, f);
    }

    void buildShelf(World w, Stand s, Location c, BlockFace f) {
        List<Map<String, Object>> relics = cfgList("relics");
        int rows = Math.max(2, (relics.size() + 5) / 6);
        boolean axisX = f == BlockFace.NORTH || f == BlockFace.SOUTH;
        double dz = f.getModZ(), dx = f.getModX();
        double W = 2.0, D = .5, H = .3 + .5 * rows;
        double cx = c.getX(), cz = c.getZ(), y0 = c.getY();
        // back panel, uprights, shelves
        double bx = axisX ? cx : cx - dx * .21, bz = axisX ? cz - dz * .21 : cz;
        box(w, s, axisX ? bx - W / 2 : bx - .04, y0, axisX ? bz - .04 : bz - W / 2, axisX ? W : .08, H, axisX ? .08 : W, Material.DARK_OAK_PLANKS);
        for (int sd = -1; sd <= 1; sd += 2) {
            double ax = sd * (W / 2 - .05);
            double px = axisX ? cx + ax : cx, pz = axisX ? cz : cz + ax;
            box(w, s, px - (axisX ? .05 : D / 2), y0, pz - (axisX ? D / 2 : .05), axisX ? .1 : D, H, axisX ? D : .1, Material.STRIPPED_DARK_OAK_LOG);
        }
        for (int t = 0; t < rows; t++) {
            double sy = y0 + .12 + .5 * t;
            box(w, s, axisX ? cx - W / 2 : cx - D / 2, sy, axisX ? cz - D / 2 : cz - W / 2, axisX ? W : D, .06, axisX ? D : W, Material.SPRUCE_PLANKS);
            for (int k = 0; k < 6; k++) {
                int idx = t * 6 + k; if (idx >= relics.size()) break;
                Map<String, Object> r = relics.get(idx);
                double a = -.75 + .3 * k;
                double ix = axisX ? cx + a : cx + dx * .04, iz = axisX ? cz + dz * .04 : cz + a;
                boolean found = relicFound(s.owner, r);
                Material m = Material.matchMaterial(s(r, "item")); if (m == null) m = Material.PAPER;
                ItemStack it = found ? new ItemStack(m) : new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
                showItem(w, s, ix, sy + .06 + (found ? .17 : .1), iz, it, found ? .28f : .14f);
            }
        }
        hitbox(w, s, cx, y0, cz, (float) W, (float) H);
    }

    static final Material[] FISH_ICONS = {Material.SALMON, Material.COD, Material.TROPICAL_FISH, Material.PUFFERFISH};

    void buildPlaque(World w, Stand s, Location c, BlockFace f) {
        boolean axisX = f == BlockFace.NORTH || f == BlockFace.SOUTH; // board spans X when facing N/S
        double dx = f.getModX(), dz = f.getModZ();
        double W = 3.2, H = 1.6, T = .1;
        double cx = c.getX() - dx * .45, cz = c.getZ() - dz * .45, y0 = c.getY() + .1;
        box(w, s, axisX ? cx - W / 2 : cx - T / 2, y0, axisX ? cz - T / 2 : cz - W / 2, axisX ? W : T, H, axisX ? T : W, Material.DARK_OAK_PLANKS);
        box(w, s, axisX ? cx - W / 2 - .05 : cx - T / 2 - .02, y0 - .05, axisX ? cz - T / 2 - .02 : cz - W / 2 - .05, axisX ? W + .1 : T + .04, .05, axisX ? T + .04 : W + .1, Material.STRIPPED_DARK_OAK_LOG);
        YamlConfiguration y = fishPlayer(s.owner);
        List<FishInfo> leg = new ArrayList<>(); for (FishInfo fi : fishList(true)) if (fi.tier().equals("legendary")) leg.add(fi);
        for (int k = 0; k < leg.size() && k < 16; k++) {
            FishInfo fi = leg.get(k);
            int row = k / 8, col = k % 8;
            double a = -1.33 + col * .38;
            double ix = axisX ? cx + a : cx + dx * .1, iz = axisX ? cz + dz * .1 : cz + a;
            double iy = y0 + .45 + (1 - row) * .7;
            boolean got = y.getInt("caught." + fi.id() + ".count") > 0;
            if (got) showItem(w, s, ix, iy, iz, new ItemStack(FISH_ICONS[k % FISH_ICONS.length]), .36f);
            else showItem(w, s, ix, iy, iz, new ItemStack(Material.IRON_NUGGET), .2f);
        }
        hitbox(w, s, cx, y0, cz, (float) W, (float) H);
    }

    // ------------------------------------------------------------ stands: interaction
    Stand standOf(Entity en) { String id = en.getPersistentDataContainer().get(standKey, PersistentDataType.STRING); return id == null ? null : stands.get(id); }

    @EventHandler public void onUse(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Stand s = standOf(e.getRightClicked()); if (s == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (p.isSneaking() && (p.getUniqueId().equals(s.owner) || p.hasPermission("chronicle.admin"))) {
            clearStand(s); stands.remove(s.id); saveStands();
            give(p, standItem(s.type));
            p.sendMessage(LEG.deserialize("\u00a76[Chronicle] \u00a7fPicked up."));
            return;
        }
        info(p, s);
    }
    @EventHandler public void onPunch(EntityDamageByEntityEvent e) {
        Stand s = standOf(e.getEntity()); if (s == null) return;
        e.setCancelled(true);
        if (e.getDamager() instanceof Player p) info(p, s);
    }

    void info(Player p, Stand s) {
        OfflinePlayer o = Bukkit.getOfflinePlayer(s.owner);
        String name = o.getName() == null ? "someone" : o.getName();
        if (s.type.equals("relic_stand")) {
            List<String> have = new ArrayList<>();
            for (Map<String, Object> r : cfgList("relics")) if (relicFound(s.owner, r)) have.add(s(r, "name"));
            p.sendMessage(LEG.deserialize("\u00a7d" + name + "'s relics \u00a77(" + have.size() + "/" + cfgList("relics").size() + ")"));
            for (String h : have) p.sendMessage(LEG.deserialize("  \u00a7f" + h));
            if (have.isEmpty()) p.sendMessage(LEG.deserialize("  \u00a78Nothing yet."));
        } else {
            YamlConfiguration y = fishPlayer(s.owner);
            p.sendMessage(LEG.deserialize("\u00a76" + name + "'s legendary catches"));
            int n = 0;
            for (FishInfo f : fishList(true)) if (f.tier().equals("legendary") && y.getInt("caught." + f.id() + ".count") > 0) {
                n++; p.sendMessage(LEG.deserialize("  \u00a76" + f.name() + " \u00a77" + y.getDouble("caught." + f.id() + ".best") + " cm \u00a78(" + (f.hidden() ? "hidden waters" : f.spotName()) + ")"));
            }
            if (n == 0) p.sendMessage(LEG.deserialize("  \u00a78None yet."));
        }
    }

    // ------------------------------------------------------------ commands
    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("open")) {
            if (sender instanceof Player p) open(p, 0); else sender.sendMessage("players only");
            return true;
        }
        String sub = a[0].toLowerCase();
        if (sub.equals("stands")) {
            if (!(sender instanceof Player p)) return true;
            if (!ownsHome(p.getUniqueId()) && !p.hasPermission("chronicle.admin")) { p.sendMessage(LEG.deserialize("\u00a7e[Chronicle] Stands come with a home. Buy one in a capital first (/homes).")); return true; }
            giveStands(p, false); return true;
        }
        String[] tabs = {"shards", "relics", "wretch", "fishing", "records", "rank"};
        for (int k = 0; k < tabs.length; k++) if (sub.equals(tabs[k])) { if (sender instanceof Player p) open(p, k); return true; }
        if (!sub.equals("admin")) { sender.sendMessage("/chronicle [shards|relics|wretch|fishing|records|rank|stands]"); return true; }
        if (!sender.hasPermission("chronicle.admin") && sender instanceof Player) { sender.sendMessage("No permission."); return true; }
        if (a.length < 2) { sender.sendMessage("admin: shard|relic|wretch <player> <id> [off] | givestands <player> | info <player> | reload"); return true; }
        String op = a[1].toLowerCase();
        if (op.equals("reload")) { reloadConfig(); extCache.clear(); sender.sendMessage("reloaded"); return true; }
        if (a.length < 3) { sender.sendMessage("need a player"); return true; }
        OfflinePlayer t = Bukkit.getOfflinePlayer(a[2]);
        if (!t.hasPlayedBefore() && !t.isOnline()) { sender.sendMessage("Unknown player " + a[2]); return true; }
        UUID u = t.getUniqueId();
        switch (op) {
            case "shard", "relic" -> {
                if (a.length < 4) { sender.sendMessage("need an id"); return true; }
                boolean off = a.length > 4 && a[4].equalsIgnoreCase("off");
                String path = "players." + u + "." + (op.equals("shard") ? "shards." : "relics.") + a[3];
                boolean was = data.getBoolean(path);
                data.set(path, off ? null : true); saveData();
                sender.sendMessage((off ? "removed " : "set ") + op + " " + a[3] + " for " + a[2]);
                Player on = t.getPlayer();
                if (on != null && !off && !was) {
                    if (op.equals("shard")) {
                        String nm = a[3]; for (Map<String, Object> m : cfgList("shards")) if (s(m, "id").equals(nm)) nm = s(m, "name");
                        on.sendTitle("\u00a7bShard earned", "\u00a7f" + nm, 10, 70, 20); on.playSound(on.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
                        on.sendMessage(LEG.deserialize("\u00a76[Chronicle] \u00a7fShards: \u00a7b" + shardCount(u) + "/" + cfgList("shards").size() + " \u00a77- /chronicle"));
                        Bukkit.broadcast(LEG.deserialize("\u00a7b" + on.getName() + " earned the " + nm + " shard!"));
                    } else {
                        on.sendMessage(LEG.deserialize("\u00a76[Chronicle] \u00a7fRelic found. \u00a7dRelics: " + relicCount(u) + "/" + cfgList("relics").size() + " \u00a77- /chronicle"));
                    }
                }
            }
            case "wretch" -> {
                if (a.length < 4) { sender.sendMessage("need 1-6"); return true; }
                String b = "players." + u + ".wretch." + a[3];
                data.set(b + ".done", true);
                if (a.length > 4) data.set(b + ".choice", String.join(" ", Arrays.copyOfRange(a, 4, a.length)));
                saveData(); sender.sendMessage("set wretch " + a[3] + " for " + a[2]);
            }
            case "givestands" -> { Player on = t.getPlayer(); if (on == null) { sender.sendMessage("must be online"); return true; } giveStands(on, a.length > 3 && a[3].equalsIgnoreCase("force")); sender.sendMessage("given"); }
            case "info" -> sender.sendMessage(a[2] + ": shards " + shardCount(u) + ", relics " + relicCount(u) + ", rank " + rankOf(shardCount(u)));
            default -> sender.sendMessage("unknown admin command");
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> o = new ArrayList<>();
        if (a.length == 1) { o.addAll(List.of("shards", "relics", "wretch", "fishing", "records", "rank", "stands")); if (s.hasPermission("chronicle.admin")) o.add("admin"); }
        else if (a.length == 2 && a[0].equalsIgnoreCase("admin")) o.addAll(List.of("shard", "relic", "wretch", "givestands", "info", "reload"));
        else if (a.length == 3 && a[0].equalsIgnoreCase("admin")) for (Player p : Bukkit.getOnlinePlayers()) o.add(p.getName());
        else if (a.length == 4 && a[0].equalsIgnoreCase("admin") && a[1].equalsIgnoreCase("shard")) for (Map<String, Object> m : cfgList("shards")) o.add(s(m, "id"));
        else if (a.length == 4 && a[0].equalsIgnoreCase("admin") && a[1].equalsIgnoreCase("relic")) for (Map<String, Object> m : cfgList("relics")) o.add(s(m, "id"));
        String pre = a[a.length - 1].toLowerCase();
        o.removeIf(x -> !x.toLowerCase().startsWith(pre));
        return o;
    }
}
