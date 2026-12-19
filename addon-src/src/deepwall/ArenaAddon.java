package deepwall;

import com.meteordevelopments.duels.api.event.match.MatchEndEvent;
import com.meteordevelopments.duels.api.event.match.MatchStartEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Display;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ArenaAddon extends JavaPlugin implements Listener {

    /** One arena floor: a box, and while a match runs the original state of every block that changed in it. */
    static final class Box {
        final String name; final int x1, y1, z1, x2, y2, z2;
        final Map<Long, BlockData> changed = new HashMap<>();
        boolean active;          // a match is running, or the arena is still settling after one
        int generation;          // bumped at every match start, so an old settle task never closes a new match
        Box(String name, List<Integer> c) {
            this.name = name;
            x1 = Math.min(c.get(0), c.get(3)); x2 = Math.max(c.get(0), c.get(3));
            y1 = Math.min(c.get(1), c.get(4)); y2 = Math.max(c.get(1), c.get(4));
            z1 = Math.min(c.get(2), c.get(5)); z2 = Math.max(c.get(2), c.get(5));
        }
        boolean has(int x, int y, int z) { return x >= x1 && x <= x2 && y >= y1 && y <= y2 && z >= z1 && z <= z2; }
    }

    private final Map<String, Box> boxes = new LinkedHashMap<>();
    private final Map<UUID, Box> fighters = new HashMap<>();
    private final Set<Material> allowed = EnumSet.noneOf(Material.class);
    private String worldName;
    private File recordsFile;
    private YamlConfiguration records;
    private TextDisplay board;
    private boolean boardDirty = true;

    private static long key(int x, int y, int z) { return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF); }
    private static int kx(long k) { return (int) (k >> 38); }
    private static int kz(long k) { return (int) (k << 26 >> 38); }
    private static int ky(long k) { int y = (int) (k & 0xFFF); return y >= 2048 ? y - 4096 : y; }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        worldName = getConfig().getString("world", "world");
        for (String s : getConfig().getStringList("allowed")) { Material m = Material.matchMaterial(s); if (m != null) allowed.add(m); else getLogger().warning("Unknown block in allowed list: " + s); }
        ConfigurationSection sec = getConfig().getConfigurationSection("arenas");
        if (sec != null) for (String name : sec.getKeys(false)) { List<Integer> c = sec.getIntegerList(name); if (c.size() == 6) boxes.put(name, new Box(name, c)); else getLogger().warning("Arena " + name + " needs 6 numbers"); }
        recordsFile = new File(getDataFolder(), "records.yml");
        records = YamlConfiguration.loadConfiguration(recordsFile);
        Bukkit.getPluginManager().registerEvents(this, this);
        if (getConfig().getBoolean("board.enabled", true)) Bukkit.getScheduler().runTaskTimer(this, this::tickBoard, 100L, 100L);
        getLogger().info("Loaded " + boxes.size() + " arena boxes, " + allowed.size() + " placeable blocks.");
    }

    @Override
    public void onDisable() {
        for (Box b : boxes.values()) restore(b, true);
        if (board != null && board.isValid()) board.remove();
    }

    // ---------------------------------------------------------------- lookups
    private Box boxAt(Block b) {
        if (!b.getWorld().getName().equals(worldName)) return null;
        int x = b.getX(), y = b.getY(), z = b.getZ();
        for (Box box : boxes.values()) if (box.has(x, y, z)) return box;
        return null;
    }
    private boolean fightsIn(Player p, Box box) { return box != null && box.active && fighters.get(p.getUniqueId()) == box; }
    private boolean admin(Player p) { return p.hasPermission("deepwall.admin") && !fighters.containsKey(p.getUniqueId()); }
    private void remember(Box box, Block b, BlockData original) { box.changed.putIfAbsent(key(b.getX(), b.getY(), b.getZ()), original); }
    private boolean placedThisMatch(Box box, Block b) { return box.changed.containsKey(key(b.getX(), b.getY(), b.getZ())); }

    // ---------------------------------------------------------------- match start and end
    @EventHandler(priority = EventPriority.MONITOR)
    public void onStart(MatchStartEvent e) {
        Box box = boxes.get(e.getMatch().getArena().getName());
        if (box == null) return;
        restore(box, true);                 // never start on a dirty arena
        box.active = true; box.generation++;
        for (Player p : e.getPlayers()) fighters.put(p.getUniqueId(), box);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEnd(MatchEndEvent e) {
        UUID w = e.getWinner(), l = e.getLoser();
        if (w != null && l != null && e.getReason() == MatchEndEvent.Reason.OPPONENT_DEFEAT) record(w, l);
        Box box = boxes.get(e.getMatch().getArena().getName());
        if (box == null) return;
        fighters.values().removeIf(b -> b == box);
        final int gen = box.generation;
        // put it back right away, then again once fluids and falling things have settled
        Bukkit.getScheduler().runTaskLater(this, () -> { if (box.generation == gen) restore(box, false); }, 2L);
        Bukkit.getScheduler().runTaskLater(this, () -> { if (box.generation == gen) restore(box, false); }, 40L);
        Bukkit.getScheduler().runTaskLater(this, () -> { if (box.generation == gen) restore(box, true); }, 80L);
    }

    /** Puts every changed block back. With close=true the arena also stops accepting changes. */
    private void restore(Box box, boolean close) {
        World w = Bukkit.getWorld(worldName);
        if (w != null && !box.changed.isEmpty()) {
            for (Map.Entry<Long, BlockData> en : box.changed.entrySet()) {
                long k = en.getKey();
                w.getBlockAt(kx(k), ky(k), kz(k)).setBlockData(en.getValue(), false);
            }
        }
        if (w != null && (box.active || !box.changed.isEmpty())) {
            for (int cx = box.x1 >> 4; cx <= box.x2 >> 4; cx++) for (int cz = box.z1 >> 4; cz <= box.z2 >> 4; cz++) {
                if (!w.isChunkLoaded(cx, cz)) continue;
                for (Entity en : w.getChunkAt(cx, cz).getEntities()) {
                    if (!(en instanceof Item || en instanceof EnderCrystal || en instanceof AbstractArrow || en instanceof ExperienceOrb || en instanceof AreaEffectCloud)) continue;
                    Location l = en.getLocation();
                    if (box.has(l.getBlockX(), l.getBlockY(), l.getBlockZ())) en.remove();
                }
            }
        }
        if (close) { box.changed.clear(); box.active = false; }
    }

    // ---------------------------------------------------------------- player actions
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Box box = boxAt(e.getBlockPlaced());
        if (box == null) return;
        Player p = e.getPlayer();
        if (fightsIn(p, box) && allowed.contains(e.getBlockPlaced().getType())) { remember(box, e.getBlockPlaced(), e.getBlockReplacedState().getBlockData()); return; }
        if (admin(p)) return;
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Box box = boxAt(e.getBlock());
        if (box == null) return;
        Player p = e.getPlayer();
        if (fightsIn(p, box) && placedThisMatch(box, e.getBlock())) { e.setDropItems(false); e.setExpToDrop(0); return; }
        if (admin(p)) return;
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        Box box = boxAt(e.getBlock());
        if (box == null) return;
        Player p = e.getPlayer();
        Material liquid = e.getBucket() == Material.LAVA_BUCKET ? Material.LAVA : e.getBucket() == Material.WATER_BUCKET ? Material.WATER : null;
        if (fightsIn(p, box) && liquid != null && allowed.contains(liquid)) { remember(box, e.getBlock(), e.getBlock().getBlockData()); return; }
        if (admin(p)) return;
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        Box box = boxAt(e.getBlock());
        if (box == null) return;
        Player p = e.getPlayer();
        if (fightsIn(p, box) && placedThisMatch(box, e.getBlock())) return;      // only liquid from this match can be picked up again
        if (admin(p)) return;
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent e) {
        Box box = boxAt(e.getBlock());
        if (box == null) { Box at = boxAt(e.getEntity().getLocation().getBlock()); if (at == null) return; box = at; }
        Player p = e.getPlayer();
        if (p != null && fightsIn(p, box) && e.getEntity() instanceof EnderCrystal && allowed.contains(Material.END_CRYSTAL)) return;
        if (p != null && admin(p)) return;
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent e) {
        if (boxAt(e.getEntity().getLocation().getBlock()) == null) return;
        if (e.getPlayer() != null && admin(e.getPlayer())) return;
        e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        if (boxAt(e.getEntity().getLocation().getBlock()) == null) return;
        if (e.getRemover() instanceof Player p && admin(p)) return;
        e.setCancelled(true);
    }

    /** No tilling, path making or log stripping on arena floors. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onTool(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getItem() == null) return;
        if (boxAt(e.getClickedBlock()) == null || admin(e.getPlayer())) return;
        String item = e.getItem().getType().name(), block = e.getClickedBlock().getType().name();
        if (item.endsWith("_HOE") || item.endsWith("_SHOVEL") || item.equals("BONE_MEAL") || (item.endsWith("_AXE") && (block.endsWith("_LOG") || block.endsWith("_WOOD") || block.contains("COPPER")))) e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
    }

    // ---------------------------------------------------------------- the world reacting
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        Box from = boxAt(e.getBlock()), to = boxAt(e.getToBlock());
        if (from == null && to == null) return;
        if (to != null && to.active && to == from) { remember(to, e.getToBlock(), e.getToBlock().getBlockData()); return; }
        if (from != null || to != null) e.setCancelled(true);                    // nothing flows in, out, or in an idle arena
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onForm(BlockFormEvent e) { changeOrCancel(e.getBlock(), e); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) { changeOrCancel(e.getBlock(), e); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) { changeOrCancel(e.getBlock(), e); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) { if (boxAt(e.getBlock()) != null) e.setCancelled(true); }

    private void changeOrCancel(Block b, org.bukkit.event.Cancellable e) {
        Box box = boxAt(b);
        if (box == null) return;
        if (box.active) remember(box, b, b.getBlockData()); else e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) { filter(e.blockList()); }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) { filter(e.blockList()); }

    /** Explosions only break what was placed during the match, never the arena itself. */
    private void filter(List<Block> blocks) {
        for (Iterator<Block> it = blocks.iterator(); it.hasNext(); ) {
            Block b = it.next(); Box box = boxAt(b);
            if (box == null) continue;
            if (!(box.active && placedThisMatch(box, b))) it.remove();
        }
    }

    // ---------------------------------------------------------------- records
    private void record(UUID winner, UUID loser) {
        name(winner); name(loser);
        records.set("totals." + winner + ".wins", records.getInt("totals." + winner + ".wins") + 1);
        records.set("totals." + loser + ".losses", records.getInt("totals." + loser + ".losses") + 1);
        records.set("h2h." + winner + "." + loser, records.getInt("h2h." + winner + "." + loser) + 1);
        try { records.save(recordsFile); } catch (IOException ex) { getLogger().warning("Could not save records: " + ex.getMessage()); }
        boardDirty = true;
    }
    private String name(UUID id) {
        OfflinePlayer op = Bukkit.getOfflinePlayer(id);
        String n = op.getName();
        if (n != null) { records.set("names." + id, n); return n; }
        return records.getString("names." + id, id.toString().substring(0, 8));
    }
    private UUID find(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) return online.getUniqueId();
        ConfigurationSection names = records.getConfigurationSection("names");
        if (names != null) for (String id : names.getKeys(false)) if (name.equalsIgnoreCase(names.getString(id))) return UUID.fromString(id);
        return null;
    }
    private int beat(UUID a, UUID b) { return records.getInt("h2h." + a + "." + b); }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        switch (cmd.getName().toLowerCase()) {
            case "arenareset": {
                if (args.length < 1) return false;
                int n = 0;
                for (Box b : boxes.values()) if (args[0].equalsIgnoreCase("all") || args[0].equalsIgnoreCase(b.name)) { if (fighters.containsValue(b)) { sender.sendMessage(Component.text(b.name + " has a match running, skipped.", NamedTextColor.RED)); continue; } restore(b, true); n++; }
                sender.sendMessage(Component.text("Reset " + n + " arena(s).", NamedTextColor.GREEN));
                return true;
            }
            case "h2h": {
                UUID a, b;
                if (args.length >= 2) { a = find(args[0]); b = find(args[1]); }
                else if (args.length == 1 && sender instanceof Player p) { a = p.getUniqueId(); b = find(args[0]); }
                else return false;
                if (a == null || b == null) { sender.sendMessage(Component.text("No duel record found for that player.", NamedTextColor.RED)); return true; }
                int w = beat(a, b), l = beat(b, a);
                sender.sendMessage(Component.text(name(a) + " " + w + " - " + l + " " + name(b), NamedTextColor.GOLD).append(Component.text("  (" + (w + l) + " duels)", NamedTextColor.GRAY)));
                return true;
            }
            case "rivals": {
                UUID a = args.length >= 1 ? find(args[0]) : sender instanceof Player p ? p.getUniqueId() : null;
                if (a == null) { sender.sendMessage(Component.text("No duel record found for that player.", NamedTextColor.RED)); return true; }
                Map<String, int[]> vs = new HashMap<>();
                ConfigurationSection mine = records.getConfigurationSection("h2h." + a);
                if (mine != null) for (String o : mine.getKeys(false)) vs.computeIfAbsent(o, k -> new int[2])[0] = mine.getInt(o);
                ConfigurationSection all = records.getConfigurationSection("h2h");
                if (all != null) for (String o : all.getKeys(false)) { int n = records.getInt("h2h." + o + "." + a); if (n > 0) vs.computeIfAbsent(o, k -> new int[2])[1] = n; }
                List<Map.Entry<String, int[]>> list = new ArrayList<>(vs.entrySet());
                list.sort((x, y) -> (y.getValue()[0] + y.getValue()[1]) - (x.getValue()[0] + x.getValue()[1]));
                sender.sendMessage(Component.text(name(a) + ": " + records.getInt("totals." + a + ".wins") + " wins, " + records.getInt("totals." + a + ".losses") + " losses", NamedTextColor.GOLD));
                if (list.isEmpty()) sender.sendMessage(Component.text("No duels fought yet.", NamedTextColor.GRAY));
                for (int i = 0; i < Math.min(8, list.size()); i++) { int[] v = list.get(i).getValue(); sender.sendMessage(Component.text(" vs " + name(UUID.fromString(list.get(i).getKey())) + ": " + v[0] + " - " + v[1], NamedTextColor.YELLOW)); }
                return true;
            }
            default: return false;
        }
    }

    // ---------------------------------------------------------------- leaderboard board
    private void tickBoard() {
        World w = Bukkit.getWorld(worldName);
        if (w == null) return;
        double x = getConfig().getDouble("board.x"), y = getConfig().getDouble("board.y"), z = getConfig().getDouble("board.z");
        if (!w.isChunkLoaded(((int) Math.floor(x)) >> 4, ((int) Math.floor(z)) >> 4)) { board = null; return; }
        if (board == null || !board.isValid()) {
            board = w.spawn(new Location(w, x, y, z), TextDisplay.class, d -> {
                d.setPersistent(false);
                d.setBillboard(Display.Billboard.CENTER);
                d.setSeeThrough(false);
                d.setShadowed(true);
                d.setLineWidth(260);
                d.setViewRange(0.6f);
            });
            boardDirty = true;
        }
        if (!boardDirty) return;
        boardDirty = false;
        List<String[]> rows = new ArrayList<>();
        ConfigurationSection t = records.getConfigurationSection("totals");
        if (t != null) for (String id : t.getKeys(false)) rows.add(new String[]{records.getString("names." + id, id.substring(0, 8)), String.valueOf(t.getInt(id + ".wins")), String.valueOf(t.getInt(id + ".losses"))});
        rows.sort((a, b) -> Integer.parseInt(b[1]) != Integer.parseInt(a[1]) ? Integer.parseInt(b[1]) - Integer.parseInt(a[1]) : Integer.parseInt(a[2]) - Integer.parseInt(b[2]));
        Component text = Component.text("DEEPWALL CHAMPIONS", NamedTextColor.GOLD, TextDecoration.BOLD).append(Component.newline()).append(Component.text("wins - losses", NamedTextColor.GRAY));
        int lines = getConfig().getInt("board.lines", 10);
        if (rows.isEmpty()) text = text.append(Component.newline()).append(Component.text("No duels fought yet", NamedTextColor.WHITE));
        for (int i = 0; i < Math.min(lines, rows.size()); i++) {
            String[] r = rows.get(i);
            text = text.append(Component.newline()).append(Component.text((i + 1) + ". " + r[0] + "  ", i == 0 ? NamedTextColor.YELLOW : NamedTextColor.WHITE)).append(Component.text(r[1], NamedTextColor.GREEN)).append(Component.text(" - ", NamedTextColor.GRAY)).append(Component.text(r[2], NamedTextColor.RED));
        }
        board.text(text);
    }
}
