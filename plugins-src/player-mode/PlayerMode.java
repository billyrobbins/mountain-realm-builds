package playermode;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;

/**
 * Reversible "player mode": the admin account is backed up, wiped to a brand new player, and restored later.
 * File work happens at server load (before other plugins read their data); LuckPerms and op work right after startup.
 */
public final class PlayerMode extends JavaPlugin implements Listener {
    static final Set<String> SKIP_DIRS = Set.of("luckperms", "worldguard", "fastasyncworldedit", "bstats", "spark", "update", "playermode", "floodgate", "geyser-spigot", "viaversion", "viabackwards", "biomescan");
    File root, base, pending, phase2;

    // ---------- log ----------
    private void log(String s) {
        getLogger().info(s);
        try { Files.writeString(new File(base, "log.txt").toPath(), new Date() + "  " + s + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND); } catch (Exception ignored) { }
    }
    private static Yaml yaml() { DumperOptions o = new DumperOptions(); o.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK); o.setWidth(4096); o.setIndent(2); return new Yaml(o); }
    @SuppressWarnings("unchecked") private static Map<String, Object> readMap(File f) throws Exception {
        if (!f.exists()) return new LinkedHashMap<>();
        Object o = new Yaml().load(Files.readString(f.toPath(), StandardCharsets.UTF_8));
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>();
    }
    private static void writeYaml(File f, Object o) throws Exception { f.getParentFile().mkdirs(); Files.writeString(f.toPath(), yaml().dump(o), StandardCharsets.UTF_8); }

    // ---------- scanning ----------
    static final class Plan { List<File> files = new ArrayList<>(); List<File> ymls = new ArrayList<>(); List<String> mentions = new ArrayList<>(); }

    private boolean skipDir(String name) { return SKIP_DIRS.contains(name.toLowerCase(Locale.ROOT)); }

    Plan scan(String uuid) throws Exception {
        Plan p = new Plan(); String u = uuid.toLowerCase(Locale.ROOT);
        File[] top = root.listFiles();
        if (top != null) for (File d : top) if (d.isDirectory() && d.getName().startsWith("world")) walkFiles(new File(d, "players"), u, p, false);
        File plugins = new File(root, "plugins");
        File[] pls = plugins.listFiles();
        if (pls != null) for (File d : pls) if (d.isDirectory() && !skipDir(d.getName())) walkFiles(d, u, p, true);
        return p;
    }
    private void walkFiles(File d, String u, Plan p, boolean inPlugin) throws Exception {
        File[] fs = d.listFiles(); if (fs == null) return;
        for (File f : fs) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isDirectory()) { walkFiles(f, u, p, inPlugin); continue; }
            if (n.startsWith(u)) { p.files.add(f); continue; }
            if (!inPlugin || f.length() > 20_000_000) continue;
            boolean cfg = n.startsWith("config") || n.contains("bak") || n.contains(".old");
            if (n.endsWith(".yml") && !cfg && !f.getParentFile().getName().equalsIgnoreCase("essentials")) {
                if (Files.readString(f.toPath(), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).contains(u)) p.ymls.add(f);
            } else if ((n.endsWith(".json") || n.endsWith(".yml") || n.endsWith(".txt") || n.endsWith(".dat")) && !cfg && f.length() < 5_000_000) {
                if (n.endsWith(".dat")) continue;
                if (Files.readString(f.toPath(), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).contains(u)) p.mentions.add(rel(f));
            }
        }
    }
    String rel(File f) { return root.toPath().relativize(f.toPath()).toString().replace('\\', '/'); }

    @SuppressWarnings("unchecked") private void extract(Object node, List<Object> path, String u, List<Map<String, Object>> out) {
        if (!(node instanceof Map)) return;
        Map<Object, Object> m = (Map<Object, Object>) node;
        for (Object k : new ArrayList<>(m.keySet())) {
            if (String.valueOf(k).equalsIgnoreCase(u)) {
                Map<String, Object> e = new LinkedHashMap<>(); e.put("path", new ArrayList<>(path)); e.put("key", k); e.put("value", m.remove(k)); out.add(e);
            } else { List<Object> np = new ArrayList<>(path); np.add(k); extract(m.get(k), np, u, out); }
        }
    }

    /** Moves the player's files and cuts the player's entries out of shared yml files into dest. dry = just report. */
    List<String> stash(String uuid, File dest, boolean dry) throws Exception {
        List<String> rep = new ArrayList<>(); Plan p = scan(uuid);
        List<Map<String, Object>> sub = new ArrayList<>();
        for (File f : p.files) { rep.add("move file " + rel(f)); if (!dry) { File t = new File(dest, "files/" + rel(f)); t.getParentFile().mkdirs(); Files.move(f.toPath(), t.toPath(), StandardCopyOption.REPLACE_EXISTING); } }
        for (File f : p.ymls) {
            Object doc = new Yaml().load(Files.readString(f.toPath(), StandardCharsets.UTF_8));
            List<Map<String, Object>> found = new ArrayList<>(); extract(doc, new ArrayList<>(), uuid, found);
            if (found.isEmpty()) { rep.add("NOT HANDLED (only mentioned as a value, left alone): " + rel(f)); continue; }
            rep.add("cut " + found.size() + " entr" + (found.size() == 1 ? "y" : "ies") + " from " + rel(f));
            if (!dry) {
                for (Map<String, Object> e : found) { e.put("file", rel(f)); sub.add(e); }
                writeYaml(f, doc);
                if (Files.readString(f.toPath(), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).contains(uuid.toLowerCase(Locale.ROOT))) rep.add("NOTE still mentions the player (value, left alone): " + rel(f));
            }
        }
        for (String m : p.mentions) rep.add("NOTE mentioned, left alone: " + m);
        if (!dry && !sub.isEmpty()) writeYaml(new File(dest, "subtrees.yml"), sub);
        return rep;
    }

    @SuppressWarnings("unchecked") List<String> unstash(File src) throws Exception {
        List<String> rep = new ArrayList<>();
        File fr = new File(src, "files");
        if (fr.exists()) try (Stream<Path> w = Files.walk(fr.toPath())) {
            for (Path pth : (Iterable<Path>) w.filter(Files::isRegularFile)::iterator) {
                File t = new File(root, fr.toPath().relativize(pth).toString()); t.getParentFile().mkdirs();
                Files.move(pth, t.toPath(), StandardCopyOption.REPLACE_EXISTING); rep.add("restored file " + rel(t));
            }
        }
        File sf = new File(src, "subtrees.yml");
        if (sf.exists()) {
            List<Map<String, Object>> sub = (List<Map<String, Object>>) new Yaml().load(Files.readString(sf.toPath(), StandardCharsets.UTF_8));
            Map<String, Map<Object, Object>> docs = new LinkedHashMap<>();
            for (Map<String, Object> e : sub) {
                String fn = (String) e.get("file"); File f = new File(root, fn);
                Map<Object, Object> doc = docs.get(fn);
                if (doc == null) { Object o = f.exists() ? new Yaml().load(Files.readString(f.toPath(), StandardCharsets.UTF_8)) : null; doc = o instanceof Map ? (Map<Object, Object>) o : new LinkedHashMap<>(); docs.put(fn, doc); }
                Map<Object, Object> cur = doc;
                for (Object k : (List<Object>) e.get("path")) { Object nx = cur.get(k); if (!(nx instanceof Map)) { nx = new LinkedHashMap<>(); cur.put(k, nx); } cur = (Map<Object, Object>) nx; }
                cur.put(e.get("key"), e.get("value"));
            }
            for (Map.Entry<String, Map<Object, Object>> d : docs.entrySet()) { writeYaml(new File(root, d.getKey()), d.getValue()); rep.add("restored entries in " + d.getKey()); }
        }
        return rep;
    }

    // ---------- lifecycle ----------
    @Override public void onLoad() {
        root = getDataFolder().getAbsoluteFile().getParentFile().getParentFile();
        base = getDataFolder().getAbsoluteFile(); base.mkdirs();
        pending = new File(base, "pending.yml"); phase2 = new File(base, "phase2.yml");
        if (!pending.exists()) return;
        try {
            Map<String, Object> pe = readMap(pending);
            String action = String.valueOf(pe.get("action")), name = String.valueOf(pe.get("name")), uuid = String.valueOf(pe.get("uuid"));
            File bdir = new File(base, "backups/" + name);
            log("Applying '" + action + "' for " + name + " (" + uuid + ")");
            Map<String, Object> p2 = new LinkedHashMap<>(pe);
            if (action.equals("enter")) {
                if (bdir.exists()) throw new IllegalStateException("backup folder already exists for " + name + " (already in player mode?). Nothing changed.");
                List<String> rep = stash(uuid, new File(bdir, "original"), false);
                Map<String, Object> mf = new LinkedHashMap<>(); mf.put("name", name); mf.put("uuid", uuid); mf.put("time", new Date().toString()); writeYaml(new File(bdir, "manifest.yml"), mf);
                for (String r : rep) log("  " + r);
                if (pe.get("resume") != null) {
                    File rs = new File(String.valueOf(pe.get("resume")));
                    for (String r : unstash(rs)) log("  resume: " + r);
                    File sf = new File(rs, "subtrees.yml"); if (sf.exists()) Files.move(sf.toPath(), new File(rs, "subtrees.used.yml").toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } else if (action.equals("leave")) {
                if (!new File(bdir, "original").exists() && !new File(bdir, "manifest.yml").exists()) throw new IllegalStateException("no backup for " + name + ". Nothing changed.");
                String ts = String.valueOf(System.currentTimeMillis() / 1000);
                for (String r : stash(uuid, new File(bdir, "player-run-" + ts), false)) log("  archived player-run: " + r);
                for (String r : unstash(new File(bdir, "original"))) log("  " + r);
                p2.put("ts", ts);
            } else throw new IllegalStateException("unknown action " + action);
            writeYaml(phase2, p2);
            Files.delete(pending.toPath());
        } catch (Exception ex) {
            log("FAILED: " + ex + " -- nothing more was done");
            try { Files.move(pending.toPath(), new File(base, "pending.failed.yml").toPath(), StandardCopyOption.REPLACE_EXISTING); } catch (Exception ignored) { }
        }
    }

    @Override public void onEnable() { Bukkit.getPluginManager().registerEvents(this, this); }

    @EventHandler public void onLoaded(ServerLoadEvent e) {
        if (e.getType() != ServerLoadEvent.LoadType.STARTUP || !phase2.exists()) return;
        try {
            Map<String, Object> pe = readMap(phase2);
            String action = String.valueOf(pe.get("action")), name = String.valueOf(pe.get("name")), uuid = String.valueOf(pe.get("uuid"));
            File bdir = new File(base, "backups/" + name), lpf = new File(bdir, "lp.yml");
            ConsoleCommandSender con = Bukkit.getConsoleSender();
            if (action.equals("enter")) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(UUID.fromString(uuid));
                Map<String, Object> mf = readMap(new File(bdir, "manifest.yml")); mf.put("wasOp", op.isOp()); writeYaml(new File(bdir, "manifest.yml"), mf);
                writeYaml(lpf, readNodes(uuid)); log("  saved LuckPerms entries for " + name);
                Bukkit.dispatchCommand(con, "lp user " + uuid + " clear");
                if (op.isOp()) Bukkit.dispatchCommand(con, "deop " + name);
                Map<String, Object> st = readMap(new File(base, "state.yml")); st.put(name, uuid); writeYaml(new File(base, "state.yml"), st);
                log(name + " is now in PLAYER MODE (op removed, LuckPerms cleared, progress and inventory set aside).");
            } else {
                Map<String, Object> mf = readMap(new File(bdir, "manifest.yml"));
                Bukkit.dispatchCommand(con, "lp user " + uuid + " clear");
                restoreNodes(readNodesFile(lpf), uuid);
                if (Boolean.TRUE.equals(mf.get("wasOp"))) Bukkit.dispatchCommand(con, "op " + name);
                Map<String, Object> st = readMap(new File(base, "state.yml")); st.remove(name); writeYaml(new File(base, "state.yml"), st);
                File arch = new File(base, "archive/" + name + "-" + pe.get("ts")); arch.getParentFile().mkdirs();
                Files.move(bdir.toPath(), arch.toPath());
                log(name + " is back to normal (op " + (Boolean.TRUE.equals(mf.get("wasOp")) ? "restored" : "was not set") + ", LuckPerms restored). Old folder kept in " + rel(arch));
            }
            Files.delete(phase2.toPath());
        } catch (Exception ex) { log("PHASE 2 FAILED: " + ex + "  (phase2.yml kept; fix and restart, or ask Claude)"); }
    }

    // ---------- LuckPerms via reflection (read) and console commands (write) ----------
    List<Map<String, Object>> readNodes(String uuid) throws Exception {
        List<Map<String, Object>> out = new ArrayList<>();
        Class<?> prov = Class.forName("net.luckperms.api.LuckPermsProvider");
        Object lp = prov.getMethod("get").invoke(null);
        Object um = Class.forName("net.luckperms.api.LuckPerms").getMethod("getUserManager").invoke(lp);
        Object fut = Class.forName("net.luckperms.api.model.user.UserManager").getMethod("loadUser", UUID.class).invoke(um, UUID.fromString(uuid));
        Object user = ((java.util.concurrent.CompletableFuture<?>) fut).join();
        Collection<?> nodes = (Collection<?>) Class.forName("net.luckperms.api.model.PermissionHolder").getMethod("getNodes").invoke(user);
        Class<?> nc = Class.forName("net.luckperms.api.node.Node"), cc = Class.forName("net.luckperms.api.context.Context");
        Method gk = nc.getMethod("getKey"), gv = nc.getMethod("getValue"), gc = nc.getMethod("getContexts"), ge = nc.getMethod("getExpiry");
        Method ck = cc.getMethod("getKey"), cv = cc.getMethod("getValue");
        for (Object n : nodes) {
            if (ge.invoke(n) != null) { log("  skipped temporary LuckPerms node " + gk.invoke(n)); continue; }
            Map<String, Object> e = new LinkedHashMap<>(); e.put("key", gk.invoke(n)); e.put("value", gv.invoke(n));
            List<String> ctx = new ArrayList<>(); for (Object c : (Iterable<?>) gc.invoke(n)) ctx.add(ck.invoke(c) + "=" + cv.invoke(c));
            e.put("contexts", ctx); out.add(e);
        }
        return out;
    }
    @SuppressWarnings("unchecked") List<Map<String, Object>> readNodesFile(File f) throws Exception {
        if (!f.exists()) return new ArrayList<>();
        Object o = new Yaml().load(Files.readString(f.toPath(), StandardCharsets.UTF_8)); return o instanceof List ? (List<Map<String, Object>>) o : new ArrayList<>();
    }
    @SuppressWarnings("unchecked") void restoreNodes(List<Map<String, Object>> nodes, String uuid) {
        ConsoleCommandSender con = Bukkit.getConsoleSender(); int n = 0;
        for (Map<String, Object> e : nodes) {
            StringBuilder sb = new StringBuilder("lp user " + uuid + " permission set " + e.get("key") + " " + e.get("value"));
            for (String c : (List<String>) e.getOrDefault("contexts", List.of())) sb.append(' ').append(c);
            Bukkit.dispatchCommand(con, sb.toString()); n++;
        }
        log("  re-applied " + n + " LuckPerms entries to " + uuid);
    }

    // ---------- commands ----------
    private UUID lookup(String name) { OfflinePlayer o = Bukkit.getOfflinePlayerIfCached(name); return o == null ? null : o.getUniqueId(); }

    @Override public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        boolean console = s instanceof ConsoleCommandSender;
        if (!console && !s.isOp()) { s.sendMessage("Nope."); return true; }
        String sub = a.length == 0 ? "status" : a[0].toLowerCase(Locale.ROOT);
        try {
            switch (sub) {
                case "status" -> {
                    Map<String, Object> st = readMap(new File(base, "state.yml"));
                    s.sendMessage("In player mode: " + (st.isEmpty() ? "nobody" : st.keySet()));
                    s.sendMessage("Staged for next restart: " + (pending.exists() ? readMap(pending) : "nothing") + (new File(base, "pending.failed.yml").exists() ? "   (an earlier attempt FAILED, see plugins/PlayerMode/log.txt)" : ""));
                    s.sendMessage("Usage: /playermode enter [name]  |  console: playermode leave <name>  |  plan <name>  |  cancel  |  selftest");
                }
                case "plan" -> {
                    if (a.length < 2) { s.sendMessage("/playermode plan <name>"); return true; }
                    UUID u = lookup(a[1]); if (u == null) { s.sendMessage("Unknown player (never joined)."); return true; }
                    s.sendMessage("What ENTER would do for " + a[1] + " (nothing is changed):");
                    for (String r : stash(u.toString(), new File(base, "dry"), true)) s.sendMessage(" - " + r);
                    s.sendMessage(" - then LuckPerms is saved and cleared, and op is removed (" + (Bukkit.getOfflinePlayer(u).isOp() ? "is op now" : "not op now") + ")");
                }
                case "enter", "leave" -> {
                    boolean enter = sub.equals("enter");
                    if (!enter && !console) { s.sendMessage("Leaving player mode can only be done from the server console (panel)."); return true; }
                    String name = a.length > 1 ? a[1] : (s instanceof Player pl ? pl.getName() : null);
                    if (name == null) { s.sendMessage("/playermode " + sub + " <name>"); return true; }
                    if (enter && !console && !name.equalsIgnoreCase(s.getName())) { s.sendMessage("In game you can only put yourself in player mode."); return true; }
                    UUID u = lookup(name); if (u == null) { s.sendMessage("Unknown player."); return true; }
                    Map<String, Object> st = readMap(new File(base, "state.yml"));
                    if (enter && st.containsKey(name)) { s.sendMessage(name + " is already in player mode."); return true; }
                    if (!enter && !st.containsKey(name)) { s.sendMessage(name + " is not in player mode."); return true; }
                    Map<String, Object> pe = new LinkedHashMap<>(); pe.put("action", sub); pe.put("name", name); pe.put("uuid", u.toString());
                    if (enter && a.length > 2 && a[2].equalsIgnoreCase("resume")) {
                        File[] ar = new File(base, "archive").listFiles((d, n) -> n.startsWith(name + "-")); File best = null;
                        if (ar != null) for (File x : ar) if (best == null || x.getName().compareTo(best.getName()) > 0) best = x;
                        File[] pr = best == null ? null : best.listFiles((d, n) -> n.startsWith("player-run-"));
                        if (pr == null || pr.length == 0) { s.sendMessage("No archived player run to resume."); return true; }
                        pe.put("resume", pr[0].getAbsolutePath());
                    }
                    writeYaml(pending, pe);
                    log("Staged '" + sub + "' for " + name + " by " + s.getName());
                    long others = Bukkit.getOnlinePlayers().stream().filter(p -> !p.getUniqueId().equals(u)).count();
                    if (others == 0) {
                        s.sendMessage("Staged. The server restarts in 8 seconds to " + (enter ? "start" : "end") + " player mode for " + name + ". Rejoin in about a minute.");
                        Player tp = Bukkit.getPlayer(u);
                        Bukkit.getScheduler().runTaskLater(this, () -> { if (tp != null && tp.isOnline()) tp.kick(net.kyori.adventure.text.Component.text("Server restarting to " + (enter ? "start" : "end") + " player mode. Back in about a minute.")); }, 100L);
                        Bukkit.getScheduler().runTaskLater(this, () -> Bukkit.spigot().restart(), 160L);
                    } else s.sendMessage("Staged, but other players are online, so no restart yet. It happens at the next server restart (or run /playermode cancel).");
                }
                case "cancel" -> { if (pending.exists()) { Files.delete(pending.toPath()); s.sendMessage("Cancelled the staged change."); } else s.sendMessage("Nothing staged."); }
                case "selftest" -> selftest(s);
                default -> s.sendMessage("/playermode status|plan|enter|leave|cancel|selftest");
            }
        } catch (Exception ex) { s.sendMessage("Error: " + ex); getLogger().warning("command error: " + ex); }
        return true;
    }

    /** Round-trips LuckPerms entries of a made-up user through save, clear and restore, to prove the commands work. */
    private void selftest(CommandSender s) {
        if (!(s instanceof ConsoleCommandSender)) { s.sendMessage("selftest runs from the console."); return; }
        String fake = "00000000-0000-4000-8000-0000000000aa"; ConsoleCommandSender con = Bukkit.getConsoleSender();
        Bukkit.dispatchCommand(con, "lp user " + fake + " clear");
        Bukkit.dispatchCommand(con, "lp user " + fake + " permission set playermode.test.a true");
        Bukkit.dispatchCommand(con, "lp user " + fake + " permission set playermode.test.b false");
        Bukkit.dispatchCommand(con, "lp user " + fake + " permission set essentials.warps.test true");
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try {
                List<Map<String, Object>> before = readNodes(fake); s.sendMessage("selftest: saved " + before.size() + " nodes " + before);
                Bukkit.dispatchCommand(con, "lp user " + fake + " clear");
                Bukkit.getScheduler().runTaskLater(this, () -> {
                    try {
                        int mid = readNodes(fake).size(); restoreNodes(before, fake);
                        Bukkit.getScheduler().runTaskLater(this, () -> {
                            try {
                                List<Map<String, Object>> after = readNodes(fake);
                                s.sendMessage("selftest: after clear " + mid + " nodes (expect 0 or 1 default group), after restore " + after.size() + ". Same as before: " + (new HashSet<>(before).equals(new HashSet<>(after))));
                                Bukkit.dispatchCommand(con, "lp user " + fake + " clear");
                            } catch (Exception ex) { s.sendMessage("selftest failed: " + ex); }
                        }, 40L);
                    } catch (Exception ex) { s.sendMessage("selftest failed: " + ex); }
                }, 40L);
            } catch (Exception ex) { s.sendMessage("selftest failed: " + ex); }
        }, 40L);
    }
}
