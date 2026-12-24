package oldwillow;

import java.io.File;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Old Man Willow stand-in: wander too close to the giant willow, its roots close in, then it swallows you into the hollow root maze.
 *  A relic waits at the end of the maze (one per player). The exit tunnel puts you back outside. */
public class OldWillow extends JavaPlugin implements Listener {
    static final String PRE = "\u00a72[Old Forest] \u00a7f";
    String worldName = "world";
    double cx, cz, ringR, grabR, groundY, yRange;
    Location hollow, outside;
    int[] exitBox = new int[6], relicBlock = new int[3];
    int grabTicks, freeSeconds;
    final Map<UUID, Integer> grabbing = new HashMap<>();   // ticks held
    final Map<UUID, Long> free = new HashMap<>();          // immune until ms
    final Set<UUID> inside = new HashSet<>();
    File recFile; YamlConfiguration rec;
    final Random rnd = new Random();
    static final String[] WHISPERS = {
        "\u00a78The roots creak around you...", "\u00a78Something breathes in the bark.", "\u00a78A voice, soft as moss: \u00a7ahush, little one, rest...",
        "\u00a78The walls feel warm. They shift when you look away.", "\u00a78Sleep, sleep, the willow sings."};

    @Override public void onEnable() {
        saveDefaultConfig(); load();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 10L, 5L);
        getLogger().info("Old Willow ready at " + cx + "," + cz);
    }

    void load() {
        reloadConfig(); var c = getConfig();
        worldName = c.getString("world", "world");
        cx = c.getDouble("willow.x"); cz = c.getDouble("willow.z"); groundY = c.getDouble("willow.y"); yRange = c.getDouble("willow.y-range", 10);
        ringR = c.getDouble("willow.grab-radius", 9); grabR = c.getDouble("willow.hold-radius", 12);
        grabTicks = c.getInt("willow.grab-seconds", 3) * 4; freeSeconds = c.getInt("willow.free-seconds", 120);
        World w = Bukkit.getWorld(worldName);
        hollow = loc(w, c.getDoubleList("hollow.spawn")); outside = loc(w, c.getDoubleList("outside.spawn"));
        List<Integer> e = c.getIntegerList("hollow.exit-box"); for (int i = 0; i < 6 && i < e.size(); i++) exitBox[i] = e.get(i);
        List<Integer> r = c.getIntegerList("hollow.relic-block"); for (int i = 0; i < 3 && i < r.size(); i++) relicBlock[i] = r.get(i);
        recFile = new File(getDataFolder(), "records.yml"); rec = YamlConfiguration.loadConfiguration(recFile);
    }
    Location loc(World w, List<Double> l) { return l.size() < 3 ? null : new Location(w, l.get(0), l.get(1), l.get(2), l.size() > 3 ? l.get(3).floatValue() : 0f, 0f); }
    void save() { try { rec.save(recFile); } catch (Exception ex) { getLogger().warning("records: " + ex); } }

    boolean eligible(Player p) { GameMode g = p.getGameMode(); return g == GameMode.SURVIVAL || g == GameMode.ADVENTURE; }
    boolean inBox(Location l) { return l.getBlockX() >= exitBox[0] && l.getBlockX() <= exitBox[3] && l.getBlockY() >= exitBox[1] && l.getBlockY() <= exitBox[4] && l.getBlockZ() >= exitBox[2] && l.getBlockZ() <= exitBox[5]; }

    void tick() {
        World w = Bukkit.getWorld(worldName); if (w == null || hollow == null) return;
        long now = System.currentTimeMillis();
        for (Player p : w.getPlayers()) {
            UUID id = p.getUniqueId(); Location l = p.getLocation();
            if (inside.contains(id)) {
                if (!p.isOnline() || p.isDead()) { inside.remove(id); continue; }
                if (inBox(l)) { release(p, "The willow sighs and lets you go."); continue; }
                if (rnd.nextInt(120) == 0) p.sendActionBar(Component.text(WHISPERS[rnd.nextInt(WHISPERS.length)]));
                continue;
            }
            if (!eligible(p)) { grabbing.remove(id); continue; }
            if (free.getOrDefault(id, 0L) > now) continue;
            double d = Math.hypot(l.getX() - cx, l.getZ() - cz); boolean near = Math.abs(l.getY() - groundY) <= yRange;
            Integer t = grabbing.get(id);
            if (t == null) {
                if (near && d <= ringR) { grabbing.put(id, 0); p.sendActionBar(Component.text("\u00a72The roots stir under your feet...")); p.playSound(l, Sound.BLOCK_ROOTS_BREAK, 1f, .6f); }
                continue;
            }
            if (!near || d > grabR) { grabbing.remove(id); p.removePotionEffect(PotionEffectType.SLOWNESS); p.sendActionBar(Component.text("\u00a7aYou tear free.")); continue; }
            t += 1; grabbing.put(id, t);
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 3, false, false, false));
            w.spawnParticle(Particle.HAPPY_VILLAGER, l.clone().add(0, .3, 0), 6, .6, .2, .6, 0);
            if (t % 4 == 0) p.playSound(l, Sound.BLOCK_VINE_STEP, 1f, .5f);
            if (t == 4) p.sendActionBar(Component.text("\u00a72Vines coil around your legs!"));
            if (t >= grabTicks) swallow(p);
        }
    }

    void swallow(Player p) {
        UUID id = p.getUniqueId(); grabbing.remove(id); inside.add(id);
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 50, 0, false, false, false));
        p.playSound(p.getLocation(), Sound.BLOCK_ROOTED_DIRT_BREAK, 1f, .5f);
        p.teleport(hollow);
        p.showTitle(Title.title(Component.text("\u00a72Old Grey Willow"), Component.text("\u00a77The roots have swallowed you.")));
        p.sendMessage(PRE + "You wake in a hollow of warm bark. Find the way through the roots. Something glimmers at the heart of it.");
        rec.set("players." + id + ".name", p.getName()); rec.set("players." + id + ".caught", rec.getInt("players." + id + ".caught", 0) + 1); save();
    }

    void release(Player p, String msg) {
        UUID id = p.getUniqueId(); inside.remove(id); free.put(id, System.currentTimeMillis() + freeSeconds * 1000L);
        p.teleport(outside); p.sendMessage(PRE + msg); p.playSound(p.getLocation(), Sound.BLOCK_GRASS_BREAK, 1f, 1f);
    }

    @EventHandler public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId(); grabbing.remove(id);
        if (inside.remove(id)) { e.getPlayer().teleport(outside); }       // log out inside the tree: log back in beside it, not in the maze
    }

    @EventHandler public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        Block b = e.getClickedBlock();
        if (b.getX() != relicBlock[0] || b.getY() != relicBlock[1] || b.getZ() != relicBlock[2]) return;
        e.setCancelled(true); Player p = e.getPlayer(); UUID id = p.getUniqueId();
        if (rec.getBoolean("players." + id + ".relic", false)) { p.sendMessage(PRE + "The heartwood is empty now. The willow gave you its gift once."); return; }
        rec.set("players." + id + ".relic", true); rec.set("players." + id + ".name", p.getName()); save();
        ItemStack it = new ItemStack(Material.valueOf(getConfig().getString("relic.item", "MANGROVE_PROPAGULE")));
        ItemMeta m = it.getItemMeta();
        m.displayName(LegacyComponentSerializer.legacySection().deserialize(getConfig().getString("relic.name", "\u00a72Heart of the Old Willow")));
        List<Component> lore = new ArrayList<>(); for (String s : getConfig().getStringList("relic.lore")) lore.add(LegacyComponentSerializer.legacySection().deserialize(s));
        m.lore(lore); m.setEnchantmentGlintOverride(true); it.setItemMeta(m);
        p.getInventory().addItem(it).values().forEach(o -> p.getWorld().dropItemNaturally(p.getLocation(), o));
        p.sendMessage(PRE + "\u00a7aThe heartwood splits and a green seed falls into your hand: the Heart of the Old Willow.");
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, .8f);
        for (String c : getConfig().getStringList("relic.commands")) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
        Bukkit.broadcast(Component.text("\u00a72[Old Forest] \u00a7f" + p.getName() + " found the heart of the Old Willow."));
    }

    @Override public boolean onCommand(CommandSender s, Command cmd, String lbl, String[] a) {
        if (!s.hasPermission("oldwillow.admin")) { s.sendMessage("No."); return true; }
        if (a.length == 0) { s.sendMessage("/willow <reload|status|reset <player>>"); return true; }
        switch (a[0].toLowerCase()) {
            case "reload": load(); s.sendMessage("Reloaded."); break;
            case "status": s.sendMessage("inside: " + inside.size() + ", grabbing: " + grabbing.size()); break;
            case "reset":
                if (a.length < 2) { s.sendMessage("/willow reset <player>"); break; }
                var op = Bukkit.getOfflinePlayer(a[1]); rec.set("players." + op.getUniqueId(), null); save(); free.remove(op.getUniqueId()); s.sendMessage("Reset " + a[1]); break;
            default: s.sendMessage("Unknown.");
        }
        return true;
    }
}
