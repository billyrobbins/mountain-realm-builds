package realmloot;

import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

public final class RealmLoot extends JavaPlugin {
    record Spot(String capital, int x, int y, int z, String type, String area, String hidden, int house) {
        String key() { return x + "," + y + "," + z; }
    }
    record Entry(Material mat, int min, int max, int weight) {}

    private final List<Spot> spots = new ArrayList<>();
    private final List<Entry> table = new ArrayList<>();
    private final Random rnd = new Random();
    private File activeFile;
    private YamlConfiguration active;
    private static final Pattern OBJ = Pattern.compile("\\{\"x\":(-?\\d+),\"y\":(-?\\d+),\"z\":(-?\\d+),\"type\":\"(\\w+)\",\"area\":\"([^\"]*)\"(?:,\"hidden\":\"([^\"]*)\")?(?:,\"house\":(\\d+))?\\}");

    @Override public void onEnable() {
        saveDefaultConfig();
        new File(getDataFolder(), "containers").mkdirs();
        activeFile = new File(getDataFolder(), "active.yml");
        load();
    }

    private void load() {
        reloadConfig();
        spots.clear(); table.clear();
        File[] files = new File(getDataFolder(), "containers").listFiles((d, n) -> n.endsWith(".json"));
        if (files != null) for (File f : files) {
            String cap = f.getName().replace(".json", "");
            try {
                Matcher m = OBJ.matcher(Files.readString(f.toPath()));
                while (m.find()) spots.add(new Spot(cap, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), m.group(4), m.group(5), m.group(6), m.group(7) == null ? 0 : Integer.parseInt(m.group(7))));
            } catch (Exception e) { getLogger().warning("Could not read " + f.getName() + ": " + e.getMessage()); }
        }
        for (Map<?, ?> row : getConfig().getMapList("table")) {
            Material mat = Material.matchMaterial(String.valueOf(row.get("item")));
            if (mat == null) { getLogger().warning("Unknown item in loot table: " + row.get("item")); continue; }
            table.add(new Entry(mat, num(row.get("min"), 1), num(row.get("max"), 1), Math.max(1, num(row.get("weight"), 1))));
        }
        active = YamlConfiguration.loadConfiguration(activeFile);
        getLogger().info("Loaded " + spots.size() + " containers and " + table.size() + " loot entries");
    }

    private static int num(Object o, int d) { return o instanceof Number n ? n.intValue() : d; }

    private Entry pick() {
        int total = 0; for (Entry e : table) total += e.weight();
        int r = rnd.nextInt(total);
        for (Entry e : table) { r -= e.weight(); if (r < 0) return e; }
        return table.get(0);
    }

    private Inventory inv(World w, Spot s) {
        Block b = w.getBlockAt(s.x(), s.y(), s.z());
        BlockState st = b.getState();
        return st instanceof Container c ? c.getInventory() : null;
    }

    private void saveActive() { try { active.save(activeFile); } catch (Exception e) { getLogger().warning("Could not save active.yml: " + e.getMessage()); } }

    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        World w = Bukkit.getWorld(getConfig().getString("world", "world"));
        if (w == null) { sender.sendMessage("World not found."); return true; }
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "fill" -> {
                if (a.length < 2) return false;
                if (table.isEmpty()) { sender.sendMessage("The loot table is empty."); return true; }
                int count; try { count = Integer.parseInt(a[1]); } catch (NumberFormatException e) { return false; }
                String cap = a.length > 2 ? a[2].toLowerCase(Locale.ROOT) : "all", mode = a.length > 3 ? a[3].toLowerCase(Locale.ROOT) : "public";
                List<Spot> pool = new ArrayList<>();
                for (Spot s : spots) {
                    if (!cap.equals("all") && !s.capital().equals(cap)) continue;
                    boolean ok = switch (mode) { case "hidden" -> s.hidden() != null; case "houses" -> s.house() > 0; case "any" -> true; default -> s.house() == 0; };
                    if (ok && !active.contains(s.capital() + "." + s.key())) pool.add(s);
                }
                Collections.shuffle(pool, rnd);
                int filled = 0, missing = 0, lo = getConfig().getInt("rolls.min", 1), hi = Math.max(lo, getConfig().getInt("rolls.max", 3));
                for (Spot s : pool) {
                    if (filled >= count) break;
                    Inventory inv = inv(w, s);
                    if (inv == null) { missing++; continue; }
                    int rolls = lo + rnd.nextInt(hi - lo + 1) + (s.hidden() != null ? getConfig().getInt("hidden-bonus-rolls", 1) : 0);
                    List<String> placed = new ArrayList<>();
                    for (int i = 0; i < rolls; i++) {
                        List<Integer> free = new ArrayList<>();
                        for (int k = 0; k < inv.getSize(); k++) if (inv.getItem(k) == null) free.add(k);
                        if (free.isEmpty()) break;
                        Entry e = pick(); int n = e.min() + rnd.nextInt(Math.max(1, e.max() - e.min() + 1));
                        inv.setItem(free.get(rnd.nextInt(free.size())), new ItemStack(e.mat(), n));
                        placed.add(e.mat().name() + ":" + n);
                    }
                    if (placed.isEmpty()) continue;
                    active.set(s.capital() + "." + s.key(), placed);
                    filled++;
                }
                saveActive();
                sender.sendMessage(ChatColor.GOLD + "Filled " + filled + " containers" + (cap.equals("all") ? "" : " in " + cap) + " (" + mode + ")." + (filled < count ? " Only " + pool.size() + " were available" + (missing > 0 ? ", " + missing + " are not in the world" : "") + "." : ""));
                String msg = getConfig().getString("broadcast", "");
                if (filled > 0 && msg != null && !msg.isEmpty()) Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', msg.replace("{count}", String.valueOf(filled))));
            }
            case "status", "where" -> {
                int total = 0, left = 0; List<String> lines = new ArrayList<>();
                for (String cap : active.getKeys(false)) {
                    var sec = active.getConfigurationSection(cap); if (sec == null) continue;
                    for (String key : sec.getKeys(false)) {
                        total++;
                        String[] p = key.split(","); Spot s = new Spot(cap, Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), "", "", null, 0);
                        Inventory inv = inv(w, s); boolean has = false;
                        if (inv != null) for (String it : sec.getStringList(key)) { Material m = Material.matchMaterial(it.split(":")[0]); if (m != null && inv.contains(m)) { has = true; break; } }
                        if (has) { left++; if (lines.size() < 40) lines.add(cap + "  " + p[0] + " " + p[1] + " " + p[2]); } else active.set(cap + "." + key, null);
                    }
                }
                saveActive();
                sender.sendMessage(ChatColor.GOLD + "" + left + " of " + total + " treasure drops are still unclaimed. " + spots.size() + " containers are on the lists.");
                if (sub.equals("where")) for (String l : lines) sender.sendMessage(ChatColor.GRAY + l);
            }
            case "clear" -> {
                String cap = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "all"; int n = 0;
                for (String c : new ArrayList<>(active.getKeys(false))) {
                    if (!cap.equals("all") && !c.equals(cap)) continue;
                    var sec = active.getConfigurationSection(c); if (sec == null) continue;
                    for (String key : sec.getKeys(false)) {
                        String[] p = key.split(","); Inventory inv = inv(w, new Spot(c, Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), "", "", null, 0));
                        if (inv != null) for (String it : sec.getStringList(key)) { String[] q = it.split(":"); Material m = Material.matchMaterial(q[0]); if (m != null) inv.removeItem(new ItemStack(m, Integer.parseInt(q[1]))); }
                        n++;
                    }
                    active.set(c, null);
                }
                saveActive();
                sender.sendMessage(ChatColor.GOLD + "Took back the treasure from " + n + " containers.");
            }
            case "reload" -> { load(); sender.sendMessage(ChatColor.GOLD + "Reloaded: " + spots.size() + " containers, " + table.size() + " loot entries."); }
            default -> { return false; }
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        if (a.length == 1) return List.of("fill", "status", "where", "clear", "reload");
        if (a.length == 2 && a[0].equalsIgnoreCase("fill")) return List.of("10", "25", "50", "100");
        if ((a.length == 3 && a[0].equalsIgnoreCase("fill")) || (a.length == 2 && a[0].equalsIgnoreCase("clear"))) { Set<String> caps = new TreeSet<>(); caps.add("all"); for (Spot sp : spots) caps.add(sp.capital()); return new ArrayList<>(caps); }
        if (a.length == 4 && a[0].equalsIgnoreCase("fill")) return List.of("public", "hidden", "houses", "any");
        return List.of();
    }
}
