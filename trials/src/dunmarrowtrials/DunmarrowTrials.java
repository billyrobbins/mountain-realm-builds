package dunmarrowtrials;

import java.io.File;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;

/** The Trials of Dunmarrow: seven lava parkour stages. Each stage unlocks the next, runs are timed, best times are kept. */
public class DunmarrowTrials extends JavaPlugin implements Listener {
    static final String TAG = "dmtrials";
    static final String PRE = "\u00a76[Trials] \u00a7f";

    static class Stage {
        int n; String name; int[] start, finish, region; Location spawn, board; List<int[]> cps = new ArrayList<>();
        int maxFalls;                                   // 0 = no limit; otherwise this many falls send the runner back to the start
        Set<Long> crumble = new HashSet<>();            // plank blocks that fall away a second after a runner steps on them
    }
    static class Run {
        int stage; boolean running; long startMs; int falls; int cp = -1; Location cpLoc; long lastFall;
        Run(int s) { stage = s; }
    }
    static class Board { Location loc; String what; int stage; }

    final Map<Integer, Stage> stages = new TreeMap<>();
    final Map<UUID, Run> runs = new HashMap<>();
    long fallPenaltyMs = 5000L;                         // added to the run time for every lava fall
    final Set<UUID> ownTeleport = new HashSet<>();
    final List<Board> boards = new ArrayList<>();
    String worldName = "world"; Location lobby; int missionStage = 5; boolean actionBar = true;
    File recFile; YamlConfiguration rec;
    Balrog balrog;

    // ---------- setup ----------
    @Override public void onEnable() {
        saveDefaultConfig();
        load();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tickBars, 20L, 2L);
        Bukkit.getScheduler().runTaskTimer(this, this::tickBoards, 60L, 100L);
        Bukkit.getScheduler().runTaskTimer(this, this::tickTrails, 40L, 3L);
        balrog = new Balrog(this); balrog.enable();
        getLogger().info("Loaded " + stages.size() + " stages, " + boards.size() + " boards.");
    }
    @Override public void onDisable() { if (balrog != null) balrog.disable(); restorePlanks(); removeBoards(); saveRec(); }

    // ---------- crumbling planks ----------
    final Set<Long> gone = new HashSet<>(), shaking = new HashSet<>();
    static long key(int x, int y, int z) { return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF); }
    void restorePlanks() {
        World w = Bukkit.getWorld(worldName); if (w == null) return;
        for (long k : gone) { int x = (int) (k >> 38), z = (int) (k << 26 >> 38), y = (int) (k & 0xFFF); if (w.getBlockAt(x, y, z).getType() == Material.AIR) w.getBlockAt(x, y, z).setType(Material.SPRUCE_PLANKS, false); }
        gone.clear(); shaking.clear();
    }
    void crumble(Stage s, Location to) {
        if (s.crumble.isEmpty()) return;
        World w = to.getWorld(); int y = (int) Math.floor(to.getY() - 0.2);
        for (double ox : new double[] { -0.3, 0.3 }) for (double oz : new double[] { -0.3, 0.3 }) {
            final int x = (int) Math.floor(to.getX() + ox), z = (int) Math.floor(to.getZ() + oz); final long k = key(x, y, z);
            if (!s.crumble.contains(k) || shaking.contains(k) || w.getBlockAt(x, y, z).getType() != Material.SPRUCE_PLANKS) continue;
            shaking.add(k);
            w.playSound(new Location(w, x + .5, y + .5, z + .5), Sound.BLOCK_WOOD_HIT, 0.8f, 0.7f);
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (w.getBlockAt(x, y, z).getType() == Material.SPRUCE_PLANKS) { w.getBlockAt(x, y, z).setType(Material.AIR, false); gone.add(k); w.playSound(new Location(w, x + .5, y + .5, z + .5), Sound.BLOCK_WOOD_BREAK, 0.9f, 0.8f); }
            }, 20L);
            Bukkit.getScheduler().runTaskLater(this, () -> {
                if (gone.remove(k) && w.getBlockAt(x, y, z).getType() == Material.AIR) w.getBlockAt(x, y, z).setType(Material.SPRUCE_PLANKS, false);
                shaking.remove(k);
            }, 120L);
        }
    }

    void load() {
        reloadConfig();
        stages.clear(); boards.clear();
        worldName = getConfig().getString("world", "world");
        missionStage = getConfig().getInt("mission-stage", 5);
        actionBar = getConfig().getBoolean("action-bar", true);
        fallPenaltyMs = Math.max(0, getConfig().getInt("fall-penalty-seconds", 5)) * 1000L;
        World w = Bukkit.getWorld(worldName);
        lobby = loc(w, getConfig().getString("lobby", "0,64,0,0"));
        ConfigurationSection ss = getConfig().getConfigurationSection("stages");
        if (ss != null) for (String k : ss.getKeys(false)) {
            ConfigurationSection c = ss.getConfigurationSection(k);
            Stage s = new Stage();
            s.n = Integer.parseInt(k); s.name = c.getString("name", "Stage " + k);
            s.start = ints(c.getString("start")); s.finish = ints(c.getString("finish")); s.region = ints(c.getString("region"));
            s.spawn = loc(w, c.getString("spawn")); s.board = c.getString("board") == null ? null : loc(w, c.getString("board"));
            for (String cp : c.getStringList("checkpoints")) s.cps.add(ints(cp));
            s.maxFalls = c.getInt("max-falls", 0);
            for (String b : c.getStringList("crumble")) { int[] q = ints(b); if (q.length == 3) s.crumble.add(key(q[0], q[1], q[2])); }
            if (s.start.length != 6 || s.finish.length != 6 || s.region.length != 4) { getLogger().warning("Stage " + k + " has a bad box, skipped."); continue; }
            stages.put(s.n, s);
            if (s.board != null) { Board b = new Board(); b.loc = s.board; b.what = "stage"; b.stage = s.n; boards.add(b); }
        }
        for (String line : getConfig().getStringList("boards")) {
            String[] p = line.split(",", 4);
            if (p.length < 4) continue;
            Board b = new Board(); b.loc = new Location(w, Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()), Double.parseDouble(p[2].trim())); b.what = p[3].trim(); boards.add(b);
        }
        recFile = new File(getDataFolder(), "records.yml");
        rec = YamlConfiguration.loadConfiguration(recFile);
    }
    static int[] ints(String s) {
        if (s == null) return new int[0];
        String[] p = s.split(","); int[] o = new int[p.length];
        for (int i = 0; i < p.length; i++) o[i] = (int) Math.floor(Double.parseDouble(p[i].trim()));
        return o;
    }
    static Location loc(World w, String s) {
        String[] p = s.split(",");
        Location l = new Location(w, Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()), Double.parseDouble(p[2].trim()));
        if (p.length > 3) l.setYaw(Float.parseFloat(p[3].trim()));
        return l;
    }
    void saveRec() { try { rec.save(recFile); } catch (Exception e) { getLogger().warning("Could not save records: " + e); } }

    // ---------- records ----------
    int done(UUID id) { return rec.getInt("players." + id + ".done", 0); }
    long best(UUID id, int n) { return rec.getLong("players." + id + ".best." + n, 0L); }
    String nameOf(String id) { return rec.getString("players." + id + ".name", "?"); }
    /** falls in the best run of a stage (what > 0) or added up over the stages of a total; -1 = not recorded (older runs). */
    int bestFalls(String id, int what) {
        if (what == -2) return -1;
        int last = what == 0 ? missionStage : stages.size(), sum = 0;
        for (int n = what > 0 ? what : 1; n <= (what > 0 ? what : last); n++) { int f = rec.getInt("players." + id + ".bfalls." + n, -1); if (f < 0) return -1; sum += f; }
        return sum;
    }
    String fallsTag(String id, int what) { int f = bestFalls(id, what); return f < 0 ? "" : "\u00a77, " + f + (f == 1 ? " fall" : " falls"); }
    static String fmt(long ms) { long m = ms / 60000, s = (ms / 1000) % 60, h = (ms % 1000) / 10; return m + ":" + (s < 10 ? "0" : "") + s + "." + (h < 10 ? "0" : "") + h; }

    /** top list: what = stage number, or 0 = mission total (stages 1..mission), -1 = legend total (all stages). Returns [uuid, ms] sorted. */
    List<Object[]> top(int what) {
        List<Object[]> out = new ArrayList<>();
        ConfigurationSection ps = rec.getConfigurationSection("players");
        if (ps == null) return out;
        int last = what == 0 ? missionStage : stages.size();
        for (String id : ps.getKeys(false)) {
            long t = 0;
            if (what == -2) t = ps.getLong(id + ".balrog", 0L);
            else if (what > 0) t = ps.getLong(id + ".best." + what, 0L);
            else { for (int n = 1; n <= last; n++) { long b = ps.getLong(id + ".best." + n, 0L); if (b <= 0) { t = 0; break; } t += b; } }
            if (t > 0) out.add(new Object[] { id, t });
        }
        out.sort((a, b) -> Long.compare((Long) a[1], (Long) b[1]));
        return out;
    }

    // ---------- geometry ----------
    static boolean in(int[] b, Location l) {
        double x = l.getX(), y = l.getY(), z = l.getZ();
        return x >= b[0] && x < b[3] + 1 && y >= b[1] - 0.01 && y < b[4] + 1 && z >= b[2] && z < b[5] + 1;
    }
    static boolean inRegion(Stage s, Location l) { return l.getX() >= s.region[0] && l.getX() < s.region[2] + 1 && l.getZ() >= s.region[1] && l.getZ() < s.region[3] + 1; }

    boolean eligible(Player p) {
        GameMode g = p.getGameMode();
        return (g == GameMode.SURVIVAL || g == GameMode.ADVENTURE) && !p.isFlying() && !p.isGliding() && !p.isInsideVehicle();
    }
    String boosted(Player p) {
        if (p.hasPotionEffect(PotionEffectType.JUMP_BOOST)) return "Jump Boost";
        if (p.hasPotionEffect(PotionEffectType.SPEED)) return "Speed";
        if (p.hasPotionEffect(PotionEffectType.LEVITATION)) return "Levitation";
        if (p.hasPotionEffect(PotionEffectType.SLOW_FALLING)) return "Slow Falling";
        return null;
    }

    // ---------- the run ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo(), from = e.getFrom();
        if (to == null || to.getWorld() == null || !to.getWorld().getName().equals(worldName)) return;
        if (to.getX() == from.getX() && to.getY() == from.getY() && to.getZ() == from.getZ()) return;
        Player p = e.getPlayer(); UUID id = p.getUniqueId();
        Run r = runs.get(id);
        if (r == null) {
            for (Stage s : stages.values()) if (in(s.start, to)) { enter(p, s); break; }
            return;
        }
        Stage s = stages.get(r.stage);
        if (s == null) { runs.remove(id); return; }
        if (!eligible(p)) { stop(p, "Run stopped: no flying, gliding, riding or creative mode in the trials."); return; }
        if (in(s.start, to)) {
            if (r.running) { r.running = false; r.cp = -1; r.cpLoc = null; }
            return;
        }
        if (!inRegion(s, to)) { if (r.running) stop(p, "You left the course. The clock is stopped."); else runs.remove(id); return; }
        if (!r.running) {
            String b = boosted(p);
            if (b != null) { runs.remove(id); p.sendMessage(PRE + "\u00a7cNo " + b + " in the trials. Wait for it to wear off, then step back onto the ledge."); return; }
            r.running = true; r.startMs = System.currentTimeMillis(); r.falls = 0; r.cp = -1; r.cpLoc = null;
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.6f);
        }
        if (in(s.finish, to)) { finish(p, r, s); return; }
        if (to.getBlock().getType() == Material.LAVA) { fall(p, r, s); return; }
        if (p.isOnGround()) crumble(s, to);
        if (p.isOnGround()) for (int i = r.cp + 1; i < s.cps.size(); i++) {
            int[] c = s.cps.get(i);
            if (Math.abs(to.getX() - (c[0] + .5)) <= 1.5 && Math.abs(to.getZ() - (c[1] + .5)) <= 1.5) {
                r.cp = i; r.cpLoc = new Location(to.getWorld(), c[0] + .5, to.getY(), c[1] + .5, to.getYaw(), 0f);
                p.sendActionBar(Component.text("\u00a7aCheckpoint " + (i + 1) + " of " + s.cps.size()));
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
                break;
            }
        }
    }

    void enter(Player p, Stage s) {
        if (!eligible(p)) return;                        // builders and flyers walk about freely, they are just not timed
        UUID id = p.getUniqueId();
        int d = done(id);
        if (s.n > missionStage && d >= missionStage && !rec.getBoolean("players." + id + ".shard", false)) {   // bonus stages open only after the beast
            p.sendActionBar(Component.text("\u00a7cThis trial opens when Dunmar's Bane has fallen. \u00a7fClimb the Shard Stair to the bridge."));
            return;
        }
        if (s.n > d + 1) {
            p.sendMessage(PRE + "\u00a7cStage " + s.n + " is locked. \u00a7fBeat stage " + (d + 1) + " first.");
            tp(p, lobby);
            return;
        }
        runs.put(id, new Run(s.n));
        long b = best(id, s.n);
        p.sendTitle("\u00a76Stage " + s.n, "\u00a7f" + s.name, 5, 40, 10);
        p.sendMessage(PRE + "Stage " + s.n + ", \u00a7e" + s.name + "\u00a7f. The clock starts when you step off the ledge." + (b > 0 ? " Your best: \u00a7e" + fmt(b) : "")
            + (s.cps.isEmpty() ? " \u00a7cNo checkpoints here: a fall sends you back to the start." : s.maxFalls > 0 ? " \u00a7c" + s.maxFalls + " falls and you start the stage over." : ""));
    }

    void fall(Player p, Run r, Stage s) {
        long now = System.currentTimeMillis();
        if (now - r.lastFall < 400) return;
        r.lastFall = now; r.falls++;
        boolean out = s.maxFalls > 0 && r.falls >= s.maxFalls;
        if (out) { r.cpLoc = null; p.sendMessage(PRE + "\u00a7cThat was fall " + r.falls + " of " + s.maxFalls + ". \u00a7fBack to the start of the stage, with a fresh clock."); }
        else if (s.maxFalls > 0 && r.cpLoc != null) p.sendActionBar(Component.text("\u00a7cFall " + r.falls + " of " + s.maxFalls));
        Location back = r.cpLoc != null ? r.cpLoc : s.spawn;
        p.setFallDistance(0f); p.setFireTicks(0);
        tp(p, back);
        Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) p.setFireTicks(0); }, 2L);
        p.playSound(back, Sound.BLOCK_LAVA_EXTINGUISH, 0.8f, 1f);
        if (r.cpLoc == null) { r.running = false; r.cp = -1; }
    }

    void tp(Player p, Location l) {
        if (l == null || l.getWorld() == null) return;
        ownTeleport.add(p.getUniqueId());
        try { p.teleport(l); } finally { ownTeleport.remove(p.getUniqueId()); }
    }

    void stop(Player p, String why) {
        if (runs.remove(p.getUniqueId()) != null && why != null) p.sendMessage(PRE + "\u00a77" + why);
    }

    void finish(Player p, Run r, Stage s) {
        UUID id = p.getUniqueId();
        runs.remove(id);
        String b = boosted(p);
        if (b != null) { p.sendMessage(PRE + "\u00a7cThat run does not count: " + b + " is not allowed."); return; }
        long ms = Math.max(50, System.currentTimeMillis() - r.startMs) + r.falls * fallPenaltyMs;
        String base = "players." + id;
        long old = best(id, s.n); int d = done(id);
        boolean first = d < s.n, pb = old <= 0 || ms < old;
        List<Object[]> before = top(s.n);
        long record = before.isEmpty() ? 0 : (Long) before.get(0)[1];
        rec.set(base + ".name", p.getName());
        if (pb) { rec.set(base + ".best." + s.n, ms); rec.set(base + ".bfalls." + s.n, r.falls); }
        if (first) { rec.set(base + ".done", s.n); rec.set(base + ".first." + s.n, System.currentTimeMillis()); }
        rec.set(base + ".runs." + s.n, rec.getInt(base + ".runs." + s.n, 0) + 1);
        int rank = 1; for (Object[] o : top(s.n)) { if (o[0].equals(id.toString())) break; rank++; }
        p.sendTitle("\u00a7aStage " + s.n + " complete", "\u00a7e" + fmt(ms) + (pb && old > 0 ? " \u00a7anew best" : ""), 5, 60, 15);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1f);
        p.sendMessage(PRE + "\u00a7aStage " + s.n + " complete\u00a7f in \u00a7e" + fmt(ms) + "\u00a7f with " + r.falls + (r.falls == 1 ? " fall" : " falls") + (r.falls > 0 && fallPenaltyMs > 0 ? " (" + (r.falls * fallPenaltyMs / 1000) + " s added)" : "") + ". "
            + (pb ? (old > 0 ? "New best, was " + fmt(old) + ". " : "") : "Your best is " + fmt(old) + ". ") + "You are \u00a7e#" + rank + "\u00a7f on this stage.");
        if (pb && (record <= 0 || ms < record) ) Bukkit.broadcastMessage(PRE + "\u00a7e" + p.getName() + "\u00a7f set a new record on stage " + s.n + ", " + s.name + ": \u00a7e" + fmt(ms));
        if (first) {
            if (s.n == missionStage) {
                Bukkit.broadcastMessage(PRE + "\u00a7e" + p.getName() + "\u00a7f has conquered the Trials of Dunmarrow and may now face \u00a74Dunmar's Bane\u00a7f.");
                p.sendMessage(PRE + "Stage 5 is your checkpoint. Climb the Shard Stair to the vault and on to King's Landing: only the beast stands between you and the Dunmarrow Shard. \u00a77Stages 6 and 7 lie beyond, for those who want more.");
            } else if (s.n == missionStage + 1) {
                rec.set(base + ".trail", "ember");
                Bukkit.broadcastMessage(PRE + "\u00a7e" + p.getName() + "\u00a7f survived \u00a7c" + s.name + "\u00a7f and wears the \u00a76Ember Trail\u00a7f.");
                p.sendMessage(PRE + "Reward: the \u00a76Ember Trail\u00a7f. Turn it off or on with /trials trail.");
            } else if (s.n == stages.size() && s.n > missionStage) {
                rec.set(base + ".legend", true); rec.set(base + ".trail", "soul");
                Bukkit.broadcastMessage(PRE + "\u00a76\u00a7l" + p.getName() + " has finished " + s.name + " and is a Legend of Dunmarrow.");
                p.sendMessage(PRE + "Reward: the \u00a7bSoulfire Trail\u00a7f and the \u00a76crown\u00a7f by your name. /trials trail to switch trails.");
                crown(p);
            } else if (s.n < missionStage) {
                p.sendMessage(PRE + "Stage " + (s.n + 1) + " is now open. Go on through the gold gate.");
            }
            for (String c : getConfig().getStringList("rewards.stage" + s.n)) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
        }
        saveRec();
        tickBoards();
    }

    void crown(Player p) {
        if (rec.getBoolean("players." + p.getUniqueId() + ".legend", false)) p.playerListName(LegacyComponentSerializer.legacySection().deserialize("\u00a76\u265b \u00a7f" + p.getName()));
    }

    // ---------- other events ----------
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Run r = runs.get(p.getUniqueId());
        if (r == null) return;
        Stage s = stages.get(r.stage);
        if (s == null) return;
        switch (e.getCause()) {
            case LAVA -> { e.setCancelled(true); p.setFireTicks(0); if (!in(s.start, p.getLocation())) fall(p, r, s); }
            case FIRE, FIRE_TICK, HOT_FLOOR, FALL -> { e.setCancelled(true); p.setFireTicks(0); }
            default -> { }
        }
    }
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (ownTeleport.contains(id)) return;
        Run r = runs.get(id);
        if (r != null) stop(e.getPlayer(), r.running ? "Run stopped: you teleported." : null);
    }
    @EventHandler public void onQuit(PlayerQuitEvent e) { runs.remove(e.getPlayer().getUniqueId()); }
    @EventHandler public void onDeath(PlayerDeathEvent e) { runs.remove(e.getEntity().getUniqueId()); }
    @EventHandler public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer(); String base = "players." + p.getUniqueId();
        if (rec.contains(base)) rec.set(base + ".name", p.getName());
        crown(p);
    }

    // ---------- tickers ----------
    void tickBars() {
        if (!actionBar || runs.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Run> en : runs.entrySet()) {
            Player p = Bukkit.getPlayer(en.getKey()); Run r = en.getValue(); Stage s = stages.get(r.stage);
            if (p == null || s == null) continue;
            if (now - r.lastFall < 1500 && r.falls > 0 && !r.running) continue;
            p.sendActionBar(Component.text(r.running
                ? "\u00a76Stage " + s.n + " \u00a7e" + fmt(now - r.startMs + r.falls * fallPenaltyMs) + (r.falls > 0 ? " \u00a77falls " + r.falls + (fallPenaltyMs > 0 ? " (+" + (r.falls * fallPenaltyMs / 1000) + " s)" : "") : "")
                : "\u00a76Stage " + s.n + " \u00a77step off the ledge to start the clock"));
        }
    }

    void tickTrails() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            String t = rec.getString("players." + p.getUniqueId() + ".trail", "");
            if (t.isEmpty() || t.equals("off") || p.getGameMode() == GameMode.SPECTATOR || p.isInvisible()) continue;
            Location l = p.getLocation().add(0, 0.1, 0);
            p.getWorld().spawnParticle(t.equals("soul") ? Particle.SOUL_FIRE_FLAME : Particle.FLAME, l, 1, 0.15, 0.02, 0.15, 0.005);
        }
    }

    String boardText(Board b) {
        StringBuilder sb = new StringBuilder();
        if (b.what.startsWith("text:")) return b.what.substring(5).replace("|", "\n").replace('&', '\u00a7');
        if (b.what.equals("help")) {
            sb.append("\u00a76\u00a7lThe Trials of Dunmarrow\n\u00a7fSeven stages. Each one opens the next.\n\u00a7fThe clock starts when you step off the first ledge.\n\u00a7fFall in the lava and you go back to your last checkpoint.\n\u00a7fEvery fall adds 5 seconds to your time.\n\u00a7eBeat stage ").append(missionStage)
              .append(" to unlock the beast, who guards the Dunmarrow Shard.\n\u00a7cThe stages after it have no checkpoints.\n\u00a77/trials shows your times. /trials top <stage> shows the best.");
            return sb.toString();
        }
        int what; int rows;
        if (b.what.equals("stage")) { Stage s = stages.get(b.stage); what = b.stage; rows = 5; sb.append("\u00a76\u00a7lStage ").append(b.stage).append("\n\u00a7e").append(s == null ? "" : s.name).append("\n"); if (b.stage > missionStage) sb.append("\u00a77bonus trial, opens when Dunmar's Bane falls\n"); }
        else if (b.what.equals("balrog")) { what = -2; rows = 10; sb.append("\u00a74\u00a7lSlayers of Dunmar's Bane\n\u00a77fastest kills\n"); }
        else if (b.what.equals("legend")) { what = -1; rows = 10; sb.append("\u00a76\u00a7lLegends of Dunmarrow\n\u00a77all ").append(stages.size()).append(" stages, best times added up\n"); }
        else { what = 0; rows = 10; sb.append("\u00a76\u00a7lThe Trials of Dunmarrow\n\u00a77stages 1 to ").append(missionStage).append(", best times added up\n"); }
        List<Object[]> t = top(what);
        if (t.isEmpty()) sb.append("\u00a78no times yet");
        for (int i = 0; i < Math.min(rows, t.size()); i++) sb.append(i == 0 ? "\u00a7e" : "\u00a7f").append(i + 1).append(". ").append(nameOf((String) t.get(i)[0])).append("  \u00a7e").append(fmt((Long) t.get(i)[1])).append(fallsTag((String) t.get(i)[0], what)).append(i + 1 < Math.min(rows, t.size()) ? "\n" : "");
        return sb.toString();
    }

    void tickBoards() {
        for (Board b : boards) {
            Location l = b.loc;
            if (l == null || l.getWorld() == null || !l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) continue;
            TextDisplay d = null;
            for (Entity en : l.getWorld().getNearbyEntities(l, 0.6, 0.6, 0.6)) if (en instanceof TextDisplay td && en.getScoreboardTags().contains(TAG)) { d = td; break; }
            if (d == null) d = l.getWorld().spawn(l, TextDisplay.class, n -> {
                n.setPersistent(false); n.addScoreboardTag(TAG); n.setBillboard(Display.Billboard.CENTER); n.setLineWidth(320);
                n.setBrightness(new Display.Brightness(15, 15)); n.setSeeThrough(false); n.setShadowed(true);
            });
            d.text(LegacyComponentSerializer.legacySection().deserialize(boardText(b)));
        }
    }
    void removeBoards() {
        for (World w : Bukkit.getWorlds()) for (Chunk c : w.getLoadedChunks()) for (Entity en : c.getEntities()) if (en instanceof TextDisplay && en.getScoreboardTags().contains(TAG)) en.remove();
    }

    // ---------- commands ----------
    String findId(String name) {
        ConfigurationSection ps = rec.getConfigurationSection("players");
        if (ps == null) return null;
        for (String id : ps.getKeys(false)) if (name.equalsIgnoreCase(ps.getString(id + ".name"))) return id;
        return null;
    }
    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (cmd.getName().equalsIgnoreCase("dunmar")) return balrog.command(sender, a);
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        boolean admin = sender.hasPermission("dunmarrowtrials.admin");
        switch (sub) {
            case "" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage("Players: /trials. Console: /trials top <stage|mission|legend>, reset <player>, setdone <player> <n>, reload."); return true; }
                UUID id = p.getUniqueId(); int d = done(id);
                p.sendMessage(PRE + "You have beaten \u00a7e" + d + "\u00a7f of " + stages.size() + " stages." + (rec.getBoolean("players." + id + ".shard", false) ? " \u00a7bYou hold the Dunmarrow Shard." : d >= missionStage ? " \u00a74Dunmar's Bane awaits on the Narrow Span." : ""));
                for (Stage s : stages.values()) { long b = best(id, s.n); p.sendMessage(" \u00a76" + s.n + ". \u00a7f" + s.name + "  " + (b > 0 ? "\u00a7e" + fmt(b) + fallsTag(id.toString(), s.n) : s.n <= d + 1 ? "\u00a77open" : "\u00a78locked")); }
                p.sendMessage(" \u00a77/trials top <stage|mission|legend>, /trials quit, /trials trail <ember|soul|off>");
            }
            case "top" -> {
                String w = a.length > 1 ? a[1].toLowerCase() : "mission"; int what;
                if (w.equals("mission")) what = 0; else if (w.equals("legend")) what = -1; else if (w.equals("bane")) what = -2; else { try { what = Integer.parseInt(w); } catch (Exception e) { what = 0; } if (!stages.containsKey(what)) what = 0; }
                List<Object[]> t = top(what);
                sender.sendMessage(PRE + "\u00a76Best times: " + (what == -2 ? "fastest kills of Dunmar's Bane" : what > 0 ? "stage " + what + ", " + stages.get(what).name : what == 0 ? "stages 1 to " + missionStage + " added up" : "all stages added up"));
                if (t.isEmpty()) sender.sendMessage(" \u00a78no times yet");
                for (int i = 0; i < Math.min(10, t.size()); i++) sender.sendMessage(" \u00a7f" + (i + 1) + ". " + nameOf((String) t.get(i)[0]) + "  \u00a7e" + fmt((Long) t.get(i)[1]) + fallsTag((String) t.get(i)[0], what));
            }
            case "quit", "leave" -> { if (sender instanceof Player p) { if (runs.containsKey(p.getUniqueId())) stop(p, "Run stopped."); else p.sendMessage(PRE + "You are not in a run."); } }
            case "trail" -> {
                if (!(sender instanceof Player p)) return true;
                String base = "players." + p.getUniqueId(); int d = done(p.getUniqueId());
                String w = a.length > 1 ? a[1].toLowerCase() : (rec.getString(base + ".trail", "off").equals("off") ? "on" : "off");
                if (d <= missionStage) { p.sendMessage(PRE + "Trails are the reward for the stages after stage " + missionStage + "."); return true; }
                if (w.equals("on")) w = d >= stages.size() ? "soul" : "ember";
                if (w.equals("soul") && d < stages.size()) { p.sendMessage(PRE + "The Soulfire Trail is for those who finish the last stage."); return true; }
                if (!w.equals("soul") && !w.equals("ember") && !w.equals("off")) { p.sendMessage(PRE + "/trials trail <ember|soul|off>"); return true; }
                rec.set(base + ".trail", w); saveRec();
                p.sendMessage(PRE + "Trail: \u00a7e" + w);
            }
            case "reload" -> { if (!admin) return true; removeBoards(); saveRec(); load(); runs.clear(); sender.sendMessage(PRE + "Reloaded: " + stages.size() + " stages."); }
            case "reset" -> {
                if (!admin || a.length < 2) return true;
                String id = findId(a[1]); if (id == null) { sender.sendMessage(PRE + "No records for " + a[1]); return true; }
                rec.set("players." + id, null); saveRec(); tickBoards(); sender.sendMessage(PRE + "Cleared all trial records of " + a[1] + ".");
            }
            case "setdone" -> {
                if (!admin || a.length < 3) return true;
                Player t = Bukkit.getPlayerExact(a[1]); String id = t != null ? t.getUniqueId().toString() : findId(a[1]);
                if (id == null) { sender.sendMessage(PRE + a[1] + " has to be online or have a record."); return true; }
                int n; try { n = Integer.parseInt(a[2]); } catch (Exception e) { return true; }
                rec.set("players." + id + ".done", Math.max(0, Math.min(stages.size(), n))); if (t != null) rec.set("players." + id + ".name", t.getName()); saveRec();
                sender.sendMessage(PRE + a[1] + " now counts as having beaten " + n + " stages (no times were added).");
            }
            default -> sender.sendMessage(PRE + "/trials, /trials top <stage|mission|legend>, /trials quit, /trials trail");
        }
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        if (a.length == 1) return List.of("top", "quit", "trail");
        if (a.length == 2 && a[0].equalsIgnoreCase("top")) return List.of("mission", "legend", "bane", "1", "2", "3", "4", "5", "6", "7");
        if (a.length == 2 && a[0].equalsIgnoreCase("trail")) return List.of("ember", "soul", "off");
        return List.of();
    }
}
