package realmcheck;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import realmcheck.StoryWalk.Chapter;
import realmcheck.StoryWalk.F;

/** Read-only health check of the whole server: plugins, warps, zones, hub, story spots and the campaign chain. Changes nothing but its own folder. */
public final class RealmCheck extends JavaPlugin implements Listener {
    static final int OK = 0, WARN = 1, FAIL = 2;
    private volatile int lastFails = -1, lastWarns; private volatile String lastWhen = ""; private volatile boolean running;
    private volatile StoryWalk lastWalk; private volatile List<String> lastLines = List.of();

    static final class Spot { String what; double x, y, z; int kind; int[] box; }   // kind 0 stand, 1 container, 2 click box
    final class Run {
        final List<F> f = Collections.synchronizedList(new ArrayList<>()); final List<Spot> spots = new ArrayList<>(); final CommandSender to;
        List<String> pluginsOn = new ArrayList<>(), warps = new ArrayList<>(), regions = new ArrayList<>(); List<Chapter> chapters = new ArrayList<>(); StoryWalk walk;
        Map<String, double[]> regionBox = new LinkedHashMap<>(); Map<String, Integer> played = new HashMap<>(); Set<String> storyCmds = new LinkedHashSet<>();
        Run(CommandSender to) { this.to = to; }
        void add(int lvl, String sec, String text) { f.add(new F(lvl, sec, text)); }
    }

    @Override public void onEnable() {
        saveDefaultConfig(); Bukkit.getPluginManager().registerEvents(this, this);
        long delay = 20L * getConfig().getLong("startup-delay-seconds", 60), every = 20L * 3600L * Math.max(1, getConfig().getLong("every-hours", 24));
        Bukkit.getScheduler().runTaskTimer(this, () -> start(null), delay, every);
    }

    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer(); if (!p.hasPermission("realmcheck.admin") || !getConfig().getBoolean("tell-ops-on-login", true)) return;
        Bukkit.getScheduler().runTaskLater(this, () -> { if (!p.isOnline() || lastFails <= 0) return;
            p.sendMessage(Component.text("Realm check: " + lastFails + (lastFails == 1 ? " thing needs" : " things need") + " a look (checked " + lastWhen + "). Type /realmcheck.", NamedTextColor.RED)); }, 100L);
    }

    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "run" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "run" -> { if (running) s.sendMessage("A check is already running."); else { s.sendMessage(Component.text("Checking the realm...", NamedTextColor.GRAY)); start(s); } }
            case "last" -> { if (lastLines.isEmpty()) s.sendMessage("No check has run yet."); else show(s, lastLines); }
            case "story" -> { StoryWalk w = lastWalk; if (w == null) { s.sendMessage("Run /realmcheck first."); break; }
                s.sendMessage(Component.text("The campaign, step by step, as a new player would meet it:", NamedTextColor.GOLD)); int from = 0;
                if (a.length > 1) try { from = Math.max(0, w.trace.size() - Integer.parseInt(a[1])); } catch (NumberFormatException ignored) { }
                for (int i = from; i < w.trace.size(); i++) s.sendMessage(Component.text(" " + w.trace.get(i), NamedTextColor.GRAY)); }
            case "baseline" -> { new File(getDataFolder(), "baseline.yml").delete(); s.sendMessage("Baseline cleared. The next check records what exists now as the new normal."); }
            case "goto" -> jump(s, a);
            default -> s.sendMessage("/realmcheck (run now) | last | story [lines] | goto <player> <chapter> confirm | baseline");
        }
        return true;
    }

    // ---------------------------------------------------------------- the check
    private void start(CommandSender to) {
        if (running) return; running = true; Run r = new Run(to);
        try { for (Plugin p : Bukkit.getPluginManager().getPlugins()) { if (p.isEnabled()) r.pluginsOn.add(p.getName()); else r.add(FAIL, "Plugins", p.getName() + " is installed but did not start."); } }
        catch (Throwable t) { r.add(FAIL, "Plugins", "Could not list plugins: " + t); }
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try { files(r); } catch (Throwable t) { r.add(FAIL, "Realm check", "The check itself hit an error while reading files: " + t); getLogger().log(java.util.logging.Level.WARNING, "files", t); }
            Bukkit.getScheduler().runTask(this, () -> { try { world(r); } catch (Throwable t) { r.add(FAIL, "Realm check", "The check itself hit an error: " + t); getLogger().log(java.util.logging.Level.WARNING, "world", t); finish(r); } });
        });
    }
    private File plugins() { return getDataFolder().getParentFile(); }
    private static YamlConfiguration yaml(File f) throws Exception { YamlConfiguration y = new YamlConfiguration(); y.load(f); return y; }
    private boolean matches(List<String> pats, String name) { for (String p : pats) { if (p.endsWith("*") ? name.startsWith(p.substring(0, p.length() - 1)) : p.equalsIgnoreCase(name)) return true; } return false; }

    /** Everything that only reads files. Runs off the main thread. */
    private void files(Run r) throws Exception {
        File pl = plugins(); codeWithQuestFlag.clear(); hubUnlocks.clear();
        // plugins
        for (String want : getConfig().getStringList("expect-plugins")) if (!r.pluginsOn.contains(want)) r.add(FAIL, "Plugins", want + " should be running and is not.");
        File upd = new File(pl, "update"); String[] waiting = upd.isDirectory() ? upd.list((d, n) -> n.endsWith(".jar")) : null;
        if (waiting != null && waiting.length > 0) r.add(WARN, "Plugins", "Waiting for a restart to load: " + String.join(", ", waiting));
        r.add(OK, "Plugins", r.pluginsOn.size() + " plugins running.");

        // what other plugins report into the story or the Chronicle (their settings files and their code)
        Map<String, String> extFlags = new HashMap<>(); Set<String> extShards = new HashSet<>(); Set<String> shardIds = new LinkedHashSet<>(), autoShards = new HashSet<>(), gates = new LinkedHashSet<>();
        File chron = new File(pl, "Chronicle/config.yml");
        if (chron.isFile()) { try { for (Map<?, ?> m : yaml(chron).getMapList("shards")) { String id = String.valueOf(m.get("id")); shardIds.add(id); if (Boolean.TRUE.equals(m.get("auto"))) autoShards.add(id); } } catch (Exception e) { r.add(FAIL, "Chronicle", "Chronicle's settings cannot be read: " + e.getMessage()); } }
        else r.add(FAIL, "Chronicle", "Chronicle's settings file is missing.");
        Pattern qf = Pattern.compile("quest flag \\S+ ([A-Za-z0-9_]+)"), cs = Pattern.compile("chronicle admin shard \\S+ ([a-z0-9_-]+)");
        File[] dirs = pl.listFiles(File::isDirectory);
        if (dirs != null) for (File d : dirs) { if (d.getName().equals("RealmStory") || d.getName().equals("RealmCheck")) continue; File[] ys = d.listFiles((x, n) -> n.endsWith(".yml") || n.endsWith(".yaml")); if (ys == null) continue;
            for (File y : ys) { if (y.length() > 600_000) continue; String txt = Files.readString(y.toPath(), StandardCharsets.ISO_8859_1);
                Matcher m = qf.matcher(txt); while (m.find()) extFlags.putIfAbsent(m.group(1), d.getName()); m = cs.matcher(txt); while (m.find()) extShards.add(m.group(1)); } }
        File[] jars = pl.listFiles((x, n) -> n.endsWith(".jar"));
        if (jars != null) for (File j : jars) { if (j.length() > 4_000_000 || j.getName().startsWith("RealmCheck") || j.getName().startsWith("RealmStory")) continue;
            try (ZipFile z = new ZipFile(j)) { StringBuilder sb = new StringBuilder(); for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) { ZipEntry ze = en.nextElement(); if (!ze.getName().endsWith(".class") || ze.getSize() > 2_000_000) continue; sb.append(new String(z.getInputStream(ze).readAllBytes(), StandardCharsets.ISO_8859_1)); }
                String code = sb.toString(); String nm = j.getName().replaceAll("-[0-9.]+\\.jar$", "");
                if (code.contains("chronicle admin shard")) for (String id : shardIds) if (code.contains(id)) extShards.add(id);
                if (code.contains("quest flag")) codeWithQuestFlag.put(nm, code);
            } catch (Exception ignored) { } }

        // hub gates
        File hub = new File(pl, "CrownHub/config.yml"); YamlConfiguration hubCfg = null;
        if (hub.isFile()) { try { hubCfg = yaml(hub); ConfigurationSection g = hubCfg.getConfigurationSection("gates"); if (g != null) gates.addAll(g.getKeys(false)); } catch (Exception e) { r.add(FAIL, "Nether hub", "The hub's settings cannot be read: " + e.getMessage()); } }
        else r.add(FAIL, "Nether hub", "The hub's settings file is missing.");

        // chapters from our own list
        for (Map<?, ?> m : getConfig().getMapList("chapters")) { Chapter ch = new Chapter(); ch.n = ((Number) m.get("n")).intValue(); ch.id = String.valueOf(m.get("id")); ch.name = String.valueOf(m.get("name"));
            ch.shardFlag = m.get("shard-flag") == null ? "shard" + ch.n : String.valueOf(m.get("shard-flag")); ch.doneFlag = m.get("done-flag") == null ? "ch" + ch.n + "_done" : String.valueOf(m.get("done-flag"));
            ch.nextGate = m.get("next-gate") == null ? "" : String.valueOf(m.get("next-gate")); ch.game = m.get("game") == null ? "" : String.valueOf(m.get("game")); r.chapters.add(ch); }
        for (Chapter ch : r.chapters) { if (!shardIds.isEmpty() && !shardIds.contains(ch.id)) r.add(FAIL, "Chronicle", "The Chronicle has no shard called \"" + ch.id + "\" (chapter " + ch.n + ").");
            if (!ch.game.isEmpty() && !r.pluginsOn.contains(ch.game)) r.add(FAIL, "Campaign", "Chapter " + ch.n + " (" + ch.name + ") needs the " + ch.game + " plugin, which is not running."); }

        // the story
        File story = new File(pl, "RealmStory/config.yml"); StoryWalk w = null;
        if (!story.isFile()) r.add(FAIL, "Story", "The story's settings file is missing.");
        else try { YamlConfiguration sc = yaml(story);
            // flags the story hears from outside: also look for them in other plugins' code
            ConfigurationSection of = sc.getConfigurationSection("on-flag");
            if (of != null) for (String fl : of.getKeys(false)) if (!extFlags.containsKey(fl)) for (Map.Entry<String, String> e : codeWithQuestFlag.entrySet()) if (e.getValue().contains(fl)) extFlags.put(fl, e.getKey());
            w = new StoryWalk(sc, extFlags, autoShards); w.setOutsideShards(extShards); w.run(r.chapters, shardIds, gates); r.walk = w; r.f.addAll(w.findings); r.storyCmds.addAll(w.commandsUsed);
            String world = sc.getString("world", "world");
            for (Map.Entry<String, double[]> e : w.characterSpots.entrySet()) spot(r, 0, "Character " + e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2], null);
            for (int[] c : w.containerSpots) spot(r, 1, "Story container", c[0], c[1], c[2], null);
            for (int[] b : w.clickBoxes) spot(r, 2, "Story click spot", b[0], b[1], b[2], b);
            ConfigurationSection fj = sc.getConfigurationSection("first-join"); if (fj != null) spot(r, 0, "New player arrival point", fj.getDouble("x"), fj.getDouble("y"), fj.getDouble("z"), null);
            for (String wf : w.watchFiles) { String owner = wf.replaceAll("/.*", ""); if (!r.pluginsOn.contains(owner)) r.add(FAIL, "Story", "The story listens to " + owner + " for a win, but " + owner + " is not running."); }
            r.add(OK, "Story", w.characterSpots.size() + " characters, " + w.containerSpots.size() + " private containers, " + w.clickBoxes.size() + " click spots read from the story.");
        } catch (Exception e) { r.add(FAIL, "Story", "The story's settings cannot be read (a typo breaks the whole story): " + String.valueOf(e.getMessage()).split("\n")[0]); }

        // who has really played what (people the test jump moved are left out)
        File pdir = new File(pl, "RealmStory/players"); Set<String> jumped = new HashSet<>(YamlConfiguration.loadConfiguration(new File(getDataFolder(), "jumped.yml")).getStringList("players"));
        File[] pfs = pdir.listFiles((x, n) -> n.endsWith(".yml"));
        if (pfs != null) for (File pf : pfs) { if (jumped.contains(pf.getName().replace(".yml", ""))) continue; try { List<String> fl = yaml(pf).getStringList("flags"); for (Chapter ch : r.chapters) if (fl.contains(ch.shardFlag)) r.played.merge(ch.id, 1, Integer::sum); } catch (Exception ignored) { } }

        // warps
        File wd = new File(pl, "Essentials/warps"); File[] wfs = wd.listFiles((x, n) -> n.endsWith(".yml")); Set<String> warpNames = new LinkedHashSet<>();
        if (wfs == null) r.add(FAIL, "Warps", "The warps folder is missing.");
        else { for (File wf : wfs) { try { YamlConfiguration y = yaml(wf); String name = y.getString("name", wf.getName().replace(".yml", "")).toLowerCase(Locale.ROOT); warpNames.add(name);
                    String wn = y.getString("world-name", "world"); if (wn.equals(getConfig().getString("world", "world"))) spot(r, 0, "Warp " + name, y.getDouble("x"), y.getDouble("y"), y.getDouble("z"), null);
                } catch (Exception e) { r.add(FAIL, "Warps", "Warp file " + wf.getName() + " cannot be read."); } }
            r.add(OK, "Warps", warpNames.size() + " warps exist."); }
        r.warps.addAll(warpNames);
        if (w != null) for (String g : w.warpsGranted) if (!warpNames.contains(g.toLowerCase(Locale.ROOT))) r.add(FAIL, "Warps", "The story unlocks warp \"" + g + "\", but that warp does not exist.");
        if (hubCfg != null) { ConfigurationSection g = hubCfg.getConfigurationSection("gates"); if (g != null) for (String k : g.getKeys(false)) { String wp = g.getString(k + ".warp"); if (wp != null && !warpNames.contains(wp.toLowerCase(Locale.ROOT))) r.add(FAIL, "Nether hub", "Hub gate \"" + k + "\" leads to warp \"" + wp + "\", which does not exist."); }
            r.add(OK, "Nether hub", gates.size() + " gates set up."); 
            if (g != null) for (String k : g.getKeys(false)) { String uw = g.getString(k + ".unlocks-warp"); if (uw != null) hubUnlocks.add(uw.toLowerCase(Locale.ROOT)); } }

        // zones
        File rg = new File(pl, "WorldGuard/worlds/" + getConfig().getString("world", "world") + "/regions.yml");
        if (!rg.isFile()) r.add(FAIL, "Zones", "The protected zones file is missing.");
        else try { ConfigurationSection rs = yaml(rg).getConfigurationSection("regions"); int n = 0; List<String> mobsOk = getConfig().getStringList("zones-with-mobs");
            if (rs != null) for (String k : rs.getKeys(false)) { if (k.startsWith("__")) continue; n++; r.regions.add(k); ConfigurationSection z = rs.getConfigurationSection(k); if (z == null) continue;
                ConfigurationSection mn = z.getConfigurationSection("min"), mx = z.getConfigurationSection("max"); if (mn != null && mx != null) r.regionBox.put(k, new double[] { mn.getDouble("x"), mn.getDouble("z"), mx.getDouble("x"), mx.getDouble("z") });
                if (z.contains("parent")) continue;   // a child zone takes its rules from its parent
                ConfigurationSection fl = z.getConfigurationSection("flags"); boolean deny = fl != null && ("deny".equalsIgnoreCase(fl.getString("mob-spawning")) || fl.contains("deny-spawn"));
                if (!deny && z.getInt("priority", 0) < 10 && !matches(mobsOk, k)) r.add(WARN, "Zones", "Zone \"" + k + "\" does not stop monsters from spawning.");
                if (fl == null || !"deny".equalsIgnoreCase(fl.getString("build"))) { if (z.getInt("priority", 0) < 10 && !matches(mobsOk, k)) r.add(WARN, "Zones", "Zone \"" + k + "\" does not stop players from breaking blocks."); } }
            r.add(OK, "Zones", n + " protected zones exist.");
            if (w != null) for (Map.Entry<String, double[]> e : w.characterSpots.entrySet()) { boolean in = false; for (double[] b : r.regionBox.values()) if (e.getValue()[0] >= b[0] && e.getValue()[0] <= b[2] + 1 && e.getValue()[2] >= b[1] && e.getValue()[2] <= b[3] + 1) { in = true; break; }
                if (!in) r.add(WARN, "Zones", "Character " + e.getKey() + " stands outside every protected zone (players could build around them, monsters can spawn)."); }
        } catch (Exception e) { r.add(FAIL, "Zones", "The protected zones file cannot be read: " + String.valueOf(e.getMessage()).split("\n")[0]); }

        // compared with last time
        File bf = new File(getDataFolder(), "baseline.yml"); YamlConfiguration b = YamlConfiguration.loadConfiguration(bf);
        diff(r, b, "plugins", r.pluginsOn, "Plugins", "Plugin"); diff(r, b, "warps", r.warps, "Warps", "Warp"); diff(r, b, "zones", r.regions, "Zones", "Zone");
        b.save(bf);
    }
    private final Map<String, String> codeWithQuestFlag = new HashMap<>(); private final Set<String> hubUnlocks = new HashSet<>();
    private void diff(Run r, YamlConfiguration b, String key, List<String> now, String sec, String word) {
        Set<String> all = new TreeSet<>(b.getStringList(key)); for (String was : all) if (!now.contains(was)) r.add(FAIL, sec, word + " \"" + was + "\" was here at an earlier check and is gone now.");
        all.addAll(now); b.set(key, new ArrayList<>(all));
    }
    private void spot(Run r, int kind, String what, double x, double y, double z, int[] box) { Spot s = new Spot(); s.kind = kind; s.what = what; s.x = x; s.y = y; s.z = z; s.box = box; r.spots.add(s); }

    /** Main thread: things that need the live server. */
    private void world(Run r) {
        // console commands the story runs
        for (String c : r.storyCmds) if (Bukkit.getCommandMap().getCommand(c) == null) r.add(FAIL, "Story", "The story runs the console command \"" + c + "\", which no plugin provides.");
        // warp locks
        Map<String, Boolean> lp = lpDefault(r); List<String> open = getConfig().getStringList("open-warps"), admin = getConfig().getStringList("admin-warps"), other = getConfig().getStringList("earned-elsewhere");
        if (lp != null) { int locked = 0; Set<String> granted = new HashSet<>(); if (r.walk != null) for (String g : r.walk.warpsGranted) granted.add(g.toLowerCase(Locale.ROOT)); granted.addAll(hubUnlocks);
            for (String wn : r.warps) { Boolean v = lp.get("essentials.warps." + wn);
                if (v == null || v) { if (!matches(open, wn)) r.add(FAIL, "Warps", "Warp \"" + wn + "\" is open to every player without being earned."); continue; }
                locked++; if (!granted.contains(wn) && !matches(admin, wn) && !matches(other, wn)) r.add(WARN, "Warps", "Warp \"" + wn + "\" is locked, and nothing in the story unlocks it for players."); }
            r.add(OK, "Warps", locked + " warps are locked until earned."); }
        World w = Bukkit.getWorld(getConfig().getString("world", "world"));
        if (w == null) { r.add(FAIL, "World", "The world is not loaded."); finish(r); return; }
        Map<Long, CompletableFuture<org.bukkit.Chunk>> need = new LinkedHashMap<>();
        for (Spot s : r.spots) { int cx = (int) Math.floor(s.x) >> 4, cz = (int) Math.floor(s.z) >> 4; long key = ((long) cx << 32) ^ (cz & 0xffffffffL); if (!need.containsKey(key)) need.put(key, w.getChunkAtAsync(cx, cz, false)); }
        AtomicBoolean done = new AtomicBoolean();
        Runnable after = () -> { if (!done.compareAndSet(false, true)) return; try { blocks(r, w); } catch (Throwable t) { r.add(FAIL, "Realm check", "The check itself hit an error while looking at blocks: " + t); } finish(r); };
        CompletableFuture.allOf(need.values().toArray(new CompletableFuture[0])).whenComplete((v, t) -> Bukkit.getScheduler().runTask(this, after));
        Bukkit.getScheduler().runTaskLater(this, () -> { if (!done.get()) { r.add(WARN, "World", "Some places took too long to load and were not looked at."); after.run(); } }, 20L * 90);
    }
    private Map<String, Boolean> lpDefault(Run r) {
        Plugin lp = Bukkit.getPluginManager().getPlugin("LuckPerms"); if (lp == null || !lp.isEnabled()) { r.add(FAIL, "Warps", "LuckPerms is not running, so warp locks cannot work."); return null; }
        try { ClassLoader cl = lp.getClass().getClassLoader(); Object api = Class.forName("net.luckperms.api.LuckPermsProvider", true, cl).getMethod("get").invoke(null);
            Object gm = Class.forName("net.luckperms.api.LuckPerms", true, cl).getMethod("getGroupManager").invoke(api);
            Object g = Class.forName("net.luckperms.api.model.group.GroupManager", true, cl).getMethod("getGroup", String.class).invoke(gm, "default");
            Collection<?> nodes = (Collection<?>) Class.forName("net.luckperms.api.model.PermissionHolder", true, cl).getMethod("getNodes").invoke(g);
            Class<?> nc = Class.forName("net.luckperms.api.node.Node", true, cl); Map<String, Boolean> out = new HashMap<>();
            for (Object n : nodes) out.put(String.valueOf(nc.getMethod("getKey").invoke(n)).toLowerCase(Locale.ROOT), (Boolean) nc.getMethod("getValue").invoke(n));
            return out;
        } catch (Throwable t) { r.add(WARN, "Warps", "Could not read the warp locks from LuckPerms (" + t.getClass().getSimpleName() + "). Locks were not checked."); return null; }
    }
    private void blocks(Run r, World w) {
        int stand = 0, cont = 0, click = 0;
        for (Spot s : r.spots) { int x = (int) Math.floor(s.x), y = (int) Math.floor(s.y), z = (int) Math.floor(s.z); String at = " (" + x + " " + y + " " + z + ")";
            if (!w.isChunkGenerated(x >> 4, z >> 4)) { r.add(FAIL, "World", s.what + " is in land that does not exist yet" + at + "."); continue; }
            if (s.kind == 1) { Block b = w.getBlockAt(x, y, z); if (b.getState() instanceof Container) cont++; else r.add(FAIL, "World", s.what + at + " should be a chest or barrel, but there is " + b.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ') + " there."); }
            else if (s.kind == 2) { boolean any = false; int[] b = s.box; int vol = 0;
                for (int bx = Math.min(b[0], b[3]); bx <= Math.max(b[0], b[3]) && !any; bx++) for (int by = Math.min(b[1], b[4]); by <= Math.max(b[1], b[4]) && !any; by++) for (int bz = Math.min(b[2], b[5]); bz <= Math.max(b[2], b[5]) && !any; bz++) { if (++vol > 400) { any = true; break; } if (!w.getBlockAt(bx, by, bz).getType().isAir()) any = true; }
                if (any) click++; else r.add(FAIL, "World", s.what + at + " is empty air. There is nothing there for a player to click."); }
            else { Block feet = w.getBlockAt(x, y, z), head = w.getBlockAt(x, y + 1, z); boolean ground = false; for (int d = 1; d <= 3; d++) if (!w.getBlockAt(x, y - d, z).isPassable()) ground = true;
                boolean warp = s.what.startsWith("Warp ");
                if (feet.getType().isSolid() && feet.getType().isOccluding() || head.getType().isOccluding()) r.add(WARN, "World", s.what + at + " points into solid " + (head.getType().isOccluding() ? head : feet).getType().name().toLowerCase(Locale.ROOT).replace('_', ' ') + "." + (warp ? " Essentials moves players to the nearest safe spot, so it works, but it is worth a look." : ""));
                else if (!ground && feet.isPassable()) r.add(WARN, "World", s.what + at + " has no floor in the three blocks under it." + (warp ? " Worth a look: players may land lower than intended." : ""));
                else stand++; } }
        r.add(OK, "World", stand + " standing spots, " + cont + " containers and " + click + " click spots looked at in the world and found in order.");
    }

    // ---------------------------------------------------------------- the report
    private void finish(Run r) {
        try {
            int fails = 0, warns = 0; for (F x : r.f) { if (x.lvl == FAIL) fails++; else if (x.lvl == WARN) warns++; }
            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm 'UTC'"); df.setTimeZone(TimeZone.getTimeZone("UTC")); String when = df.format(new Date());
            List<String> lines = new ArrayList<>(); lines.add("H Realm check, " + when);
            String[] secs = { "Plugins", "Warps", "Zones", "Nether hub", "Chronicle", "World", "Story", "Campaign", "Realm check" };
            for (String sec : secs) { List<F> mine = new ArrayList<>(); for (F x : r.f) if (x.sec.equals(sec)) mine.add(x); if (mine.isEmpty()) continue; int worst = 0; for (F x : mine) worst = Math.max(worst, x.lvl);
                lines.add((worst == FAIL ? "F " : worst == WARN ? "W " : "G ") + sec); for (int lvl = FAIL; lvl >= OK; lvl--) for (F x : mine) if (x.lvl == lvl) lines.add((lvl == FAIL ? "f" : lvl == WARN ? "w" : "g") + "   " + x.text); }
            if (!r.chapters.isEmpty() && r.walk != null) { lines.add("H The 13 chapters (shard / story end / next gate / played by)");
                for (Chapter ch : r.chapters) { int st = ch.state(); int pl = r.played.getOrDefault(ch.id, 0);
                    lines.add((st == OK ? "g" : st == WARN ? "w" : "f") + " " + ch.n + ". " + ch.name + ": " + (ch.shard && ch.chronicle ? "shard yes" : ch.shard ? "shard not in Chronicle" : "no shard yet") + ", " + (ch.doneFlag.isEmpty() ? "" : ch.done ? "ending yes, " : "no ending yet, ")
                        + (ch.nextGate.isEmpty() ? "on foot next" : ch.gate ? "lights " + ch.nextGate : "next gate NOT lit") + ", " + (pl == 0 ? "nobody has played it" : pl + " played") + (ch.note.isEmpty() ? "" : " (" + ch.note + ")")); } }
            lines.add((fails > 0 ? "F " : warns > 0 ? "W " : "G ") + (fails == 0 && warns == 0 ? "All green." : fails + " red, " + warns + " yellow.") + (fails + warns > 0 ? " Full report: plugins/RealmCheck/report.txt" : ""));
            lastLines = lines; lastFails = fails; lastWarns = warns; lastWhen = when; lastWalk = r.walk;
            write(r, lines, when, fails, warns);
            if (r.to != null) show(r.to, lines);
            getLogger().info("Realm check done: " + fails + " red, " + warns + " yellow. Report in plugins/RealmCheck/report.txt");
            if (r.to == null && fails > 0) for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("realmcheck.admin")) p.sendMessage(Component.text("Realm check: " + fails + " red. Type /realmcheck last.", NamedTextColor.RED));
        } finally { running = false; }
    }
    private void show(CommandSender s, List<String> lines) {
        for (String l : lines) { char k = l.charAt(0); String t = l.substring(2);
            NamedTextColor c = switch (k) { case 'H' -> NamedTextColor.GOLD; case 'F', 'f' -> NamedTextColor.RED; case 'W', 'w' -> NamedTextColor.YELLOW; default -> NamedTextColor.GREEN; };
            String mark = switch (k) { case 'H' -> "== "; case 'F', 'f' -> "[RED] "; case 'W', 'w' -> "[YELLOW] "; default -> "[ok] "; };
            s.sendMessage(Component.text((k == 'H' ? "== " + t + " ==" : mark + t.trim()), c)); }
    }
    private static String js(String s) { StringBuilder b = new StringBuilder("\""); for (char c : s.toCharArray()) { if (c == '"' || c == '\\') b.append('\\').append(c); else if (c < 32) b.append(' '); else b.append(c); } return b.append('"').toString(); }
    private void write(Run r, List<String> lines, String when, int fails, int warns) {
        try { StringBuilder t = new StringBuilder();
            for (String l : lines) { char k = l.charAt(0); t.append(switch (k) { case 'H' -> "\n== "; case 'F' -> "[RED]    "; case 'f' -> "  [RED]    "; case 'W' -> "[YELLOW] "; case 'w' -> "  [YELLOW] "; case 'G' -> "[ok]     "; default -> "  [ok]     "; }).append(l.substring(2).trim()).append('\n'); }
            if (r.walk != null) { t.append("\n== The campaign step by step (what a new player does -> the goal line they then see)\n"); for (String s : r.walk.trace) t.append("  ").append(s).append('\n'); }
            Files.writeString(new File(getDataFolder(), "report.txt").toPath(), t.toString(), StandardCharsets.UTF_8);
            StringBuilder j = new StringBuilder("{\"when\":" + js(when) + ",\"red\":" + fails + ",\"yellow\":" + warns + ",\"plugins\":" + r.pluginsOn.size() + ",\"warps\":" + r.warps.size() + ",\"zones\":" + r.regions.size() + ",\"lastGoal\":" + js(r.walk == null ? "" : r.walk.lastGoal) + ",\"chapters\":[");
            for (int i = 0; i < r.chapters.size(); i++) { Chapter ch = r.chapters.get(i); if (i > 0) j.append(',');
                j.append("{\"n\":" + ch.n + ",\"id\":" + js(ch.id) + ",\"name\":" + js(ch.name) + ",\"shard\":" + ch.shard + ",\"chronicle\":" + ch.chronicle + ",\"done\":" + ch.done + ",\"hasEnding\":" + !ch.doneFlag.isEmpty() + ",\"nextGate\":" + js(ch.nextGate) + ",\"gate\":" + ch.gate + ",\"keepsake\":" + ch.keepsake + ",\"telling\":" + ch.telling + ",\"game\":" + js(ch.game) + ",\"gameOn\":" + (ch.game.isEmpty() || r.pluginsOn.contains(ch.game)) + ",\"played\":" + r.played.getOrDefault(ch.id, 0) + ",\"note\":" + js(ch.note) + "}"); }
            j.append("],\"findings\":["); boolean first = true; for (F x : r.f) { if (!first) j.append(','); first = false; j.append("{\"lvl\":" + x.lvl + ",\"sec\":" + js(x.sec) + ",\"text\":" + js(x.text) + "}"); }
            j.append("]}"); Files.writeString(new File(getDataFolder(), "report.json").toPath(), j.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) { getLogger().warning("Could not write the report: " + e); }
    }

    // ---------------------------------------------------------------- test jump
    private void jump(CommandSender s, String[] a) {
        StoryWalk w = lastWalk; List<Map<?, ?>> chs = getConfig().getMapList("chapters");
        if (a.length < 3) { s.sendMessage("/realmcheck goto <player> <chapter 1-" + chs.size() + "> confirm  : puts that player's story at the START of the chapter, as if they had played up to it. For testing."); return; }
        if (w == null) { s.sendMessage("Run /realmcheck first."); return; }
        Player t = Bukkit.getPlayerExact(a[1]); if (t == null) { s.sendMessage(a[1] + " is not online."); return; }
        int n; try { n = Integer.parseInt(a[2]); } catch (NumberFormatException e) { s.sendMessage("Chapter must be a number."); return; }
        if (n < 1 || n > w.chapters.size()) { s.sendMessage("Chapter must be 1 to " + w.chapters.size() + "."); return; }
        if (a.length < 4 || !a[3].equalsIgnoreCase("confirm")) { s.sendMessage(Component.text("This RESETS " + t.getName() + "'s story and replays it on paper up to the start of chapter " + n + " (flags, warps, shards, hub gates). Add the word confirm to do it.", NamedTextColor.YELLOW)); return; }
        String target = null; if (n > 1) { Chapter prev = w.chapters.get(n - 2); target = !prev.doneFlag.isEmpty() ? prev.doneFlag : prev.shardFlag; if (!w.flagStep.containsKey(target)) { s.sendMessage("The story does not reach chapter " + n + " yet, so there is nothing to jump to."); return; } }
        YamlConfiguration j = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "jumped.yml")); List<String> pl = j.getStringList("players"); String id = t.getUniqueId().toString();
        if (!pl.contains(id)) { pl.add(id); j.set("players", pl); try { j.save(new File(getDataFolder(), "jumped.yml")); } catch (Exception ignored) { } }
        CommandSender con = Bukkit.getConsoleSender(); Bukkit.dispatchCommand(con, "quest reset " + t.getName()); int fl = 0, cm = 0;
        if (target != null) { for (String f : w.flagsUpTo(target)) { Bukkit.dispatchCommand(con, "quest flag " + t.getName() + " " + f); fl++; }
            for (String c : w.cmdsUpTo(target)) { if (c.startsWith("quest flag")) continue; Bukkit.dispatchCommand(con, c.replace("{player}", t.getName()).replace("{uuid}", id)); cm++; } }
        s.sendMessage(Component.text(t.getName() + " is now at the start of chapter " + n + " (" + w.chapters.get(n - 1).name + "): " + fl + " story steps marked done, " + cm + " rewards replayed. Items are not handed out; keepsakes can be called from the bag. Type /quest to see the goal.", NamedTextColor.GREEN));
    }
}
