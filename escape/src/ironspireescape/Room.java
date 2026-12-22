package ironspireescape;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/** One chamber's puzzle while a company is inside it. Every block it changes is put back. */
abstract class Room {
    final IronspireEscape plugin;
    final Team team;
    final int level;
    final World w;
    final Random r = new Random();
    final List<int[]> used = new ArrayList<>();
    final Map<Block, BlockData> saved = new LinkedHashMap<>();
    final Map<Block, Runnable> buttons = new HashMap<>();
    final List<Entity> entities = new ArrayList<>();
    boolean solved, gone;
    long lastSeen = System.currentTimeMillis();

    Room(IronspireEscape plugin, Team team, int level, World w) {
        this.plugin = plugin; this.team = team; this.level = level; this.w = w;
    }

    abstract void build();
    abstract String hint(int n);
    void tick(int ticks) {}
    void step(Player p, int x, int z) {}
    /** start over (also the "new attempt" after a mistake) */
    abstract void reset();

    int floor() { return Layout.FLOOR[level]; }

    Block block(int x, int dy, int z) { return w.getBlockAt(Layout.CX + x, floor() + dy, Layout.CZ + z); }

    void set(Block b, Material m) {
        if (saved.putIfAbsent(b, b.getBlockData()) == null) plugin.remember(b, saved.get(b));
        b.setType(m, false);
    }

    int[] spot(int[] anchor) {
        int[] c = Layout.near(level, anchor[0], anchor[1], used, (x, z) ->
                block(x, 1, z).getType().isAir() && block(x, 2, z).getType().isAir() && block(x, 0, z).getType().isSolid());
        if (c == null) {
            plugin.getLogger().warning("No free cell near " + Arrays.toString(anchor) + " in chamber " + level);
            c = anchor.clone();
        }
        return c;
    }

    /** a clickable block standing on the floor, with words above it */
    Block fixture(int[] c, Material m, String text, Runnable click) {
        Block b = block(c[0], 1, c[1]);
        set(b, m);
        buttons.put(b, click);
        if (text != null) label(c[0], 2.35, c[1], text, 0.7f);
        return b;
    }

    TextDisplay label(double x, double dy, double z, String text, float scale) {
        // words were too small to read across a chamber; big glyphs keep their own size
        final float size = scale <= 1.2f ? scale * 1.5f : scale;
        Location at = new Location(w, Layout.CX + x + 0.5, floor() + dy, Layout.CZ + z + 0.5);
        TextDisplay t = w.spawn(at, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.addScoreboardTag(IronspireEscape.TAG);
            d.setBillboard(Display.Billboard.CENTER);
            d.setText(text);
            d.setLineWidth(220);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(size, size, size), new AxisAngle4f()));
        });
        entities.add(t);
        return t;
    }

    void say(String msg) { team.say(msg); }

    void sound(Sound s, float pitch) {
        for (Player p : team.online()) p.playSound(p.getLocation(), s, 1f, pitch);
    }

    void title(String big, String small) {
        for (Player p : team.online()) p.sendTitle(big, small, 5, 60, 15);
    }

    void penalty(int seconds) { team.penalty += seconds; }

    void solve() {
        if (solved) return;
        solved = true;
        plugin.solved(this);
    }

    void destroy() {
        gone = true;
        entities.forEach(Entity::remove);
        entities.clear();
        buttons.clear();
        List<Block> blocks = new ArrayList<>(saved.keySet());
        Collections.reverse(blocks);
        for (Block b : blocks) b.setBlockData(saved.get(b), false);
        plugin.forget(blocks);
        saved.clear();
    }
}
