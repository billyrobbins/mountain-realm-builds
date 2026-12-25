package murdermystery;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.io.File;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scoreboard.Team;

/** Murder in the Greenhall: one Shadow, one Warden, everyone else tries to stay alive. */
public final class MurderMystery extends JavaPlugin implements Listener {
    static final String P = ChatColor.DARK_GREEN + "[Murder Mystery] " + ChatColor.WHITE;
    static final String TAG = "murdermystery";
    static final String TEAM = "mm_hidden";

    enum St { LOBBY, RUN }
    enum Role { SHADOW, WARDEN, GUEST }

    static final class Pl {
        final UUID id; final String name; Role role = Role.GUEST; boolean dead; int tokens; long arrowAt, killAt;
        Pl(Player p) { id = p.getUniqueId(); name = p.getName(); }
    }
    static final class Game {
        St st = St.LOBBY; long lobbyEnd, startMs, endMs, nextToken; boolean armed; int started;
        final LinkedHashMap<UUID, Pl> ps = new LinkedHashMap<>();
        final List<Location> spots = new ArrayList<>();
        final List<Item> tokens = new ArrayList<>();
        Item droppedBow;
    }

    World world;
    File recFile; YamlConfiguration rec;
    Game g;
    UUID lastShadow;
    final Set<UUID> moving = new HashSet<>();
    final Random rnd = new Random();
    int tickNo;

    @Override public void onEnable() {
        saveDefaultConfig();
        recFile = new File(getDataFolder(), "records.yml"); rec = YamlConfiguration.loadConfiguration(recFile);
        world = Bukkit.getWorld(getConfig().getString("world", "world"));
        getServer().getPluginManager().registerEvents(this, this);
        sweep();
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 40, 5);
        for (Player p : Bukkit.getOnlinePlayers()) restore(p);
        getLogger().info("MurderMystery ready");
    }
    @Override public void onDisable() { end(null, "Server stopping."); sweep(); }

    void sweep() { for (World w : Bukkit.getWorlds()) for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove(); }
    double[] dl(String key, int n) { List<?> l = getConfig().getList(key, List.of()); double[] d = new double[n]; for (int i = 0; i < n && i < l.size(); i++) d[i] = ((Number) l.get(i)).doubleValue(); return d; }
    int sec(String k, int def) { return getConfig().getInt(k, def); }

    // ---------- walkable floor ----------
    static boolean soft(Block b) {
        if (b.isLiquid()) return false;
        String n = b.getType().name();
        return b.isPassable() || n.endsWith("_DOOR") && !n.startsWith("IRON") || n.endsWith("FENCE_GATE") || n.endsWith("CARPET");
    }
    static boolean floor(Block b) {
        String n = b.getType().name();
        return b.getType().isSolid() && !n.endsWith("_FENCE") && !n.endsWith("_WALL") && !n.endsWith("_DOOR") && !n.endsWith("FENCE_GATE") && !n.endsWith("CARPET");
    }
    boolean stand(int x, int y, int z) { return soft(world.getBlockAt(x, y, z)) && soft(world.getBlockAt(x, y + 1, z)) && floor(world.getBlockAt(x, y - 1, z)); }

    /** every standing spot that can be walked to from the start point, inside the bounds */
    List<Location> scan() {
        double[] b = dl("bounds", 6), s = dl("start", 3);
        int sx = (int) Math.floor(s[0]), sz = (int) Math.floor(s[2]);
        List<Location> out = new ArrayList<>();
        ArrayDeque<int[]> q = new ArrayDeque<>(); Set<Long> seen = new HashSet<>();
        for (int r = 0; r <= 6 && q.isEmpty(); r++)
            for (int dx = -r; dx <= r && q.isEmpty(); dx++)
                for (int dz = -r; dz <= r && q.isEmpty(); dz++)
                    for (int y = (int) b[1]; y <= (int) b[1] + 2; y++)
                        if (stand(sx + dx, y, sz + dz)) { q.add(new int[]{sx + dx, y, sz + dz}); seen.add(key(sx + dx, y, sz + dz)); break; }
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!q.isEmpty() && out.size() < 30000) {
            int[] c = q.poll();
            out.add(new Location(world, c[0] + .5, c[1], c[2] + .5));
            for (int[] d : dirs) for (int dy = 1; dy >= -1; dy--) {
                int x = c[0] + d[0], y = c[1] + dy, z = c[2] + d[1];
                if (x < b[0] || x > b[3] || z < b[2] || z > b[5] || y < b[1] || y > b[4]) continue;
                if (seen.contains(key(x, y, z)) || !stand(x, y, z)) continue;
                seen.add(key(x, y, z)); q.add(new int[]{x, y, z}); break;
            }
        }
        return out;
    }
    static long key(int x, int y, int z) { return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF); }

    List<Location> spread(List<Location> all, int n, double min) {
        List<Location> pool = new ArrayList<>(all), got = new ArrayList<>(); Collections.shuffle(pool, rnd);
        for (double m = min; got.size() < n && m >= 0; m -= 4)
            for (Location l : pool) { if (got.size() >= n) break; if (far(got, l, m)) got.add(l); }
        while (got.size() < n) got.add(pool.get(rnd.nextInt(pool.size())));
        return got;
    }
    static boolean far(List<Location> got, Location l, double m) { for (Location o : got) if (o.distance(l) < m) return false; return true; }

    // ---------- player state ----------
    File savedFile(UUID u) { return new File(getDataFolder(), "saved/" + u + ".yml"); }
    boolean elsewhere(UUID u) {
        File plugins = getDataFolder().getParentFile();
        for (String n : new String[]{"SideGames", "ValcrestGames"}) if (new File(plugins, n + "/saved/" + u + ".yml").exists()) return true;
        return false;
    }
    boolean stash(Player p) {
        File f = savedFile(p.getUniqueId());
        if (f.exists()) restore(p);
        YamlConfiguration y = new YamlConfiguration();
        y.set("inv", Arrays.asList(p.getInventory().getContents()));
        y.set("mode", p.getGameMode().name());
        y.set("health", p.getHealth()); y.set("food", p.getFoodLevel());
        y.set("loc", p.getLocation());
        try { y.save(f); } catch (Exception e) { getLogger().warning("save " + p.getName() + ": " + e); p.sendMessage(P + "Could not save your inventory, sitting this one out."); return false; }
        p.closeInventory();
        p.getInventory().clear();
        for (PotionEffect pe : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
        p.setGameMode(GameMode.ADVENTURE);
        p.setFoodLevel(20); p.setFireTicks(0); p.setFallDistance(0);
        return true;
    }
    void restore(Player p) {
        unhide(p.getName());
        File f = savedFile(p.getUniqueId());
        if (!f.exists() || p.isDead()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        List<?> l = y.getList("inv");
        if (l == null) return;
        p.closeInventory();
        for (PotionEffect pe : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
        ItemStack[] it = new ItemStack[p.getInventory().getContents().length];
        for (int i = 0; i < it.length && i < l.size(); i++) it[i] = (ItemStack) l.get(i);
        p.getInventory().setContents(it);
        p.setItemOnCursor(null);
        if (y.get("loc") instanceof Location loc && loc.getWorld() != null) move(p, loc);
        try { p.setGameMode(GameMode.valueOf(y.getString("mode", "SURVIVAL"))); } catch (IllegalArgumentException ignored) {}
        AttributeInstance mh = p.getAttribute(Objects.requireNonNull(Registry.ATTRIBUTE.get(NamespacedKey.minecraft("max_health"))));
        p.setHealth(Math.max(1, Math.min(mh == null ? 20 : mh.getValue(), y.getDouble("health", 20)))); p.setFoodLevel(y.getInt("food", 20));
        p.setFireTicks(0); p.setFallDistance(0);
        f.delete();
    }
    void move(Player p, Location l) { moving.add(p.getUniqueId()); p.teleport(l); moving.remove(p.getUniqueId()); }

    Team team() {
        var sb = Bukkit.getScoreboardManager().getMainScoreboard();
        Team t = sb.getTeam(TEAM);
        if (t == null) t = sb.registerNewTeam(TEAM);
        t.setOption(Team.Option.NAME_TAG_VISIBILITY, Team.OptionStatus.NEVER);
        return t;
    }
    void unhide(String name) { Team t = Bukkit.getScoreboardManager().getMainScoreboard().getTeam(TEAM); if (t != null) t.removeEntry(name); }

    static ItemStack item(Material m, String name, int amount) {
        ItemStack it = new ItemStack(m, amount); ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(ChatColor.GOLD + name); meta.setUnbreakable(true); it.setItemMeta(meta); return it;
    }
    static ItemStack blade() { return item(Material.IRON_SWORD, "Shadow Blade", 1); }
    void giveBow(Player p, String name) {
        p.getInventory().setItem(1, item(Material.BOW, name, 1));
        p.getInventory().setItem(9, new ItemStack(Material.ARROW, 1));
    }
    static void bar(Player p, String s) { p.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, net.md_5.bungee.api.chat.TextComponent.fromLegacyText(s)); }
    static String fmt(long ms) { long s = Math.max(0, ms) / 1000; return (s / 60) + ":" + String.format("%02d", s % 60); }
    void tell(String msg) { if (g == null) return; for (UUID u : g.ps.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) p.sendMessage(P + msg); } }

    // ---------- lobby ----------
    void join(Player p) {
        if (g != null && g.ps.containsKey(p.getUniqueId())) { p.sendMessage(P + "You are already in. /murder leave to step out."); return; }
        if (elsewhere(p.getUniqueId())) { p.sendMessage(P + "Leave your other game first (/leavegame)."); return; }
        if (g != null && g.st == St.RUN) { p.sendMessage(P + "A mystery is under way. Join the next one in a few minutes."); return; }
        if (g == null) g = new Game();
        int max = sec("max-players", 16), min = sec("min-players", 3);
        if (g.ps.size() >= max) { p.sendMessage(P + "The hall is full."); return; }
        g.ps.put(p.getUniqueId(), new Pl(p));
        int n = g.ps.size();
        for (Player q : Bukkit.getOnlinePlayers()) if (!g.ps.containsKey(q.getUniqueId())) q.sendMessage(P + p.getName() + " is waiting for a mystery at the Greenhall. /murder join");
        tell(p.getName() + " joined (" + n + "/" + max + ")." + (n < min ? " It starts by itself at " + min + " players" + (n >= 2 ? ", or /murder start to play now." : ".") : ""));
        if (n >= min && g.lobbyEnd == 0) g.lobbyEnd = System.currentTimeMillis() + sec("lobby-seconds", 30) * 1000L;
    }
    void leave(Player p) {
        if (g == null || !g.ps.containsKey(p.getUniqueId())) { p.sendMessage(P + "You are not in a game."); return; }
        Pl pl = g.ps.remove(p.getUniqueId());
        if (g.st == St.LOBBY) {
            p.sendMessage(P + "You left the queue.");
            if (g.ps.isEmpty()) g = null; else if (g.ps.size() < sec("min-players", 3)) g.lobbyEnd = 0;
            return;
        }
        restore(p); p.sendMessage(P + "You left the mystery.");
        if (pl.role == Role.SHADOW) end(Boolean.FALSE, "The Shadow (" + pl.name + ") fled the hall.");
        else { if (pl.role == Role.WARDEN && !pl.dead) dropBow(g.spots.get(rnd.nextInt(g.spots.size()))); checkEnd(); }
    }

    void start() {
        Game game = g;
        List<Location> spots = scan();
        if (spots.size() < 100) { tell("The hall is not ready. Tell an admin."); getLogger().warning("only " + spots.size() + " walkable spots"); g = null; return; }
        game.spots.addAll(spots);
        List<UUID> bad = new ArrayList<>();
        for (Pl pl : game.ps.values()) { Player p = Bukkit.getPlayer(pl.id); if (p == null || p.isDead() || !stash(p)) bad.add(pl.id); }
        bad.forEach(game.ps::remove);
        if (game.ps.size() < 2) { end(null, "Not enough players."); return; }
        List<Pl> all = new ArrayList<>(game.ps.values()); Collections.shuffle(all, rnd);
        if (all.get(0).id.equals(lastShadow) && rnd.nextInt(3) > 0) Collections.swap(all, 0, 1);
        all.get(0).role = Role.SHADOW; lastShadow = all.get(0).id;
        if (all.size() > 1) all.get(1).role = Role.WARDEN;
        List<Location> at = spread(spots, all.size(), 18);
        Team t = team();
        for (int i = 0; i < all.size(); i++) {
            Pl pl = all.get(i); Player p = Bukkit.getPlayer(pl.id);
            t.addEntry(pl.name);
            move(p, at.get(i));
            p.getInventory().setHeldItemSlot(0);
            if (pl.role == Role.WARDEN) giveBow(p, "Warden's Bow");
            String title = pl.role == Role.SHADOW ? ChatColor.RED + "You are the SHADOW" : pl.role == Role.WARDEN ? ChatColor.AQUA + "You are the WARDEN" : ChatColor.GREEN + "You are a GUEST";
            String sub = pl.role == Role.SHADOW ? "Strike them all down. Do not be seen." : pl.role == Role.WARDEN ? "Find the Shadow and shoot. Do not miss your mark." : "Stay alive. Gather gold to earn a bow.";
            p.sendTitle(title, ChatColor.WHITE + sub, 5, 80, 15);
            p.sendMessage(P + title + ChatColor.WHITE + ". " + sub);
        }
        long now = System.currentTimeMillis();
        game.st = St.RUN; game.startMs = now; game.endMs = now + sec("round-seconds", 300) * 1000L; game.nextToken = now; game.started = all.size();
    }

    // ---------- round ----------
    void tick() {
        tickNo++;
        if (g == null) return;
        boolean second = tickNo % 4 == 0;
        long now = System.currentTimeMillis();
        if (g.st == St.LOBBY) {
            g.ps.keySet().removeIf(u -> Bukkit.getPlayer(u) == null);
            if (g.ps.isEmpty()) { g = null; return; }
            if (g.lobbyEnd == 0) return;
            if (second) for (UUID u : g.ps.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) bar(p, ChatColor.GOLD + "The mystery begins in " + Math.max(0, (g.lobbyEnd - now + 999) / 1000) + "s  (" + g.ps.size() + " players)"); }
            if (now >= g.lobbyEnd) start();
            return;
        }
        if (!g.armed && now - g.startMs >= sec("grace-seconds", 12) * 1000L) {
            g.armed = true;
            for (Pl pl : g.ps.values()) if (pl.role == Role.SHADOW) { Player p = Bukkit.getPlayer(pl.id); if (p != null) { p.getInventory().setItem(2, blade()); p.sendMessage(P + "Your blade is in slot 3. Hold it only when you mean it."); } }
            tell("The lamps flicker. The Shadow is armed.");
        }
        double[] b = dl("bounds", 6);
        for (Pl pl : new ArrayList<>(g.ps.values())) {
            Player p = Bukkit.getPlayer(pl.id);
            if (p == null) continue;
            Location l = p.getLocation();
            double pad = pl.dead ? 12 : 1.5;
            if (!l.getWorld().equals(world) || l.getX() < b[0] - pad || l.getX() > b[3] + 1 + pad || l.getZ() < b[2] - pad || l.getZ() > b[5] + 1 + pad || l.getY() < b[1] - (pl.dead ? 12 : 1.5) || l.getY() > b[4] + (pl.dead ? 20 : 8)) {
                move(p, g.spots.get(rnd.nextInt(g.spots.size())));
                p.sendMessage(P + "Stay inside the Greenhall.");
            }
            if (pl.role != Role.SHADOW && !pl.dead && pl.arrowAt != 0 && now >= pl.arrowAt) { pl.arrowAt = 0; p.getInventory().setItem(9, new ItemStack(Material.ARROW, 1)); }
        }
        g.tokens.removeIf(i -> !i.isValid());
        if (now >= g.nextToken && g.tokens.size() < sec("max-tokens-on-floor", 14)) {
            g.nextToken = now + sec("token-every-seconds", 4) * 1000L;
            Location l = g.spots.get(rnd.nextInt(g.spots.size()));
            g.tokens.add(drop(l, item(Material.GOLD_NUGGET, "Hall Gold", 1)));
        }
        if (g.droppedBow != null && g.droppedBow.isValid() && tickNo % 2 == 0) world.spawnParticle(Particle.END_ROD, g.droppedBow.getLocation().add(0, .6, 0), 3, .2, .4, .2, 0);
        if (second) {
            long left = g.endMs - now;
            long guests = g.ps.values().stream().filter(x -> x.role != Role.SHADOW && !x.dead).count();
            for (Pl pl : g.ps.values()) {
                Player p = Bukkit.getPlayer(pl.id); if (p == null) continue;
                String who = pl.dead ? ChatColor.GRAY + "Ghost" : pl.role == Role.SHADOW ? ChatColor.RED + "Shadow" : pl.role == Role.WARDEN ? ChatColor.AQUA + "Warden" : ChatColor.GREEN + "Guest " + ChatColor.GOLD + pl.tokens + "/" + sec("tokens-for-bow", 5) + " gold";
                String s = who + ChatColor.WHITE + "   alive " + guests + "   time " + fmt(left);
                if (pl.role == Role.SHADOW && !pl.dead && left < 100000) {
                    double best = 1e9; for (Pl o : g.ps.values()) if (o != pl && !o.dead) { Player q = Bukkit.getPlayer(o.id); if (q != null && q.getWorld().equals(p.getWorld())) best = Math.min(best, q.getLocation().distance(p.getLocation())); }
                    if (best < 1e9) s += ChatColor.RED + "   nearest ~" + Math.round(best) + "m";
                }
                bar(p, s);
            }
            if (left <= 0) end(Boolean.FALSE, "Time is up and the hall still stands.");
        }
    }
    Item drop(Location l, ItemStack it) {
        Item i = world.dropItem(l.clone().add(0, .2, 0), it);
        i.setVelocity(new org.bukkit.util.Vector(0, 0, 0)); i.setPersistent(false); i.addScoreboardTag(TAG); i.setUnlimitedLifetime(true); i.setCanMobPickup(false);
        return i;
    }
    void dropBow(Location l) {
        if (g.droppedBow != null) g.droppedBow.remove();
        g.droppedBow = drop(l, item(Material.BOW, "Warden's Bow", 1));
        g.droppedBow.setGlowing(true);
        tell(ChatColor.AQUA + "The Warden's Bow lies on the floor. Any guest may take it.");
    }

    void kill(Pl v, String how) {
        if (v.dead) return;
        v.dead = true; v.arrowAt = 0;
        Player p = Bukkit.getPlayer(v.id);
        if (p != null) {
            Location at = p.getLocation();
            world.spawnParticle(Particle.SMOKE, at.clone().add(0, 1, 0), 40, .3, .5, .3, .02);
            world.playSound(at, Sound.ENTITY_PLAYER_DEATH, 1f, 1f);
            p.getInventory().clear();
            p.setGameMode(GameMode.SPECTATOR);
            p.sendTitle(ChatColor.RED + "You fell", ChatColor.WHITE + how, 5, 60, 10);
            p.sendMessage(P + "You are a ghost now. Watch, but only ghosts can hear you. /murder leave to go.");
            if (v.role == Role.WARDEN) dropBow(at);
        }
    }
    void checkEnd() {
        if (g == null || g.st != St.RUN) return;
        boolean shadow = false; int others = 0;
        for (Pl pl : g.ps.values()) { if (pl.dead) continue; if (pl.role == Role.SHADOW) shadow = true; else others++; }
        if (!shadow) end(Boolean.FALSE, "The Shadow is gone.");
        else if (others == 0) end(Boolean.TRUE, "No one is left in the hall.");
    }
    /** shadowWins: null = called off */
    void end(Boolean shadowWins, String why) {
        if (g == null) return;
        Game game = g; g = null;
        for (Item i : game.tokens) i.remove();
        if (game.droppedBow != null) game.droppedBow.remove();
        for (Entity e : world.getEntities()) if (e.getScoreboardTags().contains(TAG)) e.remove();
        Pl shadow = game.ps.values().stream().filter(x -> x.role == Role.SHADOW).findFirst().orElse(null);
        boolean played = game.st == St.RUN && shadowWins != null;
        for (Pl pl : game.ps.values()) {
            Player p = Bukkit.getPlayer(pl.id);
            if (game.st == St.RUN && p != null) restore(p);
            unhide(pl.name);
            if (p == null) continue;
            p.sendMessage(P + why);
            if (!played) continue;
            boolean won = (pl.role == Role.SHADOW) == shadowWins;
            p.sendTitle(shadowWins ? ChatColor.RED + "The Shadow wins" : ChatColor.GREEN + "The guests win", shadow == null ? "" : ChatColor.WHITE + "The Shadow was " + shadow.name, 5, 70, 20);
            if (shadow != null) p.sendMessage(P + "The Shadow was " + shadow.name + ".");
            if (won) p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f);
        }
        if (!played) return;
        for (Pl pl : game.ps.values()) {
            String k = "players." + pl.id;
            rec.set(k + ".name", pl.name); rec.set(k + ".games", rec.getInt(k + ".games") + 1);
            if ((pl.role == Role.SHADOW) == shadowWins) {
                rec.set(k + ".wins", rec.getInt(k + ".wins") + 1);
                if (pl.role == Role.SHADOW) rec.set(k + ".shadow-wins", rec.getInt(k + ".shadow-wins") + 1);
                Player p = Bukkit.getPlayer(pl.id);
                if (p != null) for (String c : getConfig().getStringList("win-commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
            }
        }
        try { rec.save(recFile); } catch (Exception e) { getLogger().warning("records: " + e); }
    }

    // ---------- commands ----------
    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        boolean admin = s.isOp();
        if (admin && sub.equals("check")) { List<Location> l = scan(); s.sendMessage("walkable spots: " + l.size() + (l.isEmpty() ? "" : " x " + l.stream().mapToInt(Location::getBlockX).min().getAsInt() + ".." + l.stream().mapToInt(Location::getBlockX).max().getAsInt() + " z " + l.stream().mapToInt(Location::getBlockZ).min().getAsInt() + ".." + l.stream().mapToInt(Location::getBlockZ).max().getAsInt())); return true; }
        if (admin && sub.equals("sign")) { s.sendMessage(placeSign()); return true; }
        if (admin && sub.equals("stop")) { end(null, "The mystery was stopped."); s.sendMessage(P + "stopped"); return true; }
        if (admin && sub.equals("reload")) { reloadConfig(); s.sendMessage(P + "reloaded"); return true; }
        if (sub.equals("top")) {
            List<Map.Entry<String, Integer>> l = new ArrayList<>();
            var sec = rec.getConfigurationSection("players");
            if (sec != null) for (String u : sec.getKeys(false)) l.add(Map.entry(sec.getString(u + ".name", "?"), sec.getInt(u + ".wins")));
            l.sort((x, y) -> y.getValue() - x.getValue());
            s.sendMessage(P + (l.isEmpty() ? "No mysteries solved yet." : "Most wins:"));
            for (int i = 0; i < Math.min(5, l.size()); i++) s.sendMessage(" " + (i + 1) + ". " + l.get(i).getKey() + " " + l.get(i).getValue());
            return true;
        }
        if (!(s instanceof Player p)) { s.sendMessage("check | sign | stop | reload | top"); return true; }
        switch (sub) {
            case "join" -> join(p);
            case "leave" -> leave(p);
            case "start" -> {
                if (g == null || !g.ps.containsKey(p.getUniqueId())) p.sendMessage(P + "Join first: /murder join");
                else if (g.st != St.LOBBY) p.sendMessage(P + "Already running.");
                else if (g.ps.size() < 2) p.sendMessage(P + "You need at least one other player.");
                else { g.lobbyEnd = System.currentTimeMillis() + 5000; tell("Starting in 5 seconds."); }
            }
            case "me" -> p.sendMessage(P + "Games " + rec.getInt("players." + p.getUniqueId() + ".games") + ", wins " + rec.getInt("players." + p.getUniqueId() + ".wins") + ", wins as the Shadow " + rec.getInt("players." + p.getUniqueId() + ".shadow-wins"));
            default -> p.sendMessage(P + "One Shadow, one Warden, the rest are guests. /murder join | start | leave | top | me");
        }
        return true;
    }
    String placeSign() {
        double[] d = dl("sign", 3); int x = (int) d[0], z = (int) d[2];
        for (int y = (int) d[1] - 3; y <= (int) d[1] + 4; y++) {
            Block at = world.getBlockAt(x, y, z), below = world.getBlockAt(x, y - 1, z);
            boolean mine = at.getState() instanceof Sign old && old.getSide(Side.FRONT).getLine(0).contains("Murder");
            if (!mine && !(at.getType().isAir() && world.getBlockAt(x, y + 1, z).getType().isAir() && floor(below))) continue;
            at.setType(Material.OAK_SIGN, false);
            Sign sg = (Sign) at.getState();
            for (Side side : Side.values()) { var f = sg.getSide(side); f.setLine(0, "[Murder Mystery]"); f.setLine(1, "The Greenhall"); f.setLine(3, "right-click"); }
            sg.setWaxed(true); sg.update(true, false);
            return "sign at " + x + " " + y + " " + z;
        }
        return "no free spot at " + x + " " + z;
    }

    // ---------- events ----------
    Pl playing(Entity e) { if (g == null || g.st != St.RUN || !(e instanceof Player)) return null; return g.ps.get(e.getUniqueId()); }

    @EventHandler public void onJoin(PlayerJoinEvent e) { Bukkit.getScheduler().runTaskLater(this, () -> { if (playing(e.getPlayer()) == null) restore(e.getPlayer()); }, 20); }
    @EventHandler public void onRespawn(PlayerRespawnEvent e) { Bukkit.getScheduler().runTaskLater(this, () -> { if (playing(e.getPlayer()) == null) restore(e.getPlayer()); }, 10); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { if (g != null && g.ps.containsKey(e.getPlayer().getUniqueId())) leave(e.getPlayer()); }

    @EventHandler(priority = EventPriority.LOW) public void onSwing(PrePlayerAttackEntityEvent e) {
        Pl a = playing(e.getPlayer()); if (a == null) return;
        e.setCancelled(true);
        Pl v = playing(e.getAttacked());
        long now = System.currentTimeMillis();
        if (v == null || a.dead || v.dead || a.role != Role.SHADOW || !g.armed || now < a.killAt) return;
        if (e.getPlayer().getInventory().getItemInMainHand().getType() != Material.IRON_SWORD) return;
        a.killAt = now + sec("kill-cooldown-seconds", 4) * 1000L;
        e.getPlayer().setCooldown(Material.IRON_SWORD, sec("kill-cooldown-seconds", 4) * 20);
        kill(v, "The Shadow found you.");
        checkEnd();
    }
    @EventHandler public void onShoot(EntityShootBowEvent e) {
        Pl s = playing(e.getEntity()); if (s == null) return;
        s.arrowAt = s.role == Role.WARDEN ? System.currentTimeMillis() + sec("arrow-seconds", 6) * 1000L : 0;
        e.getProjectile().addScoreboardTag(TAG); e.getProjectile().setPersistent(false);
        if (e.getProjectile() instanceof AbstractArrow ar) ar.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
    }
    @EventHandler public void onHit(ProjectileHitEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        Entity hit = e.getHitEntity();
        if (hit == null) { e.getEntity().remove(); return; }
        e.setCancelled(true); e.getEntity().remove();
        if (g == null || !(e.getEntity().getShooter() instanceof Player sp)) return;
        Pl s = playing(sp), v = playing(hit);
        if (s == null || v == null || s == v || v.dead) return;
        if (v.role == Role.SHADOW) { kill(v, "An arrow found you."); tell(ChatColor.GREEN + s.name + " struck down the Shadow!"); }
        else {
            kill(v, s.name + " mistook you for the Shadow.");
            kill(s, "You shot an innocent guest.");
        }
        checkEnd();
    }
    @EventHandler public void onPickup(EntityPickupItemEvent e) {
        Item i = e.getItem();
        if (!i.getScoreboardTags().contains(TAG)) { if (playing(e.getEntity()) != null) e.setCancelled(true); return; }
        e.setCancelled(true);
        Pl pl = playing(e.getEntity());
        if (pl == null || pl.dead || pl.role != Role.GUEST) return;
        Player p = (Player) e.getEntity();
        if (i.equals(g.droppedBow)) {
            i.remove(); g.droppedBow = null; pl.role = Role.WARDEN; giveBow(p, "Warden's Bow");
            tell(ChatColor.AQUA + "Someone has taken up the Warden's Bow."); p.sendTitle(ChatColor.AQUA + "You are the WARDEN", "", 5, 40, 10);
            return;
        }
        if (i.getItemStack().getType() != Material.GOLD_NUGGET) return;
        i.remove(); pl.tokens++; p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
        if (pl.tokens >= sec("tokens-for-bow", 5)) {
            pl.tokens = 0; giveBow(p, "Guest's Bow"); p.sendMessage(P + "You earned a bow and one arrow. Be sure before you shoot.");
        }
    }
    @EventHandler public void onDamage(EntityDamageEvent e) { if (playing(e.getEntity()) != null) e.setCancelled(true); }
    @EventHandler public void onFood(FoodLevelChangeEvent e) { if (playing(e.getEntity()) != null) e.setCancelled(true); }
    @EventHandler public void onDrop(PlayerDropItemEvent e) { if (playing(e.getPlayer()) != null) e.setCancelled(true); }
    @EventHandler public void onSwap(PlayerSwapHandItemsEvent e) { if (playing(e.getPlayer()) != null) e.setCancelled(true); }
    @EventHandler public void onOpen(InventoryOpenEvent e) { if (playing(e.getPlayer()) != null) e.setCancelled(true); }
    @EventHandler public void onBreak(BlockBreakEvent e) { if (playing(e.getPlayer()) != null) e.setCancelled(true); }
    @EventHandler public void onPlace(BlockPlaceEvent e) { if (playing(e.getPlayer()) != null) e.setCancelled(true); }
    @EventHandler public void onEntityUse(PlayerInteractEntityEvent e) { if (playing(e.getPlayer()) != null) e.setCancelled(true); }

    @EventHandler public void onUse(PlayerInteractEvent e) {
        Player p = e.getPlayer(); Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (playing(p) != null) {
            String n = b.getType().name();
            if (!(n.endsWith("_DOOR") || n.endsWith("FENCE_GATE") || n.endsWith("_TRAPDOOR"))) e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            return;
        }
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        if (b.getState() instanceof Sign s && ChatColor.stripColor(s.getSide(Side.FRONT).getLine(0)).equalsIgnoreCase("[Murder Mystery]")) { e.setCancelled(true); join(p); }
    }
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true) public void onTeleport(PlayerTeleportEvent e) {
        Pl pl = playing(e.getPlayer());
        if (pl == null || pl.dead || moving.contains(pl.id)) return;
        var c = e.getCause();
        if (c == PlayerTeleportEvent.TeleportCause.COMMAND || c == PlayerTeleportEvent.TeleportCause.PLUGIN) { e.setCancelled(true); e.getPlayer().sendMessage(P + "No leaving mid-mystery. /murder leave first."); }
    }
    @EventHandler public void onCommandPre(PlayerCommandPreprocessEvent e) {
        if (g != null && g.ps.containsKey(e.getPlayer().getUniqueId()) && e.getMessage().equalsIgnoreCase("/leavegame")) { e.setCancelled(true); leave(e.getPlayer()); }
    }
    @EventHandler(ignoreCancelled = true) @SuppressWarnings("deprecation") public void onChat(AsyncPlayerChatEvent e) {
        Game game = g; if (game == null || game.st != St.RUN) return;
        Pl pl = game.ps.get(e.getPlayer().getUniqueId());
        if (pl == null || !pl.dead) return;
        e.getRecipients().removeIf(r -> { Pl o = game.ps.get(r.getUniqueId()); return o == null || !o.dead; });
        e.setFormat(ChatColor.GRAY + "[ghost] %s: %s");
    }
}
