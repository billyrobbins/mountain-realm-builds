package ironspireescape;

import java.io.File;
import java.io.IOException;
import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/** The Ironspire: seven puzzle chambers, a shard on the pinnacle and a long glide home. */
public final class IronspireEscape extends JavaPlugin implements Listener {
    static final String TAG = "ironesc", PRE = "§8[§6Ironspire§8] §r";
    static final String[] NAMES = {"Hall of Seals", "Chamber of Keys", "Chamber of Cogs", "Drowned Vault",
            "Chamber of Mirrors", "Forge Lock", "Chamber of Stars", "Seeing Stone"};
    static final int TEAM_MAX = 4;
    static final long ABANDON_MS = 300_000, HINT_PENALTY = 120;

    private final Map<UUID, Team> teams = new HashMap<>();
    /** chamber -> the room being played in it */
    private final Map<Integer, Room> rooms = new HashMap<>();
    private final Set<UUID> gliding = new HashSet<>();
    private final Map<UUID, Long> nagged = new HashMap<>();
    private final Random random = new Random();
    private File recordFile, placedFile;
    private YamlConfiguration records, placed;
    private int ticks;

    @Override public void onEnable() {
        getDataFolder().mkdirs();
        recordFile = new File(getDataFolder(), "records.yml");
        placedFile = new File(getDataFolder(), "placed.yml");
        records = YamlConfiguration.loadConfiguration(recordFile);
        placed = YamlConfiguration.loadConfiguration(placedFile);
        restoreLeftovers();
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 20L, 1L);
        getLogger().info("Ironspire ready: 7 chambers.");
    }

    @Override public void onDisable() {
        rooms.values().forEach(Room::destroy);
        rooms.clear();
        teams.values().forEach(t -> t.markEntities.forEach(Entity::remove));
        save(records, recordFile);
        save(placed, placedFile);
    }

    private void save(YamlConfiguration y, File f) {
        try { y.save(f); } catch (IOException e) { getLogger().warning("Could not save " + f.getName() + ": " + e.getMessage()); }
    }

    // ---- crash safety: every changed block is noted until it is put back ----
    private static String key(Block b) { return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ(); }
    private boolean placedDirty;

    void remember(Block b, BlockData was) {
        placed.set(key(b), was.getAsString());
        placedDirty = true;
    }

    void forget(List<Block> blocks) {
        for (Block b : blocks) placed.set(key(b), null);
        placedDirty = true;
    }

    private void restoreLeftovers() {
        for (String k : new ArrayList<>(placed.getKeys(false))) {
            String[] s = k.split(",");
            World w = Bukkit.getWorld(s[0]);
            if (w == null) continue;
            w.getBlockAt(Integer.parseInt(s[1]), Integer.parseInt(s[2]), Integer.parseInt(s[3]))
                    .setBlockData(Bukkit.createBlockData(placed.getString(k)), false);
            placed.set(k, null);
        }
        save(placed, placedFile);
    }

    // ---- records ----
    private int cleared(UUID u) { return records.getInt("players." + u + ".cleared", 0); }

    private void set(Player p, String field, Object v) {
        records.set("players." + p.getUniqueId() + ".name", p.getName());
        records.set("players." + p.getUniqueId() + "." + field, v);
        save(records, recordFile);
    }

    // ---- where is a player ----
    private static boolean inTower(Location l) {
        return l.getWorld().getEnvironment() == World.Environment.NORMAL
                && Math.abs(l.getBlockX() - Layout.CX) <= 13 && Math.abs(l.getBlockZ() - Layout.CZ) <= 13
                && l.getBlockY() > Layout.FLOOR[0] && l.getBlockY() < Layout.PINNACLE + 12;
    }

    /** 0 = hall or elsewhere, 1..7 = that chamber, 8 = the pinnacle */
    private static int levelAt(Location l) {
        if (!inTower(l)) return 0;
        int x = l.getBlockX() - Layout.CX, y = l.getBlockY(), z = l.getBlockZ() - Layout.CZ;
        if (y >= Layout.PINNACLE) return 8;
        for (int i = 7; i >= 1; i--)
            if (y > Layout.FLOOR[i] && y <= Layout.FLOOR[i] + 13) return Layout.inside(i, x, z) ? i : 0;
        return 0;
    }

    private static boolean staff(Player p) {
        return p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR;
    }

    private Location hall(World w) {
        return new Location(w, Layout.CX - 4.5, Layout.FLOOR[0] + 1, Layout.CZ + 8.5, 180, 0);
    }

    // ---- teams ----
    private Team start(Player p, boolean fresh) {
        Team old = teams.get(p.getUniqueId());
        if (old != null) leave(p);
        Team t = new Team(p.getUniqueId(), random);
        int done = cleared(p.getUniqueId());
        t.floor = fresh || done >= 7 ? 1 : done + 1;
        t.fullRun = t.floor == 1;
        teams.put(p.getUniqueId(), t);
        spawnMarks(t, p.getWorld());
        p.sendMessage(PRE + "§fYour company is ready. Next: §e" + NAMES[t.floor] + "§f.");
        p.sendMessage(PRE + "§7Up to " + TEAM_MAX + " may climb together: §f/escape invite <name>§7. Stuck? §f/escape hint§7 (adds 2 minutes).");
        return t;
    }

    private void leave(Player p) {
        Team t = teams.remove(p.getUniqueId());
        if (t == null) return;
        t.members.remove(p.getUniqueId());
        t.fullRun = false;
        for (Entity e : t.markEntities) p.hideEntity(this, e);
        if (t.members.isEmpty()) {
            if (t.room != null) release(t.room);
            t.markEntities.forEach(Entity::remove);
        } else t.say("§7" + p.getName() + " has left the company.");
    }

    private void release(Room room) {
        if (!room.solved && !room.gone) room.team.solvingMillis += System.currentTimeMillis() - roomStart.getOrDefault(room, System.currentTimeMillis());
        room.destroy();
        rooms.remove(room.level, room);
        if (room.team.room == room) room.team.room = null;
    }

    // ---- the seven marks the last chamber asks about ----
    private static final String[] MARK_COLOUR = {"§c", "§9", "§a", "§e", "§f", "§5", "§3"};

    private void spawnMarks(Team t, World w) {
        for (int level = 0; level < 7; level++) {
            // low down near a wall, a different place for every company
            int h = Layout.HALF[level];
            final int n0 = level;
            int[][] spots = {{-h + 1, -3}, {-h + 1, 3}, {h - 1, -3}, {h - 1, 3}, {-3, -h + 1}, {3, -h + 1}, {-3, h - 1}, {3, h - 1}};
            List<int[]> open = Arrays.stream(spots).filter(q -> w.getBlockAt(Layout.CX + q[0], Layout.FLOOR[n0] + 2, Layout.CZ + q[1]).getType().isAir()).toList();
            int[] s = open.isEmpty() ? spots[0] : open.get(random.nextInt(open.size()));
            Location at = new Location(w, Layout.CX + s[0] + 0.5, Layout.FLOOR[level] + 2.1, Layout.CZ + s[1] + 0.5);
            final int n = level;
            TextDisplay d = w.spawn(at, TextDisplay.class, e -> {
                e.setPersistent(false);
                e.setVisibleByDefault(false);
                e.addScoreboardTag(TAG);
                e.setBillboard(Display.Billboard.CENTER);
                e.setText(MARK_COLOUR[t.marks[n]] + "✦ " + Rooms.StoneRoom.NUM[n]);
                e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(0.7f, 0.7f, 0.7f), new AxisAngle4f()));
            });
            t.markEntities.add(d);
        }
        showMarks(t);
    }

    /** marks vanish if their chunk unloads; put them back */
    private void ensureMarks(Team t, World w) {
        if (t.markEntities.stream().allMatch(Entity::isValid)) return;
        t.markEntities.forEach(Entity::remove);
        t.markEntities.clear();
        spawnMarks(t, w);
    }

    private void showMarks(Team t) {
        for (Player p : t.online()) for (Entity e : t.markEntities) p.showEntity(this, e);
    }

    String markPlace(Team t, int level) {
        if (t.markEntities.size() <= level) return NAMES[level];
        Location l = t.markEntities.get(level).getLocation();
        double x = l.getX() - Layout.CX - 0.5, z = l.getZ() - Layout.CZ - 0.5;
        String side = Math.abs(x) > Math.abs(z) ? (x < 0 ? "west" : "east") : (z < 0 ? "north" : "south");
        return NAMES[level] + ", by the " + side + " wall";
    }

    // ---- play ----
    private void tick() {
        ticks++;
        for (Room room : new ArrayList<>(rooms.values())) {
            room.tick(ticks);
            if (ticks % 20 != 0) continue;
            boolean occupied = room.team.online().stream().anyMatch(p -> levelAt(p.getLocation()) == room.level);
            if (occupied) room.lastSeen = System.currentTimeMillis();
            else if (System.currentTimeMillis() - room.lastSeen > ABANDON_MS) release(room);
        }
        if (ticks % 5 == 0) pad();
        if (ticks % 20 != 0) return;
        if (placedDirty) { save(placed, placedFile); placedDirty = false; }
        for (Player p : Bukkit.getOnlinePlayers()) {
            int level = levelAt(p.getLocation());
            if (level >= 1 && level <= 7) enter(p, level);
        }
    }

    // ---- the sparkling start pad in the first chamber ----
    private TextDisplay padLabel;

    private static boolean onPad(Location l) {
        return levelAt(l) == 1 && l.getBlockY() == Layout.FLOOR[1] + 1
                && Math.abs(l.getBlockX() - Layout.CX - Layout.PAD[0]) <= 1 && Math.abs(l.getBlockZ() - Layout.CZ - Layout.PAD[1]) <= 1;
    }

    private void pad() {
        World w = Bukkit.getWorlds().get(0);
        Location mid = new Location(w, Layout.CX + Layout.PAD[0] + 0.5, Layout.FLOOR[1] + 1, Layout.CZ + Layout.PAD[1] + 0.5);
        if (!w.isChunkLoaded(mid.getBlockX() >> 4, mid.getBlockZ() >> 4)
                || w.getPlayers().stream().noneMatch(p -> p.getLocation().distanceSquared(mid) < 40 * 40)) return;
        if (padLabel == null || !padLabel.isValid()) {
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                Block b = w.getBlockAt(mid.getBlockX() + dx, Layout.FLOOR[1], mid.getBlockZ() + dz);
                if (!placed.contains(key(b))) remember(b, b.getBlockData());
                b.setType(dx == 0 && dz == 0 ? Material.GOLD_BLOCK : Material.SEA_LANTERN, false);
            }
            padLabel = w.spawn(mid.clone().add(0, 2.6, 0), TextDisplay.class, d -> {
                d.setPersistent(false);
                d.addScoreboardTag(TAG);
                d.setBillboard(Display.Billboard.CENTER);
                d.setText("§6§lStart the Escape\n§fStand in the sparkles");
            });
        }
        w.spawnParticle(Particle.DUST, mid.clone().add(0, 1.1, 0), 14, 0.8, 0.8, 0.8, 0, new Particle.DustOptions(Color.ORANGE, 1.2f));
        w.spawnParticle(Particle.END_ROD, mid.clone().add(0, 0.8, 0), 3, 0.8, 0.6, 0.8, 0.01);
    }

    private void nag(Player p, String msg) {
        long now = System.currentTimeMillis();
        if (now - nagged.getOrDefault(p.getUniqueId(), 0L) < 8000) return;
        nagged.put(p.getUniqueId(), now);
        p.sendMessage(PRE + msg);
    }

    private void enter(Player p, int level) {
        Team t = teams.get(p.getUniqueId());
        boolean pad = level == 1 && onPad(p.getLocation());
        if (level == 1 && !pad) {
            if (rooms.get(1) == null && (t == null || t.floor == 1)) nag(p, "§fStand in the §6sparkles§f to start the escape.");
            return;
        }
        // the pad also starts a fresh climb for someone who has already finished
        if (pad && (t == null || t.floor > 7)) t = start(p, false);
        if (t == null) {
            if (level == cleared(p.getUniqueId()) + 1 && !staff(p)) t = start(p, false);
            else { nag(p, "§7Type §f/escape start§7 to play this tower."); return; }
        }
        if (pad && t.floor > 1) { nag(p, "§fYour company continues at the §e" + NAMES[t.floor] + "§f. For a fresh climb: §f/escape start new"); return; }
        if (t.floor != level) return;
        Room there = rooms.get(level);
        if (there == null) {
            if (t.room != null) release(t.room);
            ensureMarks(t, p.getWorld());
            Room room = Rooms.create(this, t, level, p.getWorld());
            rooms.put(level, room);
            t.room = room;
            room.build();
            roomBuilt(room);
            showMarks(t);
            t.say("§6§l" + NAMES[level]);
            for (Player m : t.online()) m.sendTitle("§6" + NAMES[level], "§7Chamber " + level + " of 7", 5, 50, 10);
        } else if (there.team != t) nag(p, "§cAnother company is working in this chamber. Wait for them to finish.");
    }

    // ---- wrong keys seal the chests for longer each time; leaving the company does not clear it ----
    private final Map<UUID, Integer> wrongKeys = new HashMap<>();
    private final Map<UUID, Long> sealedUntil = new HashMap<>();

    long sealedFor(Team t) {
        long until = 0;
        for (UUID u : t.members) until = Math.max(until, sealedUntil.getOrDefault(u, 0L));
        return Math.max(0, (until - System.currentTimeMillis() + 999) / 1000);
    }

    int seal(Team t) {
        int fails = 1;
        for (UUID u : t.members) fails = Math.max(fails, wrongKeys.getOrDefault(u, 0) + 1);
        int seconds = 30 << Math.min(3, fails - 1);
        for (UUID u : t.members) {
            wrongKeys.put(u, fails);
            sealedUntil.put(u, System.currentTimeMillis() + seconds * 1000L);
        }
        return seconds;
    }

    void solved(Room room) {
        Team t = room.team;
        int level = room.level;
        getLogger().info(t.names() + " opened chamber " + level);
        t.solvingMillis += System.currentTimeMillis() - roomStart.getOrDefault(room, System.currentTimeMillis());
        t.floor = level + 1;
        for (Player p : t.online()) {
            if (!inTower(p.getLocation())) continue;
            if (cleared(p.getUniqueId()) == level - 1) set(p, "cleared", level);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1f);
            p.sendTitle("§aThe lock opens", level < 7 ? "§fClimb to the " + NAMES[level + 1] : "§fClimb to the pinnacle", 5, 70, 15);
        }
        if (level == 7) finish(t);
        getServer().getScheduler().runTaskLater(this, () -> { if (!room.gone) release(room); }, 100L);
    }

    private final Map<Room, Long> roomStart = new WeakHashMap<>();

    private void finish(Team t) {
        long total = t.solvingMillis + t.penalty * 1000;
        List<String> names = t.online().stream().map(Player::getName).toList();
        t.say("§aAll seven chambers are open. Time in the chambers: §e" + fmt(total) + "§a, penalties included.");
        if (!t.fullRun || t.online().stream().anyMatch(IronspireEscape::staff)) return;
        for (Player p : t.online()) {
            long best = records.getLong("players." + p.getUniqueId() + ".best", 0);
            if (best == 0 || total < best) {
                set(p, "best", total);
                set(p, "company", String.join(", ", names));
            }
        }
    }

    static String fmt(long ms) {
        long s = ms / 1000;
        return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null) return;
        boolean right = e.getAction() == Action.RIGHT_CLICK_BLOCK;
        Player p = e.getPlayer();
        for (Room room : rooms.values()) {
            Runnable r = room.buttons.get(b);
            if (r == null) continue;
            e.setCancelled(true);
            if (!right || e.getHand() != EquipmentSlot.HAND) return;
            if (room.team != teams.get(p.getUniqueId())) { nag(p, "§cThis is another company's chamber."); return; }
            if (!room.solved) r.run();
            return;
        }
        // the shard stand on the pinnacle
        if (right && e.getHand() == EquipmentSlot.HAND && inTower(b.getLocation()) && b.getY() >= Layout.PINNACLE
                && b.getX() == Layout.CX && b.getZ() == Layout.CZ) claim(p);
    }

    private void claim(Player p) {
        if (cleared(p.getUniqueId()) < 7) { p.sendMessage(PRE + "§cThe shard will not answer until all seven chambers are open to you."); return; }
        if (records.getBoolean("players." + p.getUniqueId() + ".shard")) {
            p.sendMessage(PRE + "§7You already carry the Ironspire Shard. Step off the leap stone to glide.");
            return;
        }
        set(p, "shard", true);
        Bukkit.broadcastMessage(PRE + "§e" + p.getName() + "§f has climbed the Ironspire and claimed its §6crown shard§f.");
        p.sendMessage(PRE + "§fNow walk off the §eleap stone§f to the south, and fly.");
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 0.7f);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        for (Room room : rooms.values()) if (room.saved.containsKey(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo(), from = e.getFrom();
        Player p = e.getPlayer();
        glide(p, to, from);
        if (to.getBlockX() == from.getBlockX() && to.getBlockY() == from.getBlockY() && to.getBlockZ() == from.getBlockZ()) return;
        int level = levelAt(to);
        if (level == 0) return;
        if (!staff(p) && cleared(p.getUniqueId()) < level - 1) {
            e.setCancelled(true);
            p.teleport(hall(p.getWorld()));
            nag(p, "§cThe way is barred. Open the " + NAMES[cleared(p.getUniqueId()) + 1] + " first.");
            return;
        }
        Room room = level <= 7 ? rooms.get(level) : null;
        if (room != null && room.team == teams.get(p.getUniqueId()) && to.getBlockY() == room.floor() + 1)
            room.step(p, to.getBlockX() - Layout.CX, to.getBlockZ() - Layout.CZ);
    }

    // ---- the leap from the pinnacle ----
    private void glide(Player p, Location to, Location from) {
        UUID u = p.getUniqueId();
        if (gliding.contains(u)) {
            if (p.isOnGround() || p.isInWater() || p.isFlying()) {
                gliding.remove(u);
                p.setGliding(false);
            }
            return;
        }
        boolean offTheStone = to.getY() < from.getY() && to.getY() > Layout.PINNACLE - 8 && to.getY() < Layout.PINNACLE + 3
                && Math.abs(to.getX() - Layout.CX - 0.5) < 3 && to.getZ() - Layout.CZ > 17.5 && to.getZ() - Layout.CZ < 22;
        if (offTheStone && !staff(p) && records.getBoolean("players." + u + ".shard")) {
            gliding.add(u);
            p.setGliding(true);
        }
    }

    @EventHandler
    public void onGlideToggle(EntityToggleGlideEvent e) {
        if (!e.isGliding() && gliding.contains(e.getEntity().getUniqueId()) && !((Player) e.getEntity()).isOnGround())
            e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL && e.getCause() != EntityDamageEvent.DamageCause.FLY_INTO_WALL) return;
        if (gliding.contains(p.getUniqueId()) || levelAt(p.getLocation()) > 0) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        gliding.remove(e.getPlayer().getUniqueId());
        leave(e.getPlayer());
    }

    // ---- /escape ----
    @Override public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(Locale.ROOT);
        if (sub.equals("top")) { top(s); return true; }
        if (sub.equals("admin")) { admin(s, a); return true; }
        if (!(s instanceof Player p)) { s.sendMessage("Players only."); return true; }
        Team t = teams.get(p.getUniqueId());
        switch (sub) {
            case "start" -> start(p, a.length > 1 && a[1].equalsIgnoreCase("new"));
            case "invite" -> {
                Player o = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                if (o == null || o == p) p.sendMessage(PRE + "§cName a player who is online.");
                else {
                    if (t == null) t = start(p, false);
                    t.invited.add(o.getUniqueId());
                    o.sendMessage(PRE + "§e" + p.getName() + "§f invites you up the tower. Type §e/escape join " + p.getName());
                    p.sendMessage(PRE + "§fInvitation sent.");
                }
            }
            case "join" -> {
                Player o = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                Team host = o == null ? null : teams.get(o.getUniqueId());
                if (host == null || !host.invited.contains(p.getUniqueId())) p.sendMessage(PRE + "§cNo invitation from them.");
                else if (host.members.size() >= TEAM_MAX) p.sendMessage(PRE + "§cThat company is full.");
                else if (host != t) {
                    leave(p);
                    host.members.add(p.getUniqueId());
                    teams.put(p.getUniqueId(), host);
                    if (host.solvingMillis > 0 || host.room != null) host.fullRun = false;
                    int next = Math.min(7, cleared(p.getUniqueId())) + 1;
                    // a newcomer who is further behind brings the company down to their floor
                    if (next <= 7 && next < host.floor && cleared(p.getUniqueId()) < 7) {
                        if (host.room != null) release(host.room);
                        host.floor = next;
                    }
                    showMarks(host);
                    host.say("§a" + p.getName() + " joins the company. Next: §e" + (host.floor <= 7 ? NAMES[host.floor] : "the pinnacle"));
                }
            }
            case "hint" -> {
                if (t == null || t.room == null || t.room.solved) p.sendMessage(PRE + "§7Step into your next chamber first.");
                else {
                    int n = Math.min(1, hintCount.merge(t.room, 1, Integer::sum) - 1);
                    t.penalty += HINT_PENALTY;
                    t.hints++;
                    t.say("§bHint: §f" + t.room.hint(n) + " §7(+2 minutes)");
                }
            }
            case "reset" -> {
                if (t == null || t.room == null || t.room.solved) p.sendMessage(PRE + "§7There is nothing to reset.");
                else if (!(t.room instanceof Rooms.KeysRoom)) { t.room.reset(); t.say("§7The chamber is reset."); }
            }
            case "leave" -> { leave(p); p.sendMessage(PRE + "§7You leave the company. Opened chambers stay open to you."); }
            case "progress" -> p.sendMessage(PRE + "§fChambers opened: §e" + cleared(p.getUniqueId()) + " of 7"
                    + (records.getBoolean("players." + p.getUniqueId() + ".shard") ? "§f, shard claimed." : "."));
            default -> p.sendMessage(PRE + "§f/escape start §7| start new §f| invite | join | hint | reset | leave | progress | top");
        }
        return true;
    }

    private final Map<Room, Integer> hintCount = new WeakHashMap<>();

    void roomBuilt(Room room) { roomStart.put(room, System.currentTimeMillis()); }

    private void top(CommandSender s) {
        ConfigurationSection all = records.getConfigurationSection("players");
        List<String[]> rows = new ArrayList<>();
        if (all != null) for (String id : all.getKeys(false)) {
            long best = all.getLong(id + ".best", 0);
            if (best > 0) rows.add(new String[] {String.valueOf(best), all.getString(id + ".name", "?")});
        }
        rows.sort(Comparator.comparingLong(r -> Long.parseLong(r[0])));
        s.sendMessage(PRE + "§eFastest full climbs");
        if (rows.isEmpty()) s.sendMessage("§7Nobody has climbed all seven in one sitting yet.");
        for (int i = 0; i < Math.min(10, rows.size()); i++)
            s.sendMessage("§f" + (i + 1) + ". " + rows.get(i)[1] + " §e" + fmt(Long.parseLong(rows.get(i)[0])));
    }

    /** ops: /escape admin set <player> <0-7> | clear */
    private void admin(CommandSender s, String[] a) {
        if (!s.hasPermission("ironspireescape.admin")) { s.sendMessage(PRE + "§cOps only."); return; }
        if (a.length == 4 && a[1].equals("set") && Bukkit.getPlayerExact(a[2]) != null && a[3].matches("[0-7]")) {
            Player p = Bukkit.getPlayerExact(a[2]);
            leave(p);
            set(p, "cleared", Integer.parseInt(a[3]));
            if (!a[3].equals("7")) set(p, "shard", false);
            s.sendMessage(PRE + p.getName() + " now has " + a[3] + " chambers open.");
        } else if (a.length == 2 && a[1].equals("clear")) {
            new ArrayList<>(rooms.values()).forEach(this::release);
            s.sendMessage(PRE + "All chambers cleared.");
        } else s.sendMessage(PRE + "/escape admin set <player> <0-7> | clear");
    }
}
