package eastereggs;

import java.io.File;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Seven Lord of the Rings easter eggs: Weathertop, the stone trolls, Shelob, Gollum, Gandalf's fireworks, Treebeard, the Barrow-downs.
 *  Each gives one relic per player. All coordinates live in config.yml (generated from the build). */
public class EasterEggs extends JavaPlugin implements Listener {
    static final LegacyComponentSerializer LEG = LegacyComponentSerializer.legacySection();
    final Random rnd = new Random();
    File recFile; YamlConfiguration rec;
    String worldName; World world;
    NamespacedKey ID;
    int nightFrom, nightTo;

    // weathertop
    int[] wtCentre, wtRune, wtCap, wtChest; int wtRing, wtOpen; boolean wtOpened;
    // trolls
    List<int[]> trChests = new ArrayList<>();
    // shelob
    int[] shTrig, shNest; int shDeckY, shX0, shX1, shZ0, shZ1, shRebuild, shNestR, shBossMin; List<int[]> shChests = new ArrayList<>();
    boolean shCollapsing; long shBossNext; UUID shBoss;
    final Map<Long, BlockData> shSaved = new LinkedHashMap<>();
    // gollum
    int[] goPool, goIsland, goDmin, goDmax, goChest; int goR, goOpen; Material goBlock; boolean goOpened;
    final Map<UUID, Riddle> pending = new HashMap<>(); final Map<UUID, Long> goCool = new HashMap<>(), goSeen = new HashMap<>();
    // fireworks
    int[] fwPed; int fwCool; List<int[]> fwTubes = new ArrayList<>(); long fwNext;
    // treebeard
    int[] tbMin, tbMax, tbBowl; final Map<UUID, Long> tbCool = new HashMap<>(); final Map<UUID, Long> ringCool = new HashMap<>();
    // barrow
    int[] baCentre, baChamber, baChest; int baR, baWightMin; long baNext; UUID baWight;

    record Riddle(String text, String... answers) {}
    static final Riddle[] RIDDLES = {
        new Riddle("I have no voice, yet I answer every shout; I come when you call and say only what you said.", "echo", "an echo"),
        new Riddle("The more of me you take, the more you leave behind.", "footsteps", "steps", "footprints", "a footstep", "footstep"),
        new Riddle("I have no mouth but I eat, no lungs but I breathe; give me food and I live, give me water and I die.", "fire", "a fire", "flame"),
        new Riddle("No roots that anyone has seen, yet I am taller than the trees; I go up and up and never move.", "mountain", "a mountain", "hill"),
        new Riddle("No wings, no eyes, yet I fly and I weep, and where I pass the sun goes to sleep.", "cloud", "a cloud", "clouds"),
        new Riddle("Hands I have, but cannot hold; a face, but cannot see; I tell you when to rise and when to rest.", "clock", "a clock", "watch"),
        new Riddle("Small as a finger, carried by the mighty and the meek; without me a locked door is only a wall.", "key", "a key"),
        new Riddle("Lighter than a feather, yet the strongest cannot hold me for long.", "breath", "your breath", "a breath"),
    };

    @Override public void onEnable() {
        saveDefaultConfig(); load();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 10L);
        getLogger().info("EasterEggs ready");
    }

    int[] arr(ConfigurationSection c, String k) { List<Integer> l = c.getIntegerList(k); int[] a = new int[l.size()]; for (int i = 0; i < a.length; i++) a[i] = l.get(i); return a; }
    List<int[]> arrs(ConfigurationSection c, String k) { List<int[]> out = new ArrayList<>(); for (Object o : c.getList(k, List.of())) { List<?> l = (List<?>) o; int[] a = new int[l.size()]; for (int i = 0; i < a.length; i++) a[i] = ((Number) l.get(i)).intValue(); out.add(a); } return out; }

    void load() {
        reloadConfig(); var c = getConfig(); ID = new NamespacedKey(this, "id");
        worldName = c.getString("world", "world"); world = Bukkit.getWorld(worldName); nightFrom = c.getInt("night-from", 13000); nightTo = c.getInt("night-to", 23000);
        recFile = new File(getDataFolder(), "records.yml"); rec = YamlConfiguration.loadConfiguration(recFile);
        var w = c.getConfigurationSection("weathertop"); wtCentre = arr(w, "centre"); wtRune = arr(w, "rune"); wtCap = arr(w, "cap"); wtChest = arr(w, "chest"); wtRing = w.getInt("ring-radius", 13); wtOpen = w.getInt("open-seconds", 12);
        trChests = arrs(c.getConfigurationSection("trolls"), "chests");
        var s = c.getConfigurationSection("shelob"); shTrig = arr(s, "trigger"); shNest = arr(s, "nest"); shDeckY = s.getInt("deck-y"); shX0 = s.getInt("deck-x-min"); shX1 = s.getInt("deck-x-max"); shZ0 = s.getInt("deck-z-min"); shZ1 = s.getInt("deck-z-max");
        shRebuild = s.getInt("rebuild-seconds", 240); shNestR = s.getInt("nest-radius", 11); shBossMin = s.getInt("boss-cooldown-minutes", 30); shChests = arrs(s, "chests");
        var g = c.getConfigurationSection("gollum"); goPool = arr(g, "pool"); goIsland = arr(g, "island"); goDmin = arr(g, "door-min"); goDmax = arr(g, "door-max"); goChest = arr(g, "chest"); goR = g.getInt("radius", 10); goOpen = g.getInt("open-seconds", 30);
        goBlock = Material.valueOf(g.getString("door-block", "DEEPSLATE_BRICKS"));
        var f = c.getConfigurationSection("fireworks"); fwPed = arr(f, "pedestal"); fwCool = f.getInt("cooldown-minutes", 10); fwTubes = arrs(f, "tubes");
        var t = c.getConfigurationSection("treebeard"); tbMin = arr(t, "face-min"); tbMax = arr(t, "face-max"); tbBowl = arr(t, "bowl");
        var b = c.getConfigurationSection("barrow"); baCentre = arr(b, "centre"); baR = b.getInt("downs-radius", 50); baChamber = arr(b, "chamber"); baChest = arr(b, "chest"); baWightMin = b.getInt("wight-cooldown-minutes", 10);
    }

    // ---------- helpers ----------
    boolean at(Block b, int[] p) { return b.getX() == p[0] && b.getY() == p[1] && b.getZ() == p[2]; }
    boolean within(Location l, int[] p, double r) { return l.getWorld() == world && Math.hypot(l.getX() - p[0], l.getZ() - p[2]) <= r && Math.abs(l.getY() - p[1]) <= 14; }
    boolean got(Player p, String k) { return rec.getBoolean(p.getUniqueId() + "." + k, false); }
    void mark(Player p, String k) { rec.set(p.getUniqueId() + "." + k, true); try { rec.save(recFile); } catch (Exception e) { getLogger().warning("records: " + e); } }
    boolean night() { long t = world.getTime(); return t >= nightFrom && t <= nightTo; }
    void say(Player p, String s) { p.sendMessage(LEG.deserialize(s)); }
    ItemStack item(Material m, int n, String name, String id, String... lore) {
        ItemStack it = new ItemStack(m, n); ItemMeta im = it.getItemMeta(); im.displayName(LEG.deserialize(name)); List<Component> l = new ArrayList<>(); for (String s : lore) l.add(LEG.deserialize(s)); im.lore(l);
        im.getPersistentDataContainer().set(ID, PersistentDataType.STRING, id); it.setItemMeta(im); return it;
    }
    String idOf(ItemStack it) { if (it == null || !it.hasItemMeta()) return ""; String s = it.getItemMeta().getPersistentDataContainer().get(ID, PersistentDataType.STRING); return s == null ? "" : s; }
    void give(Player p, ItemStack it) { var left = p.getInventory().addItem(it); for (ItemStack r : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), r); }
    ItemStack book(String title, String... pages) {
        ItemStack it = new ItemStack(Material.WRITTEN_BOOK); BookMeta m = (BookMeta) it.getItemMeta(); m.setTitle(title); m.setAuthor("Unknown");
        for (String pg : pages) m.addPages(LEG.deserialize(pg)); it.setItemMeta(m); return it;
    }
    Location loc(int[] p) { return new Location(world, p[0] + .5, p[1], p[2] + .5); }

    // ---------- the relics ----------
    void relicWeathertop(Player p) {
        if (got(p, "weathertop")) { say(p, "\u00a78The chest holds only dust now."); return; } mark(p, "weathertop");
        give(p, item(Material.AMETHYST_SHARD, 1, "\u00a7bThe Ranger's Brooch", "brooch", "\u00a77A pin of cold green stone.", "\u00a78The Watch Hill"));
        give(p, item(Material.BREAD, 8, "\u00a76Waybread", "waybread", "\u00a77Thin, and it keeps."));
        give(p, book("A Ranger's Journal", "\u00a70Three came out of the dark and the dawn caught them, and they stand there yet.\n\n\u00a70Look east of this hill, on the high ground, where something very large once argued over a pot."));
        say(p, "\u00a7b[The Watch Hill] \u00a7fThe rangers' cache is yours.");
    }
    void relicTrolls(Player p) {
        if (got(p, "trolls")) { say(p, "\u00a78You have already taken what you came for."); return; } mark(p, "trolls");
        ItemStack s = item(Material.IRON_SWORD, 1, "\u00a79The Hoard Blade", "hoard_blade", "\u00a77Bright when it was drawn from the troll-hoard.", "\u00a78The Stone Trolls");
        ItemMeta m = s.getItemMeta(); m.addEnchant(Enchantment.SHARPNESS, 3, true); m.addEnchant(Enchantment.UNBREAKING, 2, true); s.setItemMeta(m); give(p, s);
        give(p, item(Material.EMERALD, 6, "\u00a7aTroll-gold", "trollgold"));
        give(p, book("A Scrap Under the Gold", "\u00a70West of the hill, the plateau cracks open like a mouth, and a stair goes down.\n\n\u00a70Do not trust the bridge to hold twice."));
        say(p, "\u00a79[The Stone Trolls] \u00a7fYou pull a blade from the hoard.");
    }
    void relicShelob(Player p) {
        if (got(p, "shelob")) { say(p, "\u00a78Only old webs and bones."); return; } mark(p, "shelob");
        ItemStack ph = item(Material.POTION, 1, "\u00a7fThe Vial of Starlight", "phial", "\u00a77Starlight, caught in glass.", "\u00a78The Great Weaver's lair");
        PotionMeta pm = (PotionMeta) ph.getItemMeta(); pm.addCustomEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, 20 * 60 * 8, 0), true); pm.setColor(Color.fromRGB(230, 240, 255)); ph.setItemMeta(pm); give(p, ph);
        give(p, book("Wrapped in Silk", "\u00a70Something small sits on an island in black water, north of the stair, and it speaks to those who come quietly.\n\n\u00a70It asks. Answer it, and not with a sword."));
        say(p, "\u00a7f[The Great Weaver's lair] \u00a7fThe vial still glows.");
    }
    void relicGollum(Player p) {
        if (got(p, "gollum")) { say(p, "\u00a78The plinth is bare."); return; } mark(p, "gollum");
        give(p, item(Material.GOLD_NUGGET, 1, "\u00a76The Wretch's Ring", "ring", "\u00a77Warm. It wants to go home.", "\u00a77Right-click: vanish for 30 seconds.", "\u00a78The Wretch's pool"));
        give(p, book("The Pale Eyes Say", "\u00a70The oldest trees are east and north of here, and they have not finished their sentence.\n\n\u00a70Speak to the one with a face."));
        say(p, "\u00a76[The Wretch's pool] \u00a7fIt is cold, and then warm.");
    }
    void relicTreebeard(Player p) {
        if (got(p, "treebeard")) return; mark(p, "treebeard");
        ItemStack d = item(Material.POTION, 1, "\u00a72Bark-draught", "ent_draught", "\u00a77Cold, green, and very slow to swallow.", "\u00a77Drink: regenerate and stand taller for a while.", "\u00a78Old Barkbeard's grove");
        PotionMeta pm = (PotionMeta) d.getItemMeta(); pm.setColor(Color.fromRGB(70, 140, 60)); d.setItemMeta(pm); give(p, d);
    }
    void relicBarrow(Player p) {
        if (got(p, "barrow")) { say(p, "\u00a78Nothing is left in the hoard."); return; } mark(p, "barrow");
        ItemStack s = item(Material.IRON_SWORD, 1, "\u00a73The Barrow-blade", "barrow_blade", "\u00a77Made for those who do not stay dead.", "\u00a78The Old Barrows");
        ItemMeta m = s.getItemMeta(); m.addEnchant(Enchantment.SMITE, 5, true); m.addEnchant(Enchantment.UNBREAKING, 3, true); s.setItemMeta(m); give(p, s);
        give(p, book("Words on a Cold Stone", "\u00a70Far to the west, near the hamlet, a wizard's hill stands bare.\n\n\u00a70On its side, among the thorns, three stones keep a lodestone.\n\n\u00a70Be kind to it."));
        say(p, "\u00a73[The Old Barrows] \u00a7fYou take the blade from the hoard.");
    }
    void relicFireworks(Player p) {
        if (got(p, "fireworks")) return; mark(p, "fireworks");
        ItemStack r = item(Material.FIREWORK_ROCKET, 8, "\u00a7eThe Wizard's Cracker", "cracker", "\u00a77Goes off with a great deal of noise.", "\u00a78The Grey Wanderer's fireworks");
        FireworkMeta fm = (FireworkMeta) r.getItemMeta(); fm.setPower(2); fm.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE).withColor(Color.RED, Color.ORANGE).withFade(Color.YELLOW).trail(true).flicker(true).build()); r.setItemMeta(fm); give(p, r);
        give(p, book("A Note, Smelling of Smoke", "\u00a70Well done. You found all of it, or you found enough.\n\n\u00a70Light them where you like, but not in the hay."));
        say(p, "\u00a7e[The Grey Wanderer's fireworks] \u00a7fA note, and rather a lot of rockets.");
    }
    void treebeardSpeak(Player p) {
        long now = System.currentTimeMillis(); if (tbCool.getOrDefault(p.getUniqueId(), 0L) > now) return; tbCool.put(p.getUniqueId(), now + 30000);
        String[] l = {"\u00a72Hrum... hoom... a hasty one. Everybody is in a hurry.", "\u00a72You have been walking among the old stones. I can smell them on you.",
            "\u00a72Far away, to the south and east, under white mist, there are mounds where the dead lie badly.", "\u00a72There is a blade there for anyone who does not run from the cold. Hoom."};
        for (int i = 0; i < l.length; i++) { final String s = l[i]; Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) say(p, s); }, 60L * i); }
        if (!got(p, "treebeard")) Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline()) { relicTreebeard(p); say(p, "\u00a72[Old Barkbeard's grove] \u00a7fA bowl of green water is pressed into your hands."); } }, 60L * l.length);
    }

    // ---------- fireworks show ----------
    void fireworkShow(Player p) {
        long now = System.currentTimeMillis();
        if (fwNext > now) { say(p, "\u00a78The tubes are still smoking. Wait " + ((fwNext - now) / 1000 + 1) + " seconds."); return; }
        fwNext = now + fwCool * 60000L; relicFireworks(p);
        FireworkEffect.Type[] ty = FireworkEffect.Type.values(); Color[] cols = {Color.RED, Color.ORANGE, Color.YELLOW, Color.LIME, Color.AQUA, Color.BLUE, Color.PURPLE, Color.WHITE, Color.FUCHSIA};
        for (int k = 0; k < 90; k++) {
            final int kk = k; Bukkit.getScheduler().runTaskLater(this, () -> {
                int[] t = fwTubes.get(rnd.nextInt(fwTubes.size())); Location l = loc(t);
                world.spawn(l, Firework.class, f -> {
                    FireworkMeta m = f.getFireworkMeta(); m.setPower(1 + rnd.nextInt(3));
                    for (int e = 0; e < 1 + rnd.nextInt(2); e++) m.addEffect(FireworkEffect.builder().with(ty[rnd.nextInt(ty.length)]).withColor(cols[rnd.nextInt(cols.length)], cols[rnd.nextInt(cols.length)]).withFade(cols[rnd.nextInt(cols.length)]).trail(rnd.nextBoolean()).flicker(rnd.nextBoolean()).build());
                    f.setFireworkMeta(m); });
                if (kk % 15 == 0) world.playSound(l, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 2f, .8f);
            }, 10L + k * 12L);   // about 54 seconds
        }
        for (Player o : world.getPlayers()) if (within(o.getLocation(), fwPed, 70)) say(o, "\u00a7e[The Grey Wanderer's fireworks] \u00a7fThe hill erupts.");
    }

    // ---------- shelob's bridge and boss ----------
    long key(int x, int y, int z) { return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF); }
    void collapseBridge() {
        if (shCollapsing) return; shCollapsing = true; shSaved.clear();
        for (int x = shX0; x <= shX1; x++) {
            final int xx = x, delay = 40 + (x - shX0) * 6;
            Bukkit.getScheduler().runTaskLater(this, () -> {
                for (int z = shZ0; z <= shZ1; z++) { Block b = world.getBlockAt(xx, shDeckY, z); if (b.getType() != Material.AIR) { shSaved.put(key(xx, shDeckY, z), b.getBlockData()); b.setType(Material.AIR); } }
                world.playSound(new Location(world, xx + .5, shDeckY, (shZ0 + shZ1) / 2.0 + .5), Sound.BLOCK_WOOD_BREAK, 1.5f, .7f);
                world.spawnParticle(Particle.BLOCK, xx + .5, shDeckY + .5, (shZ0 + shZ1) / 2.0 + .5, 20, 1, .3, 1, Material.SPRUCE_PLANKS.createBlockData());
            }, delay);
        }
        Bukkit.getScheduler().runTaskLater(this, () -> {
            for (var e : shSaved.entrySet()) { long k = e.getKey(); int y = (int) (k & 0xFFF); int z = (int) ((k >> 12) & 0x3FFFFFF); int x = (int) ((k >> 38) & 0x3FFFFFF); if (z >= (1 << 25)) z -= (1 << 26); if (x >= (1 << 25)) x -= (1 << 26); world.getBlockAt(x, y, z).setBlockData(e.getValue()); }
            shSaved.clear(); shCollapsing = false;
        }, 40L + (shX1 - shX0 + 1) * 6L + shRebuild * 20L);
    }
    void spawnShelob(Location l) {
        Spider s = world.spawn(l, Spider.class, sp -> {
            sp.customName(LEG.deserialize("\u00a74The Great Weaver")); sp.setCustomNameVisible(true); sp.setPersistent(false); sp.setRemoveWhenFarAway(false);
            var sc = sp.getAttribute(Attribute.SCALE); if (sc != null) sc.setBaseValue(3.0);
            var hp = sp.getAttribute(Attribute.MAX_HEALTH); if (hp != null) hp.setBaseValue(160); sp.setHealth(160);
            var dm = sp.getAttribute(Attribute.ATTACK_DAMAGE); if (dm != null) dm.setBaseValue(7);
        });
        shBoss = s.getUniqueId(); world.playSound(l, Sound.ENTITY_SPIDER_AMBIENT, 3f, .4f);
    }
    void wight(Location l) {
        WitherSkeleton w = world.spawn(l, WitherSkeleton.class, sk -> {
            sk.customName(LEG.deserialize("\u00a73Barrow Shade")); sk.setCustomNameVisible(true); sk.setPersistent(false); sk.setRemoveWhenFarAway(false);
            var sc = sk.getAttribute(Attribute.SCALE); if (sc != null) sc.setBaseValue(1.3);
            var hp = sk.getAttribute(Attribute.MAX_HEALTH); if (hp != null) hp.setBaseValue(90); sk.setHealth(90);
            sk.getEquipment().setHelmet(new ItemStack(Material.IRON_HELMET)); sk.getEquipment().setItemInMainHand(new ItemStack(Material.IRON_SWORD));
        });
        baWight = w.getUniqueId(); world.playSound(l, Sound.ENTITY_WITHER_SKELETON_AMBIENT, 3f, .3f);
    }

    // ---------- events ----------
    @EventHandler public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.RIGHT_CLICK_AIR) return;
        if (e.getHand() != EquipmentSlot.HAND) return; Player p = e.getPlayer();
        ItemStack held = p.getInventory().getItemInMainHand();
        if (idOf(held).equals("ring") && p.getWorld() == world) { long now = System.currentTimeMillis(); if (ringCool.getOrDefault(p.getUniqueId(), 0L) > now) { say(p, "\u00a78The ring is sullen. Wait."); } else {
            ringCool.put(p.getUniqueId(), now + 5 * 60000L); p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 600, 0, false, false)); p.addPotionEffect(new PotionEffect(PotionEffectType.HUNGER, 400, 1, false, false));
            say(p, "\u00a76The world goes grey. Something, very far away, turns its head."); } e.setCancelled(true); return; }
        Block b = e.getClickedBlock(); if (b == null || b.getWorld() != world) return;
        if (at(b, wtRune)) { e.setCancelled(true); if (!wtOpened) { wtOpened = true; Block cap = world.getBlockAt(wtCap[0], wtCap[1], wtCap[2]); BlockData old = cap.getBlockData(); cap.setType(Material.AIR);
                world.playSound(cap.getLocation(), Sound.BLOCK_STONE_BREAK, 2f, .5f); say(p, "\u00a78A stone slides. A ladder, going down.");
                Bukkit.getScheduler().runTaskLater(this, () -> { Block c2 = world.getBlockAt(wtCap[0], wtCap[1], wtCap[2]); if (c2.getType() == Material.AIR) c2.setBlockData(old); wtOpened = false; }, wtOpen * 20L); } return; }
        if (at(b, wtChest)) { e.setCancelled(true); relicWeathertop(p); return; }
        for (int[] c : trChests) if (at(b, c)) { e.setCancelled(true); relicTrolls(p); return; }
        for (int[] c : shChests) if (at(b, c)) { e.setCancelled(true); relicShelob(p); return; }
        if (at(b, goChest)) { e.setCancelled(true); relicGollum(p); return; }
        if (at(b, fwPed)) { e.setCancelled(true); fireworkShow(p); return; }
        if (b.getX() >= tbMin[0] && b.getX() <= tbMax[0] && b.getY() >= tbMin[1] && b.getY() <= tbMax[1] && b.getZ() >= tbMin[2] && b.getZ() <= tbMax[2]) { e.setCancelled(true); treebeardSpeak(p); return; }
        if (at(b, baChest)) { e.setCancelled(true); long now = System.currentTimeMillis(); boolean first = !got(p, "barrow");
            if (first && baNext < now) { baNext = now + baWightMin * 60000L; p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 200, 0)); say(p, "\u00a78The torches gutter. Something stirs behind you."); wight(loc(baChamber).add(3, 0, 0)); }
            relicBarrow(p); }
    }
    @EventHandler public void onConsume(PlayerItemConsumeEvent e) {
        if (!idOf(e.getItem()).equals("ent_draught")) return; Player p = e.getPlayer();
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 20 * 45, 1)); p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 20 * 240, 1));
        var sc = p.getAttribute(Attribute.SCALE); if (sc != null) { sc.setBaseValue(1.2); final UUID u = p.getUniqueId(); Bukkit.getScheduler().runTaskLater(this, () -> { Player q = Bukkit.getPlayer(u); if (q != null && q.getAttribute(Attribute.SCALE) != null) q.getAttribute(Attribute.SCALE).setBaseValue(1.0); }, 20L * 240); }
        say(p, "\u00a72Hoom. You feel taller, and in no hurry.");
    }
    @EventHandler public void onJoin(PlayerJoinEvent e) { var sc = e.getPlayer().getAttribute(Attribute.SCALE); if (sc != null && sc.getBaseValue() != 1.0) sc.setBaseValue(1.0); }
    @EventHandler public void onChat(AsyncPlayerChatEvent e) {
        Player p = e.getPlayer(); Riddle r = pending.get(p.getUniqueId()); if (r == null) return;
        e.setCancelled(true); String said = e.getMessage().toLowerCase().replaceAll("[^a-z ]", "").trim();
        Bukkit.getScheduler().runTask(this, () -> {
            pending.remove(p.getUniqueId()); boolean ok = false; for (String a : r.answers()) if (said.equals(a) || said.equals("it is " + a) || said.equals("its " + a)) ok = true;
            if (ok) { say(p, "\u00a78\u00a7oThe Wretch: \u00a7fSsss... clever. Clever, clever. Go, then. Go and see."); openDoor(); }
            else { say(p, "\u00a78\u00a7oThe Wretch: \u00a7fWrong! Wrong, dear one! Come back when the pool has been quiet a while."); goCool.put(p.getUniqueId(), System.currentTimeMillis() + 20000); p.playSound(p.getLocation(), Sound.ENTITY_CAT_HISS, 1f, .5f); }
        });
    }
    void openDoor() {
        if (goOpened) return; goOpened = true; Map<Block, BlockData> old = new LinkedHashMap<>();
        for (int x = goDmin[0]; x <= goDmax[0]; x++) for (int y = goDmin[1]; y <= goDmax[1]; y++) for (int z = goDmin[2]; z <= goDmax[2]; z++) { Block b = world.getBlockAt(x, y, z); old.put(b, b.getBlockData()); b.setType(Material.AIR); }
        world.playSound(loc(goPool), Sound.BLOCK_STONE_BREAK, 3f, .4f);
        Bukkit.getScheduler().runTaskLater(this, () -> { for (var en : old.entrySet()) en.getKey().setBlockData(en.getValue()); goOpened = false; }, goOpen * 20L);
    }

    // ---------- Gollum's figure: a small pale thing crouched on the island, watching ----------
    static final String FIG_TAG = "egg_gollum_fig"; UUID goFig; long goHiss;
    void gollumFigure() {
        if (goIsland == null) return; Location at = loc(goIsland);
        Entity cur = goFig == null ? null : Bukkit.getEntity(goFig);
        boolean near = false; for (Player p : world.getPlayers()) if (within(p.getLocation(), goPool, goR + 30)) { near = true; break; }
        if (!near) return;
        if (cur == null || cur.isDead()) {
            for (Entity en : world.getNearbyEntities(at, 6, 6, 6)) if (en.getScoreboardTags().contains(FIG_TAG)) en.remove();
            Stray st = world.spawn(at, Stray.class, z -> {
                z.addScoreboardTag(FIG_TAG); z.setAI(false); z.setSilent(true); z.setInvulnerable(true); z.setPersistent(false); z.setRemoveWhenFarAway(false); z.setCanPickupItems(false);
                z.getEquipment().clear(); z.setCollidable(false);
                var sc = z.getAttribute(Attribute.SCALE); if (sc != null) sc.setBaseValue(.7);
            });
            goFig = st.getUniqueId(); cur = st;
        }
        Player best = null; double bd = 18 * 18;
        for (Player p : world.getPlayers()) { if (p.getGameMode() == GameMode.SPECTATOR) continue; double d = p.getLocation().distanceSquared(cur.getLocation()); if (d < bd) { bd = d; best = p; } }
        if (best == null) return;
        Location a = cur.getLocation(), b = best.getEyeLocation(); double dx = b.getX() - a.getX(), dz = b.getZ() - a.getZ(), dy = b.getY() - (a.getY() + 1.2);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz)), pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
        cur.setRotation(yaw, pitch);
        if (cur instanceof LivingEntity le) le.setBodyYaw(yaw);
        if (bd < 7 * 7 && System.currentTimeMillis() > goHiss) { goHiss = System.currentTimeMillis() + 9000; world.playSound(cur.getLocation(), Sound.ENTITY_CAT_HISS, 1.4f, .55f); world.spawnParticle(Particle.SPLASH, cur.getLocation().add(0, 1, 0), 12, .3, .3, .3, .02); }
    }
    @Override public void onDisable() { if (goFig != null) { Entity e = Bukkit.getEntity(goFig); if (e != null) e.remove(); } }

    // ---------- the tick ----------
    int n = 0;
    void tick() {
        if (world == null) { world = Bukkit.getWorld(worldName); if (world == null) return; } n++; boolean nt = night(), sec = n % 2 == 0; try { gollumFigure(); } catch (Exception ex) { getLogger().warning("gollum figure: " + ex); }
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            if (nt && within(l, wtCentre, 60)) for (int k = 0; k < 3; k++) { double a = rnd.nextDouble() * Math.PI * 2, r = wtRing - 2 + rnd.nextDouble() * 3;
                world.spawnParticle(Particle.SOUL_FIRE_FLAME, wtCentre[0] + .5 + Math.cos(a) * r, wtCentre[1] + 1 + rnd.nextDouble() * 2, wtCentre[2] + .5 + Math.sin(a) * r, 1, .05, .3, .05, .01); }
            if (nt && within(l, baCentre, baR + 10)) world.spawnParticle(Particle.CLOUD, l.getX() + (rnd.nextDouble() - .5) * 16, l.getY() + .2, l.getZ() + (rnd.nextDouble() - .5) * 16, 4, 2, .1, 2, .003);
            // shelob's bridge: stepping on the near end starts the collapse
            if (!shCollapsing && Math.abs(l.getY() - (shDeckY + 1)) < 1.6 && l.getBlockX() >= shX0 + 1 && l.getBlockX() <= shX0 + 3 && l.getBlockZ() >= shZ0 && l.getBlockZ() <= shZ1) { say(p, "\u00a78The ropes groan..."); collapseBridge(); }
            // shelob wakes
            if (within(l, shNest, shNestR) && p.getGameMode() == GameMode.SURVIVAL) {
                Entity be = shBoss == null ? null : Bukkit.getEntity(shBoss);
                if ((be == null || be.isDead()) && System.currentTimeMillis() > shBossNext) { shBossNext = System.currentTimeMillis() + shBossMin * 60000L; spawnShelob(loc(shNest)); say(p, "\u00a74Something very large stops pretending to be a heap of silk."); }
            }
            // gollum asks
            if (within(l, goPool, goR) && !pending.containsKey(p.getUniqueId()) && goCool.getOrDefault(p.getUniqueId(), 0L) < System.currentTimeMillis() && goSeen.getOrDefault(p.getUniqueId(), 0L) < System.currentTimeMillis() && l.getY() < goPool[1] + 4) {
                Riddle r = RIDDLES[rnd.nextInt(RIDDLES.length)]; pending.put(p.getUniqueId(), r); goSeen.put(p.getUniqueId(), System.currentTimeMillis() + 60000);
                say(p, "\u00a78\u00a7oA wet whisper, from the island: \u00a7f\"Visitors, ssss... visitors, dear one. It likes riddles. Answer, or go away.\"");
                final Riddle rr = r; Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline() && pending.get(p.getUniqueId()) == rr) { say(p, "\u00a78\u00a7oThe Wretch: \u00a7f" + rr.text()); say(p, "\u00a77(Type your answer in chat.)"); } }, 60L);
                Bukkit.getScheduler().runTaskLater(this, () -> { if (pending.get(p.getUniqueId()) == rr) { pending.remove(p.getUniqueId()); if (p.isOnline()) say(p, "\u00a78\u00a7oThe Wretch: \u00a7fToo ssslow..."); } }, 20L * 75);
            }
        }
    }

    @Override public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (!s.hasPermission("eastereggs.admin")) return true;
        if (a.length >= 1 && a[0].equalsIgnoreCase("reload")) { load(); s.sendMessage("reloaded"); }
        else if (a.length >= 2 && a[0].equalsIgnoreCase("reset")) { Player t = Bukkit.getPlayerExact(a[1]); if (t == null) { s.sendMessage("not online"); return true; } rec.set(t.getUniqueId().toString(), null); try { rec.save(recFile); } catch (Exception e) { } s.sendMessage("reset " + t.getName()); }
        else s.sendMessage("/eggs reload | reset <player>");
        return true;
    }
}
