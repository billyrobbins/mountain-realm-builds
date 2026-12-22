import ironspireescape.*;
import java.util.*;
import java.nio.file.*;

public class Test {
    static Map<String, String> grid = new HashMap<>();
    static String at(int x, int y, int z) { return grid.getOrDefault(x + " " + y + " " + z, "?"); }
    static void check(boolean b, String s) { if (!b) throw new AssertionError(s); }

    static Layout.Free free(int level) {
        int y = Layout.FLOOR[level];
        return (x, z) -> at(x, y + 1, z + Layout.CZ).equals(".") && at(x, y + 2, z + Layout.CZ).equals(".")
                && !at(x, y, z + Layout.CZ).equals(".") && !at(x, y, z + Layout.CZ).equals("~");
    }

    static void place(String what, int level, List<int[]> used, int[]... anchors) {
        for (int[] a : anchors) {
            int[] c = Layout.near(level, a[0], a[1], used, free(level));
            check(c != null, what + " no room");
            double d = Math.hypot(c[0] - a[0], c[1] - a[1]);
            if (d > 2.5) System.out.println("  " + what + " " + Arrays.toString(a) + " moved to " + Arrays.toString(c));
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) for (String l : Files.readAllLines(Path.of(args[0]))) {
            int i = l.lastIndexOf(' ');
            grid.put(l.substring(0, i), l.substring(i + 1));
        }
        int N = 300;
        for (int s = 0; s < N; s++) {
            Random r = new Random(s);
            var k = Puzzles.keys(r);
            check(Puzzles.solveKeys(k.claims(), k.truths()).equals(List.of(k.answer())), "keys");
            var l = Puzzles.liars(r);
            check(l.claims().length == 6 && Puzzles.solveKeys(l.claims(), l.truths()).equals(List.of(l.answer())), "liars");
            var c = Puzzles.cogs(r);
            check(c.optimal() >= 8 && c.limit() > c.optimal(), "cogs");
            var j = Puzzles.jugs(r);
            check(Puzzles.jugDistances(j.cap(), j.start()).get(j.goal()[0] * 10000 + j.goal()[1] * 100 + j.goal()[2]) == j.optimal(), "jugs");
            var m = Puzzles.mirrors(r);
            check(Puzzles.reachable(m.start(), m.flips(), m.crystalMask()).contains(m.solution()) && Puzzles.lit(m, m.solution()) && !Puzzles.lit(m, m.start()), "mirrors");
            var f = Puzzles.forge(r);
            check(Puzzles.solutions(f.pages()) == 1, "forge");
            var sky = Puzzles.sky(r);
            check(Arrays.stream(sky.path()).distinct().count() == Puzzles.PATH, "sky");
        }
        System.out.println("puzzles OK x " + N);
        if (grid.isEmpty()) return;
        place("keys", 1, new ArrayList<>(), Layout.KEY_CHESTS);
        List<int[]> u = new ArrayList<>();
        place("levers", 2, u, Layout.COG_LEVERS);
        place("cog reset", 2, u, Layout.COG_RESET);
        for (int[] d : Layout.COG_DIALS) for (int[] o : new int[][] {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}})
            check(!at(d[0] + o[0], Layout.FLOOR[2], d[1] + o[1] + Layout.CZ).equals("."), "dial floor");
        u = new ArrayList<>();
        place("tanks", 3, u, Layout.TANKS);
        for (int[] t : u) for (int h = 1; h <= 13; h++) if (!at(t[0], Layout.FLOOR[3] + h, t[1] + Layout.CZ).equals(".")) System.out.println("  tank " + Arrays.toString(t) + " blocked at +" + h);
        place("pours", 3, u, Layout.POUR_STONES);
        place("jug reset", 3, u, Layout.JUG_RESET);
        for (int x : Layout.LATTICE) for (int z : Layout.LATTICE) check(free(4).test(x, z), "mirror node " + x + "," + z);
        place("stations", 5, new ArrayList<>(), Layout.STATIONS);
        for (int i = 0; i < 25; i++) if (i != 12) {
            int x = Layout.STAR_AT[i % 5], z = Layout.STAR_AT[i / 5];
            if (!free(6).test(x, z)) System.out.println("  star tile blocked " + x + "," + z);
        }
        u = new ArrayList<>();
        place("lanterns", 7, u, Layout.LANTERNS);
        place("stone", 7, u, Layout.STONE);
        System.out.println("layout done");
    }
}
