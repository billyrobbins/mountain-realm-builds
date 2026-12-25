package sidegames;

import java.io.File;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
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
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Two side games: King of the Hill (Deepwall) and Hide and Seek (Kingsfell). */
public final class SideGames extends JavaPlugin implements Listener {
    static final String KP = ChatColor.GOLD + "[King of the Hill] " + ChatColor.WHITE;
    static final String HP = ChatColor.GOLD + "[Hide and Seek] " + ChatColor.WHITE;
    static final String TAG = "sidegames";
    static final String BOMB = "Smoke Bomb";

    enum St { LOBBY, COUNT, RUN }
    enum Ph { LOBBY, HIDE, SEEK }

    static final class Kp {
        final UUID id; final String name; int pts, kills, deaths, spawn; UUID lastHit; long lastHitMs; boolean inCrown;
        Kp(Player p) { id = p.getUniqueId(); name = p.getName(); }
    }
    static final class Koth {
        St st = St.LOBBY; long lobbyEnd, countEnd, endMs, startMs;
        final LinkedHashMap<UUID, Kp> ps = new LinkedHashMap<>();
    }
    static final class Hp {
        final UUID id; final String name; boolean seeker, original; int tags, bombs; long caughtMs;
        Hp(Player p) { id = p.getUniqueId(); name = p.getName(); }
    }
    static final class Hs {
        Ph ph = Ph.LOBBY; boolean solo; long lobbyEnd, hideEnd, seekEnd, startMs, nextPing;
        final LinkedHashMap<UUID, Hp> ps = new LinkedHashMap<>();
        final List<Villager> wanderers = new ArrayList<>(); int found, total; boolean glowDone, glow2Done;
    }

    World world;
    File recFile; YamlConfiguration rec;
    Koth k; Hs h;
    final Set<UUID> moving = new HashSet<>();
    final Random rnd = new Random();
    int tickNo;

    @Override public void onEnable() {
        saveDefaultConfig();
        recFile = new File(getDataFolder(), "records.yml"); rec = YamlConfiguration.loadConfiguration(recFile);
        world = Bukkit.getWorld(getConfig().getString("world", "world"));
        getServer().getPluginManager().registerEvents(this, this);
        sweep();
        Bukkit.getScheduler().runTaskTimer(this, this::tick, 60, 5);
        Bukkit.getScheduler().runTaskLater(this, () -> holos(true), 100);
        for (Player p : Bukkit.getOnlinePlayers()) restore(p);
        getLogger().info("SideGames ready: King of the Hill + Hide and Seek");
    }
    @Override public void onDisable() { endKoth("Server stopping."); endHs("Server stopping."); sweep(); saveRec(); }

    void saveRec() { try { rec.save(recFile); } catch (Exception e) { getLogger().warning("records: " + e); } }
    void sweep() { for (World w : Bukkit.getWorlds()) for (Entity e : w.getEntities()) if (e.getScoreboardTags().contains(TAG) && !(e instanceof TextDisplay)) e.remove(); }
    double[] dl(String key, int n) { List<?> l = getConfig().getList(key, List.of()); double[] d = new double[n]; for (int i = 0; i < n && i < l.size(); i++) d[i] = ((Number) l.get(i)).doubleValue(); return d; }
    Location loc(double[] d) { return new Location(world, d[0], d[1], d[2]); }

    // ---------- player state ----------
    File savedFile(UUID u) { return new File(getDataFolder(), "saved/" + u + ".yml"); }
    boolean busy(UUID u) { return (k != null && k.ps.containsKey(u)) || (h != null && h.ps.containsKey(u)); }
    boolean staged(UUID u) { return (k != null && k.st != St.LOBBY && k.ps.containsKey(u)) || (h != null && h.ph != Ph.LOBBY && h.ps.containsKey(u)); }

    boolean stash(Player p) {
        File f = savedFile(p.getUniqueId());
        if (f.exists()) restore(p);
        YamlConfiguration y = new YamlConfiguration();
        y.set("inv", Arrays.asList(p.getInventory().getContents()));
        y.set("mode", p.getGameMode().name());
        y.set("health", p.getHealth()); y.set("food", p.getFoodLevel());
        y.set("loc", p.getLocation());
        try { y.save(f); } catch (Exception e) { getLogger().warning("save " + p.getName() + ": " + e); p.sendMessage("Could not save your inventory, not starting."); return false; }
        p.closeInventory();
        p.getInventory().clear();
        for (PotionEffect pe : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
        p.setGameMode(GameMode.ADVENTURE);
        p.setHealth(maxHealth(p)); p.setFoodLevel(20); p.setFireTicks(0); p.setFallDistance(0);
        return true;
    }
    void restore(Player p) {
        File f = savedFile(p.getUniqueId());
        if (!f.exists() || p.isDead()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        List<?> l = y.getList("inv");
        if (l == null) return;
        for (PotionEffect pe : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
        p.setGlowing(false);
        ItemStack[] it = new ItemStack[p.getInventory().getContents().length];
        for (int i = 0; i < it.length && i < l.size(); i++) it[i] = (ItemStack) l.get(i);
        p.closeInventory();
        p.getInventory().setContents(it);
        Object lo = y.get("loc");
        if (lo instanceof Location loc && loc.getWorld() != null) { moving.add(p.getUniqueId()); p.teleport(loc); moving.remove(p.getUniqueId()); }
        try { p.setGameMode(GameMode.valueOf(y.getString("mode", "SURVIVAL"))); } catch (IllegalArgumentException ignored) {}
        p.setHealth(Math.max(1, Math.min(maxHealth(p), y.getDouble("health", 20)))); p.setFoodLevel(y.getInt("food", 20));
        p.setFireTicks(0); p.setFallDistance(0);
        f.delete();
    }
    static Attribute attr(String key) { return Registry.ATTRIBUTE.get(NamespacedKey.minecraft(key)); }
    static double maxHealth(LivingEntity e) { AttributeInstance i = e.getAttribute(Objects.requireNonNull(attr("max_health"))); return i == null ? 20 : i.getValue(); }
    static void eff(Player p, PotionEffectType t, int ticks, int amp) { p.addPotionEffect(new PotionEffect(t, ticks, amp, false, false, false)); }
    static ItemStack item(Material m, String name, int amount) {
        ItemStack it = new ItemStack(m, amount); ItemMeta meta = it.getItemMeta();
        if (name != null) meta.setDisplayName(ChatColor.GOLD + name);
        meta.setUnbreakable(true); it.setItemMeta(meta); return it;
    }
    static ItemStack enchant(ItemStack it, String key, int lvl) {
        var e = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(key)); if (e != null) it.addUnsafeEnchantment(e, lvl); return it;
    }
    static ItemStack leather(Material m, Color c) { ItemStack it = new ItemStack(m); LeatherArmorMeta lm = (LeatherArmorMeta) it.getItemMeta(); lm.setColor(c); lm.setUnbreakable(true); it.setItemMeta(lm); return it; }
    static String fmt(long ms) { long s = ms / 1000; return (s / 60) + ":" + String.format("%02d", s % 60); }
    static void bar(Player p, String s) { p.spigot().sendMessage(net.md_5.bungee.api.ChatMessageType.ACTION_BAR, net.md_5.bungee.api.chat.TextComponent.fromLegacyText(s)); }

    /** nearest standing spot at or above the given point */
    Location safe(double x, double y, double z) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        world.getChunkAt(bx >> 4, bz >> 4);
        for (int dy = -3; dy <= 10; dy++) {
            int by = (int) y + (dy <= 0 ? dy : dy);
            Block feet = world.getBlockAt(bx, by, bz), head = world.getBlockAt(bx, by + 1, bz), below = world.getBlockAt(bx, by - 1, bz);
            if (feet.isPassable() && head.isPassable() && !feet.isLiquid() && below.getType().isSolid()) return new Location(world, bx + .5, by, bz + .5);
        }
        return new Location(world, bx + .5, y, bz + .5);
    }

    void dispatch(String key, Player p) {
        for (String c : getConfig().getStringList(key)) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
    }

    // =====================================================================
    // King of the Hill
    // =====================================================================
    double[] crown() { return dl("koth.crown", 3); }
    boolean inCrown(Player p) {
        double[] c = crown(); Location l = p.getLocation();
        return Math.hypot(l.getX() - c[0], l.getZ() - c[2]) <= getConfig().getDouble("koth.crown-radius", 3.6) && l.getY() >= c[1] - 2 && l.getY() <= c[1] + 6;
    }
    Location kSpawn(int i) {
        double[] c = crown(); double r = getConfig().getDouble("koth.spawn-radius", 16.8); int n = getConfig().getInt("koth.max-players", 12);
        double a = Math.PI * 2 * (i % n) / n;
        Location l = safe(c[0] + Math.cos(a) * r, getConfig().getDouble("koth.floor", 93), c[2] + Math.sin(a) * r);
        l.setYaw((float) Math.toDegrees(Math.atan2(-(c[0] - l.getX()), c[2] - l.getZ())));
        return l;
    }
    void kit(Player p) {
        var inv = p.getInventory(); inv.clear();
        inv.addItem(enchant(item(Material.IRON_SWORD, "Hill Blade", 1), "sharpness", 1));
        inv.addItem(enchant(item(Material.STICK, "Shoving Staff", 1), "knockback", 2));
        inv.addItem(enchant(item(Material.BOW, "Hill Bow", 1), "infinity", 1));
        inv.addItem(new ItemStack(Material.COOKED_BEEF, 16));
        inv.addItem(new ItemStack(Material.GOLDEN_APPLE, 2));
        inv.addItem(new ItemStack(Material.ARROW, 1));
        inv.setHelmet(item(Material.IRON_HELMET, null, 1)); inv.setChestplate(item(Material.IRON_CHESTPLATE, null, 1));
        inv.setLeggings(item(Material.IRON_LEGGINGS, null, 1)); inv.setBoots(item(Material.IRON_BOOTS, null, 1));
        inv.setItemInOffHand(item(Material.SHIELD, null, 1));
    }

    void joinKoth(Player p) {
        if (busy(p.getUniqueId())) { p.sendMessage(KP + "You are already in a game. /leavegame or /koth leave"); return; }
        if (k != null && k.st != St.LOBBY) { p.sendMessage(KP + "A round is running. Join the next one in a minute."); return; }
        int max = getConfig().getInt("koth.max-players", 12);
        if (k == null) k = new Koth();
        if (k.ps.size() >= max) { p.sendMessage(KP + "The hill is full."); return; }
        k.ps.put(p.getUniqueId(), new Kp(p));
        for (UUID u : k.ps.keySet()) { Player q = Bukkit.getPlayer(u); if (q != null) q.sendMessage(KP + p.getName() + " joined (" + k.ps.size() + "/" + max + "). " + (k.ps.size() < 2 ? "Waiting for one more player." : "")); }
        if (k.ps.size() >= 2 && k.lobbyEnd == 0) k.lobbyEnd = System.currentTimeMillis() + getConfig().getInt("koth.lobby-seconds", 20) * 1000L;
    }
    void leaveKoth(Player p) {
        if (k == null || k.ps.remove(p.getUniqueId()) == null) { p.sendMessage(KP + "You are not in a round."); return; }
        restore(p); p.sendMessage(KP + "You left the hill.");
        if (k.ps.isEmpty()) { k = null; return; }
        if (k.st == St.LOBBY && k.ps.size() < 2) k.lobbyEnd = 0;
        else if (k.st != St.LOBBY && k.ps.size() < 2) endKoth("Everyone else left.");
    }
    void startKoth() {
        List<UUID> bad = new ArrayList<>();
        int i = 0;
        for (Kp kp : k.ps.values()) {
            Player p = Bukkit.getPlayer(kp.id);
            if (p == null || !stash(p)) { bad.add(kp.id); continue; }
            kp.spawn = i++;
            moving.add(kp.id); p.teleport(kSpawn(kp.spawn)); moving.remove(kp.id);
            kit(p);
            eff(p, PotionEffectType.SLOWNESS, 110, 6); eff(p, PotionEffectType.JUMP_BOOST, 110, 128);
            p.sendTitle(ChatColor.GOLD + "King of the Hill", ChatColor.WHITE + "Hold the golden crown alone to score", 5, 60, 10);
        }
        bad.forEach(u -> k.ps.remove(u));
        if (k.ps.size() < 2) { endKoth("Not enough players."); return; }
        k.st = St.COUNT; k.countEnd = System.currentTimeMillis() + 5000;
    }
    void kothTick(boolean sec) {
        long now = System.currentTimeMillis();
        if (k.st == St.LOBBY) {
            k.ps.keySet().removeIf(u -> Bukkit.getPlayer(u) == null);
            if (k.ps.isEmpty()) { k = null; return; }
            if (k.ps.size() < 2) { k.lobbyEnd = 0; return; }
            if (k.lobbyEnd == 0) k.lobbyEnd = now + getConfig().getInt("koth.lobby-seconds", 20) * 1000L;
            if (now >= k.lobbyEnd) { startKoth(); return; }
            if (sec) for (UUID u : k.ps.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) bar(p, ChatColor.GOLD + "King of the Hill starts in " + Math.max(0, (k.lobbyEnd - now + 999) / 1000) + "s  (" + k.ps.size() + " players)"); }
            return;
        }
        if (k.st == St.COUNT) {
            if (sec) for (UUID u : k.ps.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) bar(p, ChatColor.GOLD + "Get ready... " + Math.max(0, (k.countEnd - now + 999) / 1000)); }
            if (now >= k.countEnd) {
                k.st = St.RUN; k.startMs = now; k.endMs = now + getConfig().getInt("koth.round-seconds", 240) * 1000L;
                for (UUID u : k.ps.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) { p.removePotionEffect(PotionEffectType.SLOWNESS); p.removePotionEffect(PotionEffectType.JUMP_BOOST); p.playSound(p, Sound.EVENT_RAID_HORN, 1f, 1f); p.sendMessage(KP + "GO! Stand on the golden crown alone to score."); } }
            }
            return;
        }
        // RUN
        double[] c = crown(); double out = getConfig().getDouble("koth.leave-radius", 24);
        List<Kp> in = new ArrayList<>();
        for (Kp kp : new ArrayList<>(k.ps.values())) {
            Player p = Bukkit.getPlayer(kp.id);
            if (p == null) { k.ps.remove(kp.id); continue; }
            if (Math.hypot(p.getLocation().getX() - c[0], p.getLocation().getZ() - c[2]) > out || p.getLocation().getY() < c[1] - 30) {
                moving.add(kp.id); p.teleport(kSpawn(kp.spawn)); moving.remove(kp.id); p.sendMessage(KP + "Stay on the hill!");
            }
            if (inCrown(p)) in.add(kp);
        }
        Location cl = new Location(world, c[0], c[1] + 1, c[2]);
        Kp holder = in.size() == 1 ? in.get(0) : null;
        if (tickNo % 2 == 0) world.spawnParticle(in.size() > 1 ? Particle.FLAME : Particle.END_ROD, cl.clone().add(0, 0.5, 0), 6, 1.5, 0.3, 1.5, 0.01);
        if (sec) {
            for (Kp kp : k.ps.values()) { Player p = Bukkit.getPlayer(kp.id); if (p != null) p.setGlowing(kp == holder); }
            if (holder != null) holder.pts++;
            int target = getConfig().getInt("koth.target-points", 100);
            Kp lead = k.ps.values().stream().max(Comparator.comparingInt(a -> a.pts)).orElse(null);
            for (Kp kp : k.ps.values()) {
                Player p = Bukkit.getPlayer(kp.id); if (p == null) continue;
                String state = holder == null ? (in.size() > 1 ? ChatColor.RED + "CONTESTED" : ChatColor.YELLOW + "crown free") : (holder == kp ? ChatColor.GREEN + "you hold it" : ChatColor.RED + holder.name + " holds it");
                bar(p, ChatColor.GOLD + "You " + kp.pts + "/" + target + ChatColor.WHITE + "  lead " + (lead == null ? "-" : lead.name + " " + lead.pts) + "  " + state + ChatColor.WHITE + "  " + fmt(Math.max(0, k.endMs - now)));
            }
            if (lead != null && lead.pts >= target) { endKoth(null); return; }
        }
        if (now >= k.endMs) endKoth(null);
    }
    void endKoth(String reason) {
        if (k == null) return;
        Koth g = k; k = null;
        List<Kp> order = new ArrayList<>(g.ps.values());
        order.sort((a, b) -> b.pts != a.pts ? b.pts - a.pts : a.deaths - b.deaths);
        boolean played = g.st == St.RUN && reason == null && order.size() >= 2;
        for (Kp kp : order) { Player p = Bukkit.getPlayer(kp.id); if (p != null) { p.setGlowing(false); restore(p); } }
        if (reason != null) for (Kp kp : order) { Player p = Bukkit.getPlayer(kp.id); if (p != null) p.sendMessage(KP + reason); }
        if (!played) return;
        Kp w = order.get(0);
        String top = ChatColor.GOLD + "" + ChatColor.BOLD + w.name + ChatColor.RESET + ChatColor.WHITE + " is King of the Hill with " + w.pts + " points!";
        for (Kp kp : order) {
            Player p = Bukkit.getPlayer(kp.id);
            String b = "koth." + kp.id;
            rec.set(b + ".name", kp.name); rec.set(b + ".games", rec.getInt(b + ".games") + 1);
            rec.set(b + ".points", rec.getInt(b + ".points") + kp.pts); rec.set(b + ".kills", rec.getInt(b + ".kills") + kp.kills);
            rec.set(b + ".best", Math.max(rec.getInt(b + ".best"), kp.pts));
            if (kp == w) rec.set(b + ".wins", rec.getInt(b + ".wins") + 1);
            if (p != null) {
                p.sendMessage(KP + top);
                p.sendMessage(KP + "You scored " + kp.pts + " points, " + kp.kills + " kills.");
                if (kp == w) { p.sendTitle(ChatColor.GOLD + "King of the Hill!", "", 5, 60, 20); p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f); }
            }
        }
        Player wp = Bukkit.getPlayer(w.id); if (wp != null) dispatch("koth.win-commands", wp);
        saveRec(); holos(true);
    }
    String kothText() {
        List<Map.Entry<String, Integer>> l = new ArrayList<>();
        var s = rec.getConfigurationSection("koth");
        if (s != null) for (String u : s.getKeys(false)) l.add(Map.entry(s.getString(u + ".name", "?"), s.getInt(u + ".wins")));
        l.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder sb = new StringBuilder(ChatColor.GOLD + "King of the Hill, most wins");
        if (l.isEmpty()) sb.append("\n").append(ChatColor.GRAY).append("No rounds yet");
        for (int i = 0; i < Math.min(5, l.size()); i++) sb.append("\n").append(ChatColor.WHITE).append(i + 1).append(". ").append(l.get(i).getKey()).append(" ").append(ChatColor.GOLD).append(l.get(i).getValue());
        return sb.toString();
    }

    // =====================================================================
    // Hide and Seek
    // =====================================================================
    Location hStart() { double[] d = dl("hide.start", 3); return safe(d[0], d[1], d[2]); }
    boolean inBounds(Location l) { double[] b = dl("hide.bounds", 6); return l.getX() >= b[0] && l.getY() >= b[1] && l.getZ() >= b[2] && l.getX() <= b[3] && l.getY() <= b[4] && l.getZ() <= b[5]; }

    void joinHs(Player p, boolean solo) {
        if (busy(p.getUniqueId())) { p.sendMessage(HP + "You are already in a game. /hideseek leave"); return; }
        if (h != null && h.ph != Ph.LOBBY) { p.sendMessage(HP + "A round is running. Join the next one."); return; }
        if (h != null && h.solo != solo) { p.sendMessage(HP + "A " + (h.solo ? "solo" : "group") + " round is waiting. Try again in a minute."); return; }
        if (h != null && solo) { p.sendMessage(HP + "Someone is already starting a solo run."); return; }
        int max = getConfig().getInt("hide.max-players", 16);
        if (h == null) { h = new Hs(); h.solo = solo; }
        if (h.ps.size() >= max) { p.sendMessage(HP + "This round is full."); return; }
        h.ps.put(p.getUniqueId(), new Hp(p));
        if (solo) { h.lobbyEnd = System.currentTimeMillis() + 4000; p.sendMessage(HP + "Solo run: find the lost wanderers hidden around the city before time runs out."); return; }
        int min = getConfig().getInt("hide.min-players", 3);
        for (UUID u : h.ps.keySet()) { Player q = Bukkit.getPlayer(u); if (q != null) q.sendMessage(HP + p.getName() + " joined (" + h.ps.size() + "/" + max + "). " + (h.ps.size() < min ? "Need " + min + " players to start (or /hideseek start with 2)." : "")); }
        if (h.ps.size() >= min && h.lobbyEnd == 0) h.lobbyEnd = System.currentTimeMillis() + getConfig().getInt("hide.lobby-seconds", 30) * 1000L;
    }
    void leaveHs(Player p) {
        if (h == null || h.ps.remove(p.getUniqueId()) == null) { p.sendMessage(HP + "You are not in a round."); return; }
        p.setGlowing(false); restore(p); p.sendMessage(HP + "You left the game.");
        if (h.ps.isEmpty()) { endHs(null); return; }
        if (h.ph == Ph.LOBBY) { if (h.ps.size() < getConfig().getInt("hide.min-players", 3)) h.lobbyEnd = 0; return; }
        if (!h.solo) checkHsEnd();
    }
    void startHs() {
        Hs g = h; Location st = hStart();
        List<UUID> bad = new ArrayList<>();
        for (Hp hp : g.ps.values()) { Player p = Bukkit.getPlayer(hp.id); if (p == null || !stash(p)) bad.add(hp.id); }
        bad.forEach(g.ps::remove);
        if (g.ps.isEmpty() || (!g.solo && g.ps.size() < 2)) { endHs("Not enough players."); return; }
        long now = System.currentTimeMillis(); g.startMs = now;
        if (g.solo) {
            Player p = Bukkit.getPlayer(g.ps.keySet().iterator().next());
            moving.add(p.getUniqueId()); p.teleport(st); moving.remove(p.getUniqueId());
            spawnWanderers(g);
            if (g.wanderers.size() < 3) { p.sendMessage(HP + "Could not find hiding places. Ask an admin."); endHs(null); return; }
            g.total = g.wanderers.size();
            eff(p, PotionEffectType.BLINDNESS, 160, 0); eff(p, PotionEffectType.SLOWNESS, 160, 6); eff(p, PotionEffectType.JUMP_BOOST, 160, 128);
            g.ph = Ph.HIDE; g.hideEnd = now + 8000; g.seekEnd = g.hideEnd + getConfig().getInt("hide.solo-seconds", 240) * 1000L;
            p.sendTitle(ChatColor.GOLD + "Hide and Seek", ChatColor.WHITE.toString() + g.total + " wanderers are hiding. Find them all!", 5, 60, 10);
            return;
        }
        List<Hp> all = new ArrayList<>(g.ps.values()); Collections.shuffle(all, rnd);
        int seekers = Math.max(1, all.size() / 4);
        for (int i = 0; i < all.size(); i++) {
            Hp hp = all.get(i); hp.seeker = i < seekers; hp.original = hp.seeker;
            Player p = Bukkit.getPlayer(hp.id);
            Location l = st.clone().add((rnd.nextDouble() - .5) * 8, 0, (rnd.nextDouble() - .5) * 8);
            moving.add(hp.id); p.teleport(safe(l.getX(), st.getY(), l.getZ())); moving.remove(hp.id);
            if (hp.seeker) makeSeeker(p, hp, true);
            else { hp.bombs = 2; p.getInventory().setItem(0, item(Material.GUNPOWDER, BOMB, 2)); eff(p, PotionEffectType.SPEED, 20 * 30, 0); }
            p.sendTitle(hp.seeker ? ChatColor.RED + "You are a SEEKER" : ChatColor.GREEN + "You are a HIDER", hp.seeker ? ChatColor.WHITE + "Wait for the count, then tag every hider" : ChatColor.WHITE + "Run and hide anywhere in the city!", 5, 70, 10);
        }
        g.ph = Ph.HIDE; g.hideEnd = now + getConfig().getInt("hide.hide-seconds", 60) * 1000L;
        g.seekEnd = g.hideEnd + getConfig().getInt("hide.seek-seconds", 240) * 1000L; g.nextPing = g.hideEnd + 30000;
    }
    void makeSeeker(Player p, Hp hp, boolean frozen) {
        hp.seeker = true; p.removePotionEffect(PotionEffectType.INVISIBILITY); p.getInventory().clear();
        p.getInventory().setHelmet(leather(Material.LEATHER_HELMET, Color.RED)); p.getInventory().setChestplate(leather(Material.LEATHER_CHESTPLATE, Color.RED));
        if (frozen) { long left = Math.max(1, (h.hideEnd - System.currentTimeMillis()) / 50 + 20); if (h.ph == Ph.LOBBY) left = getConfig().getInt("hide.hide-seconds", 60) * 20 + 40; eff(p, PotionEffectType.BLINDNESS, (int) left, 0); eff(p, PotionEffectType.SLOWNESS, (int) left, 6); eff(p, PotionEffectType.JUMP_BOOST, (int) left, 128); }
        else { p.removePotionEffect(PotionEffectType.SPEED); eff(p, PotionEffectType.SPEED, 20 * 600, 0); }
    }
    void spawnWanderers(Hs g) {
        double[] b = dl("hide.bounds", 6); int want = getConfig().getInt("hide.wanderers", 6);
        List<Location> got = new ArrayList<>();
        for (int tries = 0; tries < 3000 && got.size() < want; tries++) {
            int x = (int) (b[0] + 6 + rnd.nextDouble() * (b[3] - b[0] - 12)), z = (int) (b[2] + 6 + rnd.nextDouble() * (b[5] - b[2] - 12));
            world.getChunkAt(x >> 4, z >> 4);
            List<Integer> cand = new ArrayList<>();
            for (int y = (int) b[1] + 2; y < (int) b[4] - 8; y++) {
                if (!world.getBlockAt(x, y - 1, z).getType().isSolid() || !world.getBlockAt(x, y, z).isPassable() || !world.getBlockAt(x, y + 1, z).isPassable()) continue;
                if (world.getBlockAt(x, y, z).isLiquid() || world.getBlockAt(x, y + 1, z).isLiquid()) continue;
                boolean roof = false; for (int dy = 2; dy <= 7 && !roof; dy++) roof = world.getBlockAt(x, y + dy, z).getType().isSolid();
                if (roof) cand.add(y);
            }
            if (cand.isEmpty()) continue;
            Location l = new Location(world, x + .5, cand.get(rnd.nextInt(cand.size())), z + .5);
            boolean far = true; for (Location o : got) if (o.distance(l) < 14) far = false;
            if (far && l.distance(hStart()) > 12) got.add(l);
        }
        for (Location l : got) g.wanderers.add(world.spawn(l, Villager.class, v -> {
            v.setAI(false); v.setInvulnerable(true); v.setSilent(true); v.setCollidable(false); v.setPersistent(false);
            v.setCustomName(ChatColor.YELLOW + "Lost Wanderer"); v.setCustomNameVisible(false); v.addScoreboardTag(TAG);
        }));
    }
    void hsTick(boolean sec) {
        long now = System.currentTimeMillis();
        if (h.ph == Ph.LOBBY) {
            h.ps.keySet().removeIf(u -> Bukkit.getPlayer(u) == null);
            if (h.ps.isEmpty()) { h = null; return; }
            if (!h.solo && h.ps.size() < getConfig().getInt("hide.min-players", 3) && h.lobbyEnd != 1) h.lobbyEnd = 0;
            if (h.lobbyEnd == 0) return;
            if (sec && !h.solo) for (UUID u : h.ps.keySet()) { Player p = Bukkit.getPlayer(u); if (p != null) bar(p, ChatColor.GOLD + "Hide and Seek starts in " + Math.max(0, (h.lobbyEnd - now + 999) / 1000) + "s  (" + h.ps.size() + " players)"); }
            if (now >= h.lobbyEnd) startHs();
            return;
        }
        Location st = hStart();
        for (Hp hp : new ArrayList<>(h.ps.values())) {
            Player p = Bukkit.getPlayer(hp.id); if (p == null) { h.ps.remove(hp.id); continue; }
            if (!inBounds(p.getLocation())) { moving.add(hp.id); p.teleport(st); moving.remove(hp.id); p.sendMessage(HP + "Stay inside the city walls!"); }
        }
        if (h.ps.isEmpty()) { endHs(null); return; }
        if (h.ph == Ph.HIDE) {
            if (sec) for (Hp hp : h.ps.values()) { Player p = Bukkit.getPlayer(hp.id); if (p != null) bar(p, (hp.seeker || h.solo ? ChatColor.RED + "Blind until the count ends: " : ChatColor.GREEN + "Hide now! Seekers released in ") + Math.max(0, (h.hideEnd - now + 999) / 1000) + "s"); }
            if (now >= h.hideEnd) {
                h.ph = Ph.SEEK;
                for (Hp hp : h.ps.values()) { Player p = Bukkit.getPlayer(hp.id); if (p == null) continue; if (hp.seeker || h.solo) { p.removePotionEffect(PotionEffectType.BLINDNESS); p.removePotionEffect(PotionEffectType.SLOWNESS); p.removePotionEffect(PotionEffectType.JUMP_BOOST); p.playSound(p, Sound.EVENT_RAID_HORN, 1f, 1f); } p.sendMessage(HP + (h.solo ? "Go! Find the wanderers." : "Seekers are released!")); }
            }
            return;
        }
        long left = h.seekEnd - now;
        if (h.solo) {
            Player p = Bukkit.getPlayer(h.ps.keySet().iterator().next());
            if (sec && p != null) bar(p, ChatColor.GOLD + "Found " + h.found + "/" + h.total + ChatColor.WHITE + "   time " + fmt(Math.max(0, left)));
            long el = now - h.hideEnd;
            if (!h.glowDone && el > 60000) { h.glowDone = true; hintWanderer(p); }
            if (!h.glow2Done && el > 120000) { h.glow2Done = true; hintWanderer(p); }
            if (left <= 0) endHs(null);
            return;
        }
        int hiders = (int) h.ps.values().stream().filter(x -> !x.seeker).count();
        if (sec) {
            boolean ping = now >= h.nextPing; if (ping) h.nextPing = now + 30000;
            for (Hp hp : h.ps.values()) {
                Player p = Bukkit.getPlayer(hp.id); if (p == null) continue;
                bar(p, (hp.seeker ? ChatColor.RED + "Seeker" : ChatColor.GREEN + "Hider") + ChatColor.WHITE + "   hiders left " + hiders + "   time " + fmt(Math.max(0, left)));
                if (hp.seeker && ping) {
                    double best = 1e9; for (Hp o : h.ps.values()) if (!o.seeker) { Player q = Bukkit.getPlayer(o.id); if (q != null) best = Math.min(best, q.getLocation().distance(p.getLocation())); }
                    if (best < 1e9) p.sendMessage(HP + "Ping: the nearest hider is about " + (int) (Math.round(best / 10.0) * 10) + " blocks away.");
                }
            }
            if (!h.glowDone && left <= getConfig().getInt("hide.glow-seconds", 60) * 1000L) {
                h.glowDone = true;
                for (Hp hp : h.ps.values()) { Player p = Bukkit.getPlayer(hp.id); if (p != null) { if (!hp.seeker) eff(p, PotionEffectType.GLOWING, 20 * 8, 0); p.sendMessage(HP + "Last minute: hiders glow for 8 seconds!"); } }
            }
        }
        if (left <= 0) endHs(null);
    }
    void hintWanderer(Player p) {
        if (p == null) return;
        Villager best = null; double bd = 1e9;
        for (Villager v : h.wanderers) if (v.isValid() && v.getLocation().distance(p.getLocation()) < bd) { bd = v.getLocation().distance(p.getLocation()); best = v; }
        if (best != null) { best.setGlowing(true); final Villager b = best; Bukkit.getScheduler().runTaskLater(this, () -> b.setGlowing(false), 80); p.sendMessage(HP + "Hint: the nearest wanderer glows for a few seconds!"); }
    }
    void tag(Player seeker, Player hider) {
        Hp s = h.ps.get(seeker.getUniqueId()), v = h.ps.get(hider.getUniqueId());
        s.tags++; v.caughtMs = System.currentTimeMillis() - h.hideEnd; makeSeeker(hider, v, false);
        for (Hp hp : h.ps.values()) { Player p = Bukkit.getPlayer(hp.id); if (p != null) p.sendMessage(HP + seeker.getName() + " tagged " + hider.getName() + "! " + hider.getName() + " is now a seeker."); }
        hider.playSound(hider, Sound.ENTITY_PLAYER_HURT, 1f, 1f); seeker.playSound(seeker, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
        checkHsEnd();
    }
    void checkHsEnd() { if (h != null && !h.solo && h.ph == Ph.SEEK && h.ps.values().stream().noneMatch(x -> !x.seeker)) endHs(null); }
    void foundWanderer(Player p, Villager v) {
        if (h == null || !h.solo || h.ph != Ph.SEEK || !h.ps.containsKey(p.getUniqueId()) || !h.wanderers.remove(v)) return;
        v.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, v.getLocation().add(0, 1, 0), 20, .4, .6, .4); v.remove();
        h.found++; p.playSound(p, Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.4f); p.sendMessage(HP + "Found a wanderer! " + h.found + "/" + h.total);
        if (h.found >= h.total) endHs(null);
    }
    void endHs(String reason) {
        if (h == null) return;
        Hs g = h; h = null;
        for (Villager v : g.wanderers) if (v.isValid()) v.remove();
        long now = System.currentTimeMillis();
        List<Hp> ps = new ArrayList<>(g.ps.values());
        for (Hp hp : ps) { Player p = Bukkit.getPlayer(hp.id); if (p != null) { p.setGlowing(false); restore(p); if (reason != null) p.sendMessage(HP + reason); } }
        if (reason != null || g.ph != Ph.SEEK) return;
        if (g.solo) {
            Hp hp = ps.get(0); Player p = Bukkit.getPlayer(hp.id); long ms = Math.min(now, g.seekEnd) - g.hideEnd;
            String b = "hide.solo." + hp.id; int bf = rec.getInt(b + ".found", -1); long bms = rec.getLong(b + ".ms", Long.MAX_VALUE);
            boolean better = g.found > bf || (g.found == bf && ms < bms);
            if (better) { rec.set(b + ".name", hp.name); rec.set(b + ".found", g.found); rec.set(b + ".ms", ms); }
            if (p != null) p.sendMessage(HP + "You found " + g.found + "/" + g.total + " wanderers in " + fmt(ms) + (better ? ". New personal best!" : "."));
            if (g.found >= g.total && p != null) dispatch("hide.solo-win-commands", p);
            saveRec(); holos(true); return;
        }
        List<Hp> survivors = new ArrayList<>(); for (Hp x : ps) if (!x.seeker) survivors.add(x);
        boolean hidersWin = !survivors.isEmpty();
        String msg = hidersWin ? ChatColor.GREEN + "Hiders win! " + survivors.size() + " stayed hidden." : ChatColor.RED + "Seekers win! Every hider was found.";
        for (Hp x : ps) {
            Player p = Bukkit.getPlayer(x.id);
            String b = "hide." + x.id;
            rec.set(b + ".name", x.name); rec.set(b + ".games", rec.getInt(b + ".games") + 1); rec.set(b + ".tags", rec.getInt(b + ".tags") + x.tags);
            boolean win = hidersWin ? !x.seeker : x.original;
            if (win) rec.set(b + (hidersWin ? ".hiderWins" : ".seekerWins"), rec.getInt(b + (hidersWin ? ".hiderWins" : ".seekerWins")) + 1);
            if (p != null) { p.sendMessage(HP + msg); p.sendMessage(HP + "You tagged " + x.tags + " hider" + (x.tags == 1 ? "" : "s") + "."); if (win) { p.sendTitle(ChatColor.GOLD + "You win!", "", 5, 50, 15); p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 1f); dispatch("hide.win-commands", p); } }
        }
        saveRec(); holos(true);
    }
    String hideText() {
        List<Map.Entry<String, Integer>> l = new ArrayList<>(); List<Map.Entry<String, String>> s2 = new ArrayList<>();
        var s = rec.getConfigurationSection("hide");
        if (s != null) for (String u : s.getKeys(false)) { if (u.equals("solo")) continue; l.add(Map.entry(s.getString(u + ".name", "?"), s.getInt(u + ".hiderWins") + s.getInt(u + ".seekerWins"))); }
        l.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder sb = new StringBuilder(ChatColor.GOLD + "Hide and Seek, most wins");
        if (l.isEmpty()) sb.append("\n").append(ChatColor.GRAY).append("No rounds yet");
        for (int i = 0; i < Math.min(5, l.size()); i++) sb.append("\n").append(ChatColor.WHITE).append(i + 1).append(". ").append(l.get(i).getKey()).append(" ").append(ChatColor.GOLD).append(l.get(i).getValue());
        var so = rec.getConfigurationSection("hide.solo");
        if (so != null) {
            List<String> ids = new ArrayList<>(so.getKeys(false));
            ids.sort((a, b) -> so.getInt(b + ".found") != so.getInt(a + ".found") ? so.getInt(b + ".found") - so.getInt(a + ".found") : Long.compare(so.getLong(a + ".ms"), so.getLong(b + ".ms")));
            sb.append("\n").append(ChatColor.GOLD).append("Solo run");
            for (int i = 0; i < Math.min(3, ids.size()); i++) sb.append("\n").append(ChatColor.WHITE).append(i + 1).append(". ").append(so.getString(ids.get(i) + ".name")).append(" ").append(ChatColor.GOLD).append(so.getInt(ids.get(i) + ".found")).append(" found, ").append(fmt(so.getLong(ids.get(i) + ".ms")));
        }
        return sb.toString();
    }

    // =====================================================================
    // boards, tick
    // =====================================================================
    void holos(boolean redo) {
        holo(dl("koth.holo", 3), "sg_k", kothText(), redo);
        holo(dl("hide.holo", 3), "sg_h", hideText(), redo);
    }
    void holo(double[] d, String tag, String text, boolean redo) {
        if (d[1] == 0) return;
        Location l = new Location(world, d[0], d[1], d[2]);
        if (!world.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;
        List<Entity> have = new ArrayList<>();
        for (Entity e : world.getNearbyEntities(l, 2, 3, 2)) if (e instanceof TextDisplay && e.getScoreboardTags().contains(tag)) have.add(e);
        if (have.size() == 1) { if (redo) ((TextDisplay) have.get(0)).setText(text); return; }
        have.forEach(Entity::remove);
        world.spawn(l, TextDisplay.class, t -> { t.setText(text); t.setBillboard(Display.Billboard.CENTER); t.addScoreboardTag(tag); t.addScoreboardTag(TAG); t.setPersistent(false); });
    }
    void tick() {
        tickNo++;
        boolean sec = tickNo % 4 == 0;
        try { if (k != null) kothTick(sec); } catch (Exception e) { getLogger().warning("koth: " + e); e.printStackTrace(); endKoth("Round cancelled (error)."); }
        try { if (h != null) hsTick(sec); } catch (Exception e) { getLogger().warning("hide: " + e); e.printStackTrace(); endHs("Round cancelled (error)."); }
        if (tickNo % 240 == 0) holos(false);
    }

    // =====================================================================
    // events
    // =====================================================================
    @EventHandler public void onJoin(PlayerJoinEvent e) { Bukkit.getScheduler().runTaskLater(this, () -> { if (!busy(e.getPlayer().getUniqueId())) restore(e.getPlayer()); }, 10); }
    @EventHandler public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (k != null && k.ps.containsKey(p.getUniqueId())) { if (k.st == St.LOBBY) { k.ps.remove(p.getUniqueId()); if (k.ps.isEmpty()) k = null; } else { k.ps.remove(p.getUniqueId()); restore(p); if (k.ps.size() < 2) endKoth("Everyone else left."); } }
        if (h != null && h.ps.containsKey(p.getUniqueId())) { boolean was = h.ph != Ph.LOBBY; h.ps.remove(p.getUniqueId()); p.setGlowing(false); restore(p); if (h.ps.isEmpty()) endHs(null); else if (was) checkHsEnd(); }
    }
    @EventHandler public void onTeleport(PlayerTeleportEvent e) {
        if (moving.contains(e.getPlayer().getUniqueId()) || !staged(e.getPlayer().getUniqueId())) return;
        var c = e.getCause();
        if (c == PlayerTeleportEvent.TeleportCause.COMMAND || c == PlayerTeleportEvent.TeleportCause.ENDER_PEARL || c == PlayerTeleportEvent.TeleportCause.PLUGIN) {
            if (c == PlayerTeleportEvent.TeleportCause.PLUGIN) return;
            e.setCancelled(true); e.getPlayer().sendMessage("No teleporting mid-game. Use /leavegame to quit.");
        }
    }
    @EventHandler public void onDrop(PlayerDropItemEvent e) { if (staged(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler public void onPlace(BlockPlaceEvent e) { if (staged(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler public void onBreak(BlockBreakEvent e) { if (staged(e.getPlayer().getUniqueId())) e.setCancelled(true); }
    @EventHandler public void onFood(FoodLevelChangeEvent e) { if (e.getEntity() instanceof Player p && staged(p.getUniqueId())) e.setCancelled(true); }
    @EventHandler public void onPickup(EntityPickupItemEvent e) { if (e.getEntity() instanceof Player p && staged(p.getUniqueId())) e.setCancelled(true); }

    boolean kRun(Entity e) { return k != null && k.st == St.RUN && e instanceof Player p && k.ps.containsKey(p.getUniqueId()); }

    @EventHandler(priority = EventPriority.HIGHEST) public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        UUID u = p.getUniqueId();
        if (h != null && h.ps.containsKey(u) && h.ph != Ph.LOBBY) { e.setCancelled(true); return; }   // no damage in hide and seek
        if (k == null || !k.ps.containsKey(u) || k.st == St.LOBBY) return;
        if (k.st == St.COUNT) { e.setCancelled(true); return; }
        if (e instanceof EntityDamageByEntityEvent) return;
        if (p.getHealth() - e.getFinalDamage() > 0) return;
        e.setCancelled(true); kothDeath(p);
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player v)) return;
        Player a = null;
        if (e.getDamager() instanceof Player pa) a = pa; else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player ps) a = ps;
        if (a == null) return;
        if (h != null && h.ps.containsKey(v.getUniqueId()) && h.ps.containsKey(a.getUniqueId()) && h.ph != Ph.LOBBY) {
            e.setCancelled(true);
            if (h.ph == Ph.SEEK && !h.solo && e.getDamager() == a) { Hp sa = h.ps.get(a.getUniqueId()), sv = h.ps.get(v.getUniqueId()); if (sa.seeker && !sv.seeker) tag(a, v); }
            return;
        }
        if (k != null && k.ps.containsKey(v.getUniqueId()) && k.ps.containsKey(a.getUniqueId()) && k.st == St.RUN && a != v) {
            e.setCancelled(false);
            Kp kv = k.ps.get(v.getUniqueId()); kv.lastHit = a.getUniqueId(); kv.lastHitMs = System.currentTimeMillis();
            if (v.getHealth() - e.getFinalDamage() <= 0) { e.setCancelled(true); kothDeath(v); }
        } else if (k != null && k.st != St.LOBBY && (k.ps.containsKey(v.getUniqueId()) || k.ps.containsKey(a.getUniqueId()))) e.setCancelled(true);
    }
    void kothDeath(Player p) {
        Kp kp = k.ps.get(p.getUniqueId()); kp.deaths++;
        if (kp.lastHit != null && System.currentTimeMillis() - kp.lastHitMs < 10000) {
            Kp killer = k.ps.get(kp.lastHit); Player kpl = Bukkit.getPlayer(kp.lastHit);
            if (killer != null && killer != kp) { killer.kills++; killer.pts += getConfig().getInt("koth.kill-points", 3); if (kpl != null) { kpl.sendMessage(KP + "You knocked out " + p.getName() + " (+" + getConfig().getInt("koth.kill-points", 3) + ")"); kpl.playSound(kpl, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f); } p.sendMessage(KP + killer.name + " knocked you out."); }
        } else p.sendMessage(KP + "You fell.");
        kp.lastHit = null; p.setHealth(maxHealth(p)); p.setFoodLevel(20); p.setFireTicks(0); p.setFallDistance(0);
        for (PotionEffect pe : new ArrayList<>(p.getActivePotionEffects())) p.removePotionEffect(pe.getType());
        moving.add(p.getUniqueId()); p.teleport(kSpawn(kp.spawn + rnd.nextInt(6))); moving.remove(p.getUniqueId());
        kit(p); eff(p, PotionEffectType.RESISTANCE, 60, 4); p.setNoDamageTicks(60);
    }

    @EventHandler public void onUseEntity(PlayerInteractEntityEvent e) {
        if (e.getRightClicked() instanceof Villager v && v.getScoreboardTags().contains(TAG)) { e.setCancelled(true); foundWanderer(e.getPlayer(), v); }
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void onHitWanderer(EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Villager v && v.getScoreboardTags().contains(TAG)) { e.setCancelled(true); if (e.getDamager() instanceof Player p) foundWanderer(p, v); }
    }
    @EventHandler public void onBomb(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null && e.getClickedBlock().getState() instanceof Sign s) {
            String l0 = ChatColor.stripColor(s.getSide(Side.FRONT).getLine(0)).trim(), l1 = ChatColor.stripColor(s.getSide(Side.FRONT).getLine(1)).trim().toLowerCase();
            if (l0.equalsIgnoreCase("[King of the Hill]")) { e.setCancelled(true); joinKoth(p); return; }
            if (l0.equalsIgnoreCase("[Hide and Seek]")) { e.setCancelled(true); joinHs(p, l1.startsWith("solo")); return; }
        }
        if (h == null || !h.ps.containsKey(p.getUniqueId()) || h.ph == Ph.LOBBY) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack it = e.getItem(); if (it == null || it.getType() != Material.GUNPOWDER) return;
        Hp hp = h.ps.get(p.getUniqueId()); if (hp.seeker) return;
        e.setCancelled(true);
        it.setAmount(it.getAmount() - 1); hp.bombs--;
        eff(p, PotionEffectType.INVISIBILITY, 20 * 6, 0);
        world.spawnParticle(Particle.CLOUD, p.getLocation().add(0, 1, 0), 40, .5, .8, .5, .02);
        p.sendMessage(HP + "Poof! Invisible for 6 seconds. " + Math.max(0, hp.bombs) + " left.");
    }

    // =====================================================================
    // commands
    // =====================================================================
    @Override public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String name = cmd.getName().toLowerCase();
        String sub = args.length == 0 ? "help" : args[0].toLowerCase();
        if (name.equals("leavegame")) {
            if (!(sender instanceof Player p)) return true;
            if (k != null && k.ps.containsKey(p.getUniqueId())) leaveKoth(p); else if (h != null && h.ps.containsKey(p.getUniqueId())) leaveHs(p); else p.sendMessage("You are not in a side game.");
            return true;
        }
        boolean koth = name.equals("koth"); String pre = koth ? KP : HP;
        if (sub.equals("top")) { for (String line : (koth ? kothText() : hideText()).split("\n")) sender.sendMessage(line); return true; }
        if (sender.hasPermission("sidegames.admin")) {
            switch (sub) {
                case "stop" -> { if (koth) endKoth("Stopped by an admin."); else endHs("Stopped by an admin."); sender.sendMessage(pre + "Stopped."); return true; }
                case "reload" -> { endKoth("Reloading."); endHs("Reloading."); reloadConfig(); world = Bukkit.getWorld(getConfig().getString("world", "world")); holos(true); sender.sendMessage(pre + "Reloaded."); return true; }
                case "status" -> { sender.sendMessage(pre + (koth ? (k == null ? "idle" : k.st + " players=" + k.ps.size()) : (h == null ? "idle" : h.ph + (h.solo ? " solo" : "") + " players=" + h.ps.size() + " wanderers=" + h.wanderers.size()))); return true; }
                case "forcestart" -> { if (koth && k != null && k.st == St.LOBBY) k.lobbyEnd = 1; else if (!koth && h != null && h.ph == Ph.LOBBY) h.lobbyEnd = 1; sender.sendMessage(pre + "Forced."); return true; }
                default -> { }
            }
        }
        if (!(sender instanceof Player p)) { sender.sendMessage(pre + "Players only."); return true; }
        switch (sub) {
            case "join" -> { if (koth) joinKoth(p); else joinHs(p, args.length > 1 && args[1].equalsIgnoreCase("solo")); }
            case "solo" -> { if (!koth) joinHs(p, true); }
            case "start" -> {
                if (koth) { if (k != null && k.st == St.LOBBY && k.ps.containsKey(p.getUniqueId()) && k.ps.size() > 1) k.lobbyEnd = 1; else p.sendMessage(pre + "A round needs two players."); }
                else { if (h != null && h.ph == Ph.LOBBY && h.ps.containsKey(p.getUniqueId()) && (h.solo || h.ps.size() > 1)) h.lobbyEnd = 1; else p.sendMessage(pre + "A round needs two players."); }
            }
            case "leave", "quit" -> { if (koth) leaveKoth(p); else leaveHs(p); }
            case "me" -> {
                if (koth) { String b = "koth." + p.getUniqueId(); p.sendMessage(pre + "Wins " + rec.getInt(b + ".wins") + ", rounds " + rec.getInt(b + ".games") + ", total points " + rec.getInt(b + ".points") + ", kills " + rec.getInt(b + ".kills")); }
                else { String b = "hide." + p.getUniqueId(); p.sendMessage(pre + "Hider wins " + rec.getInt(b + ".hiderWins") + ", seeker wins " + rec.getInt(b + ".seekerWins") + ", tags " + rec.getInt(b + ".tags") + ", solo best " + rec.getInt("hide.solo." + p.getUniqueId() + ".found") + " found"); }
            }
            default -> p.sendMessage(pre + (koth ? "/koth join | start | leave | top | me" : "/hideseek join | solo | start | leave | top | me"));
        }
        return true;
    }
}
