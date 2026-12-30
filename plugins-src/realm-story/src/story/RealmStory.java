package story;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.profile.PlayerTextures;

import java.io.File;
import java.util.*;

/** The Shardthrone story: talking characters, goals, private lost things, hand-ins, triggers, tellings. All content is in config.yml. */
public final class RealmStory extends JavaPlugin implements Listener {

    // ---------- model ----------
    static final class Chr { String id, name, talkAs, skin, pose, hand, show; double x, y, z, scale; float yaw; boolean slim; }
    static final class Rule { String cond; List<List<String>> pages = new ArrayList<>(); List<String> acts = new ArrayList<>(), any = new ArrayList<>(); boolean turn; }
    static final class CItem { String item, cond; boolean vanish; List<String> acts = new ArrayList<>(); }
    static final class Cont { int x, y, z; String lockedIf; List<CItem> items = new ArrayList<>(); }
    static final class Trig { String type, cond, material, counter, sells, sellsName, id, name; int[] box; int price; List<String> acts = new ArrayList<>(), warps = new ArrayList<>(); }
    static final class Goal { String cond, text; boolean last; Object at; }
    static final class Live { Chr c; Mannequin m; Entity seat; }
    static final class PD {
        final Set<String> flags = new LinkedHashSet<>(); final Map<String, Integer> n = new HashMap<>(); final List<String> tellings = new ArrayList<>();
        final Map<String, int[]> talking = new HashMap<>(); final Map<String, Long> lastClick = new HashMap<>();
        final Set<Integer> inside = new HashSet<>(); BossBar bar; String goal = ""; long hideBarAt = 0, tpAt = 0, goalSince = 0, restAt = 0; double[] goalAt, wpAt; ArmorStand wp; boolean dirty, bedOk; final List<ItemStack> owed = new ArrayList<>(); int fullTold;
        final Map<String, ItemStack> bag = new LinkedHashMap<>();
    }
    static final class BagHolder implements InventoryHolder { Inventory inv; int page; @Override public Inventory getInventory() { return inv; } }
    static final class Holder implements InventoryHolder {
        final Cont c; final Map<Integer, CItem> slots = new HashMap<>(); Inventory inv;
        Holder(Cont c) { this.c = c; }
        @Override public Inventory getInventory() { return inv; }
    }

    private NamespacedKey KEY, ITEM;
    private String worldName = "world";
    private final Map<String, Chr> chars = new LinkedHashMap<>();
    private final Map<String, List<Rule>> talk = new HashMap<>();
    private final List<Cont> conts = new ArrayList<>();
    private final List<Trig> trigs = new ArrayList<>();
    private final List<Goal> goals = new ArrayList<>();
    private final Map<String, Live> live = new HashMap<>();
    private final Map<UUID, PD> pds = new HashMap<>();
    private double talkRange = 8;
    private final Random rnd = new Random();
    private NamespacedKey PONY;
    private final Map<UUID, Horse> ponies = new HashMap<>();
    private final Map<UUID, Long> ponyFar = new HashMap<>();
    private long installedAt;

    // ---------- lifecycle ----------
    @Override public void onEnable() {
        INST = this;
        KEY = new NamespacedKey(this, "chr"); ITEM = new NamespacedKey(this, "item"); PONY = new NamespacedKey(this, "pony");
        saveDefaultConfig();
        load();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 40L, 10L);
        Bukkit.getScheduler().runTaskTimer(this, this::saveDirty, 1200L, 1200L);
        for (Player p : Bukkit.getOnlinePlayers()) refresh(p);
        getLogger().info("Story ready: " + chars.size() + " characters, " + conts.size() + " containers, " + trigs.size() + " triggers, " + goals.size() + " goals");
    }
    @Override public void onDisable() {
        for (String id : new ArrayList<>(live.keySet())) despawn(id);
        for (PD d : pds.values()) dropWp(d);
        if (stallPony != null) try { stallPony.remove(); } catch (Exception ignored) { }
        for (Horse h : ponies.values()) try { h.remove(); } catch (Exception ignored) { }
        ponies.clear();
        for (Horse h : steeds.values()) try { h.remove(); } catch (Exception ignored) { }
        steeds.clear();
        for (Map.Entry<UUID, PD> e : pds.entrySet()) { save(e.getKey(), e.getValue()); Player p = Bukkit.getPlayer(e.getKey()); if (p != null && e.getValue().bar != null) p.hideBossBar(e.getValue().bar); }
    }

    private void load() {
        reloadConfig();
        var cf = getConfig();
        worldName = cf.getString("world", "world"); talkRange = cf.getDouble("talk-range", 8);
        installedAt = cf.getLong("installed-at", 0);
        if (installedAt <= 0) { installedAt = System.currentTimeMillis(); cf.set("installed-at", installedAt); saveConfig(); }
        for (String id : new ArrayList<>(live.keySet())) despawn(id);
        chars.clear(); talk.clear(); conts.clear(); trigs.clear(); goals.clear();
        ConfigurationSection cs = cf.getConfigurationSection("characters");
        if (cs != null) for (String id : cs.getKeys(false)) {
            ConfigurationSection s = cs.getConfigurationSection(id); if (s == null) continue;
            Chr c = new Chr(); c.id = id; c.name = s.getString("name", id); c.talkAs = s.getString("talk-as", id); c.skin = s.getString("skin", "townsfolk_1");
            c.pose = s.getString("pose", "stand"); c.hand = s.getString("hand"); c.show = s.getString("show"); c.scale = s.getDouble("scale", 1.0); c.slim = "slim".equalsIgnoreCase(s.getString("model"));
            List<Double> at = s.getDoubleList("at"); if (at.size() < 3) continue;
            c.x = at.get(0); c.y = at.get(1); c.z = at.get(2); c.yaw = at.size() > 3 ? at.get(3).floatValue() : 0f;
            chars.put(id, c);
        }
        ConfigurationSection ts = cf.getConfigurationSection("talk");
        if (ts != null) for (String id : ts.getKeys(false)) {
            List<Rule> rules = new ArrayList<>();
            for (Map<?, ?> m : ts.getMapList(id)) {
                Rule r = new Rule(); r.cond = str(m.get("if")); r.acts = strs(m.get("do")); r.any = strs(m.get("any")); if (m.get("turn") != null) { r.any = strs(m.get("turn")); r.turn = true; }
                Object pg = m.get("pages"); if (pg instanceof List<?> l) for (Object o : l) r.pages.add(strs(o));
                rules.add(r);
            }
            talk.put(id, rules);
        }
        for (Map<?, ?> m : cf.getMapList("containers")) {
            Cont c = new Cont(); List<?> at = (List<?>) m.get("at"); if (at == null || at.size() < 3) continue;
            c.x = num(at.get(0)); c.y = num(at.get(1)); c.z = num(at.get(2)); c.lockedIf = str(m.get("locked-if"));
            Object its = m.get("items"); if (its instanceof List<?> l) for (Object o : l) if (o instanceof Map<?, ?> im) {
                CItem ci = new CItem(); ci.item = str(im.get("item")); ci.cond = str(im.get("if")); ci.vanish = Boolean.TRUE.equals(im.get("vanish")); ci.acts = strs(im.get("do")); c.items.add(ci);
            }
            conts.add(c);
        }
        for (Map<?, ?> m : cf.getMapList("triggers")) {
            Trig t = new Trig(); t.type = str(m.get("type")); t.cond = str(m.get("if")); t.acts = strs(m.get("do")); t.material = str(m.get("material")); t.counter = str(m.get("counter"));
            t.sells = str(m.get("sells")); t.sellsName = str(m.get("sells-name")); t.price = m.get("price") == null ? 1 : num(m.get("price"));
            if (m.get("box") instanceof List<?> b) { t.box = new int[b.size()]; for (int i = 0; i < b.size(); i++) t.box[i] = num(b.get(i)); }
            t.id = str(m.get("id")); t.name = str(m.get("name")); t.warps = strs(m.get("warps"));
            if (t.type != null) trigs.add(t);
        }
        for (Map<?, ?> m : cf.getMapList("goals")) { Goal g = new Goal(); g.cond = str(m.get("if")); g.text = str(m.get("text")); g.last = Boolean.TRUE.equals(m.get("last")); g.at = m.get("at"); goals.add(g); }
        World w = Bukkit.getWorld(worldName);
        if (w != null) for (Chr c : chars.values()) if (w.isChunkLoaded(((int) Math.floor(c.x)) >> 4, ((int) Math.floor(c.z)) >> 4)) spawn(c);
    }
    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
    private static int num(Object o) { return o instanceof Number n ? n.intValue() : Integer.parseInt(String.valueOf(o).trim()); }
    private static List<String> strs(Object o) { List<String> r = new ArrayList<>(); if (o instanceof List<?> l) for (Object x : l) r.add(String.valueOf(x)); else if (o != null) r.add(String.valueOf(o)); return r; }

    // ---------- player data ----------
    private File pfile(UUID u) { return new File(new File(getDataFolder(), "players"), u + ".yml"); }
    private static RealmStory INST;
    /** For other plugins: does this player hold this story flag? (false when unknown) */
    public static boolean hasFlag(UUID u, String flag) { try { return INST != null && INST.pd(u).flags.contains(flag); } catch (Throwable t) { return false; } }
    private PD pd(Player p) { return pd(p.getUniqueId()); }
    private PD pd(UUID u) {
        return pds.computeIfAbsent(u, k -> {
            PD d = new PD(); File f = pfile(u);
            if (f.exists()) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                d.flags.addAll(y.getStringList("flags")); d.tellings.addAll(y.getStringList("tellings"));
                ConfigurationSection bg = y.getConfigurationSection("bag"); if (bg != null) for (String s : bg.getKeys(false)) { ItemStack it = bg.getItemStack(s); if (it != null) d.bag.put(s, it); }
                List<?> ow = y.getList("owed"); if (ow != null) for (Object o : ow) if (o instanceof ItemStack it) d.owed.add(it);
                ConfigurationSection c = y.getConfigurationSection("counters"); if (c != null) for (String s : c.getKeys(false)) d.n.put(s, c.getInt(s));
            }
            return d;
        });
    }
    private void save(UUID u, PD d) {
        if (!d.dirty) return;
        YamlConfiguration y = new YamlConfiguration();
        Player p = Bukkit.getPlayer(u); if (p != null) y.set("name", p.getName());
        y.set("flags", new ArrayList<>(d.flags)); y.set("tellings", d.tellings);
        for (Map.Entry<String, Integer> e : d.n.entrySet()) y.set("counters." + e.getKey(), e.getValue());
        for (Map.Entry<String, ItemStack> e : d.bag.entrySet()) y.set("bag." + e.getKey(), e.getValue());
        if (!d.owed.isEmpty()) y.set("owed", new ArrayList<>(d.owed));
        try { File f = pfile(u); f.getParentFile().mkdirs(); y.save(f); d.dirty = false; } catch (Exception ex) { getLogger().warning("Could not save " + u + ": " + ex); }
    }
    private void saveDirty() { for (Map.Entry<UUID, PD> e : pds.entrySet()) save(e.getKey(), e.getValue()); }

    // ---------- conditions and actions ----------
    private boolean test(Player p, String cond) {
        if (cond == null || cond.isBlank()) return true;
        PD d = pd(p);
        for (String tok : cond.trim().split("\\s+")) {
            boolean neg = tok.startsWith("!"); String t = neg ? tok.substring(1) : tok; boolean v;
            if (t.startsWith("has:")) { String[] a = t.substring(4).split("\\*"); v = countItem(p, a[0]) >= (a.length > 1 ? Integer.parseInt(a[1]) : 1); }
            else if (t.startsWith("mat:")) { String[] a = t.substring(4).split("\\*"); v = countMat(p, mat(a[0])) >= (a.length > 1 ? Integer.parseInt(a[1]) : 1); }
            else if (t.startsWith("n:")) {
                String e = t.substring(2); int i; int have;
                if ((i = e.indexOf(">=")) > 0) { have = d.n.getOrDefault(e.substring(0, i), 0); v = have >= Integer.parseInt(e.substring(i + 2)); }
                else if ((i = e.indexOf('<')) > 0) { have = d.n.getOrDefault(e.substring(0, i), 0); v = have < Integer.parseInt(e.substring(i + 1)); }
                else if ((i = e.indexOf('=')) > 0) { have = d.n.getOrDefault(e.substring(0, i), 0); v = have == Integer.parseInt(e.substring(i + 1)); }
                else v = d.n.getOrDefault(e, 0) > 0;
            } else if (t.startsWith("newday:")) v = d.n.getOrDefault("day_" + t.substring(7), -1) != (int) (p.getWorld().getFullTime() / 24000L);
            else if (t.startsWith("shards>=")) v = chronCount(p, true)[0] >= Integer.parseInt(t.substring(8));
            else if (t.equals("races:all")) {
                YamlConfiguration rc = ext("RealmRaces/config.yml"), rr = ext("RealmRaces/records.yml"); ConfigurationSection cs = rc == null ? null : rc.getConfigurationSection("courses");
                v = cs != null && rr != null && !cs.getKeys(false).isEmpty();
                if (v) for (String c : cs.getKeys(false)) if (rr.getLong("best." + c + "." + p.getUniqueId() + ".ms", 0) <= 0) { v = false; break; }
            }
            else if (t.equals("races:marks")) {   // under the steward's mark on every course that has one
                YamlConfiguration rr = ext("RealmRaces/records.yml"); ConfigurationSection ms = getConfig().getConfigurationSection("race-marks");
                v = rr != null && ms != null && !ms.getKeys(false).isEmpty();
                if (v) for (String c : ms.getKeys(false)) { long b = rr.getLong("best." + c + "." + p.getUniqueId() + ".ms", 0); if (b <= 0 || b > ms.getDouble(c) * 1000) { v = false; break; } }
            }
            else if (t.startsWith("archery>=")) {   // that score or better at every range of the archery contest
                YamlConfiguration hc = ext("HighmeadGames/config.yml"), hr = ext("HighmeadGames/records.yml"); ConfigurationSection rs = hc == null ? null : hc.getConfigurationSection("archery.ranges");
                int need = Integer.parseInt(t.substring(9)); v = rs != null && hr != null && !rs.getKeys(false).isEmpty();
                if (v) for (String r : rs.getKeys(false)) if (hr.getInt("archery.lit." + r + "." + p.getUniqueId() + ".score", 0) < need) { v = false; break; }
            }
            else if (t.startsWith("relic:")) v = hasRelic(p, t.substring(6));
            else if (t.equals("nether")) v = p.getWorld().getEnvironment() == World.Environment.NETHER;
            else if (t.equals("relics:half")) { int[] rc = chronCount(p, false); v = rc[1] > 0 && rc[0] * 2 >= rc[1]; }
            else if (t.equals("relics:all")) { int[] rc = chronCount(p, false); v = rc[1] > 0 && rc[0] >= rc[1]; }
            else v = d.flags.contains(t);
            if (v == neg) return false;
        }
        return true;
    }
    private static Material mat(String s) { try { return Material.valueOf(s.trim().toUpperCase(Locale.ROOT)); } catch (Exception e) { return null; } }
    private String itemId(ItemStack s) { if (s == null || !s.hasItemMeta()) return null; return s.getItemMeta().getPersistentDataContainer().get(ITEM, PersistentDataType.STRING); }
    private int countItem(Player p, String id) { int n = 0; ItemStack inBag = pd(p).bag.get(id); if (inBag != null) n += inBag.getAmount(); for (ItemStack s : p.getInventory().getContents()) if (id.equals(itemId(s))) n += s.getAmount(); return n; }
    private int countMat(Player p, Material m) { if (m == null) return 0; int n = 0; for (ItemStack s : p.getInventory().getContents()) if (s != null && s.getType() == m && itemId(s) == null) n += s.getAmount(); return n; }
    private void takeItem(Player p, String id, int amt) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length && amt > 0; i++) if (c[i] != null && id.equals(itemId(c[i]))) { int k = Math.min(amt, c[i].getAmount()); amt -= k; if (c[i].getAmount() == k) p.getInventory().setItem(i, null); else c[i].setAmount(c[i].getAmount() - k); }
    }
    private void takeMat(Player p, Material m, int amt) {
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length && amt > 0; i++) if (c[i] != null && c[i].getType() == m && itemId(c[i]) == null) { int k = Math.min(amt, c[i].getAmount()); amt -= k; if (c[i].getAmount() == k) p.getInventory().setItem(i, null); else c[i].setAmount(c[i].getAmount() - k); }
    }
    // nothing handed over by the story may fall on the floor: what does not fit goes into the Post Bag (bag items) or is kept until there is room
    private void giveStack(Player p, ItemStack s) {
        PD d = pd(p);
        for (ItemStack left : p.getInventory().addItem(s).values()) {
            String id = itemId(left);
            if (id != null && bagSlot(id) >= 0 && !d.bag.containsKey(id)) {
                d.bag.put(id, left.clone()); d.flags.add("own_" + id); d.dirty = true;
                if (d.fullTold != 1) { d.fullTold = 1; p.sendMessage(Component.text(getConfig().getString("full-bag-line", "Your pack is full. The rest is in your Post Bag."), NamedTextColor.YELLOW)); }
            } else {
                d.owed.add(left.clone()); d.dirty = true;
                if (d.fullTold != 2) { d.fullTold = 2; p.sendMessage(Component.text(getConfig().getString("full-owed-line", "Your pack is full. The rest is kept for you until you make room."), NamedTextColor.YELLOW)); }
            }
        }
    }
    private void payOwed(Player p, PD d) {
        if (d.owed.isEmpty() || p.getInventory().firstEmpty() < 0) return;
        List<ItemStack> still = new ArrayList<>();
        for (ItemStack o : d.owed) still.addAll(p.getInventory().addItem(o).values());
        d.owed.clear(); d.owed.addAll(still); d.dirty = true; if (still.isEmpty()) d.fullTold = 0;
    }
    private ItemStack makeItem(String id) {
        ConfigurationSection s = getConfig().getConfigurationSection("items." + id); if (s == null) return null;
        Material m = mat(s.getString("material", "PAPER")); if (m == null) m = Material.PAPER;
        ItemStack it = new ItemStack(m, Math.max(1, s.getInt("amount", 1))); ItemMeta im = it.getItemMeta();
        if (s.isString("color") && im instanceof org.bukkit.inventory.meta.LeatherArmorMeta lm) { try { lm.setColor(org.bukkit.Color.fromRGB(Integer.parseInt(s.getString("color"), 16))); } catch (Exception ex) { getLogger().warning("colour for " + id + ": " + ex); } }
        if (s.isList("patterns") && im instanceof org.bukkit.inventory.meta.BannerMeta bm) for (String ps : s.getStringList("patterns")) { try { String[] q = ps.trim().split("[ :]+"); bm.addPattern(new org.bukkit.block.banner.Pattern(org.bukkit.DyeColor.valueOf(q[0].toUpperCase(Locale.ROOT)), org.bukkit.Registry.BANNER_PATTERN.get(NamespacedKey.minecraft(q[1].toLowerCase(Locale.ROOT))))); } catch (Throwable ex) { getLogger().warning("banner pattern " + ps + " for " + id + ": " + ex); } }
        if (s.getBoolean("looks-only")) { try { im.addAttributeModifier(org.bukkit.attribute.Attribute.ARMOR, new org.bukkit.attribute.AttributeModifier(new NamespacedKey(this, "looks"), 0, org.bukkit.attribute.AttributeModifier.Operation.ADD_NUMBER, org.bukkit.inventory.EquipmentSlotGroup.HEAD)); im.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES); im.setUnbreakable(true); im.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_UNBREAKABLE); } catch (Throwable ex) { getLogger().warning("looks-only for " + id + ": " + ex); } }
        if (s.isString("model")) { try { im.setItemModel(NamespacedKey.fromString(s.getString("model"))); } catch (Throwable ex) { getLogger().warning("item model for " + id + ": " + ex); } }
        ConfigurationSection en = s.getConfigurationSection("enchants");
        if (en != null) for (String k : en.getKeys(false)) { org.bukkit.enchantments.Enchantment e = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(k.toLowerCase(Locale.ROOT))); if (e != null) im.addEnchant(e, en.getInt(k, 1), true); else getLogger().warning("Unknown enchantment " + k + " on item " + id); }
        if (s.isString("potion") && im instanceof org.bukkit.inventory.meta.PotionMeta pm) { try { pm.setBasePotionType(org.bukkit.potion.PotionType.valueOf(s.getString("potion").toUpperCase(Locale.ROOT))); } catch (Exception ex) { getLogger().warning("Unknown potion on item " + id); } }
        if (!s.getBoolean("plain", false)) im.displayName(Component.text(s.getString("name", id), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>(); for (String l : s.getStringList("lore")) lore.add(Component.text(l, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, true));
        if (!lore.isEmpty()) im.lore(lore);
        if (s.getBoolean("glint", false)) { try { im.setEnchantmentGlintOverride(true); } catch (Throwable ignored) { } }
        im.getPersistentDataContainer().set(ITEM, PersistentDataType.STRING, id);
        it.setItemMeta(im); return it;
    }

    private void run(Player p, List<String> acts, int from) {
        if (!p.isOnline()) return;
        PD d = pd(p);
        for (int i = from; i < acts.size(); i++) {
            String a = acts.get(i); int c = a.indexOf(':'); String k = c < 0 ? a : a.substring(0, c), v = c < 0 ? "" : a.substring(c + 1);
            try {
                switch (k) {
                    case "flag" -> { d.flags.add(v); d.dirty = true; }
                    case "unflag" -> { d.flags.remove(v); d.dirty = true; }
                    case "inc" -> { d.n.merge(v, 1, Integer::sum); d.dirty = true; }
                    case "give" -> { if (stowOf(v) != null) { d.flags.add("own_" + v); d.dirty = true; if (d.bag.containsKey(v) || countItem(p, v) > 0) break; ItemStack s = makeItem(v); if (s == null) break; d.bag.put(v, s);
                            p.sendMessage(Component.text(getConfig().getString("stow-line", "{item} is in your Post Bag.").replace("{item}", getConfig().getString("items." + v + ".name", v)), NamedTextColor.YELLOW)); break; }
                        if (bagSlot(v) >= 0) { d.flags.add("own_" + v); d.dirty = true; if (countItem(p, v) > 0) break; } ItemStack s = makeItem(v); if (s != null) giveStack(p, s); }
                    case "take" -> takeItem(p, v, 64);
                    case "steal" -> { takeItem(p, v, 64); d.bag.remove(v); d.dirty = true; }
                    case "givemat" -> { String[] x = v.split("\\*"); Material m = mat(x[0]); if (m != null) giveStack(p, new ItemStack(m, x.length > 1 ? Integer.parseInt(x[1]) : 1)); }
                    case "takemat" -> { String[] x = v.split("\\*"); Material m = mat(x[0]); if (m != null) takeMat(p, m, x.length > 1 ? Integer.parseInt(x[1]) : 1); }
                    case "giveifnone" -> { if (getConfig().isConfigurationSection("items." + v)) { if (countItem(p, v) == 0) { ItemStack s = makeItem(v); if (s != null) giveStack(p, s); } } else { Material m = mat(v); if (m != null && countMat(p, m) == 0) giveStack(p, new ItemStack(m)); } }
                    case "choice" -> offerChoice(p, v);
                    case "tp" -> { String[] x = v.split(","); Location to = new Location(p.getWorld(), Double.parseDouble(x[0].trim()), Double.parseDouble(x[1].trim()), Double.parseDouble(x[2].trim()), x.length > 3 ? Float.parseFloat(x[3].trim()) : p.getLocation().getYaw(), 0f); p.teleport(to); }
                    case "cmd" -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), v.replace("{player}", p.getName()).replace("{uuid}", p.getUniqueId().toString()));
                    case "tell" -> p.sendMessage(Component.text(v, NamedTextColor.GRAY, TextDecoration.ITALIC));
                    case "voice" -> p.sendMessage(Component.text("\u201C" + v + "\u201D", NamedTextColor.DARK_GRAY, TextDecoration.ITALIC));
                    case "say" -> { int j = v.indexOf(':'); Chr ch = chars.get(v.substring(0, j)); if (ch != null) speak(p, ch, v.substring(j + 1)); }
                    case "telling" -> telling(p, v);
                    case "sound" -> { try { p.playSound(p.getLocation(), Sound.valueOf(v), 1f, 1f); } catch (Throwable ignored) { } }
                    case "stampday" -> { d.n.put("day_" + v, (int) (p.getWorld().getFullTime() / 24000L)); d.dirty = true; }
                    case "givenamed" -> { String[] x = v.split(":", 2); String[] y = x[0].split("\\*"); Material m = mat(y[0]); if (m != null) { ItemStack st = new ItemStack(m, y.length > 1 ? Integer.parseInt(y[1]) : 1); if (x.length > 1) { ItemMeta im = st.getItemMeta(); im.displayName(Component.text(x[1], NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false)); st.setItemMeta(im); } giveStack(p, st); } }
                    case "pony" -> pony(p);
                    case "unpony" -> { Horse h = ponies.remove(p.getUniqueId()); ponyFar.remove(p.getUniqueId()); if (h != null) { h.eject(); h.remove(); } }
                    case "wait" -> { final int next = i + 1; Bukkit.getScheduler().runTaskLater(this, () -> run(p, acts, next), Long.parseLong(v.trim())); refresh(p); return; }
                    default -> getLogger().warning("Unknown action: " + a);
                }
            } catch (Throwable t) { getLogger().warning("Action failed: " + a + " : " + t); }
        }
        refresh(p);
    }
    private void telling(Player p, String id) {
        String text = getConfig().getString("tellings." + id); if (text == null) return;
        PD d = pd(p); if (!d.tellings.contains(id)) { d.tellings.add(id); d.dirty = true; }
        p.sendMessage(Component.empty());
        p.sendMessage(Component.text(text, NamedTextColor.YELLOW, TextDecoration.ITALIC));
        p.sendMessage(Component.empty());
    }
    @SuppressWarnings("unchecked")
    private boolean hasRelic(Player p, String id) {
        org.bukkit.plugin.Plugin ch = Bukkit.getPluginManager().getPlugin("Chronicle"); if (ch == null) return false;
        try {
            java.lang.reflect.Method list = ch.getClass().getDeclaredMethod("cfgList", String.class); list.setAccessible(true);
            java.lang.reflect.Method has = ch.getClass().getDeclaredMethod("relicFound", UUID.class, Map.class); has.setAccessible(true);
            for (Map<String, Object> m : (List<Map<String, Object>>) list.invoke(ch, "relics")) if (id.equals(String.valueOf(m.get("id")))) return (Boolean) has.invoke(ch, p.getUniqueId(), m);
        } catch (Throwable ex) { /* Chronicle changed or missing */ }
        return false;
    }
    /** rumours: [{id, at: [x,y,z], found: cond, hear: [parts of lines]}]. A line that holds one of the parts tunes the compass to that place. */
    private void hear(Player p, String line) {
        for (Map<?, ?> m : getConfig().getMapList("rumours")) {
            String id = str(m.get("id")); if (id == null || !(m.get("hear") instanceof List<?> hs)) continue;
            PD d = pd(p); if (d.flags.contains("heard_" + id)) continue;
            for (Object h : hs) if (line.contains(String.valueOf(h))) {
                if (test(p, str(m.get("found")))) break;
                d.flags.add("heard_" + id); d.dirty = true;
                String st = getConfig().getString("rumour-line", "Your compass stirs.");
                Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) { p.sendActionBar(Component.text(st, NamedTextColor.AQUA)); p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.4f); } }, 30L);
                break;
            }
        }
    }
    private int spin = 0;
    /** The rumour compass: the needle seeks the nearest place the player has heard of and not found; with none it turns idly. */
    private void rumourCompass() {
        List<Map<?, ?>> rs = getConfig().getMapList("rumours"); if (rs.isEmpty()) return; spin++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().getName().equals(worldName)) continue; PD d = pd(p); Location l = p.getLocation(); double best = Double.MAX_VALUE; Location to = null;
            for (Map<?, ?> m : rs) {
                String id = str(m.get("id")); if (id == null || !d.flags.contains("heard_" + id) || !(m.get("at") instanceof List<?> at) || at.size() < 3) continue;
                if (spin % 10 == 0 && test(p, str(m.get("found")))) { d.flags.remove("heard_" + id); d.flags.add("found_r_" + id); d.dirty = true; continue; }
                double dx = num(at.get(0)) - l.getX(), dz = num(at.get(2)) - l.getZ(), q = dx * dx + dz * dz;
                if (q < best) { best = q; to = new Location(p.getWorld(), num(at.get(0)), num(at.get(1)), num(at.get(2))); }
            }
            if (to == null) { double a = (spin % 8) / 8.0 * Math.PI * 2; to = l.clone().add(Math.cos(a) * 200, 0, Math.sin(a) * 200); }
            p.setCompassTarget(to);
        }
    }
    private void speak(Player p, Chr c, String line) {
        Component msg = Component.text(c.name, NamedTextColor.GOLD).append(Component.text(": ", NamedTextColor.GRAY)).append(Component.text(line, NamedTextColor.WHITE));
        try { hear(p, line); } catch (Throwable ignored) { }
        Set<Player> to = new LinkedHashSet<>(); to.add(p);
        World w = p.getWorld(); if (w.getName().equals(worldName)) { Location l = new Location(w, c.x, c.y, c.z); for (Player o : w.getPlayers()) if (o.getLocation().distanceSquared(l) <= talkRange * talkRange) to.add(o); }
        for (Player o : to) o.sendMessage(msg);
    }

    // ---------- the borrowed pony ----------
    /** pony.stall: where the pony waits. A pony that cannot be taken stands there for everyone who has not been lent one; the lent pony starts from the same spot. */
    private Location stallLoc() {
        List<?> st = getConfig().getList("pony.stall"); World w = Bukkit.getWorld(worldName); if (st == null || st.size() < 3 || w == null) return null;
        return new Location(w, num(st.get(0)), num(st.get(1)), num(st.get(2)), st.size() > 3 ? (float) num(st.get(3)) : 0f, 0f);
    }
    private Horse stallPony;
    private void stall() {
        Location l = stallLoc(); if (l == null) return;
        if (!l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) { stallPony = null; return; }
        if (stallPony == null || !stallPony.isValid()) {
            for (Entity e : l.getWorld().getNearbyEntities(l, 6, 4, 6)) if (e.getScoreboardTags().contains("story_stall")) e.remove();
            ConfigurationSection c = getConfig().getConfigurationSection("pony"); double scale = c == null ? 0.8 : c.getDouble("scale", 0.8);
            stallPony = l.getWorld().spawn(l, Horse.class, x -> {
                x.setPersistent(false); x.addScoreboardTag("story_stall"); x.setAdult(); x.setBreed(false); x.setInvulnerable(true); x.setRemoveWhenFarAway(false); x.setSilent(true);
                x.setColor(Horse.Color.CREAMY); x.setStyle(Horse.Style.NONE); x.setAI(false);
                AttributeInstance a = x.getAttribute(Attribute.SCALE); if (a != null) a.setBaseValue(scale);
            });
            stallPony.setRotation(l.getYaw(), 0f);
        }
        for (Player p : l.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(l) > 96 * 96) continue;
            Horse own = ponies.get(p.getUniqueId());
            if (own != null && own.isValid()) p.hideEntity(this, stallPony); else p.showEntity(this, stallPony);
        }
    }
    @EventHandler(priority = EventPriority.LOWEST) public void onStallClick(PlayerInteractEntityEvent e) { if (e.getRightClicked().getScoreboardTags().contains("story_stall")) e.setCancelled(true); }
    /** ferries: ride a horse onto a pier (box [x1,z1,x2,z2]) and rider and horse are carried to `to` [x,y,z,yaw] after a short dark moment */
    private final Map<UUID, Long> ferryAt = new HashMap<>();
    private void ferries() {
        List<Map<?, ?>> fs = getConfig().getMapList("ferries"); if (fs.isEmpty()) return; long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().getName().equals(worldName) || !(p.getVehicle() instanceof AbstractHorse h)) continue;
            Long last = ferryAt.get(p.getUniqueId()); Location l = h.getLocation();
            if (last != null) { // carried once: not again until the rider has left every pier head
                if (now - last < 6000L) continue; boolean in = false;
                for (Map<?, ?> m : fs) if (m.get("box") instanceof List<?> bx && bx.size() >= 4 && l.getX() >= Math.min(num(bx.get(0)), num(bx.get(2))) && l.getX() < Math.max(num(bx.get(0)), num(bx.get(2))) + 1 && l.getZ() >= Math.min(num(bx.get(1)), num(bx.get(3))) && l.getZ() < Math.max(num(bx.get(1)), num(bx.get(3))) + 1) in = true;
                if (in) continue; ferryAt.remove(p.getUniqueId());
            }
            for (Map<?, ?> m : fs) {
                if (!(m.get("box") instanceof List<?> bx) || bx.size() < 4 || !(m.get("to") instanceof List<?> to) || to.size() < 3) continue;
                double x1 = Math.min(num(bx.get(0)), num(bx.get(2))), x2 = Math.max(num(bx.get(0)), num(bx.get(2))) + 1, z1 = Math.min(num(bx.get(1)), num(bx.get(3))), z2 = Math.max(num(bx.get(1)), num(bx.get(3))) + 1;
                if (l.getX() < x1 || l.getX() >= x2 || l.getZ() < z1 || l.getZ() >= z2) continue;
                ferryAt.put(p.getUniqueId(), now);
                Location dest = new Location(p.getWorld(), num(to.get(0)), num(to.get(1)), num(to.get(2)), to.size() > 3 ? (float) num(to.get(3)) : l.getYaw(), 0f);
                try { p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS, 80, 0, false, false, false)); } catch (Throwable ignored) { }
                p.sendActionBar(Component.text(m.get("line") != null ? str(m.get("line")) : "The ferry takes you and your horse across.", NamedTextColor.GRAY));
                try { p.playSound(p.getLocation(), Sound.ENTITY_BOAT_PADDLE_WATER, 1f, 0.8f); } catch (Throwable ignored) { }
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    if (!p.isOnline() || !h.isValid() || p.getVehicle() != h) return;
                    dest.getChunk().load(); h.eject(); h.teleport(dest); p.teleport(dest);
                    Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline() && h.isValid()) h.addPassenger(p); }, 3L);
                }, 40L);
                break;
            }
        }
    }
    private void pony(Player p) {
        Horse old = ponies.remove(p.getUniqueId()); if (old != null) { old.eject(); old.remove(); }
        ConfigurationSection c = getConfig().getConfigurationSection("pony");
        String name = c == null ? "Pony" : c.getString("name", "Pony"); double scale = c == null ? 0.8 : c.getDouble("scale", 0.8), speed = c == null ? 0.2 : c.getDouble("speed", 0.2);
        try {
            Location at = p.getLocation(); Location st = stallLoc(); if (st != null && st.getWorld() == p.getWorld() && st.distanceSquared(at) < 48 * 48) at = st;
            Horse h = p.getWorld().spawn(at, Horse.class, x -> {
                x.setPersistent(false); x.getPersistentDataContainer().set(PONY, PersistentDataType.STRING, p.getUniqueId().toString());
                x.setAdult(); x.setBreed(false); x.setTamed(true); x.setOwner(p); x.setInvulnerable(true); x.setRemoveWhenFarAway(false);
                x.setColor(Horse.Color.CREAMY); x.setStyle(Horse.Style.NONE);
                x.customName(Component.text(name, NamedTextColor.GOLD));
                AttributeInstance a = x.getAttribute(Attribute.SCALE); if (a != null) a.setBaseValue(scale);
                AttributeInstance sp = x.getAttribute(Attribute.MOVEMENT_SPEED); if (sp != null) sp.setBaseValue(speed);
                x.getInventory().setSaddle(new ItemStack(Material.SADDLE));
            });
            ponies.put(p.getUniqueId(), h); ponyFar.remove(p.getUniqueId());
        } catch (Throwable t) { getLogger().warning("Could not spawn the pony for " + p.getName() + ": " + t); }
    }
    private UUID ponyOwner(Entity e) { if (e == null) return null; String s = e.getPersistentDataContainer().get(PONY, PersistentDataType.STRING); try { return s == null ? null : UUID.fromString(s); } catch (Exception x) { return null; } }
    private void ponyTick() {
        long now = System.currentTimeMillis();
        for (Iterator<Map.Entry<UUID, Horse>> it = ponies.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Horse> e = it.next(); Horse h = e.getValue(); Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) { try { h.remove(); } catch (Exception ignored) { } it.remove(); continue; }
            boolean gone = !h.isValid() || h.isDead();
            if (!gone) {
                boolean far = h.getWorld() != p.getWorld() || h.getLocation().distanceSquared(p.getLocation()) > 60 * 60;
                if (!far || h.getPassengers().contains(p)) { ponyFar.remove(e.getKey()); continue; }
                Long since = ponyFar.putIfAbsent(e.getKey(), now); if (since == null || now - since < 120000) continue;
                try { h.eject(); h.remove(); } catch (Exception ignored) { }
            }
            it.remove(); ponyFar.remove(e.getKey());
            PD d = pd(p); if (d.flags.remove("pony_out")) d.dirty = true; refresh(p);   // she has gone home
        }
    }
    @EventHandler(ignoreCancelled = true) public void onMount(org.bukkit.event.entity.EntityMountEvent e) { UUID o = ponyOwner(e.getMount()); if (o != null && !o.equals(e.getEntity().getUniqueId())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onLeash(org.bukkit.event.entity.PlayerLeashEntityEvent e) { if (ponyOwner(e.getEntity()) != null) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onInvOpen(InventoryOpenEvent e) { if (e.getInventory().getHolder() instanceof Entity en && ponyOwner(en) != null) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onBreed(org.bukkit.event.entity.EntityBreedEvent e) { if (ponyOwner(e.getMother()) != null || ponyOwner(e.getFather()) != null) e.setCancelled(true); }

    // ---------- goals ----------
    private String goalOf(Player p) {
        PD d = pd(p);
        for (Goal g : goals) if (test(p, g.cond)) {
            String t = g.text; int i;
            while ((i = t.indexOf("{n:")) >= 0) { int j = t.indexOf('}', i); String k = t.substring(i + 3, j); t = t.substring(0, i) + d.n.getOrDefault(k, 0) + t.substring(j + 1); }
            return (g.last ? "\u0001" : "") + t;
        }
        return "";
    }
    /** Where the player's current goal is (config goal `at:` = [x, y, z] or a character id), or null when it has no one place. */
    @EventHandler public void onWorldChange(org.bukkit.event.player.PlayerChangedWorldEvent e) { Player p = e.getPlayer(); PD d = pd(p); dropWp(d); d.goal = ""; Bukkit.getScheduler().runTaskLater(this, () -> refresh(p), 2L); }
    private double[] goalPlace(Player p) {
        for (Goal g : goals) if (test(p, g.cond)) {
            boolean inN = p.getWorld().getEnvironment() == World.Environment.NETHER, forN = g.cond != null && (" " + g.cond + " ").contains(" nether ");
            if (inN != forN) return null;
            if (g.at instanceof List<?> l && l.size() >= 3) return new double[] { Double.parseDouble(String.valueOf(l.get(0))), Double.parseDouble(String.valueOf(l.get(1))), Double.parseDouble(String.valueOf(l.get(2))) };
            if (g.at != null) { Chr c = chars.get(String.valueOf(g.at)); if (c != null) return new double[] { c.x, c.y, c.z }; }
            return null;
        }
        return null;
    }
    private static final String[] ARROWS = { "\u2191", "\u2197", "\u2192", "\u2198", "\u2193", "\u2199", "\u2190", "\u2196" };
    /** After a goal has stood for a while (config hint-after-seconds), the bar adds which way and how far. */
    private void goalHints() {
        long after = getConfig().getLong("hint-after-seconds", 240) * 1000L; if (after < 0) return; long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            PD d = pd(p); if (d.bar == null || d.goalAt == null || d.goal.isEmpty() || now - d.goalSince < after || !(p.getWorld().getName().equals(worldName) || p.getWorld().getEnvironment() == World.Environment.NETHER) || (d.wp != null && d.wp.getWorld() != p.getWorld())) { dropWp(d); continue; }
            if (p.getWorld().getEnvironment() == World.Environment.NETHER) { Location pl = p.getLocation(); double gx = d.goalAt[0] + 0.5, gz = d.goalAt[2] + 0.5; if ((pl.getX() - gx) * (pl.getX() - gx) + (pl.getZ() - gz) * (pl.getZ() - gz) < 96 * 96) for (int i = 0; i < 6; i++) p.spawnParticle(Particle.END_ROD, gx, d.goalAt[1] + 0.5 + i * 0.9, gz, 2, 0.35, 0.3, 0.35, 0.0); }
            if (getConfig().getBoolean("hint-locator", true)) { try { placeWp(p, d); } catch (Throwable ex) { if (tickN % 1200 == 0) getLogger().warning("locator: " + ex); } } else dropWp(d);
            if (!getConfig().getBoolean("hint-text", true)) continue;
            Location l = p.getLocation(); double dx = d.goalAt[0] - l.getX(), dz = d.goalAt[2] - l.getZ(); int dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
            String tail;
            if (dist <= 6) tail = "close by";
            else { double want = Math.toDegrees(Math.atan2(-dx, dz)); float rel = wrap((float) (want - l.getYaw())); tail = ARROWS[Math.floorMod(Math.round(rel / 45f), 8)] + " " + dist + " blocks"; }
            d.bar.name(Component.text(d.goal, NamedTextColor.YELLOW).append(Component.text("   " + tail, NamedTextColor.WHITE)));
        }
    }
    /** moor: a boat kept waiting at a mooring. A new one appears when it has been taken; taken ones left empty away from the mooring are cleared after two minutes. */
    private final Map<UUID, Long> strayBoats = new HashMap<>();
    private void moorings() {
        World w = Bukkit.getWorld(worldName); if (w == null) return; long now = System.currentTimeMillis();
        for (Map<?, ?> m : getConfig().getMapList("moor")) {
            if (!(m.get("at") instanceof List<?> at) || at.size() < 3) continue;
            double x = num(at.get(0)), y = num(at.get(1)), z = num(at.get(2)); float yaw = at.size() > 3 ? (float) num(at.get(3)) : 0f;
            if (!w.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) continue;
            Location l = new Location(w, x, y, z, yaw, 0f); boolean have = false;
            for (Entity e : w.getNearbyEntities(l, 4, 3, 4)) if (e instanceof Boat) { have = true; break; }
            if (have) continue;
            EntityType et; try { et = EntityType.valueOf(m.get("type") != null ? str(m.get("type")).toUpperCase(Locale.ROOT) : "OAK_BOAT"); } catch (Exception ex) { continue; }
            Entity bt = w.spawnEntity(l, et); bt.setPersistent(false); bt.addScoreboardTag("story_moor"); bt.setRotation(yaw, 0f);
        }
        for (Entity e : w.getEntitiesByClass(Boat.class)) {
            if (!e.getScoreboardTags().contains("story_moor")) continue;
            boolean home = false;
            for (Map<?, ?> m : getConfig().getMapList("moor")) if (m.get("at") instanceof List<?> at && at.size() >= 3 && Math.abs(e.getLocation().getX() - num(at.get(0))) <= 4 && Math.abs(e.getLocation().getZ() - num(at.get(2))) <= 4) home = true;
            if (home || !e.getPassengers().isEmpty()) { strayBoats.remove(e.getUniqueId()); continue; }
            Long since = strayBoats.putIfAbsent(e.getUniqueId(), now);
            if (since != null && now - since > 120000L) { e.remove(); strayBoats.remove(e.getUniqueId()); }
        }
    }
    /** the goal's dot on the locator bar: an unseen marker at the goal that only this player is shown */
    private void placeWp(Player p, PD d) {
        if (d.wp != null && d.wp.isValid() && d.wpAt == d.goalAt) return;
        dropWp(d);
        World w = p.getWorld(); Location at = new Location(w, d.goalAt[0] + 0.5, d.goalAt[1] - 0.9, d.goalAt[2] + 0.5); // inside the floor block: an invisible entity sends no dot, so it is tiny and buried instead
        w.addPluginChunkTicket(at.getBlockX() >> 4, at.getBlockZ() >> 4, this);
        ArmorStand st = w.spawn(at, ArmorStand.class, e -> { e.setPersistent(false); e.setVisibleByDefault(false); e.setMarker(true); e.setSmall(true); e.setBasePlate(false); AttributeInstance sc = e.getAttribute(Attribute.SCALE); if (sc != null) sc.setBaseValue(0.0625); e.setGravity(false); e.setSilent(true); e.setInvulnerable(true); e.addScoreboardTag("story_wp"); });
        p.showEntity(this, st);
        AttributeInstance ai = st.getAttribute(Attribute.WAYPOINT_TRANSMIT_RANGE); if (ai != null) ai.setBaseValue(60000000);
        String col = getConfig().getString("hint-locator-colour", "yellow");
        try { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "waypoint modify " + st.getUniqueId() + " color " + col); } catch (Throwable ignored) { }
        d.wp = st; d.wpAt = d.goalAt;
    }
    private void dropWp(PD d) {
        if (d.wp == null) return;
        try { Location l = d.wp.getLocation(); d.wp.remove(); boolean used = false; int cx = l.getBlockX() >> 4, cz = l.getBlockZ() >> 4;
            for (PD o : pds.values()) if (o != d && o.wp != null && o.wp.isValid() && (o.wp.getLocation().getBlockX() >> 4) == cx && (o.wp.getLocation().getBlockZ() >> 4) == cz) used = true;
            if (!used) l.getWorld().removePluginChunkTicket(cx, cz, this);
        } catch (Throwable ignored) { }
        d.wp = null; d.wpAt = null;
    }
    private void refresh(Player p) {
        if (!p.isOnline()) return;
        PD d = pd(p); String g = goalOf(p); boolean last = g.startsWith("\u0001"); if (last) g = g.substring(1);
        if (getConfig().getMapList("rumours").isEmpty()) for (Map<?, ?> m : getConfig().getMapList("compass")) if (test(p, str(m.get("if"))) && m.get("at") instanceof List<?> at && at.size() >= 3 && p.getWorld().getName().equals(worldName)) {
            p.setCompassTarget(new Location(p.getWorld(), num(at.get(0)), num(at.get(1)), num(at.get(2)))); break;
        }
        if (getConfig().getMapList("rumours").isEmpty() && getConfig().getBoolean("compass-follows-goal", true) && p.getWorld().getName().equals(worldName)) { double[] ga = goalPlace(p); if (ga != null) p.setCompassTarget(new Location(p.getWorld(), ga[0], ga[1], ga[2])); }
        if (g.equals(d.goal) && d.bar != null) return;
        boolean changed = !g.equals(d.goal) && !d.goal.isEmpty(); d.goal = g;
        d.goalSince = System.currentTimeMillis(); d.goalAt = goalPlace(p); dropWp(d);
        if (g.isEmpty() || d.flags.contains("_hidebar")) { if (d.bar != null) { p.hideBossBar(d.bar); d.bar = null; } return; }
        Component name = Component.text(g, NamedTextColor.YELLOW);
        if (d.bar == null) { d.bar = BossBar.bossBar(name, 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS); } else d.bar.name(name);
        p.showBossBar(d.bar);
        d.hideBarAt = last ? System.currentTimeMillis() + 45000 : 0;
        if (changed) { p.sendMessage(Component.text("Goal: ", NamedTextColor.GOLD).append(Component.text(g, NamedTextColor.YELLOW))); try { p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f, 1.4f); } catch (Throwable ignored) { } }
    }

    // ---------- characters ----------
    private void despawn(String id) { Live l = live.remove(id); if (l == null) return; try { if (l.m != null) l.m.remove(); } catch (Exception ignored) { } try { if (l.seat != null) l.seat.remove(); } catch (Exception ignored) { } }
    private void spawn(Chr c) {
        if (live.containsKey(c.id)) return;
        World w = Bukkit.getWorld(worldName); if (w == null) return;
        boolean sit = "sit".equals(c.pose);
        Location loc = new Location(w, c.x, c.y, c.z, c.yaw, 0f);
        // clear leftovers of ours at this spot (e.g. after a crash)
        for (Entity e : w.getNearbyEntities(loc, 1.5, 2, 1.5)) if (c.id.equals(e.getPersistentDataContainer().get(KEY, PersistentDataType.STRING))) e.remove();
        Live l = new Live(); l.c = c;
        try {
            if (sit) l.seat = w.spawn(loc, ItemDisplay.class, d -> { d.setPersistent(false); d.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, c.id); });
            l.m = w.spawn(loc, Mannequin.class, mq -> {
                mq.setPersistent(false);
                mq.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, c.id);
                mq.setImmovable(true); mq.setInvulnerable(true); mq.setSilent(true); mq.setCollidable(false);
                mq.setDescription(null);
                mq.customName(Component.text(c.name, NamedTextColor.GOLD)); mq.setCustomNameVisible(false);
                String ns = getConfig().getString("pack-namespace", "shardthrone");
                mq.setProfile(ResolvableProfile.resolvableProfile().skinPatch(b -> b.body(Key.key(ns, "entity/folk/" + c.skin))
                        .model(c.slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC)).build());
                if (c.scale != 1.0) { AttributeInstance ai = mq.getAttribute(Attribute.SCALE); if (ai != null) ai.setBaseValue(c.scale); }
                EntityEquipment eq = mq.getEquipment(); Material hm = c.hand == null ? null : mat(c.hand);
                if (eq != null && hm != null) eq.setItemInMainHand(new ItemStack(hm));
                if (c.show != null) mq.setVisibleByDefault(false);
            });
            if (l.seat != null) l.seat.addPassenger(l.m);
            l.m.setRotation(c.yaw, 0f); l.m.setBodyYaw(c.yaw);
        } catch (Throwable t) {
            getLogger().warning("Could not spawn " + c.id + ": " + t);
            try { if (l.m != null) l.m.remove(); if (l.seat != null) l.seat.remove(); } catch (Exception ignored) { }
            return;
        }
        live.put(c.id, l);
    }
    private Chr chrOf(Entity e) { if (e == null) return null; String id = e.getPersistentDataContainer().get(KEY, PersistentDataType.STRING); return id == null ? null : chars.get(id); }

    private int tickN = 0;
    private final Map<String, Long> watchMod = new HashMap<>();
    private final Map<String, YamlConfiguration> watchYml = new HashMap<>();
    /** Another plugin's yml file, re-read only when it changes. */
    private YamlConfiguration ext(String file) {
        File f = new File(getDataFolder().getParentFile(), file); if (!f.isFile()) return null;
        long mod = f.lastModified(); if (!Long.valueOf(mod).equals(watchMod.get(file))) { watchMod.put(file, mod); watchYml.put(file, YamlConfiguration.loadConfiguration(f)); }
        return watchYml.get(file);
    }
    // ---------- honours: ranks (name colour from shards), titles (earned, one worn), banners (given with a title)
    private final Map<String, UUID> recHolder = new HashMap<>();
    private final Map<String, String> recName = new HashMap<>();
    private void recScan(String id, String name, String file, String path, String field, boolean low) {
        YamlConfiguration y = ext(file); if (y == null) return; ConfigurationSection cs = y.getConfigurationSection(path); if (cs == null) return;
        double best = low ? Double.MAX_VALUE : -Double.MAX_VALUE; UUID who = null;
        for (String k : cs.getKeys(false)) { try { double v = cs.getDouble(field == null ? k : k + "." + field, Double.NaN); if (Double.isNaN(v) || v <= 0) continue; if (low ? v < best : v > best) { best = v; who = UUID.fromString(k); } } catch (Exception ignored) { } }
        if (who != null) { recHolder.put(id, who); recName.put(id, name); }
    }
    private static final NamedTextColor[] RANK_COL = { NamedTextColor.GRAY, NamedTextColor.GREEN, NamedTextColor.BLUE, NamedTextColor.LIGHT_PURPLE, NamedTextColor.GOLD };
    private static final String[] RANK_NAME = { "Wanderer", "Sworn", "Warden", "Lord or Lady", "Crownbearer" };
    private int rankOf(Player p) { int n = chronCount(p, true)[0]; return n >= 13 ? 4 : n >= 12 ? 3 : n >= 7 ? 2 : n >= 3 ? 1 : 0; }
    /** {found, total} of the Chronicle's shards or relics for this player. */
    @SuppressWarnings("unchecked")
    private int[] chronCount(Player p, boolean shards) {
        int[] r = {0, 0};
        org.bukkit.plugin.Plugin ch = Bukkit.getPluginManager().getPlugin("Chronicle"); if (ch == null) return r;
        try {
            java.lang.reflect.Method list = ch.getClass().getDeclaredMethod("cfgList", String.class); list.setAccessible(true);
            java.lang.reflect.Method has = ch.getClass().getDeclaredMethod(shards ? "shardDone" : "relicFound", UUID.class, Map.class); has.setAccessible(true);
            for (Map<String, Object> m : (List<Map<String, Object>>) list.invoke(ch, shards ? "shards" : "relics")) { r[1]++; if ((Boolean) has.invoke(ch, p.getUniqueId(), m)) r[0]++; }
        } catch (Throwable ex) { /* Chronicle changed or missing: no rank colour */ }
        return r;
    }
    private String titleName(String id) {
        String n = getConfig().getString("titles." + id + ".name"); if (n != null) return n;
        String rn = recName.get(id); if (rn != null) return rn;
        for (Map<?, ?> m : getConfig().getMapList("record-titles")) if (id.equals(str(m.get("id")))) return str(m.get("name"));
        return null;
    }
    private boolean holdsTitle(Player p, String id) { return pd(p).flags.contains("t_" + id) || p.getUniqueId().equals(recHolder.get(id)); }
    private String worn(Player p) { for (String fl : pd(p).flags) if (fl.startsWith("wear_")) return fl.substring(5); return null; }
    private void honours() {
        if (!getConfig().getBoolean("honours", true)) return;
        // record titles: whoever holds the best value in another plugin's file, for as long as they hold it
        recHolder.clear(); recName.clear();
        for (Map<?, ?> m : getConfig().getMapList("record-titles")) {
            String id = str(m.get("id")), name = str(m.get("name")), file = str(m.get("file")), path = str(m.get("path")), field = str(m.get("field")); if (id == null || file == null || path == null || name == null) continue;
            boolean low = !Boolean.FALSE.equals(m.get("lowest"));
            String each = str(m.get("each"));   // "Plugin/file.yml:section" = one title per key of that section; {key} and {title} are filled in
            if (each == null) { recScan(id, name, file, path, field, low); continue; }
            int c = each.indexOf(':'); if (c < 0) continue; YamlConfiguration ey = ext(each.substring(0, c)); ConfigurationSection es = ey == null ? null : ey.getConfigurationSection(each.substring(c + 1)); if (es == null) continue;
            for (String k : es.getKeys(false)) { String tt = es.getString(k + ".title", k); recScan(id.replace("{key}", k), name.replace("{title}", tt).replace("{key}", k), file, path.replace("{key}", k), field, low); }
        }
        ConfigurationSection ts = getConfig().getConfigurationSection("titles");
        for (Player p : Bukkit.getOnlinePlayers()) {
            PD d = pd(p);
            if (ts != null) for (String id : ts.getKeys(false)) {
                if (d.flags.contains("t_" + id) || !test(p, ts.getString(id + ".if"))) continue;
                d.flags.add("t_" + id); d.dirty = true;
                p.sendMessage(Component.text("New title: ", NamedTextColor.GOLD).append(Component.text(ts.getString(id + ".name", id), NamedTextColor.YELLOW)).append(Component.text("  /titles to wear it.", NamedTextColor.GRAY)));
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.2f);
            }
            // gifts that come with a title (banners, hats): each once, also for titles earned before the gift existed
            if (ts != null) for (String id : ts.getKeys(false)) { String bn = d.flags.contains("t_" + id) ? ts.getString(id + ".banner") : null; if (bn == null) continue;
                for (String b1 : bn.split(",")) { String g = b1.trim(); if (d.flags.add("gift_" + g)) { d.dirty = true; run(p, List.of("give:" + g), 0); } } }
            String w = worn(p); if (w != null && !holdsTitle(p, w)) { d.flags.remove("wear_" + w); d.dirty = true; w = null; }
            String tn = w == null ? null : titleName(w);
            Component nm = Component.text(p.getName(), getConfig().getBoolean("rank-colours", true) ? RANK_COL[rankOf(p)] : NamedTextColor.WHITE);
            Component full = tn == null ? nm : Component.text("[" + tn + "] ", NamedTextColor.DARK_AQUA).append(nm);
            p.displayName(full); p.playerListName(full);
        }
    }
    private String trailOf(Player p) { for (String fl : pd(p).flags) if (fl.startsWith("trail_")) return fl.substring(6); return null; }
    /** talk-mark: a few sparkles over any story character who has something new to say to this player (seen by that player only) */
    private void talkMarks() {
        String pn = getConfig().getString("talk-mark", "HAPPY_VILLAGER"); if (pn == null || pn.isEmpty()) return;
        Particle part; try { part = Particle.valueOf(pn.toUpperCase(Locale.ROOT)); } catch (Exception ex) { return; }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.getWorld().getName().equals(worldName)) continue; Location pl = p.getLocation();
            for (Live lv : live.values()) {
                Chr c = lv.c; if (lv.m == null || !lv.m.isValid()) continue;
                double dx = c.x - pl.getX(), dz = c.z - pl.getZ(); if (dx * dx + dz * dz > 32 * 32) continue;
                if (c.show != null && !c.show.isEmpty() && !test(p, c.show)) continue;
                List<Rule> rules = talk.get(c.talkAs); if (rules == null) continue;
                Rule hit = null; for (Rule r : rules) if (test(p, r.cond)) { hit = r; break; }
                if (hit == null || hit.pages.isEmpty()) continue;
                p.spawnParticle(part, c.x, c.y + 2.05 * Math.max(0.5, c.scale) + 0.25, c.z, 2, 0.18, 0.08, 0.18, 0);
            }
        }
    }
    private void trails() {
        ConfigurationSection ts = getConfig().getConfigurationSection("trails"); if (ts == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            String t = trailOf(p); if (t == null || p.isSneaking() || p.getGameMode() == org.bukkit.GameMode.SPECTATOR || p.hasPotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY)) continue;
            Location l = p.getLocation(); Location last = trailAt.put(p.getUniqueId(), l); if (last == null || last.getWorld() != l.getWorld() || last.distanceSquared(l) < 0.04) continue;
            if (!test(p, ts.getString(t + ".if"))) continue;
            try { p.getWorld().spawnParticle(org.bukkit.Particle.valueOf(ts.getString(t + ".particle", "CLOUD").toUpperCase(Locale.ROOT)), l.clone().add(0, 0.15, 0), ts.getInt(t + ".count", 3), 0.15, 0.02, 0.15, 0.01); } catch (Throwable ignored) { }
        }
    }
    private final Map<UUID, Location> trailAt = new HashMap<>();
    private void titlesCmd(Player p, String[] a) {
        PD d = pd(p);
        if (a.length >= 1 && a[0].equalsIgnoreCase("off")) { String w = worn(p); if (w != null) { d.flags.remove("wear_" + w); d.dirty = true; } p.sendMessage(Component.text("You wear no title.", NamedTextColor.GRAY)); honours(); return; }
        if (a.length >= 2 && a[0].equalsIgnoreCase("trail")) {
            String cur = trailOf(p); if (cur != null) { d.flags.remove("trail_" + cur); d.dirty = true; }
            if (a[1].equalsIgnoreCase("off")) { p.sendMessage(Component.text("Trail off.", NamedTextColor.GRAY)); return; }
            if (!getConfig().isConfigurationSection("trails." + a[1]) || !test(p, getConfig().getString("trails." + a[1] + ".if"))) { p.sendMessage(Component.text("You have not earned that trail.", NamedTextColor.RED)); return; }
            d.flags.add("trail_" + a[1]); d.dirty = true; p.sendMessage(Component.text("Trail on: ", NamedTextColor.GRAY).append(Component.text(getConfig().getString("trails." + a[1] + ".name", a[1]), NamedTextColor.YELLOW))); return;
        }
        if (a.length >= 2 && a[0].equalsIgnoreCase("wear")) {
            String id = a[1]; if (!holdsTitle(p, id) || titleName(id) == null) { p.sendMessage(Component.text("You have not earned that title.", NamedTextColor.RED)); return; }
            String w = worn(p); if (w != null) d.flags.remove("wear_" + w); d.flags.add("wear_" + id); d.dirty = true;
            p.sendMessage(Component.text("You now wear: ", NamedTextColor.GRAY).append(Component.text(titleName(id), NamedTextColor.YELLOW))); honours(); return;
        }
        int[] sh = chronCount(p, true);
        p.sendMessage(Component.text("Rank: ", NamedTextColor.GOLD).append(Component.text(RANK_NAME[rankOf(p)], RANK_COL[rankOf(p)])).append(Component.text("  (" + sh[0] + " of 13 shards)", NamedTextColor.GRAY)));
        List<String> ids = new ArrayList<>(); ConfigurationSection ts = getConfig().getConfigurationSection("titles");
        if (ts != null) for (String id : ts.getKeys(false)) if (d.flags.contains("t_" + id)) ids.add(id);
        for (Map.Entry<String, UUID> e : recHolder.entrySet()) if (e.getValue().equals(p.getUniqueId())) ids.add(e.getKey());
        if (ids.isEmpty()) { p.sendMessage(Component.text("No titles yet. Finish a chapter to earn your first.", NamedTextColor.GRAY)); return; }
        String w = worn(p);
        p.sendMessage(Component.text("Your titles (click one to wear it):", NamedTextColor.GOLD));
        Component line = Component.empty();
        for (String id : ids) line = line.append(Component.text("[" + titleName(id) + "]", id.equals(w) ? NamedTextColor.YELLOW : NamedTextColor.DARK_AQUA).clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/titles wear " + id))).append(Component.text(" "));
        p.sendMessage(line);
        if (w != null) p.sendMessage(Component.text("[wear none]", NamedTextColor.GRAY).clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/titles off")));
        ConfigurationSection trs = getConfig().getConfigurationSection("trails");
        if (trs != null) { Component tl = Component.empty(); int n = 0; String ct = trailOf(p);
            for (String id : trs.getKeys(false)) if (test(p, trs.getString(id + ".if"))) { n++; tl = tl.append(Component.text("[" + trs.getString(id + ".name", id) + "]", id.equals(ct) ? NamedTextColor.YELLOW : NamedTextColor.AQUA).clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/titles trail " + id))).append(Component.text(" ")); }
            if (n > 0) { p.sendMessage(Component.text("Your trails:", NamedTextColor.GOLD)); p.sendMessage(tl.append(Component.text("[off]", NamedTextColor.GRAY).clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/titles trail off")))); } }
    }
    /** Reads other plugins' record files and turns values in them into story flags. */
    private void watch() {
        for (Map<?, ?> m : getConfig().getMapList("watch")) {
            String file = str(m.get("file")), path = str(m.get("path")), flag = str(m.get("flag")); if (file == null || path == null || flag == null) continue;
            double min = m.get("min") == null ? Double.NaN : num(m.get("min"));
            boolean count = Boolean.TRUE.equals(m.get("count"));
            double max = m.get("max") == null ? Double.NaN : num(m.get("max"));
            for (Player p : Bukkit.getOnlinePlayers()) {
                PD d = pd(p); if (d.flags.contains(flag) || !test(p, str(m.get("if")))) continue;
                YamlConfiguration y = ext(file.replace("{uuid}", p.getUniqueId().toString())); if (y == null) continue;
                Object o = y.get(path.replace("{uuid}", p.getUniqueId().toString())); if (o == null) continue;
                if (count) { int c = 0; if (o instanceof ConfigurationSection cs) for (String k : cs.getKeys(false)) { Object v = cs.get(k); if (v instanceof ConfigurationSection || Boolean.TRUE.equals(v) || (v instanceof Number vn && vn.doubleValue() > 0)) c++; } o = c; }
                boolean ok = !Double.isNaN(max) ? (o instanceof Number nx && nx.doubleValue() > 0 && nx.doubleValue() <= max) : Double.isNaN(min) ? (o instanceof Boolean b ? b : !"false".equals(String.valueOf(o))) : (o instanceof Number nn && nn.doubleValue() >= min);
                if (!ok) continue;
                d.flags.add(flag); d.dirty = true; run(p, strs(m.get("do")), 0); refresh(p);
            }
        }
    }
    // ---------- no floating names. Every plugin-made figure or creature (not persistent, so never a player's named pet) joins a team
    // whose name tags are never drawn. A story character's name shows quietly above the hotbar while you look at it from close by.
    private org.bukkit.scoreboard.Team noNames;
    private void hideNames() {
        if (!getConfig().getBoolean("hide-names", true)) return;
        org.bukkit.scoreboard.Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
        if (noNames == null || sb.getTeam("story_nonames") != noNames) {
            noNames = sb.getTeam("story_nonames"); if (noNames == null) noNames = sb.registerNewTeam("story_nonames");
            noNames.setOption(org.bukkit.scoreboard.Team.Option.NAME_TAG_VISIBILITY, org.bukkit.scoreboard.Team.OptionStatus.NEVER);
        }
        for (World w : Bukkit.getWorlds()) for (LivingEntity e : w.getLivingEntities()) {
            if (e instanceof Player || e.isPersistent() || e.customName() == null) continue;
            if (sb.getEntityTeam(e) == null) noNames.addEntity(e);
        }
    }
    private void lookNames() {
        double r = getConfig().getDouble("look-name-range", 5);
        if (r <= 0) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Entity t = p.getTargetEntity((int) r); if (t == null || !p.canSee(t)) continue;
            String id = t.getPersistentDataContainer().get(KEY, PersistentDataType.STRING); Live l = id == null ? null : live.get(id);
            if (l != null && l.c != null) p.sendActionBar(Component.text(l.c.name, NamedTextColor.GOLD));
        }
    }
    private void tick() {
        tickN++;
        holdEffects();
        if (tickN % 4 == 0) { try { hideNames(); } catch (Throwable ex) { if (tickN % 1200 == 0) getLogger().warning("names: " + ex); } }
        lookNames();
        if (tickN % 20 == 7) { try { String rf = getConfig().getString("first-relic-flag", ""); if (!rf.isEmpty()) for (Player p : Bukkit.getOnlinePlayers()) if (!pd(p).flags.contains(rf) && chronCount(p, false)[0] > 0) setFlag(p, rf); } catch (Throwable ex) { if (tickN % 1200 == 7) getLogger().warning("relic: " + ex); } }
        try { rumourCompass(); } catch (Throwable ex) { if (tickN % 1200 == 0) getLogger().warning("compass: " + ex); }
        try { ferries(); } catch (Throwable ex) { if (tickN % 1200 == 0) getLogger().warning("ferry: " + ex); }
        if (tickN % 4 == 0) { try { stall(); } catch (Throwable ex) { if (tickN % 1200 == 0) getLogger().warning("stall: " + ex); } }
        if (tickN % 10 == 0) { try { moorings(); } catch (Throwable ex) { if (tickN % 1200 == 0) getLogger().warning("moor: " + ex); } }
        if (tickN % 2 == 0) { try { goalHints(); } catch (Throwable ex) { if (tickN % 1200 == 0) getLogger().warning("hints: " + ex); } }
        if (tickN % 6 == 0) { try { watch(); } catch (Exception ex) { getLogger().warning("watch: " + ex); } }
        try { trails(); } catch (Exception ex) { /* a bad particle name must not stop the story */ }
        if (tickN % 2 == 0) try { talkMarks(); } catch (Throwable ex) { /* never stop the story for a sparkle */ }
        if (tickN % 10 == 3) { try { honours(); } catch (Exception ex) { getLogger().warning("honours: " + ex); } }
        long now = System.currentTimeMillis();
        for (Live l : live.values()) {
            if (l.m == null || !l.m.isValid()) continue;
            Location at = l.m.getLocation(); Player near = null; double best = 36;
            for (Player p : at.getWorld().getPlayers()) {
                double ds = p.getLocation().distanceSquared(at);
                if (l.c.show != null && ds < 96 * 96) {
                    boolean want = test(p, l.c.show), can = p.canSee(l.m);
                    if (want && !can) p.showEntity(this, l.m);
                    else if (!want && can && ds > 16 * 16) p.hideEntity(this, l.m);   // never vanish in front of someone
                    if (!want && !can) continue;
                }
                if (ds < best) { best = ds; near = p; }
            }
            if (near != null) {
                Location e = near.getEyeLocation(); double dx = e.getX() - at.getX(), dz = e.getZ() - at.getZ(), dy = e.getY() - (at.getY() + 1.62 * l.c.scale);
                float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
                if ("sit".equals(l.c.pose)) { float dyaw = wrap(yaw - l.c.yaw); yaw = l.c.yaw + Math.max(-60, Math.min(60, dyaw)); }
                l.m.setRotation(yaw, Math.max(-30, Math.min(30, pitch)));
                if (!"sit".equals(l.c.pose)) l.m.setBodyYaw(yaw);
            }
        }
        if (tickN % 2 == 0) { ponyTick(); for (Player p : Bukkit.getOnlinePlayers()) regions(p, p.getLocation(), false); }
        if (tickN % 4 == 0) for (Player p : Bukkit.getOnlinePlayers()) {
            PD d = pds.get(p.getUniqueId()); if (d == null) continue;
            if (d.bar != null && d.hideBarAt > 0 && now > d.hideBarAt) { p.hideBossBar(d.bar); d.hideBarAt = 0; }
            payOwed(p, d);
        }
    }
    private static float wrap(float a) { while (a > 180) a -= 360; while (a < -180) a += 360; return a; }

    @EventHandler public void onChunkLoad(ChunkLoadEvent e) {
        if (!e.getWorld().getName().equals(worldName)) return;
        int cx = e.getChunk().getX(), cz = e.getChunk().getZ();
        for (Chr c : chars.values()) if ((((int) Math.floor(c.x)) >> 4) == cx && (((int) Math.floor(c.z)) >> 4) == cz) { Chr cc = c; Bukkit.getScheduler().runTask(this, () -> spawn(cc)); }
    }
    @EventHandler public void onChunkUnload(ChunkUnloadEvent e) {
        if (!e.getWorld().getName().equals(worldName)) return;
        int cx = e.getChunk().getX(), cz = e.getChunk().getZ();
        for (Chr c : chars.values()) if ((((int) Math.floor(c.x)) >> 4) == cx && (((int) Math.floor(c.z)) >> 4) == cz) despawn(c.id);
    }
    @EventHandler(priority = EventPriority.LOWEST) public void onDamage(EntityDamageEvent e) { if (chrOf(e.getEntity()) != null || ponyOwner(e.getEntity()) != null) e.setCancelled(true); }
    @EventHandler public void onDismount(EntityDismountEvent e) { if (chrOf(e.getEntity()) != null) e.setCancelled(true); }

    // ---------- talking ----------
    @EventHandler(priority = EventPriority.HIGH) public void onClickEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer(); Entity en = e.getRightClicked();
        Chr c = chrOf(en);
        UUID po = ponyOwner(en); if (po != null) { if (!po.equals(p.getUniqueId()) || p.isSneaking()) e.setCancelled(true); return; }
        if (c == null) { if (en instanceof Mannequin) stall(p, en); return; }
        e.setCancelled(true);
        PD d = pd(p); long now = System.currentTimeMillis();
        Long lc = d.lastClick.get(c.talkAs); if (lc != null && now - lc < 900) return; d.lastClick.put(c.talkAs, now);
        List<Rule> rules = talk.get(c.talkAs); if (rules == null) return;
        final long LT = Math.max(10, getConfig().getLong("line-ticks", 60));
        int[] st = d.talking.get(c.talkAs);
        if (st == null || st[0] >= rules.size()) {
            st = null;
            for (int i = 0; i < rules.size(); i++) if (test(p, rules.get(i).cond)) { st = new int[]{i, 0}; break; }
            if (st == null) return;
        }
        Rule r = rules.get(st[0]);
        if (!r.any.isEmpty()) { int ai; if (r.turn) { String tk = "turn_" + c.talkAs + "_" + st[0]; ai = d.n.getOrDefault(tk, 0) % r.any.size(); d.n.put(tk, ai + 1); d.dirty = true; } else ai = rnd.nextInt(r.any.size()); speak(p, c, r.any.get(ai)); d.talking.remove(c.talkAs); if (!r.acts.isEmpty()) run(p, r.acts, 0); aside(p, c, LT); return; }
        if (st[1] < r.pages.size()) {
            List<String> page = r.pages.get(st[1]); long delay = 0;
            for (String line : page) { if (delay == 0) speak(p, c, line); else { String ln = line; Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) speak(p, c, ln); }, delay); } delay += LT; }
            if (page.size() > 1) d.lastClick.put(c.talkAs, now + (page.size() - 1) * LT * 50L); // no new click until the last line of this page has been said
        }
        st[1]++;
        if (st[1] >= r.pages.size()) { d.talking.remove(c.talkAs); if (!r.acts.isEmpty()) { List<String> acts = r.acts; long wait = Math.max(0, (r.pages.isEmpty() ? 0 : r.pages.get(r.pages.size() - 1).size() - 1) * LT); if (wait == 0) run(p, acts, 0); else Bukkit.getScheduler().runTaskLater(this, () -> run(p, acts, 0), wait); }
            aside(p, c, Math.max(1, r.pages.isEmpty() ? 1 : r.pages.get(r.pages.size() - 1).size()) * LT); }
        else d.talking.put(c.talkAs, st);
    }
    /** asides: one extra line per character, said once, after whatever they had to say (config asides.<id>: {line, if}) */
    private void aside(Player p, Chr c, long delay) {
        ConfigurationSection as = getConfig().getConfigurationSection("asides." + c.talkAs); if (as == null) return;
        String line = as.getString("line"); if (line == null || line.isEmpty()) return;
        PD d0 = pd(p); if (d0.flags.contains("aside_" + c.talkAs)) return;
        d0.lastClick.put(c.talkAs, System.currentTimeMillis() + delay * 50L);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return; PD d = pd(p);
            if (d.flags.contains("aside_" + c.talkAs) || d.talking.containsKey(c.talkAs) || !test(p, as.getString("if"))) return;
            d.flags.add("aside_" + c.talkAs); d.dirty = true; speak(p, c, line);
        }, delay + 2);
    }

    private void stall(Player p, Entity keeper) {
        Location l = keeper.getLocation(); if (!l.getWorld().getName().equals(worldName)) return;
        for (Trig t : trigs) {
            if (!"stall".equals(t.type) || t.box == null || !in2(t.box, l.getBlockX(), l.getBlockZ())) continue;
            boolean story = test(p, t.cond);
            boolean held = p.getInventory().getItemInMainHand().getType() == Material.DIAMOND && itemId(p.getInventory().getItemInMainHand()) == null;
            if (!story && !held) continue;
            if (countMat(p, Material.DIAMOND) < t.price) continue;
            takeMat(p, Material.DIAMOND, t.price);
            if (t.sells != null) {
                String[] x = t.sells.split("\\*"); Material m = mat(x[0]);
                if (m != null) { ItemStack s = new ItemStack(m, x.length > 1 ? Integer.parseInt(x[1]) : 1); if (t.sellsName != null) { ItemMeta im = s.getItemMeta(); im.displayName(Component.text(t.sellsName, NamedTextColor.WHITE).decoration(TextDecoration.ITALIC, false)); s.setItemMeta(im); } giveStack(p, s); }
            }
            try { p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 1f, 1f); } catch (Throwable ignored) { }
            if (story) run(p, t.acts, 0);
            return;
        }
    }
    private static boolean in2(int[] b, int x, int z) { return x >= Math.min(b[0], b[2]) && x <= Math.max(b[0], b[2]) && z >= Math.min(b[1], b[3]) && z <= Math.max(b[1], b[3]); }
    private static boolean in3(int[] b, int x, int y, int z) { return x >= Math.min(b[0], b[3]) && x <= Math.max(b[0], b[3]) && y >= Math.min(b[1], b[4]) && y <= Math.max(b[1], b[4]) && z >= Math.min(b[2], b[5]) && z <= Math.max(b[2], b[5]); }

    // ---------- blocks: containers and click triggers ----------
    @EventHandler(priority = EventPriority.HIGH) public void onClickBlock(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Block b = e.getClickedBlock(); if (!b.getWorld().getName().equals(worldName)) return;
        Player p = e.getPlayer(); int x = b.getX(), y = b.getY(), z = b.getZ();
        for (Trig t : trigs) if ("click".equals(t.type) && t.box != null && t.box.length >= 6 && in3(t.box, x, y, z) && test(p, t.cond)) { run(p, t.acts, 0); break; }
        if (p.isSneaking() && !p.getInventory().getItemInMainHand().getType().isAir()) return;
        for (Cont c : conts) {
            if (c.x != x || c.y != y || c.z != z) continue;
            List<CItem> avail = new ArrayList<>(); for (CItem ci : c.items) if (test(p, ci.cond)) avail.add(ci);
            if (avail.isEmpty()) {
                if (c.lockedIf != null && test(p, c.lockedIf)) { e.setCancelled(true); try { p.playSound(b.getLocation(), Sound.BLOCK_CHEST_LOCKED, 1f, 1f); } catch (Throwable ignored) { } }
                return;
            }
            e.setCancelled(true);
            Holder h = new Holder(c);
            h.inv = Bukkit.createInventory(h, 27, Component.text(b.getType() == Material.BARREL ? "Barrel" : "Chest"));
            int slot = 12;
            for (CItem ci : avail) { ItemStack s = makeItem(ci.item); if (s == null) continue; h.inv.setItem(slot, s); h.slots.put(slot, ci); slot += 2; }
            p.openInventory(h.inv);
            try { p.playSound(b.getLocation(), b.getType() == Material.BARREL ? Sound.BLOCK_BARREL_OPEN : Sound.BLOCK_CHEST_OPEN, 0.6f, 1f); } catch (Throwable ignored) { }
            return;
        }
    }
    // ---------- the bag and locked story items ----------
    private int bagSlot(String id) { return id == null ? -1 : getConfig().getInt("items." + id + ".bag-slot", -1); }
    private boolean locked(ItemStack s) { String id = itemId(s); return id != null && !getConfig().getBoolean("items." + id + ".loose", false); }
    private ItemStack pane(Material m, String name, String lore) {
        ItemStack it = new ItemStack(m); ItemMeta im = it.getItemMeta();
        im.displayName(Component.text(name, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        im.lore(List.of(Component.text(lore, NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, true))); it.setItemMeta(im); return it;
    }
    private static final String[] TABS = { "Keepsakes", "Relics", "Crown shards", "Banners", "Hats" };
    private static final Material[] TAB_ICON = { Material.LEATHER, Material.AMETHYST_SHARD, Material.PRISMARINE_SHARD, Material.WHITE_BANNER, Material.LEATHER_HELMET };
    private static final String[] STOW = { null, null, null, "banners", "hats" };
    /** Items with `stow: banners|hats` live on their own bag page instead of the pack. */
    private String stowOf(String id) { return id == null ? null : getConfig().getString("items." + id + ".stow"); }
    private List<String> stowIds(String tab) {
        List<String> out = new ArrayList<>(); ConfigurationSection items = getConfig().getConfigurationSection("items");
        if (items != null && tab != null) for (String id : items.getKeys(false)) if (tab.equals(items.getString(id + ".stow"))) out.add(id);
        return out;
    }
    private void renderStow(Player p, Inventory inv, String tab) {
        PD d = pd(p); int slot = 0;
        for (String id : stowIds(tab)) {
            if (slot >= 21) break;
            ItemStack st = d.bag.get(id);
            if (st != null) inv.setItem(slot++, st.clone());
            else if (d.flags.contains("own_" + id) || d.flags.contains("gift_" + id) || countItem(p, id) > 0) inv.setItem(slot++, pane(Material.LIGHT_GRAY_STAINED_GLASS_PANE, getConfig().getString("items." + id + ".name", id), "Out of the bag. Click it in your pack to put it back."));
        }
        if (slot == 0) inv.setItem(10, pane(Material.GRAY_STAINED_GLASS_PANE, "Nothing here yet", "Earned with titles."));
    }
    /** Relics and shards are kept by the Chronicle plugin; the bag only shows them. */
    @SuppressWarnings("unchecked")
    private void renderChronicle(Player p, Inventory inv, boolean shards) {
        org.bukkit.plugin.Plugin ch = Bukkit.getPluginManager().getPlugin("Chronicle"); if (ch == null) return;
        try {
            java.lang.reflect.Method list = ch.getClass().getDeclaredMethod("cfgList", String.class); list.setAccessible(true);
            java.lang.reflect.Method has = ch.getClass().getDeclaredMethod(shards ? "shardDone" : "relicFound", UUID.class, Map.class); has.setAccessible(true);
            int slot = 0;
            for (Map<String, Object> m : (List<Map<String, Object>>) list.invoke(ch, shards ? "shards" : "relics")) {
                if (slot >= 18) break;
                String name = String.valueOf(m.getOrDefault("name", "?"));
                if ((Boolean) has.invoke(ch, p.getUniqueId(), m)) {
                    Material mt = shards ? Material.PRISMARINE_SHARD : mat(String.valueOf(m.getOrDefault("item", "AMETHYST_SHARD"))); if (mt == null) mt = Material.AMETHYST_SHARD;
                    ItemStack it = new ItemStack(mt); ItemMeta im = it.getItemMeta();
                    im.displayName(Component.text(shards ? "Shard of " + name : name, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
                    try { im.setEnchantmentGlintOverride(true); } catch (Throwable ignored) { }
                    im.addItemFlags(org.bukkit.inventory.ItemFlag.values()); it.setItemMeta(im); inv.setItem(slot, it);
                } else inv.setItem(slot, pane(Material.GRAY_STAINED_GLASS_PANE, shards ? name : "?", String.valueOf(m.getOrDefault(shards ? "hint" : "clue", "Not yet found."))));
                slot++;
            }
        } catch (Throwable ex) { getLogger().warning("Bag could not read the Chronicle: " + ex); }
    }
    private void renderBag(Player p, Inventory inv) {
        PD d = pd(p); inv.clear();
        int page = inv.getHolder() instanceof BagHolder bh ? bh.page : 0;
        for (int i = 0; i < TABS.length; i++) {
            ItemStack tab = new ItemStack(TAB_ICON[i]); ItemMeta tm = tab.getItemMeta();
            tm.displayName(Component.text(TABS[i], i == page ? NamedTextColor.GOLD : NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            if (i == page) { try { tm.setEnchantmentGlintOverride(true); } catch (Throwable ignored) { } }
            tab.setItemMeta(tm); inv.setItem(21 + i, tab);
        }
        // buttons: things the bag hands out through another plugin (config bag-buttons: slot, material, name, lore, cmd)
        for (Map<?, ?> b : getConfig().getMapList("bag-buttons")) {
            if ((b.get("page") == null ? 0 : num(b.get("page"))) != page) continue;
            int bs = b.get("slot") == null ? -1 : num(b.get("slot")); Material bm = mat(str(b.get("material"))); if (bs < 0 || bs >= inv.getSize() || bm == null) continue;
            ItemStack it = new ItemStack(bm); ItemMeta im = it.getItemMeta();
            im.displayName(Component.text(String.valueOf(b.get("name")), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>(); for (String ln : strs(b.get("lore"))) lore.add(Component.text(ln, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            im.lore(lore); it.setItemMeta(im); inv.setItem(bs, it);
        }
        if (page >= 3) { renderStow(p, inv, STOW[page]); return; }
        if (page > 0) { renderChronicle(p, inv, page == 2); return; }
        ConfigurationSection items = getConfig().getConfigurationSection("items"); if (items == null) return;
        for (String id : items.getKeys(false)) {
            int slot = bagSlot(id); if (slot < 0 || slot >= inv.getSize()) continue;
            ItemStack st = d.bag.get(id);
            if (st != null) inv.setItem(slot, st.clone());
            else if (d.flags.contains("own_" + id) || countItem(p, id) > 0) inv.setItem(slot, pane(Material.LIGHT_GRAY_STAINED_GLASS_PANE, items.getString(id + ".name", id), "Out of the bag. Click to call it back."));
            else inv.setItem(slot, pane(Material.GRAY_STAINED_GLASS_PANE, items.getString(id + ".keeper", "?"), "Not yet earned."));
        }
    }
    private void openBag(Player p) {
        BagHolder h = new BagHolder(); h.inv = Bukkit.createInventory(h, 27, Component.text(getConfig().getString("items.bag.name", "Post Bag")));
        renderBag(p, h.inv); p.openInventory(h.inv); p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_DROP_CONTENTS, 0.8f, 1f);
    }
    private String idAtBagSlot(int slot) {
        ConfigurationSection items = getConfig().getConfigurationSection("items"); if (items == null) return null;
        for (String id : items.getKeys(false)) if (bagSlot(id) == slot) return id; return null;
    }
    private void bagClick(InventoryClickEvent e, Player p, BagHolder h) {
        e.setCancelled(true); PD d = pd(p);
        if (e.getClickedInventory() == null) return;
        if (e.getClickedInventory() == h.inv && e.getSlot() >= 21 && e.getSlot() < 21 + TABS.length) { h.page = e.getSlot() - 21; p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1f); renderBag(p, h.inv); return; }
        if (e.getClickedInventory() == h.inv && h.page >= 3) {
            ItemStack cur = e.getCurrentItem(); String id = itemId(cur); if (id == null || !d.bag.containsKey(id) || p.getInventory().firstEmpty() < 0) return;
            p.getInventory().addItem(d.bag.remove(id)); d.dirty = true; save(p.getUniqueId(), d);
            p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_REMOVE_ONE, 0.8f, 1f); renderBag(p, h.inv); return;
        }
        if (e.getClickedInventory() == h.inv) {
            for (Map<?, ?> b : getConfig().getMapList("bag-buttons")) if (b.get("slot") != null && num(b.get("slot")) == e.getSlot() && b.get("cmd") != null && (b.get("page") == null ? 0 : num(b.get("page"))) == h.page) {
                String c = String.valueOf(b.get("cmd")).replace("{player}", p.getName()).replace("{uuid}", p.getUniqueId().toString());
                p.closeInventory(); Bukkit.getScheduler().runTask(this, () -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c)); return;
            }
            if (h.page != 0) return;
            String id = idAtBagSlot(e.getSlot()); if (id == null) return;
            ItemStack st = d.bag.get(id);
            if (st != null) { if (p.getInventory().firstEmpty() < 0) return; d.bag.remove(id); p.getInventory().addItem(st); }
            else {
                boolean found = false;
                for (Inventory src : new Inventory[] { p.getInventory(), p.getEnderChest() }) { ItemStack[] c = src.getContents(); for (int i = 0; i < c.length && !found; i++) if (id.equals(itemId(c[i]))) { d.bag.put(id, c[i].clone()); src.setItem(i, null); found = true; } if (found) break; }
                if (!found) return;
            }
        } else {
            ItemStack cur = e.getCurrentItem(); String id = itemId(cur); String tab = stowOf(id); if (id == null || (bagSlot(id) < 0 && tab == null) || d.bag.containsKey(id)) return;
            if (tab == null && h.page != 0) return;
            ItemStack one = cur.clone(); one.setAmount(1); d.bag.put(id, one);
            if (cur.getAmount() > 1) cur.setAmount(cur.getAmount() - 1); else e.getClickedInventory().setItem(e.getSlot(), null);
            if (tab != null) for (int i = 0; i < STOW.length; i++) if (tab.equals(STOW[i])) h.page = i;
        }
        d.flags.addAll(d.bag.keySet().stream().map(k -> "own_" + k).toList()); d.dirty = true; save(p.getUniqueId(), d);
        p.playSound(p.getLocation(), Sound.ITEM_BUNDLE_INSERT, 0.8f, 1f); renderBag(p, h.inv);
    }
    private static final Set<InventoryType> OWN = EnumSet.of(InventoryType.CRAFTING, InventoryType.PLAYER, InventoryType.CREATIVE, InventoryType.ENDER_CHEST, InventoryType.ANVIL);
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true) public void onLockClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        InventoryHolder top = e.getView().getTopInventory().getHolder(); if (top instanceof Holder || top instanceof BagHolder) return;
        if (OWN.contains(e.getView().getTopInventory().getType())) return;
        boolean bad = locked(e.getCurrentItem()) || locked(e.getCursor());
        if (e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() >= 0) bad |= locked(p.getInventory().getItem(e.getHotbarButton()));
        if (e.getClick() == ClickType.SWAP_OFFHAND) bad |= locked(p.getInventory().getItemInOffHand());
        if (bad) e.setCancelled(true);
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true) public void onLockDrag(InventoryDragEvent e) {
        InventoryHolder top = e.getView().getTopInventory().getHolder(); if (top instanceof Holder || top instanceof BagHolder) return;
        if (!OWN.contains(e.getView().getTopInventory().getType()) && locked(e.getOldCursor())) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onLockDrop(PlayerDropItemEvent e) { if (locked(e.getItemDrop().getItemStack())) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onLockFrame(PlayerInteractEntityEvent e) {
        ItemStack inHand = e.getPlayer().getInventory().getItem(e.getHand());
        // a keepsake saddle must never end up on somebody's pig: with it in hand, only your own horse can be clicked
        if (inHand != null && inHand.getType() == Material.SADDLE && locked(inHand) && !e.getPlayer().getUniqueId().equals(ponyOwner(e.getRightClicked()))) { e.setCancelled(true); return; }
        if (!(e.getRightClicked() instanceof ItemFrame) && !(e.getRightClicked() instanceof ArmorStand)) return;
        if (locked(inHand)) e.setCancelled(true);
    }
    @EventHandler(ignoreCancelled = true) public void onLockStand(PlayerArmorStandManipulateEvent e) { if (locked(e.getPlayerItem())) e.setCancelled(true); }
    @EventHandler(priority = EventPriority.HIGH) public void onLockDeath(org.bukkit.event.entity.PlayerDeathEvent e) {
        if (e.getKeepInventory()) return; Player p = e.getEntity(); PD d = pd(p);
        for (Iterator<ItemStack> it = e.getDrops().iterator(); it.hasNext();) {
            ItemStack s = it.next(); if (!locked(s)) continue; it.remove(); String id = itemId(s);
            if (bagSlot(id) >= 0 && !d.bag.containsKey(id)) { d.bag.put(id, s.clone()); d.dirty = true; } else e.getItemsToKeep().add(s);
        }
        if (d.dirty) save(p.getUniqueId(), d);
    }
    @EventHandler(ignoreCancelled = true) public void onLockWear(PlayerItemDamageEvent e) {
        ItemStack s = e.getItem(); if (!locked(s) || !(s.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable dm)) return;
        int max = s.getType().getMaxDurability(); if (max <= 1) return;
        int room = max - 1 - dm.getDamage(); if (e.getDamage() >= room) { if (room <= 0) e.setCancelled(true); else e.setDamage(room); }
    }
    // ---------- a horse of your own (the saddle keepsake calls her and sends her away) ----------
    private final Map<UUID, Horse> steeds = new HashMap<>();
    private void steed(Player p) {
        Horse old = steeds.get(p.getUniqueId());
        if (old != null && old.isValid()) {
            if (old.getWorld().equals(p.getWorld()) && old.getLocation().distanceSquared(p.getLocation()) <= 64) { steeds.remove(p.getUniqueId()); old.eject(); old.remove(); p.playSound(p.getLocation(), Sound.ENTITY_HORSE_BREATHE, 1f, 1f); }
            else { old.eject(); old.teleport(p.getLocation()); p.playSound(p.getLocation(), Sound.ENTITY_HORSE_AMBIENT, 1f, 1f); }
            return;
        }
        ConfigurationSection c = getConfig().getConfigurationSection("steed");
        double speed = c == null ? 0.28 : c.getDouble("speed", 0.28), jump = c == null ? 0.8 : c.getDouble("jump", 0.8);
        try {
            Horse h = p.getWorld().spawn(p.getLocation(), Horse.class, x -> {
                x.setPersistent(false); x.getPersistentDataContainer().set(PONY, PersistentDataType.STRING, p.getUniqueId().toString());
                x.setAdult(); x.setBreed(false); x.setTamed(true); x.setOwner(p); x.setInvulnerable(true); x.setRemoveWhenFarAway(false);
                x.setColor(Horse.Color.CHESTNUT); x.setStyle(Horse.Style.WHITE);
                AttributeInstance sp = x.getAttribute(Attribute.MOVEMENT_SPEED); if (sp != null) sp.setBaseValue(speed);
                AttributeInstance jp = x.getAttribute(Attribute.JUMP_STRENGTH); if (jp != null) jp.setBaseValue(jump);
                x.getInventory().setSaddle(new ItemStack(Material.SADDLE));
            });
            steeds.put(p.getUniqueId(), h); p.playSound(p.getLocation(), Sound.ENTITY_HORSE_AMBIENT, 1f, 1f);
        } catch (Throwable t) { getLogger().warning("Could not bring the horse for " + p.getName() + ": " + t); }
    }
    @EventHandler(priority = EventPriority.LOW) public void onBagUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        String used = itemId(e.getItem());
        if (used != null && !(e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null && e.getClickedBlock().getType().isInteractable() && !e.getPlayer().isSneaking())) {
            String use = getConfig().getString("items." + used + ".use");
            if ("steed".equals(use)) { e.setCancelled(true); steed(e.getPlayer()); return; }
            if ("enderchest".equals(use)) { e.setCancelled(true); e.getPlayer().openInventory(e.getPlayer().getEnderChest()); e.getPlayer().playSound(e.getPlayer().getLocation(), Sound.BLOCK_ENDER_CHEST_OPEN, 0.8f, 1f); return; }
        }
        if (!"bag".equals(itemId(e.getItem()))) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null && e.getClickedBlock().getType().isInteractable() && !e.getPlayer().isSneaking()) return;
        e.setCancelled(true); refreshModels(e.getPlayer()); openBag(e.getPlayer());
    }
    /** Story items handed out before their picture existed get it now (config items.<id>.model). */
    private void refreshModels(Player p) {
        try {
            ItemStack[] c = p.getInventory().getContents();
            for (int i = 0; i < c.length; i++) {
                String id = itemId(c[i]); if (id == null) continue; String model = getConfig().getString("items." + id + ".model"); if (model == null) continue;
                NamespacedKey k = NamespacedKey.fromString(model); ItemMeta im = c[i].getItemMeta(); if (k == null || im == null || (im.hasItemModel() && k.equals(im.getItemModel()))) continue;
                im.setItemModel(k); c[i].setItemMeta(im); p.getInventory().setItem(i, c[i]);
            }
        } catch (Throwable ex) { getLogger().warning("models: " + ex); }
    }
    private void holdEffects() {
        for (Player p : Bukkit.getOnlinePlayers()) for (ItemStack s : new ItemStack[] { p.getInventory().getItemInMainHand(), p.getInventory().getItemInOffHand() }) {
            String id = itemId(s); if (id == null) continue; String fx = getConfig().getString("items." + id + ".hold-effect"); if (fx == null) continue;
            org.bukkit.potion.PotionEffectType t = Registry.EFFECT.get(NamespacedKey.minecraft(fx.toLowerCase(Locale.ROOT)));
            if (t != null) p.addPotionEffect(new org.bukkit.potion.PotionEffect(t, 320, 0, true, false, false));
        }
    }

    @EventHandler public void onInvClick(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof BagHolder bh) { if (e.getWhoClicked() instanceof Player bp) bagClick(e, bp, bh); return; }
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != h.inv) return;
        CItem ci = h.slots.remove(e.getSlot()); if (ci == null) return;
        h.inv.setItem(e.getSlot(), null);
        if (!test(p, ci.cond)) return;
        if (!ci.vanish) { ItemStack s = makeItem(ci.item); if (s != null) giveStack(p, s); }
        try { p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.8f, 1f); } catch (Throwable ignored) { }
        if (h.slots.isEmpty()) Bukkit.getScheduler().runTask(this, () -> p.closeInventory());
        run(p, ci.acts, 0);
    }
    @EventHandler public void onInvDrag(InventoryDragEvent e) { InventoryHolder ih = e.getView().getTopInventory().getHolder(); if (ih instanceof Holder || ih instanceof BagHolder) e.setCancelled(true); }
    @EventHandler(ignoreCancelled = true) public void onPlace(BlockPlaceEvent e) { if (itemId(e.getItemInHand()) != null) e.setCancelled(true); }
    @EventHandler public void onPrepareCraft(PrepareItemCraftEvent e) { for (ItemStack s : e.getInventory().getMatrix()) if (itemId(s) != null) { e.getInventory().setResult(null); return; } }

    // ---------- other triggers ----------
    /** harvest: ripe crops inside a box are handed to the player and replanted, before the zone protection sees the click */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true) public void onHarvest(org.bukkit.event.block.BlockBreakEvent e) {
        Block b = e.getBlock(); Player p = e.getPlayer(); if (!b.getWorld().getName().equals(worldName)) return;
        for (Map<?, ?> m : getConfig().getMapList("harvest")) {
            if (!(m.get("box") instanceof List<?> bx) || bx.size() < 4 || b.getType() != mat(str(m.get("material")))) continue;
            double x1 = Math.min(num(bx.get(0)), num(bx.get(2))), x2 = Math.max(num(bx.get(0)), num(bx.get(2))), z1 = Math.min(num(bx.get(1)), num(bx.get(3))), z2 = Math.max(num(bx.get(1)), num(bx.get(3)));
            if (b.getX() < x1 || b.getX() > x2 || b.getZ() < z1 || b.getZ() > z2) continue;
            if (!test(p, str(m.get("if")))) { if (m.get("else") != null && test(p, str(m.get("else-if")))) { e.setCancelled(true); p.sendActionBar(Component.text(str(m.get("else")), NamedTextColor.YELLOW)); return; } continue; }
            if (!(b.getBlockData() instanceof org.bukkit.block.data.Ageable ag)) continue;
            e.setCancelled(true);
            if (ag.getAge() < ag.getMaximumAge()) return;
            ag.setAge(0); b.setBlockData(ag, false);
            Material give = m.get("give") != null ? mat(str(m.get("give"))) : b.getType();
            for (ItemStack left : p.getInventory().addItem(new ItemStack(give, 1)).values()) b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.5, 0.5), left);
            p.playSound(b.getLocation(), Sound.BLOCK_CROP_BREAK, 1f, 1f);
            long back = m.get("regrow-seconds") != null ? (long) num(m.get("regrow-seconds")) * 20L : 1200L; Material was = b.getType();
            Bukkit.getScheduler().runTaskLater(this, () -> { if (b.getType() == was && b.getBlockData() instanceof org.bukkit.block.data.Ageable g2) { g2.setAge(g2.getMaximumAge()); b.setBlockData(g2, false); } }, back);
            return;
        }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void onCraft(CraftItemEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Material m = e.getRecipe().getResult().getType();
        for (Trig t : trigs) if ("craft".equals(t.type) && t.counter != null && m == mat(t.material) && test(p, t.cond)) {
            int before = countMat(p, m) + (e.getCursor() != null && e.getCursor().getType() == m ? e.getCursor().getAmount() : 0); Trig tt = t;
            Bukkit.getScheduler().runTask(this, () -> {
                int after = countMat(p, m) + (p.getItemOnCursor().getType() == m ? p.getItemOnCursor().getAmount() : 0);
                if (after > before) { PD d = pd(p); d.n.merge(tt.counter, after - before, Integer::sum); d.dirty = true; run(p, tt.acts, 0); }
            });
        }
    }
    @EventHandler(priority = EventPriority.MONITOR) public void onBedEnter(PlayerBedEnterEvent e) {
        Player p = e.getPlayer(); PD d = pd(p);
        d.bedOk = e.getBedEnterResult() == PlayerBedEnterEvent.BedEnterResult.OK && !e.isCancelled();
        if (d.bedOk || e.getBedEnterResult() != PlayerBedEnterEvent.BedEnterResult.NOT_POSSIBLE_NOW || !getConfig().getBoolean("rest-by-day", true)) return;
        // by day a bed still counts as a rest when the story is waiting for one: the screen goes dark for a moment and the wake triggers run
        long now = System.currentTimeMillis(); if (now < d.restAt) return;
        List<Trig> due = new ArrayList<>(); for (Trig t : trigs) if ("wake".equals(t.type) && test(p, t.cond)) due.add(t);
        if (due.isEmpty()) return;
        d.restAt = now + 8000L;
        try { p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS, 70, 0, false, false, false)); } catch (Throwable ignored) { }
        p.sendActionBar(Component.text(getConfig().getString("rest-line", "You lie down and rest a while."), NamedTextColor.GRAY));
        Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) for (Trig t : due) if (test(p, t.cond)) run(p, t.acts, 0); }, 60L);
    }
    @EventHandler public void onBedLeave(PlayerBedLeaveEvent e) {
        Player p = e.getPlayer(); PD d = pd(p); if (!d.bedOk) return; d.bedOk = false;
        long time = p.getWorld().getTime(); if (!(time < 2000 || p.getSleepTicks() >= 100)) return;   // must really have slept
        for (Trig t : trigs) if ("wake".equals(t.type) && test(p, t.cond)) { Trig tt = t; Bukkit.getScheduler().runTaskLater(this, () -> run(p, tt.acts, 0), 30L); }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void onMove(PlayerMoveEvent e) {
        Location a = e.getFrom(), b = e.getTo();
        if (a.getBlockX() == b.getBlockX() && a.getBlockZ() == b.getBlockZ()) return;
        regions(e.getPlayer(), b, false);
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true) public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer(); Location to = e.getTo(); if (to == null) return;
        if (e.getFrom().getWorld() == to.getWorld() && e.getFrom().distanceSquared(to) < 64 * 64) return;
        pd(p).tpAt = System.currentTimeMillis();
        Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) regions(p, p.getLocation(), true); }, 5L);
    }
    private void regions(Player p, Location l, boolean teleported) {
        if (!l.getWorld().getName().equals(worldName)) return;
        PD d = pd(p); int x = l.getBlockX(), z = l.getBlockZ();
        if (!teleported && System.currentTimeMillis() - d.tpAt < 3000) teleported = true;
        for (int i = 0; i < trigs.size(); i++) {
            Trig t = trigs.get(i); if (t.box == null) continue;
            boolean reg = "region".equals(t.type), tp = "teleport".equals(t.type), disc = "discover".equals(t.type); if (!reg && !tp && !disc) continue;
            boolean in = in2(t.box, x, z);
            if (!in) { d.inside.remove(i); continue; }
            if (disc) {
                if (d.inside.contains(i)) continue;
                d.inside.add(i);
                if (teleported || t.id == null || d.flags.contains("found_" + t.id)) continue;
                if (p.getGameMode() != GameMode.SURVIVAL && p.getGameMode() != GameMode.ADVENTURE) continue;
                if (p.isFlying() || p.isGliding()) continue;
                discover(p, t); continue;
            }
            if (tp && !teleported) continue;
            if (reg && d.inside.contains(i)) continue;
            if (reg) d.inside.add(i);
            if (test(p, t.cond)) run(p, t.acts, 0);
        }
    }

    private void discover(Player p, Trig t) {
        PD d = pd(p); d.flags.add("found_" + t.id); d.dirty = true;
        for (String w : t.warps) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + p.getUniqueId() + " permission set essentials.warps." + w + " true");
        String nm = t.name == null ? t.id : t.name;
        p.showTitle(net.kyori.adventure.title.Title.title(Component.text(nm, NamedTextColor.GOLD), Component.text("You walked here. Now you can warp here.", NamedTextColor.GRAY)));
        if (!t.warps.isEmpty()) p.sendMessage(Component.text("You can now return with ", NamedTextColor.GRAY).append(Component.text("/warp " + t.warps.get(0), NamedTextColor.WHITE)).append(Component.text(".", NamedTextColor.GRAY)));
        try { p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 0.8f); } catch (Throwable ignored) { }
        getLogger().info(p.getName() + " walked into " + t.id + " (warps " + t.warps + ")");
        run(p, t.acts, 0);
    }

    // ---------- join / quit ----------
    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer(); boolean fresh = !p.hasPlayedBefore();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            refreshModels(p);
            ConfigurationSection fj = getConfig().getConfigurationSection("first-join"); World w = Bukkit.getWorld(worldName);
            if (fresh && fj != null && w != null) {
                Location l = new Location(w, fj.getDouble("x"), fj.getDouble("y"), fj.getDouble("z"), (float) fj.getDouble("yaw"), 0f);
                p.teleport(l); try { p.setRespawnLocation(l, true); } catch (Throwable ignored) { }
                String ft = fj.getString("title");
                if (ft != null) Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) p.showTitle(net.kyori.adventure.title.Title.title(Component.text(ft, NamedTextColor.GOLD), Component.text(fj.getString("subtitle", ""), NamedTextColor.GRAY))); }, 40L);
            }
            pd(p).goal = ""; refresh(p); regions(p, p.getLocation(), false);
            if (pd(p).flags.contains("pony_out") && !ponies.containsKey(p.getUniqueId())) pony(p);
            if ((pd(p).flags.contains("met") || p.getFirstPlayed() < getConfig().getLong("installed-at")) && countItem(p, "bag") == 0) { ItemStack bagItem = makeItem("bag"); if (bagItem != null) giveStack(p, bagItem); }
        }, 30L);
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) { UUID u = e.getPlayer().getUniqueId(); { PD q = pds.get(u); if (q != null) dropWp(q); } leaveCompany(u, true); Horse sh = steeds.remove(u); if (sh != null) try { sh.eject(); sh.remove(); } catch (Exception ignored) { }
        Horse ph = ponies.remove(u); if (ph != null) try { ph.eject(); ph.remove(); } catch (Exception ignored) { } PD d = pds.remove(u); if (d != null) { save(u, d); } }

    // ---------- commands ----------
    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equalsIgnoreCase("company")) { if (s instanceof Player cp) company(cp, a); return true; }
        if (cmd.getName().equalsIgnoreCase("titles")) { if (s instanceof Player tp) titlesCmd(tp, a); return true; }
        if (cmd.getName().equalsIgnoreCase("bag")) { if (s instanceof Player bp) openBag(bp); return true; }
        if (a.length == 0) {
            if (!(s instanceof Player p)) { s.sendMessage("/quest set <player> <stage> | reset <player> | flags <player> | flag <player> <flag> | reload"); return true; }
            String g = goalOf(p); if (g.startsWith("\u0001")) g = g.substring(1);
            if (g.isEmpty()) return true;
            p.sendMessage(Component.text("Goal: ", NamedTextColor.GOLD).append(Component.text(g, NamedTextColor.YELLOW)));
            PD d = pd(p); if (d.flags.remove("_hidebar")) d.dirty = true; d.goal = ""; refresh(p);
            return true;
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("choose") && s instanceof Player p) { if (a.length > 2) choose(p, a[1], a[2]); return true; }
        if (sub.equals("skip") && s instanceof Player p) {
            String st = getConfig().getString("skip-stage");
            boolean old = p.getFirstPlayed() > 0 && p.getFirstPlayed() < installedAt;
            if (st == null || (!old && !p.hasPermission("story.admin")) || pd(p).flags.contains("at_crossway")) return true;
            stage(p, st); return true;
        }
        if (sub.equals("hide") && s instanceof Player p) { PD d = pd(p); d.flags.add("_hidebar"); d.dirty = true; d.goal = ""; refresh(p); return true; }
        if (!s.hasPermission("story.admin")) return true;
        if (sub.equals("reload")) { load(); for (Player p : Bukkit.getOnlinePlayers()) { pd(p).goal = ""; refresh(p); } s.sendMessage("Story reloaded: " + chars.size() + " characters, " + live.size() + " in loaded chunks."); return true; }
        if (a.length < 2) return true;
        Player t = Bukkit.getPlayerExact(a[1]); if (t == null) { s.sendMessage("Player is not online."); return true; }
        PD d = pd(t);
        switch (sub) {
            case "reset" -> { d.flags.clear(); d.n.clear(); d.tellings.clear(); d.talking.clear(); d.inside.clear(); d.dirty = true; for (String id : getConfig().getConfigurationSection("items").getKeys(false)) takeItem(t, id, 64); d.goal = ""; refresh(t); s.sendMessage("Story reset for " + t.getName()); }
            case "set" -> { if (a.length > 2 && getConfig().isConfigurationSection("stages." + a[2])) { stage(t, a[2]); s.sendMessage("Set " + t.getName() + " to " + a[2]); } else s.sendMessage("Stages: " + getConfig().getConfigurationSection("stages").getKeys(false)); }
            case "flags" -> s.sendMessage(t.getName() + ": " + d.flags + " " + d.n + " tellings " + d.tellings);
            case "flag" -> { if (a.length > 2) { if (a[2].startsWith("!")) d.flags.remove(a[2].substring(1)); else setFlag(t, a[2]); d.dirty = true; refresh(t); s.sendMessage("ok"); } }
            default -> { }
        }
        return true;
    }
    /** Sets a flag and, the first time, runs the actions listed for it under on-flag (and only if its `if` holds). */
    private void setFlag(Player p, String flag) {
        PD d = pd(p); ConfigurationSection of = getConfig().getConfigurationSection("on-flag." + flag);
        if (of != null && !test(p, of.getString("if"))) return;
        if (!d.flags.add(flag)) return; d.dirty = true;
        if (of != null) run(p, of.getStringList("do"), 0);
        refresh(p);
    }
    private final Map<UUID, String> pendingChoice = new HashMap<>();
    private void offerChoice(Player p, String key) {
        ConfigurationSection c = getConfig().getConfigurationSection("choices." + key); if (c == null) return;
        ConfigurationSection opts = c.getConfigurationSection("options"); if (opts == null) return;
        pendingChoice.put(p.getUniqueId(), key);
        Component line = Component.empty();
        for (String o : opts.getKeys(false)) line = line.append(Component.text("[" + opts.getString(o + ".text", o) + "]", NamedTextColor.GOLD).decorate(TextDecoration.BOLD)
            .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/quest choose " + key + " " + o))).append(Component.text("   "));
        p.sendMessage(Component.empty()); p.sendMessage(line); p.sendMessage(Component.text("Click one.", NamedTextColor.DARK_GRAY, TextDecoration.ITALIC));
        String def = c.getString("default");
        if (def != null) Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline() && key.equals(pendingChoice.get(p.getUniqueId()))) choose(p, key, def); }, 20L * c.getInt("seconds", 30));
    }
    private void choose(Player p, String key, String opt) {
        if (!key.equals(pendingChoice.get(p.getUniqueId()))) return;
        ConfigurationSection o = getConfig().getConfigurationSection("choices." + key + ".options." + opt); if (o == null) return;
        pendingChoice.remove(p.getUniqueId()); run(p, o.getStringList("do"), 0); refresh(p);
    }
    // ---------- companies: friends playing the campaign together. Games read companies.yml or call companyOf(). ----------
    private static final Map<UUID, Set<UUID>> COMPANY = new HashMap<>();
    private final Map<UUID, UUID> invites = new HashMap<>();
    /** The members of this player's company, the player included (a set of one when alone). */
    public static List<UUID> companyOf(UUID u) { Set<UUID> c = COMPANY.get(u); return c == null ? List.of(u) : new ArrayList<>(c); }
    private void note(Player p, String t) { p.sendMessage(Component.text(t, NamedTextColor.GRAY)); }
    private void saveCompanies() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Set<UUID>> e : COMPANY.entrySet()) y.set("members." + e.getKey(), e.getValue().stream().map(UUID::toString).toList());
        try { y.save(new File(getDataFolder(), "companies.yml")); } catch (Exception ex) { getLogger().warning("companies.yml: " + ex); }
    }
    private void leaveCompany(UUID u, boolean tell) {
        invites.remove(u); invites.values().removeIf(u::equals);
        Set<UUID> c = COMPANY.remove(u); if (c == null) return; c.remove(u);
        Player me = Bukkit.getPlayer(u); String name = me == null ? "Someone" : me.getName();
        for (UUID o : c) { Player op = Bukkit.getPlayer(o); if (op != null && tell) note(op, name + " left the company."); }
        if (c.size() == 1) { UUID last = c.iterator().next(); COMPANY.remove(last); }
        saveCompanies();
    }
    private void company(Player p, String[] a) {
        String sub = a.length == 0 ? "list" : a[0].toLowerCase(Locale.ROOT); int max = getConfig().getInt("company.max", 4);
        switch (sub) {
            case "invite" -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                if (t == null || t == p) { note(p, "Invite who? /company invite <player>"); return; }
                if (COMPANY.containsKey(t.getUniqueId())) { note(p, t.getName() + " is already in a company."); return; }
                if (companyOf(p.getUniqueId()).size() >= max) { note(p, "Your company is full (" + max + ")."); return; }
                invites.put(t.getUniqueId(), p.getUniqueId()); note(p, "Invited " + t.getName() + ".");
                t.sendMessage(Component.text(p.getName() + " invites you to their company. ", NamedTextColor.GRAY).append(Component.text("[Join]", NamedTextColor.GOLD, TextDecoration.BOLD).clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/company accept"))));
            }
            case "accept" -> {
                UUID from = invites.remove(p.getUniqueId()); Player f = from == null ? null : Bukkit.getPlayer(from);
                if (f == null) { note(p, "No invitation waiting."); return; }
                if (COMPANY.containsKey(p.getUniqueId())) leaveCompany(p.getUniqueId(), true);
                Set<UUID> c = COMPANY.computeIfAbsent(from, k -> new LinkedHashSet<>(List.of(from)));
                if (c.size() >= max) { note(p, "That company is full."); if (c.size() == 1) COMPANY.remove(from); return; }
                for (UUID o : c) { Player op = Bukkit.getPlayer(o); if (op != null) note(op, p.getName() + " joined the company."); }
                c.add(p.getUniqueId()); COMPANY.put(p.getUniqueId(), c); note(p, "You joined " + f.getName() + "'s company."); saveCompanies();
            }
            case "leave" -> { if (COMPANY.containsKey(p.getUniqueId())) { leaveCompany(p.getUniqueId(), true); note(p, "You left the company."); } else note(p, "You are not in a company."); }
            default -> {
                List<String> names = new ArrayList<>(); for (UUID o : companyOf(p.getUniqueId())) { Player op = Bukkit.getPlayer(o); if (op != null) names.add(op.getName()); }
                note(p, names.size() < 2 ? "You travel alone. /company invite <player>" : "Your company: " + String.join(", ", names));
            }
        }
    }
    private void stage(Player p, String name) {
        ConfigurationSection s = getConfig().getConfigurationSection("stages." + name); if (s == null) return;
        PD d = pd(p); d.flags.addAll(s.getStringList("flags"));
        ConfigurationSection c = s.getConfigurationSection("counters"); if (c != null) for (String k : c.getKeys(false)) d.n.put(k, c.getInt(k));
        d.dirty = true; d.talking.clear();
        run(p, s.getStringList("do"), 0);
    }
}
