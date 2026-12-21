package fishing;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;

public class RealmFishing extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    static class Fish {
        String id, name, tier, cond; double min, max; Spot spot;
    }
    static class Spot {
        String id, name, world, hint; double x, z, r; boolean hidden, active; List<Fish> fish = new ArrayList<>();
        boolean contains(Location l) {
            if (!active || l.getWorld() == null || !l.getWorld().getName().equals(world)) return false;
            double dx = l.getX() - x, dz = l.getZ() - z;
            return dx * dx + dz * dz <= r * r;
        }
    }
    static class Derby {
        Spot spot; String mode; long endMs; Map<UUID, Double> score = new HashMap<>(); Map<UUID, String> names = new HashMap<>();
        BossBar bar; BukkitTask task;
    }
    static class JHolder implements InventoryHolder {
        String page; Inventory inv;
        JHolder(String page) { this.page = page; }
        public Inventory getInventory() { return inv; }
    }

    final Random rnd = new Random();
    final LinkedHashMap<String, Spot> spots = new LinkedHashMap<>();
    final Map<String, Fish> fishById = new HashMap<>();
    final Map<UUID, YamlConfiguration> data = new HashMap<>();
    final Map<UUID, String> lastSpot = new HashMap<>();
    YamlConfiguration records;
    Derby derby;
    NamespacedKey fishKey;
    final LegacyComponentSerializer L = LegacyComponentSerializer.legacySection();

    Component c(String s) { return L.deserialize(s); }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        fishKey = new NamespacedKey(this, "fish");
        new File(getDataFolder(), "players").mkdirs();
        records = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "records.yml"));
        load();
        Bukkit.getPluginManager().registerEvents(this, this);
        for (String cmd : new String[]{"journal", "fishtop", "derby", "fishing"}) {
            PluginCommand pc = getCommand(cmd);
            if (pc != null) { pc.setExecutor(this); pc.setTabCompleter(this); }
        }
        getLogger().info("RealmFishing ready: " + spots.size() + " spots, " + fishById.size() + " fish.");
    }

    @Override
    public void onDisable() {
        if (derby != null) { derby.bar.removeAll(); if (derby.task != null) derby.task.cancel(); }
        saveRecords();
    }

    void load() {
        reloadConfig();
        spots.clear(); fishById.clear();
        ConfigurationSection ss = getConfig().getConfigurationSection("spots");
        if (ss == null) return;
        for (String id : ss.getKeys(false)) {
            ConfigurationSection s = ss.getConfigurationSection(id);
            Spot sp = new Spot();
            sp.id = id; sp.name = s.getString("name", id); sp.world = s.getString("world", "world");
            sp.x = s.getDouble("x"); sp.z = s.getDouble("z"); sp.r = s.getDouble("radius", 50);
            sp.hidden = s.getBoolean("hidden"); sp.active = s.getBoolean("active", true); sp.hint = s.getString("hint", "");
            for (Map<?, ?> m : s.getMapList("fish")) {
                Fish f = new Fish();
                f.id = String.valueOf(m.get("id")); f.name = String.valueOf(m.get("name")); f.tier = String.valueOf(m.get("tier"));
                f.min = ((Number) m.get("min")).doubleValue(); f.max = ((Number) m.get("max")).doubleValue();
                Object cd = m.get("cond"); f.cond = cd == null ? "always" : String.valueOf(cd);
                f.spot = sp; sp.fish.add(f); fishById.put(f.id, f);
            }
            spots.put(id, sp);
        }
    }

    // ---------- player data ----------
    YamlConfiguration pd(UUID u) {
        return data.computeIfAbsent(u, k -> YamlConfiguration.loadConfiguration(new File(getDataFolder(), "players/" + k + ".yml")));
    }
    void savePd(UUID u) {
        try { pd(u).save(new File(getDataFolder(), "players/" + u + ".yml")); } catch (IOException e) { getLogger().warning("save failed " + e); }
    }
    void saveRecords() {
        try { records.save(new File(getDataFolder(), "records.yml")); } catch (IOException e) { getLogger().warning("save records failed " + e); }
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) { data.remove(e.getPlayer().getUniqueId()); lastSpot.remove(e.getPlayer().getUniqueId()); }

    boolean caught(YamlConfiguration y, Fish f) { return y.getInt("caught." + f.id + ".count", 0) > 0; }
    int spotCount(YamlConfiguration y, Spot s) { int n = 0; for (Fish f : s.fish) if (caught(y, f)) n++; return n; }
    boolean spotDone(YamlConfiguration y, Spot s) { return spotCount(y, s) == s.fish.size() && !s.fish.isEmpty(); }

    // ---------- catching ----------
    Spot spotAt(Location l) {
        for (Spot s : spots.values()) if (s.contains(l)) return s;
        return null;
    }

    int luck(Player p) {
        int best = 0;
        for (ItemStack it : new ItemStack[]{p.getInventory().getItemInMainHand(), p.getInventory().getItemInOffHand()}) {
            if (it != null && it.getType() == Material.FISHING_ROD)
                best = Math.max(best, it.getEnchantmentLevel(Enchantment.LUCK_OF_THE_SEA));
        }
        return best;
    }

    boolean condMet(String cond, World w) {
        if (cond == null || cond.equals("always")) return true;
        long t = w.getTime();
        for (String c : cond.split("\\+")) {
            switch (c.trim()) {
                case "night": if (!(t >= 13000 && t < 23000)) return false; break;
                case "dawn": if (!(t >= 22500 || t < 1500)) return false; break;
                case "rain": if (!w.hasStorm()) return false; break;
                case "thunder": if (!w.isThundering()) return false; break;
                default: break;
            }
        }
        return true;
    }

    String condText(String cond) {
        if (cond == null || cond.equals("always")) return "";
        return cond.replace("+", " and ").replace("night", "at night").replace("dawn", "at dawn")
                .replace("thunder", "in a thunderstorm").replace("rain", "in the rain");
    }

    Fish roll(Spot s, World w, int luck) {
        double mult = 1 + luck * getConfig().getDouble("luck-rare-multiplier", 0.25);
        double total = 0; List<Fish> el = new ArrayList<>(); List<Double> ws = new ArrayList<>();
        for (Fish f : s.fish) {
            if (!condMet(f.cond, w)) continue;
            double wt = getConfig().getDouble("tier-weights." + f.tier, 1);
            if (f.tier.equals("rare") || f.tier.equals("legendary")) wt *= mult;
            el.add(f); ws.add(wt); total += wt;
        }
        if (el.isEmpty()) return null;
        double r = rnd.nextDouble() * total;
        for (int i = 0; i < el.size(); i++) { r -= ws.get(i); if (r <= 0) return el.get(i); }
        return el.get(el.size() - 1);
    }

    String color(String tier) {
        switch (tier) { case "uncommon": return "§a"; case "rare": return "§b"; case "legendary": return "§6§l"; default: return "§f"; }
    }
    Material mat(String tier) {
        switch (tier) { case "uncommon": return Material.SALMON; case "rare": return Material.TROPICAL_FISH; case "legendary": return Material.PUFFERFISH; default: return Material.COD; }
    }
    String cap(String s) { return s.substring(0, 1).toUpperCase() + s.substring(1); }

    ItemStack makeFish(Fish f, double len, String by) {
        ItemStack it = new ItemStack(mat(f.tier));
        ItemMeta m = it.getItemMeta();
        double kg = 0.000016 * len * len * len;
        m.displayName(c(color(f.tier) + f.name));
        List<Component> lore = new ArrayList<>();
        lore.add(c("§7" + cap(f.tier) + " fish of " + (f.spot.hidden ? "hidden waters" : f.spot.name)));
        lore.add(c(String.format("§7Length: §f%.0f cm  §7Weight: §f%.1f kg", len, kg)));
        lore.add(c("§8Caught by " + by + " on " + new SimpleDateFormat("MMM d, yyyy").format(new Date())));
        m.lore(lore);
        if (!f.tier.equals("common") && !f.tier.equals("uncommon")) m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(fishKey, PersistentDataType.STRING, f.id);
        it.setItemMeta(m);
        return it;
    }

    @EventHandler(ignoreCancelled = true)
    public void onFish(PlayerFishEvent e) {
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        Player p = e.getPlayer();
        Spot s = spotAt(e.getHook().getLocation());
        if (s == null) return;
        if (derby != null && (derby.spot == null || derby.spot == s) && derby.mode.equals("most"))
            derbyAdd(p, 1, true);
        int lk = luck(p);
        double chance = getConfig().getDouble("named-chance", 0.25) + lk * getConfig().getDouble("luck-named-bonus", 0.02);
        if (rnd.nextDouble() >= chance) return;
        Fish f = roll(s, p.getWorld(), lk);
        if (f == null || !(e.getCaught() instanceof Item)) return;
        double len = f.min + (f.max - f.min) * Math.pow(rnd.nextDouble(), 2.2);
        ((Item) e.getCaught()).setItemStack(makeFish(f, len, p.getName()));
        record(p, f, len);
        if (derby != null && (derby.spot == null || derby.spot == s) && derby.mode.equals("biggest"))
            derbyAdd(p, len, false);
    }

    void record(Player p, Fish f, double len) {
        UUID u = p.getUniqueId();
        YamlConfiguration y = pd(u);
        y.set("name", p.getName());
        String k = "caught." + f.id;
        boolean first = y.getInt(k + ".count", 0) == 0;
        y.set(k + ".count", y.getInt(k + ".count", 0) + 1);
        boolean pb = len > y.getDouble(k + ".best", 0);
        if (pb) y.set(k + ".best", Math.round(len * 10) / 10.0);
        if (first) y.set(k + ".first", new SimpleDateFormat("yyyy-MM-dd").format(new Date()));
        if (f.spot.hidden) y.set("discovered." + f.spot.id, true);
        savePd(u);
        String sp = f.spot.hidden ? "hidden waters" : f.spot.name;
        if (first) p.sendMessage(c("§3[Journal] §fNew entry: " + color(f.tier) + f.name + " §7(" + String.format("%.0f", len) + " cm) §8- /journal"));
        else if (pb) p.sendMessage(c("§3[Journal] §fPersonal best for " + color(f.tier) + f.name + "§f: " + String.format("%.0f", len) + " cm"));
        if (f.tier.equals("legendary"))
            Bukkit.broadcast(c("§6✦ " + p.getName() + " landed the legendary " + f.name + " §6(" + String.format("%.0f", len) + " cm) at " + sp + "!"));
        double rec = records.getDouble("fish." + f.id + ".len", 0);
        if (len > rec) {
            records.set("fish." + f.id + ".len", Math.round(len * 10) / 10.0);
            records.set("fish." + f.id + ".holder", p.getName());
            saveRecords();
            if (rec > 0 && !f.tier.equals("legendary")) p.sendMessage(c("§3[Journal] §fNew server record for " + f.name + "!"));
        }
        if (spotDone(y, f.spot) && !y.getBoolean("done." + f.spot.id)) {
            y.set("done." + f.spot.id, true); savePd(u);
            p.sendMessage(c("§b✦ You have caught every fish at " + sp + "!"));
            Bukkit.broadcast(c("§b" + p.getName() + " completed the fishing journal page for " + sp + "!"));
            p.getWorld().spawnParticle(Particle.FIREWORK, p.getLocation().add(0, 1, 0), 40, .5, .8, .5, .05);
            if (getConfig().getBoolean("rewards.give-trophies", true))
                give(p, trophy(Material.NAUTILUS_SHELL, "§b" + f.spot.name + " Angler", "§7Caught every fish at " + f.spot.name));
            runCmds("rewards.spot-complete-commands", p.getName(), f.spot.name, "");
            checkGrand(p);
        }
    }

    void checkGrand(Player p) {
        YamlConfiguration y = pd(p.getUniqueId());
        if (y.getBoolean("grand")) return;
        for (Spot s : spots.values()) if (s.active && !spotDone(y, s)) return;
        y.set("grand", true); savePd(p.getUniqueId());
        Bukkit.broadcast(c("§6★ " + p.getName() + " has completed the entire fishing journal: Grand Angler of the Realm! ★"));
        if (getConfig().getBoolean("rewards.give-trophies", true))
            give(p, trophy(Material.CONDUIT, "§6Grand Angler of the Realm", "§7Completed every page of the fishing journal"));
        runCmds("rewards.grand-commands", p.getName(), "", "");
    }

    ItemStack trophy(Material m, String name, String lore) {
        ItemStack it = new ItemStack(m); ItemMeta im = it.getItemMeta();
        im.displayName(c(name)); im.lore(List.of(c(lore), c("§8" + new SimpleDateFormat("MMM d, yyyy").format(new Date()))));
        im.setEnchantmentGlintOverride(true); it.setItemMeta(im); return it;
    }
    void give(Player p, ItemStack it) {
        for (ItemStack left : p.getInventory().addItem(it).values()) p.getWorld().dropItem(p.getLocation(), left);
    }
    void runCmds(String path, String player, String spot, String place) {
        for (String cmd : getConfig().getStringList(path))
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("%player%", player).replace("%spot%", spot).replace("%place%", place));
    }

    // ---------- enter message ----------
    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo() == null || e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        Player p = e.getPlayer();
        Spot s = spotAt(e.getTo());
        if (s != null && s.hidden) s = null;
        String id = s == null ? "" : s.id;
        String prev = lastSpot.getOrDefault(p.getUniqueId(), "");
        if (id.equals(prev)) return;
        lastSpot.put(p.getUniqueId(), id);
        if (s != null) p.sendActionBar(c("§b🎣 Fishing spot: §f" + s.name + " §8- /journal"));
    }

    // ---------- journal GUI ----------
    @EventHandler public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof JHolder)) return;
        e.setCancelled(true);
        JHolder h = (JHolder) e.getInventory().getHolder();
        if (!(e.getWhoClicked() instanceof Player) || e.getClickedInventory() != e.getInventory()) return;
        Player p = (Player) e.getWhoClicked();
        if (h.page.equals("main")) {
            ItemMeta im = e.getCurrentItem() == null ? null : e.getCurrentItem().getItemMeta();
            if (im == null) return;
            String sid = im.getPersistentDataContainer().get(new NamespacedKey(this, "spot"), PersistentDataType.STRING);
            if (sid != null && spots.containsKey(sid)) openPage(p, spots.get(sid));
        } else if (e.getSlot() == 22) openMain(p);
    }
    @EventHandler public void onDrag(InventoryDragEvent e) { if (e.getInventory().getHolder() instanceof JHolder) e.setCancelled(true); }

    void openMain(Player p) {
        YamlConfiguration y = pd(p.getUniqueId());
        JHolder h = new JHolder("main");
        Inventory inv = Bukkit.createInventory(h, 27, c("§3Fishing Journal"));
        h.inv = inv;
        int slot = 0; int done = 0, total = 0;
        for (Spot s : spots.values()) {
            if (!s.active) continue;
            total++;
            boolean disc = !s.hidden || y.getBoolean("discovered." + s.id);
            if (spotDone(y, s)) done++;
            if (slot >= 18) break;
            ItemStack it; ItemMeta m;
            if (!disc) {
                it = new ItemStack(Material.INK_SAC); m = it.getItemMeta();
                m.displayName(c("§8Unknown waters"));
                m.lore(List.of(c("§7" + s.hint), c("§8Find them and land a fish here.")));
            } else {
                int n = spotCount(y, s);
                it = new ItemStack(spotDone(y, s) ? Material.NAUTILUS_SHELL : Material.FISHING_ROD); m = it.getItemMeta();
                m.displayName(c((spotDone(y, s) ? "§b" : "§f") + s.name));
                m.lore(List.of(c("§7" + n + " / " + s.fish.size() + " caught"), c("§8" + s.hint), c("§8Click to open")));
                if (spotDone(y, s)) m.setEnchantmentGlintOverride(true);
                m.getPersistentDataContainer().set(new NamespacedKey(this, "spot"), PersistentDataType.STRING, s.id);
            }
            it.setItemMeta(m); inv.setItem(slot++, it);
        }
        ItemStack sum = new ItemStack(y.getBoolean("grand") ? Material.CONDUIT : Material.BOOK); ItemMeta sm = sum.getItemMeta();
        sm.displayName(c("§6Journal progress"));
        sm.lore(List.of(c("§7Pages complete: §f" + done + " / " + total), c("§8Complete every page to become Grand Angler.")));
        sum.setItemMeta(sm); inv.setItem(22, sum);
        p.openInventory(inv);
    }

    void openPage(Player p, Spot s) {
        YamlConfiguration y = pd(p.getUniqueId());
        JHolder h = new JHolder("page");
        Inventory inv = Bukkit.createInventory(h, 27, c("§3" + s.name));
        h.inv = inv;
        int[] slots = {10, 12, 14, 16};
        for (int i = 0; i < s.fish.size() && i < 4; i++) {
            Fish f = s.fish.get(i);
            ItemStack it; ItemMeta m;
            if (caught(y, f)) {
                it = new ItemStack(mat(f.tier)); m = it.getItemMeta();
                m.displayName(c(color(f.tier) + f.name));
                List<Component> lore = new ArrayList<>();
                lore.add(c("§7" + cap(f.tier)));
                lore.add(c("§7Caught: §f" + y.getInt("caught." + f.id + ".count")));
                lore.add(c("§7Your best: §f" + y.getDouble("caught." + f.id + ".best") + " cm"));
                String holder = records.getString("fish." + f.id + ".holder");
                if (holder != null) lore.add(c("§7Server record: §f" + records.getDouble("fish." + f.id + ".len") + " cm §8(" + holder + ")"));
                m.lore(lore);
                if (!f.tier.equals("common") && !f.tier.equals("uncommon")) m.setEnchantmentGlintOverride(true);
            } else {
                it = new ItemStack(Material.GRAY_DYE); m = it.getItemMeta();
                m.displayName(c("§8??? §7(" + cap(f.tier) + ")"));
                List<Component> lore = new ArrayList<>();
                String ct = condText(f.cond);
                lore.add(c(ct.isEmpty() ? "§8Bites at any time." : "§8Only bites " + ct + "."));
                lore.add(c("§8Not yet caught."));
                m.lore(lore);
            }
            it.setItemMeta(m); inv.setItem(slots[i], it);
        }
        ItemStack back = new ItemStack(Material.ARROW); ItemMeta bm = back.getItemMeta(); bm.displayName(c("§fBack")); back.setItemMeta(bm);
        inv.setItem(22, back);
        p.openInventory(inv);
    }

    // ---------- derby ----------
    void derbyAdd(Player p, double v, boolean count) {
        UUID u = p.getUniqueId();
        derby.names.put(u, p.getName());
        if (count) derby.score.merge(u, v, Double::sum);
        else derby.score.merge(u, v, Math::max);
    }
    String scoreText(double v) { return derby.mode.equals("most") ? (int) v + " fish" : String.format("%.0f cm", v); }
    List<Map.Entry<UUID, Double>> ranking() {
        List<Map.Entry<UUID, Double>> l = new ArrayList<>(derby.score.entrySet());
        l.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        return l;
    }
    void startDerby(Spot s, int minutes, String mode) {
        stopDerby(false);
        Derby d = new Derby(); d.spot = s; d.mode = mode; d.endMs = System.currentTimeMillis() + minutes * 60_000L;
        d.bar = Bukkit.createBossBar("Fishing Derby", BarColor.BLUE, BarStyle.SOLID);
        for (Player p : Bukkit.getOnlinePlayers()) d.bar.addPlayer(p);
        derby = d;
        long total = minutes * 60_000L;
        d.task = Bukkit.getScheduler().runTaskTimer(this, () -> {
            long left = d.endMs - System.currentTimeMillis();
            if (left <= 0) { stopDerby(true); return; }
            d.bar.setProgress(Math.max(0, Math.min(1, left / (double) total)));
            d.bar.setTitle("Fishing Derby: " + (d.mode.equals("most") ? "most fish" : "biggest fish") + " @ " + (d.spot == null ? "any spot" : d.spot.name) + " - " + (left / 60000) + "m " + ((left / 1000) % 60) + "s");
            for (Player p : Bukkit.getOnlinePlayers()) if (!d.bar.getPlayers().contains(p)) d.bar.addPlayer(p);
        }, 20L, 20L);
        Bukkit.broadcast(c("§b§l🎣 FISHING DERBY! §f" + (mode.equals("most") ? "Most fish" : "Biggest fish") + " at " + (s == null ? "any fishing spot" : s.name) + " for " + minutes + " minutes. Cast away!"));
    }
    void stopDerby(boolean announce) {
        Derby d = derby; if (d == null) return;
        derby = null;
        if (d.task != null) d.task.cancel();
        d.bar.removeAll();
        if (!announce) return;
        List<Map.Entry<UUID, Double>> r = new ArrayList<>(d.score.entrySet());
        r.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        Bukkit.broadcast(c("§b§l🎣 DERBY OVER!"));
        if (r.isEmpty()) { Bukkit.broadcast(c("§7Nobody landed a scoring fish.")); return; }
        String[] medals = {"§61st", "§72nd", "§c3rd"};
        for (int i = 0; i < r.size() && i < 3; i++) {
            UUID u = r.get(i).getKey(); String name = d.names.get(u);
            String txt = d.mode.equals("most") ? r.get(i).getValue().intValue() + " fish" : String.format("%.0f cm", r.get(i).getValue());
            Bukkit.broadcast(c(medals[i] + " §f" + name + " §7- " + txt));
        }
        UUID w = r.get(0).getKey();
        Player wp = Bukkit.getPlayer(w);
        if (wp != null && getConfig().getBoolean("rewards.give-trophies", true))
            give(wp, trophy(Material.HEART_OF_THE_SEA, "§6Derby Champion", "§7Won a fishing derby at " + (d.spot == null ? "the realm" : d.spot.name)));
        runCmds("derby.win-commands", d.names.get(w), d.spot == null ? "" : d.spot.name, "1");
    }

    // ---------- commands ----------
    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String n = cmd.getName().toLowerCase();
        if (n.equals("journal")) {
            if (!(s instanceof Player)) { s.sendMessage("Players only."); return true; }
            openMain((Player) s); return true;
        }
        if (n.equals("fishtop")) { top(s, a); return true; }
        if (n.equals("derby")) { derbyCmd(s, a); return true; }
        if (n.equals("fishing")) { admin(s, a); return true; }
        return false;
    }

    void top(CommandSender s, String[] a) {
        if (a.length == 0) {
            File[] fs = new File(getDataFolder(), "players").listFiles();
            List<String[]> rows = new ArrayList<>();
            if (fs != null) for (File f : fs) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                int n = 0; for (Fish fi : fishById.values()) if (caught(y, fi)) n++;
                if (n > 0) rows.add(new String[]{y.getString("name", "?"), String.valueOf(n)});
            }
            rows.sort((x, y2) -> Integer.parseInt(y2[1]) - Integer.parseInt(x[1]));
            s.sendMessage(c("§3Top anglers (fish in journal, of " + fishById.size() + "):"));
            for (int i = 0; i < rows.size() && i < 10; i++) s.sendMessage(c("§f" + (i + 1) + ". " + rows.get(i)[0] + " §7- " + rows.get(i)[1]));
            if (rows.isEmpty()) s.sendMessage(c("§7Nobody has caught a named fish yet."));
            s.sendMessage(c("§8/fishtop <spot> shows the record fish at a spot."));
            return;
        }
        Spot sp = spots.get(a[0]);
        if (sp == null || sp.hidden) { s.sendMessage(c("§cUnknown spot. Try: " + String.join(", ", visibleSpotIds()))); return; }
        s.sendMessage(c("§3Records at " + sp.name + ":"));
        for (Fish f : sp.fish) {
            String h = records.getString("fish." + f.id + ".holder");
            s.sendMessage(c(color(f.tier) + f.name + " §7- " + (h == null ? "no record yet" : records.getDouble("fish." + f.id + ".len") + " cm by " + h)));
        }
    }
    List<String> visibleSpotIds() { List<String> l = new ArrayList<>(); for (Spot sp : spots.values()) if (!sp.hidden) l.add(sp.id); return l; }

    void derbyCmd(CommandSender s, String[] a) {
        boolean admin = s.hasPermission("realmfishing.admin");
        if (a.length >= 1 && a[0].equalsIgnoreCase("start") && admin) {
            if (a.length < 4) { s.sendMessage("Usage: /derby start <spot|all> <minutes> <biggest|most>"); return; }
            Spot sp = a[1].equalsIgnoreCase("all") ? null : spots.get(a[1]);
            if (sp == null && !a[1].equalsIgnoreCase("all")) { s.sendMessage("Unknown spot."); return; }
            int min; try { min = Integer.parseInt(a[2]); } catch (Exception e) { s.sendMessage("Minutes must be a number."); return; }
            String mode = a[3].toLowerCase();
            if (!mode.equals("biggest") && !mode.equals("most")) { s.sendMessage("Mode: biggest or most."); return; }
            startDerby(sp, min, mode); return;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("stop") && admin) { stopDerby(true); return; }
        if (derby == null) { s.sendMessage(c("§7No derby is running.")); return; }
        long left = Math.max(0, derby.endMs - System.currentTimeMillis());
        s.sendMessage(c("§bDerby: " + (derby.mode.equals("most") ? "most fish" : "biggest fish") + " @ " + (derby.spot == null ? "any spot" : derby.spot.name) + " - " + (left / 60000) + "m left"));
        List<Map.Entry<UUID, Double>> r = ranking();
        for (int i = 0; i < r.size() && i < 5; i++)
            s.sendMessage(c("§f" + (i + 1) + ". " + derby.names.get(r.get(i).getKey()) + " §7- " + scoreText(r.get(i).getValue())));
    }

    void admin(CommandSender s, String[] a) {
        if (a.length == 0) { s.sendMessage("/fishing spots | setspot <id> [radius] | give <player> <fish> | reset <player> | reload"); return; }
        switch (a[0].toLowerCase()) {
            case "reload": load(); s.sendMessage("Reloaded: " + spots.size() + " spots."); break;
            case "spots":
                for (Spot sp : spots.values())
                    s.sendMessage(sp.id + (sp.active ? "" : " [inactive]") + (sp.hidden ? " [hidden]" : "") + " " + (int) sp.x + "," + (int) sp.z + " r" + (int) sp.r);
                break;
            case "setspot": {
                if (!(s instanceof Player) || a.length < 2) { s.sendMessage("Stand at the water: /fishing setspot <id> [radius]"); break; }
                Spot sp = spots.get(a[1]);
                if (sp == null) { s.sendMessage("Unknown spot id."); break; }
                Location l = ((Player) s).getLocation();
                String base = "spots." + sp.id + ".";
                getConfig().set(base + "x", Math.round(l.getX())); getConfig().set(base + "z", Math.round(l.getZ()));
                getConfig().set(base + "world", l.getWorld().getName()); getConfig().set(base + "active", true);
                if (a.length > 2) getConfig().set(base + "radius", Double.parseDouble(a[2]));
                saveConfig(); load();
                s.sendMessage("Spot " + sp.id + " set to " + l.getBlockX() + "," + l.getBlockZ()); break;
            }
            case "give": {
                if (a.length < 3) { s.sendMessage("/fishing give <player> <fish id>"); break; }
                Player p = Bukkit.getPlayer(a[1]); Fish f = fishById.get(a[2]);
                if (p == null || f == null) { s.sendMessage("Unknown player or fish."); break; }
                double len = f.min + (f.max - f.min) * rnd.nextDouble();
                give(p, makeFish(f, len, p.getName())); record(p, f, len); break;
            }
            case "reset": {
                if (a.length < 2) break;
                OfflinePlayer op = Bukkit.getOfflinePlayer(a[1]);
                new File(getDataFolder(), "players/" + op.getUniqueId() + ".yml").delete();
                data.remove(op.getUniqueId()); s.sendMessage("Journal reset for " + a[1]); break;
            }
            default: s.sendMessage("Unknown subcommand.");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        String n = cmd.getName().toLowerCase();
        if (n.equals("fishtop") && a.length == 1) out.addAll(visibleSpotIds());
        if (n.equals("derby") && s.hasPermission("realmfishing.admin")) {
            if (a.length == 1) out.addAll(List.of("start", "stop", "status"));
            else if (a.length == 2 && a[0].equalsIgnoreCase("start")) { out.add("all"); out.addAll(spots.keySet()); }
            else if (a.length == 4) out.addAll(List.of("biggest", "most"));
        }
        if (n.equals("fishing")) {
            if (a.length == 1) out.addAll(List.of("spots", "setspot", "give", "reset", "reload"));
            else if (a.length == 2 && a[0].equalsIgnoreCase("setspot")) out.addAll(spots.keySet());
            else if (a.length == 3 && a[0].equalsIgnoreCase("give")) out.addAll(fishById.keySet());
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        out.removeIf(x -> !x.toLowerCase().startsWith(last));
        return out;
    }
}
