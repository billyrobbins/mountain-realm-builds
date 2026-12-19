package valcrestgames;

import java.io.File;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

public final class ValcrestGames extends JavaPlugin implements Listener {
    enum Kind { SPLEEF, TNTRUN, SIEGE }
    enum State { WAITING, COUNTDOWN, RUNNING }

    final class Game {
        final Kind kind; final String id, title;
        State state = State.WAITING;
        final LinkedHashSet<UUID> queue = new LinkedHashSet<>();
        final LinkedHashSet<UUID> alive = new LinkedHashSet<>();
        final Map<UUID, String> team = new HashMap<>();          // siege: "red" / "blue"
        final Map<String, UUID> carrier = new HashMap<>();       // siege: flag colour -> who carries it
        final Map<String, Integer> score = new HashMap<>();
        final Set<Long> pending = new HashSet<>();
        final Set<Block> placed = new LinkedHashSet<>();     // siege: team blocks put down this round
        int count, started, seconds;
        long graceUntil;
        Game(Kind k, String id, String title) { kind = k; this.id = id; this.title = title; }
    }

    private final Map<String, Game> games = new LinkedHashMap<>();
    private final Random rnd = new Random();
    private final Set<UUID> restoreOnRespawn = new HashSet<>();
    private final Map<UUID, String> prefTeam = new HashMap<>();
    private int tickNo;
    record Gate(Game game, String team, double x0, double y0, double z0, double x1, double y1, double z1) {
        boolean has(Location l) { return l.getX() >= x0 && l.getX() < x1 + 1 && l.getY() >= y0 - .5 && l.getY() < y1 + 1 && l.getZ() >= z0 && l.getZ() < z1 + 1; }
        Location mid(World w) { return new Location(w, (x0 + x1 + 1) / 2, y0, (z0 + z1 + 1) / 2); }
    }
    private final List<Gate> gates = new ArrayList<>();
    private World world;
    private File recFile; private YamlConfiguration rec;
    private static final String P = ChatColor.GOLD + "[Valcrest] " + ChatColor.WHITE;

    @Override public void onEnable() {
        saveDefaultConfig();
        new File(getDataFolder(), "saved").mkdirs();
        recFile = new File(getDataFolder(), "records.yml"); rec = YamlConfiguration.loadConfiguration(recFile);
        games.put("spleef", new Game(Kind.SPLEEF, "spleef", "Spleef"));
        games.put("tntrun", new Game(Kind.TNTRUN, "tntrun", "TNT Run"));
        games.put("siege", new Game(Kind.SIEGE, "siege", "Siege"));
        world = Bukkit.getWorld(getConfig().getString("world", "world"));
        loadGates();
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::fast, 40L, 2L);
        Bukkit.getScheduler().runTaskTimer(this, this::second, 40L, 20L);
    }
    @Override public void onDisable() { for (Game g : games.values()) stop(g, null, true); }

    // ---------- config helpers ----------
    private Location loc(String path) {
        String[] s = getConfig().getString(path, "0,0,0").split(",");
        return new Location(world, Double.parseDouble(s[0].trim()) + .5, Double.parseDouble(s[1].trim()), Double.parseDouble(s[2].trim()) + .5);
    }
    private Location lobby(Game g, Player p) { return g.kind == Kind.SIEGE ? loc("siege." + g.team.getOrDefault(p.getUniqueId(), "red") + "-lobby") : loc(g.id + ".lobby"); }
    private Game gameOf(UUID u) { for (Game g : games.values()) if (g.alive.contains(u) || g.queue.contains(u)) return g; return null; }
    private Game playing(Player p) { for (Game g : games.values()) if (g.alive.contains(p.getUniqueId())) return g; return null; }
    private void tell(Game g, String m) { for (UUID u : union(g)) { Player p = Bukkit.getPlayer(u); if (p != null) p.sendMessage(P + m); } }
    private Set<UUID> union(Game g) { Set<UUID> s = new LinkedHashSet<>(g.queue); s.addAll(g.alive); return s; }

    // ---------- inventory safe-keeping ----------
    private File saveFile(UUID u) { return new File(new File(getDataFolder(), "saved"), u + ".yml"); }
    private void stash(Player p) {
        File f = saveFile(p.getUniqueId());
        if (!f.exists()) {
            YamlConfiguration y = new YamlConfiguration(); ItemStack[] c = p.getInventory().getContents();
            for (int i = 0; i < c.length; i++) if (c[i] != null && c[i].getType() != Material.AIR) y.set("inv." + i, c[i]);
            y.set("level", p.getLevel()); y.set("exp", (double) p.getExp()); y.set("food", p.getFoodLevel()); y.set("health", p.getHealth());
            try { y.save(f); } catch (Exception e) { getLogger().severe("Could not save inventory of " + p.getName() + ": " + e); return; }
        }
        p.getInventory().clear();
    }
    private void unstash(Player p) {
        File f = saveFile(p.getUniqueId()); if (!f.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        p.getInventory().clear(); int n = p.getInventory().getSize();
        if (y.isConfigurationSection("inv")) for (String k : y.getConfigurationSection("inv").getKeys(false)) { int i = Integer.parseInt(k); ItemStack it = y.getItemStack("inv." + k); if (it != null && i < n) p.getInventory().setItem(i, it); }
        p.setLevel(y.getInt("level", p.getLevel())); p.setExp((float) y.getDouble("exp", p.getExp())); p.setFoodLevel(y.getInt("food", 20));
        if (!p.isDead()) p.setHealth(Math.max(1.0, Math.min(p.getMaxHealth(), y.getDouble("health", 20.0))));
        for (PotionEffectType t : new PotionEffectType[] { PotionEffectType.GLOWING, PotionEffectType.RESISTANCE }) p.removePotionEffect(t);
        p.setFireTicks(0);
        if (!f.delete()) getLogger().warning("Could not delete " + f);
    }

    // ---------- Champions' Gates: walk in to join ----------
    private void loadGates() {
        gates.clear();
        for (Game g : games.values()) for (String raw : getConfig().getStringList(g.id + ".gates")) {
            try { String team = null, s = raw; int c = raw.indexOf(':'); if (c > 0) { team = raw.substring(0, c).trim(); s = raw.substring(c + 1); }
                String[] a = s.split(","); double[] v = new double[6]; for (int i = 0; i < 6; i++) v[i] = Double.parseDouble(a[i].trim());
                gates.add(new Gate(g, team, Math.min(v[0], v[3]), Math.min(v[1], v[4]), Math.min(v[2], v[5]), Math.max(v[0], v[3]), Math.max(v[1], v[4]), Math.max(v[2], v[5])));
            } catch (Exception e) { getLogger().warning("Bad gate '" + raw + "' for " + g.id); }
        }
    }
    private Color gateColour(Gate gt) { return gt.game.kind == Kind.SPLEEF ? Color.fromRGB(120, 200, 255) : gt.game.kind == Kind.TNTRUN ? Color.fromRGB(255, 140, 30) : "blue".equals(gt.team) ? Color.fromRGB(70, 90, 230) : Color.fromRGB(220, 50, 40); }
    private void gateTick() {
        if (world == null || gates.isEmpty()) return;
        double leash = getConfig().getDouble("queue-leash", 90);
        for (Gate gt : gates) {
            Location m = gt.mid(world); boolean near = false;
            for (Player p : world.getPlayers()) {
                Location l = p.getLocation(); double d2 = l.distanceSquared(m); if (d2 < 48 * 48) near = true;
                if (d2 < 100 && gt.has(l) && gameOf(p.getUniqueId()) == null && !p.isDead()) {
                    if (gt.team != null) prefTeam.put(p.getUniqueId(), gt.team);
                    join(p, gt.game);
                    if (gt.game.queue.contains(p.getUniqueId())) { p.playSound(l, Sound.BLOCK_BEACON_ACTIVATE, 1f, 1.3f); p.sendTitle(ChatColor.GOLD + gt.game.title, ChatColor.WHITE + "You are in. Waiting for the round to start.", 5, 50, 15); }
                }
            }
            if (near) {
                world.spawnParticle(Particle.DUST, m.clone().add(0, 2.2, 0), 26, (gt.x1 - gt.x0 + 1) / 2.6, 1.3, (gt.z1 - gt.z0 + 1) / 2.6, 0, new Particle.DustOptions(gateColour(gt), 1.4f));
                world.spawnParticle(Particle.END_ROD, m.clone().add(0, 2.2, 0), 3, (gt.x1 - gt.x0 + 1) / 3.0, 1.2, (gt.z1 - gt.z0 + 1) / 3.0, 0.01);
            }
        }
        for (Game g : games.values()) { Gate first = null; for (Gate gt : gates) if (gt.game == g) { first = gt; break; } if (first == null) continue;
            for (UUID u : new ArrayList<>(g.queue)) { Player p = Bukkit.getPlayer(u); if (p == null) continue; boolean ok = p.getWorld() == world; if (ok) { ok = false; for (Gate gt : gates) if (gt.game == g && p.getLocation().distanceSquared(gt.mid(world)) < leash * leash) ok = true; }
                if (!ok) { g.queue.remove(u); p.sendMessage(P + "You wandered off, so you left the " + g.title + " queue."); } } }
    }

    // ---------- joining and leaving ----------
    private void join(Player p, Game g) {
        UUID u = p.getUniqueId(); Game cur = gameOf(u);
        if (cur != null) { p.sendMessage(P + "You are already in " + cur.title + ". Use /leavegame first."); return; }
        if (g.state == State.RUNNING) { p.sendMessage(P + g.title + " is being played right now. Try again when the round ends."); return; }
        g.queue.add(u);
        int min = getConfig().getInt(g.id + ".min-players", 2);
        tell(g, ChatColor.YELLOW + p.getName() + ChatColor.WHITE + " joined " + g.title + " (" + g.queue.size() + " waiting, needs " + min + ").");
        if (g.state == State.WAITING && g.queue.size() >= min) { g.state = State.COUNTDOWN; g.count = getConfig().getInt("countdown-seconds", 20); tell(g, g.title + " starts in " + g.count + " seconds."); }
    }
    private void leave(Player p) {
        Game g = gameOf(p.getUniqueId());
        if (g == null) { p.sendMessage(P + "You are not in a game."); return; }
        if (g.alive.contains(p.getUniqueId())) out(g, p, p.getName() + " left " + g.title + ".");
        else { g.queue.remove(p.getUniqueId()); p.sendMessage(P + "You left the " + g.title + " queue."); }
    }
    private void out(Game g, Player p, String msg) {
        UUID u = p.getUniqueId(); if (!g.alive.remove(u)) return;
        dropFlag(g, u, false);
        Location back = lobby(g, p); g.team.remove(u);
        unstash(p); p.setFallDistance(0); if (!p.isDead()) p.teleport(back);
        if (msg != null) { tell(g, msg); p.sendMessage(P + msg); }
        checkWin(g);
    }

    // ---------- arena floors ----------
    private void resetArena(Game g) {
        if (world == null) return;
        if (g.kind == Kind.SPLEEF) {
            Location c = loc("spleef.centre"); double r = getConfig().getDouble("spleef.radius", 20.5); int cx = c.getBlockX(), cz = c.getBlockZ(), y = c.getBlockY();
            for (int x = cx - 22; x <= cx + 22; x++) for (int z = cz - 22; z <= cz + 22; z++) if (Math.hypot(x - cx, z - cz) <= r) world.getBlockAt(x, y, z).setType(Material.SNOW_BLOCK, false);
        } else if (g.kind == Kind.TNTRUN) {
            Location c = loc("tntrun.centre"); double r = getConfig().getDouble("tntrun.radius", 22); int cx = c.getBlockX(), cz = c.getBlockZ();
            for (int y : getConfig().getIntegerList("tntrun.layers")) for (int x = cx - 23; x <= cx + 23; x++) for (int z = cz - 23; z <= cz + 23; z++) if (Math.hypot(x - cx, z - cz) <= r) {
                world.getBlockAt(x, y, z).setType(Material.TNT, false);
                world.getBlockAt(x, y + 1, z).setType(((x * 31 + z * 17 + y * 7) & 3) == 0 ? Material.GRAVEL : Material.SAND, false);
            }
        }
        g.pending.clear();
    }

    // ---------- start / stop ----------
    private void start(Game g) {
        List<Player> ps = new ArrayList<>();
        for (UUID u : g.queue) { Player p = Bukkit.getPlayer(u); if (p != null && !p.isDead() && playing(p) == null) ps.add(p); }
        g.queue.clear();
        if (ps.isEmpty() || world == null) { g.state = State.WAITING; return; }
        resetArena(g); g.state = State.RUNNING; g.started = ps.size(); g.seconds = 0; g.graceUntil = System.currentTimeMillis() + 4000;
        g.alive.clear(); g.team.clear(); g.carrier.clear(); g.score.clear(); g.score.put("red", 0); g.score.put("blue", 0);
        Collections.shuffle(ps, rnd);
        Map<UUID, String> sides = new HashMap<>();
        if (g.kind == Kind.SIEGE) {
            int r = 0, b = 0; for (Player p : ps) { String t = prefTeam.remove(p.getUniqueId()); if (t == null) continue; sides.put(p.getUniqueId(), t); if (t.equals("red")) r++; else b++; }
            for (Player p : ps) if (!sides.containsKey(p.getUniqueId())) { String t = r <= b ? "red" : "blue"; sides.put(p.getUniqueId(), t); if (t.equals("red")) r++; else b++; }
            // never start with an empty side or a lopsided match: move players across until the sides are within one of each other
            for (Player p : ps) { if (Math.abs(r - b) <= 1) break; String t = sides.get(p.getUniqueId()), big = r > b ? "red" : "blue"; if (t.equals(big)) { sides.put(p.getUniqueId(), big.equals("red") ? "blue" : "red"); if (big.equals("red")) { r--; b++; } else { b--; r++; } } }
        }
        for (int i = 0; i < ps.size(); i++) {
            Player p = ps.get(i); UUID u = p.getUniqueId(); g.alive.add(u);
            p.closeInventory(); stash(p); p.setHealth(p.getMaxHealth()); p.setFoodLevel(20); p.setFallDistance(0); p.setFireTicks(0);
            if (g.kind == Kind.SIEGE) {
                String t = sides.get(u); g.team.put(u, t); siegeKit(p, t); p.teleport(loc("siege." + t + "-spawn"));
                p.sendMessage(P + "You are on the " + (t.equals("red") ? ChatColor.RED + "Ember" : ChatColor.BLUE + "Tide") + ChatColor.WHITE + " team. Take the enemy flag from their keep and carry it to your own. First to " + getConfig().getInt("siege.captures-to-win", 3) + " wins.");
            } else {
                Location c = loc(g.id + ".centre"); double sr = getConfig().getDouble(g.id + ".spawn-radius", 14), a = 2 * Math.PI * i / ps.size();
                int top = c.getBlockY(); if (g.kind == Kind.TNTRUN) for (int y : getConfig().getIntegerList("tntrun.layers")) top = Math.max(top, y + 1);
                Location s = new Location(world, c.getX() + sr * Math.cos(a), top + 1.05, c.getZ() + sr * Math.sin(a)); s.setDirection(c.toVector().subtract(s.toVector()).setY(0));
                p.teleport(s);
                if (g.kind == Kind.SPLEEF) { p.getInventory().addItem(new ItemStack(Material.DIAMOND_SHOVEL)); p.sendMessage(P + "Dig the snow out from under the others. Last one standing wins."); }
                else p.sendMessage(P + "Keep moving. The floor falls away behind you. Last one standing wins.");
            }
        }
    }
    private void stop(Game g, String msg, boolean quiet) {
        for (UUID u : new ArrayList<>(g.alive)) { Player p = Bukkit.getPlayer(u); g.alive.remove(u); if (p != null) { Location back = lobby(g, p); unstash(p); p.setFallDistance(0); if (!p.isDead()) p.teleport(back); } }
        g.team.clear(); g.carrier.clear();
        for (Block b : g.placed) if (b.getType() == Material.RED_WOOL || b.getType() == Material.BLUE_WOOL) b.setType(Material.AIR, false);
        g.placed.clear();
        if (g.state == State.RUNNING) resetArena(g);
        g.state = State.WAITING;
        if (!quiet && msg != null) Bukkit.broadcastMessage(P + msg);
        if (g.queue.size() >= getConfig().getInt(g.id + ".min-players", 2)) { g.state = State.COUNTDOWN; g.count = getConfig().getInt("countdown-seconds", 20); }
    }
    private void win(Game g, List<UUID> winners, String msg) {
        for (UUID u : winners) { rec.set("wins." + g.id + "." + u, rec.getInt("wins." + g.id + "." + u) + 1); Player p = Bukkit.getPlayer(u); if (p != null) rec.set("names." + u, p.getName()); }
        stop(g, msg, false);                                   // gives everyone their own items back first, so prizes are not wiped
        List<Integer> miles = getConfig().getIntegerList("milestones");
        for (UUID u : winners) {
            Player p = Bukkit.getPlayer(u); if (p == null) continue; String nm = p.getName();
            for (String c : getConfig().getStringList("win-commands." + g.id)) run(c, nm);
            List<String> treats = getConfig().getStringList("win-treats"); if (!treats.isEmpty()) run(treats.get(rnd.nextInt(treats.size())), nm);
            int w = rec.getInt("wins." + g.id + "." + u), tier = miles.indexOf(w);
            if (tier >= 0) {
                rec.set("tier." + g.id + "." + u, tier + 1);
                Bukkit.broadcastMessage(P + ChatColor.YELLOW + nm + ChatColor.WHITE + " reached " + w + (w == 1 ? " win" : " wins") + " at " + g.title + " (tier " + (tier + 1) + " of " + miles.size() + ").");
                for (String c : getConfig().getStringList("milestone-commands." + g.id + "." + w)) run(c, nm);
            }
            boolean all = true; for (String id : games.keySet()) if (rec.getInt("wins." + id + "." + u) < 1) all = false;
            if (all && !rec.getBoolean("seal." + u)) {
                rec.set("seal." + u, true);
                Bukkit.broadcastMessage(P + ChatColor.YELLOW + nm + ChatColor.WHITE + " has won every game at Valcrest and earned the " + ChatColor.AQUA + "Valcrest Seal" + ChatColor.WHITE + "!");
                for (String c : getConfig().getStringList("seal-commands")) run(c, nm);
            }
        }
        try { rec.save(recFile); } catch (Exception e) { getLogger().warning("records.yml: " + e); }
    }
    private void run(String c, String name) { if (c != null && !c.isBlank()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("{player}", name)); }
    private void checkWin(Game g) {
        if (g.state != State.RUNNING) return;
        if (g.kind == Kind.SIEGE) {
            long r = g.team.values().stream().filter("red"::equals).count(), b = g.team.size() - r;
            if (g.started > 1 && (r == 0 || b == 0)) { String t = r == 0 ? "blue" : "red"; win(g, teamOf(g, t), teamName(t) + ChatColor.WHITE + " wins the Siege. The other side left the field."); }
            else if (g.alive.isEmpty()) stop(g, null, true);
            return;
        }
        if (g.alive.isEmpty()) { stop(g, g.title + " is over.", g.started < 2); return; }
        if (g.alive.size() == 1 && g.started > 1) { UUID u = g.alive.iterator().next(); Player p = Bukkit.getPlayer(u); win(g, List.of(u), ChatColor.YELLOW + (p == null ? "Someone" : p.getName()) + ChatColor.WHITE + " won " + g.title + " at Valcrest!"); }
    }
    private List<UUID> teamOf(Game g, String t) { List<UUID> l = new ArrayList<>(); for (Map.Entry<UUID, String> e : g.team.entrySet()) if (e.getValue().equals(t)) l.add(e.getKey()); return l; }
    private String teamName(String t) { return t.equals("red") ? ChatColor.RED + "Ember" : ChatColor.BLUE + "Tide"; }

    // ---------- siege ----------
    private void siegeKit(Player p, String t) {
        Color c = t.equals("red") ? Color.fromRGB(176, 46, 38) : Color.fromRGB(60, 68, 170);
        // iron armour with a team-colour chestplate, so sides are easy to tell apart and fights last longer
        ItemStack[] arm = { new ItemStack(Material.IRON_BOOTS), new ItemStack(Material.IRON_LEGGINGS), new ItemStack(Material.LEATHER_CHESTPLATE), new ItemStack(Material.IRON_HELMET) };
        for (ItemStack a : arm) { org.bukkit.inventory.meta.ItemMeta m = a.getItemMeta(); if (m instanceof LeatherArmorMeta lm) lm.setColor(c); m.setUnbreakable(true); m.addEnchant(org.bukkit.enchantments.Enchantment.PROTECTION, getConfig().getInt("siege.armour-protection", 2), true); a.setItemMeta(m); }
        p.getInventory().setArmorContents(arm);
        ItemStack sword = new ItemStack(Material.STONE_SWORD), bow = new ItemStack(Material.BOW), shield = new ItemStack(Material.SHIELD);
        for (ItemStack it : new ItemStack[] { sword, bow, shield }) { org.bukkit.inventory.meta.ItemMeta m = it.getItemMeta(); m.setUnbreakable(true); it.setItemMeta(m); }
        p.getInventory().addItem(sword, bow, new ItemStack(Material.COOKED_BEEF, 8), new ItemStack(t.equals("red") ? Material.RED_WOOL : Material.BLUE_WOOL, getConfig().getInt("siege.team-blocks", 32)), new ItemStack(Material.GOLDEN_APPLE, 1), new ItemStack(Material.ARROW, 32));
        p.getInventory().setItemInOffHand(shield);
    }
    private void dropFlag(Game g, UUID u, boolean announce) {
        for (Iterator<Map.Entry<String, UUID>> it = g.carrier.entrySet().iterator(); it.hasNext();) { Map.Entry<String, UUID> e = it.next(); if (e.getValue().equals(u)) { it.remove(); Player p = Bukkit.getPlayer(u); if (p != null) p.removePotionEffect(PotionEffectType.GLOWING); if (announce) tell(g, "The " + teamName(e.getKey()) + ChatColor.WHITE + " flag is back in its keep."); } }
    }
    private void siegeRespawn(Game g, Player p, Player by) {
        UUID u = p.getUniqueId(); dropFlag(g, u, true);
        p.setHealth(p.getMaxHealth()); p.setFoodLevel(20); p.setFireTicks(0); p.setFallDistance(0);
        p.teleport(loc("siege." + g.team.get(u) + "-spawn"));
        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 4));
        p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 1));
        p.sendMessage(P + (by != null ? ChatColor.YELLOW + by.getName() + ChatColor.WHITE + " took you down." : "You were knocked out.") + " You are back at your keep.");
        if (by != null) by.sendMessage(P + "You took down " + ChatColor.YELLOW + p.getName() + ChatColor.WHITE + ".");
    }
    private void siegeTick(Game g) {
        int need = getConfig().getInt("siege.captures-to-win", 3);
        for (UUID u : new ArrayList<>(g.alive)) {
            Player p = Bukkit.getPlayer(u); if (p == null) continue; String t = g.team.get(u), en = t.equals("red") ? "blue" : "red";
            Location l = p.getLocation();
            if (!g.carrier.containsKey(en) && l.distanceSquared(loc("siege." + en + "-flag")) < 9) {
                g.carrier.put(en, u); p.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 20 * 60 * 30, 0));
                tell(g, ChatColor.YELLOW + p.getName() + ChatColor.WHITE + " has taken the " + teamName(en) + ChatColor.WHITE + " flag!");
            } else if (u.equals(g.carrier.get(en)) && !g.carrier.containsKey(t) && l.distanceSquared(loc("siege." + t + "-flag")) < 12) {
                g.carrier.remove(en); p.removePotionEffect(PotionEffectType.GLOWING); int s = g.score.merge(t, 1, Integer::sum);
                tell(g, ChatColor.YELLOW + p.getName() + ChatColor.WHITE + " captured the flag. " + teamName("red") + " " + g.score.get("red") + ChatColor.WHITE + " : " + teamName("blue") + " " + g.score.get("blue"));
                if (s >= need) { win(g, teamOf(g, t), teamName(t) + ChatColor.WHITE + " won the Siege at Valcrest, " + g.score.get("red") + " to " + g.score.get("blue") + "!"); return; }
            }
        }
    }

    // ---------- timers ----------
    private void fast() {
        if (world == null) return;
        if (++tickNo % 5 == 0) gateTick();
        long now = System.currentTimeMillis();
        for (Game g : games.values()) {
            if (g.state != State.RUNNING) continue;
            for (UUID u : new ArrayList<>(g.alive)) {
                Player p = Bukkit.getPlayer(u); if (p == null) { g.alive.remove(u); g.team.remove(u); continue; }
                Location l = p.getLocation();
                if (g.kind == Kind.SIEGE) { Location c = loc("siege.field-centre"); if (l.getWorld() != world || Math.hypot(l.getX() - c.getX(), l.getZ() - c.getZ()) > getConfig().getDouble("siege.field-radius", 300)) out(g, p, p.getName() + " left the Siege grounds."); continue; }
                Location c = loc(g.id + ".centre");
                if (l.getWorld() != world || Math.hypot(l.getX() - c.getX(), l.getZ() - c.getZ()) > 60) { out(g, p, p.getName() + " left the arena."); continue; }
                if (l.getY() < c.getBlockY() - 1.5) { out(g, p, ChatColor.YELLOW + p.getName() + ChatColor.WHITE + " fell. " + Math.max(0, g.alive.size() - 1) + " left."); continue; }
                if (g.kind == Kind.TNTRUN && now > g.graceUntil && p.isOnGround()) {
                    int by = (int) Math.floor(l.getY() - 0.2); int delay = getConfig().getInt("tntrun.drop-ticks", 8);
                    for (double ox : new double[] { -0.3, 0.3 }) for (double oz : new double[] { -0.3, 0.3 }) {
                        int bx = (int) Math.floor(l.getX() + ox), bz = (int) Math.floor(l.getZ() + oz); Block b = world.getBlockAt(bx, by, bz);
                        if (b.getType() != Material.SAND && b.getType() != Material.GRAVEL) continue;
                        long key = (((long) bx) << 38) ^ (((long) bz & 0x3FFFFFFL) << 12) ^ (by & 0xFFFL); if (!g.pending.add(key)) continue;
                        Bukkit.getScheduler().runTaskLater(this, () -> { if (g.state != State.RUNNING || !g.pending.contains(key)) return; b.setType(Material.AIR, false); Block d = b.getRelative(0, -1, 0); if (d.getType() == Material.TNT) d.setType(Material.AIR, false); }, delay);
                    }
                }
            }
            if (g.state == State.RUNNING && g.kind == Kind.SIEGE) siegeTick(g);
        }
    }
    private void second() {
        for (Game g : games.values()) {
            g.queue.removeIf(u -> Bukkit.getPlayer(u) == null);
            if (g.state == State.COUNTDOWN) {
                if (g.queue.size() < getConfig().getInt(g.id + ".min-players", 2) && !forced.contains(g.id)) { g.state = State.WAITING; tell(g, "Not enough players. Waiting for more."); continue; }
                if (g.count <= 0) { forced.remove(g.id); start(g); continue; }
                if (g.count == 10 || g.count <= 5) tell(g, g.title + " starts in " + g.count + "...");
                g.count--;
            } else if (g.state == State.RUNNING) {
                g.seconds++;
                if (g.kind == Kind.SPLEEF && g.seconds > getConfig().getInt("spleef.decay-after-seconds", 120) && world != null) {
                    Location c = loc("spleef.centre"); double r = getConfig().getDouble("spleef.radius", 20.5);
                    for (int i = 0; i < 12; i++) { double a = rnd.nextDouble() * Math.PI * 2, d = Math.sqrt(rnd.nextDouble()) * r; Block b = world.getBlockAt((int) Math.floor(c.getX() + d * Math.cos(a)), c.getBlockY(), (int) Math.floor(c.getZ() + d * Math.sin(a))); if (b.getType() == Material.SNOW_BLOCK) b.setType(Material.AIR, false); }
                }
                if (g.kind == Kind.SIEGE && g.seconds >= getConfig().getInt("siege.minutes", 15) * 60) {
                    int r = g.score.getOrDefault("red", 0), b = g.score.getOrDefault("blue", 0);
                    if (r == b) stop(g, "The Siege ended in a draw, " + r + " to " + b + ".", false); else { String t = r > b ? "red" : "blue"; win(g, teamOf(g, t), teamName(t) + ChatColor.WHITE + " won the Siege at Valcrest, " + r + " to " + b + "!"); }
                }
            }
        }
    }
    private final Set<String> forced = new HashSet<>();

    // ---------- events ----------
    @EventHandler(priority = EventPriority.HIGH) public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock(); if (b == null) return; Player p = e.getPlayer();
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && b.getState() instanceof Sign s) {
            String l = ChatColor.stripColor(s.getSide(Side.FRONT).getLine(0)).toLowerCase(Locale.ROOT).replace(" ", "");
            Game g = l.contains("[spleef]") ? games.get("spleef") : l.contains("[tntrun]") ? games.get("tntrun") : l.contains("[siege]") ? games.get("siege") : null;
            if (g != null) { e.setCancelled(true); join(p, g); }
            return;
        }
        if (e.getAction() == Action.LEFT_CLICK_BLOCK && b.getType() == Material.SNOW_BLOCK) {
            Game g = playing(p); if (g == null || g.kind != Kind.SPLEEF || g.state != State.RUNNING || System.currentTimeMillis() < g.graceUntil) return;
            Location c = loc("spleef.centre"); if (b.getY() != c.getBlockY() || Math.hypot(b.getX() + .5 - c.getX(), b.getZ() + .5 - c.getZ()) > getConfig().getDouble("spleef.radius", 20.5) + 1) return;
            b.setType(Material.AIR, false); e.setCancelled(true);
        }
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return; Game g = playing(p);
        Player a = null;
        if (e instanceof EntityDamageByEntityEvent ee) a = ee.getDamager() instanceof Player pl ? pl : ee.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player sh ? sh : null;
        if (g == null) {
            // the Siege grounds allow fighting for the match only: nobody else may be hit inside Valcrest, and players in a match cannot hit bystanders
            if (a != null && a != p && world != null && p.getWorld() == world) { Location c = loc("siege.no-pvp-centre"); if (playing(a) != null || Math.hypot(p.getLocation().getX() - c.getX(), p.getLocation().getZ() - c.getZ()) <= getConfig().getDouble("siege.no-pvp-radius", 520)) e.setCancelled(true); }
            return;
        }
        if (g.kind != Kind.SIEGE) { e.setCancelled(true); return; }
        if (a != null && a != p) { if (playing(a) != g || Objects.equals(g.team.get(a.getUniqueId()), g.team.get(p.getUniqueId()))) { e.setCancelled(true); return; } e.setCancelled(false); }
        if (!e.isCancelled() && e.getFinalDamage() >= p.getHealth()) { e.setCancelled(true); siegeRespawn(g, p, a == p ? null : a); }
    }
    @EventHandler(priority = EventPriority.HIGHEST) public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer(); Game g = playing(p); if (g == null) return;
        if (g.kind != Kind.SIEGE || g.state != State.RUNNING) { e.setCancelled(true); return; }
        Material want = "red".equals(g.team.get(p.getUniqueId())) ? Material.RED_WOOL : Material.BLUE_WOOL; Block b = e.getBlockPlaced();
        if (b.getType() != want) { e.setCancelled(true); return; }
        Location l = b.getLocation().add(.5, 0, .5);
        for (String k : new String[] { "red-flag", "blue-flag", "red-spawn", "blue-spawn" }) if (l.distanceSquared(loc("siege." + k)) < 36) { e.setCancelled(true); p.sendMessage(P + "Too close to a flag or a keep's muster point to build."); return; }
        if (b.getY() > loc("siege.field-centre").getBlockY() + getConfig().getInt("siege.build-height", 12)) { e.setCancelled(true); p.sendMessage(P + "That is too high to build."); return; }
        e.setCancelled(false); e.setBuild(true); g.placed.add(b);
    }
    private boolean onSpleefFloor(Block b) { if (world == null || b.getWorld() != world) return false; Location c = loc("spleef.centre"); return b.getY() == c.getBlockY() && Math.hypot(b.getX() + .5 - c.getX(), b.getZ() + .5 - c.getZ()) <= getConfig().getDouble("spleef.radius", 20.5) + 1; }
    @EventHandler(priority = EventPriority.HIGHEST) public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer(); Game g = playing(p); Block b = e.getBlock();
        if (g == null) { if (onSpleefFloor(b) && !p.isOp()) e.setCancelled(true); return; }          // the snow floor is only for players in a round
        if (g.kind == Kind.SIEGE && g.placed.remove(b)) { e.setCancelled(false); e.setDropItems(false); e.setExpToDrop(0); }
        else if (g.kind == Kind.SPLEEF && g.state == State.RUNNING && System.currentTimeMillis() >= g.graceUntil && b.getType() == Material.SNOW_BLOCK && onSpleefFloor(b)) { e.setCancelled(false); e.setDropItems(false); e.setExpToDrop(0); }
        else e.setCancelled(true);
    }
    @EventHandler public void onFood(FoodLevelChangeEvent e) { if (e.getEntity() instanceof Player p) { Game g = playing(p); if (g != null && g.kind != Kind.SIEGE) e.setCancelled(true); } }
    @EventHandler public void onDrop(PlayerDropItemEvent e) { if (playing(e.getPlayer()) != null) e.setCancelled(true); }
    @EventHandler public void onOpen(InventoryOpenEvent e) { if (e.getPlayer() instanceof Player p && playing(p) != null && e.getInventory().getType() != InventoryType.CRAFTING && e.getInventory().getType() != InventoryType.PLAYER) e.setCancelled(true); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { Player p = e.getPlayer(); Game g = gameOf(p.getUniqueId()); if (g == null) return; if (g.alive.contains(p.getUniqueId())) out(g, p, p.getName() + " left " + g.title + "."); else g.queue.remove(p.getUniqueId()); }
    @EventHandler public void onJoin(PlayerJoinEvent e) { Player p = e.getPlayer(); if (saveFile(p.getUniqueId()).exists() && playing(p) == null) { unstash(p); p.sendMessage(P + "Your items from before the game were given back."); } }
    @EventHandler public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity(); Game g = playing(p); if (g == null) return;
        e.setKeepInventory(true); e.getDrops().clear(); e.setKeepLevel(true); e.setDroppedExp(0);
        UUID u = p.getUniqueId(); g.alive.remove(u); dropFlag(g, u, true); g.team.remove(u); restoreOnRespawn.add(u); checkWin(g);
    }
    @EventHandler public void onRespawn(PlayerRespawnEvent e) { Player p = e.getPlayer(); if (restoreOnRespawn.remove(p.getUniqueId())) Bukkit.getScheduler().runTask(this, () -> unstash(p)); }

    // ---------- commands ----------
    @Override public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String n = cmd.getName().toLowerCase(Locale.ROOT);
        if (n.equals("spleef") || n.equals("tntrun") || n.equals("siege")) { if (s instanceof Player p) join(p, games.get(n)); return true; }
        if (n.equals("leavegame")) { if (s instanceof Player p) leave(p); return true; }
        if (a.length == 0) { for (Game g : games.values()) s.sendMessage(P + g.title + ": " + (g.state == State.RUNNING ? g.alive.size() + " playing" : g.state == State.COUNTDOWN ? "starting in " + g.count + "s (" + g.queue.size() + " waiting)" : g.queue.size() + " waiting") + ChatColor.GRAY + "  /" + g.id); return true; }
        String sub = a[0].toLowerCase(Locale.ROOT); Game g = a.length > 1 ? games.get(a[1].toLowerCase(Locale.ROOT)) : null;
        if (sub.equals("leave")) { if (s instanceof Player p) leave(p); return true; }
        if (sub.equals("join")) { if (g == null) s.sendMessage(P + "Games: spleef, tntrun, siege."); else if (s instanceof Player p) join(p, g); return true; }
        if (sub.equals("top")) {
            if (g == null) { s.sendMessage(P + "Games: spleef, tntrun, siege."); return true; }
            List<Map.Entry<String, Integer>> l = new ArrayList<>();
            if (rec.isConfigurationSection("wins." + g.id)) for (String k : rec.getConfigurationSection("wins." + g.id).getKeys(false)) l.add(Map.entry(rec.getString("names." + k, k.substring(0, 8)), rec.getInt("wins." + g.id + "." + k)));
            l.sort((x, y) -> y.getValue() - x.getValue()); s.sendMessage(P + "Most " + g.title + " wins:");
            for (int i = 0; i < Math.min(10, l.size()); i++) s.sendMessage(ChatColor.YELLOW + " " + (i + 1) + ". " + ChatColor.WHITE + l.get(i).getKey() + ChatColor.GRAY + "  " + l.get(i).getValue());
            if (l.isEmpty()) s.sendMessage(ChatColor.GRAY + " No wins yet.");
            return true;
        }
        if (!s.hasPermission("valcrestgames.admin")) { s.sendMessage(P + "Use /games join <spleef|tntrun|siege>, /games leave or /games top <game>."); return true; }
        switch (sub) {
            case "start" -> { if (g == null || g.state == State.RUNNING || g.queue.isEmpty()) s.sendMessage(P + "Pick a game that has someone waiting and is not running."); else { forced.add(g.id); g.state = State.COUNTDOWN; g.count = 5; s.sendMessage(P + "Starting " + g.title + " in 5 seconds with " + g.queue.size() + " player(s)."); } }
            case "stop" -> { if (g == null) s.sendMessage(P + "Which game?"); else { stop(g, g.title + " was stopped.", false); } }
            case "reset" -> { if (g == null || g.state == State.RUNNING) s.sendMessage(P + "Pick a game that is not running."); else { resetArena(g); s.sendMessage(P + g.title + " arena rebuilt."); } }
            case "reload" -> { reloadConfig(); loadGates(); world = Bukkit.getWorld(getConfig().getString("world", "world")); s.sendMessage(P + "Config reloaded."); }
            default -> s.sendMessage(P + "/games [join|leave|top|start|stop|reset] <game>, /games reload");
        }
        return true;
    }
}
