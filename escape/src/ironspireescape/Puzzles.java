package ironspireescape;

import java.util.*;

/** Pure puzzle generators and solvers (no Bukkit), so every one can be tested offline. */
public final class Puzzles {

    // ---- 1. keys: liars' chests ----
    /** kind 0: key is in chest a or b. 1: not in a. 2: chest a's carving is true. 3: chest a's carving is false. */
    public record Claim(int kind, int a, int b) {}
    public record Keys(Claim[] claims, int truths, int answer) {}

    static boolean truth(Claim[] c, int i, int key, int[] memo) {
        if (memo[i] != 0) return memo[i] == 1;
        Claim k = c[i];
        boolean v = switch (k.kind) {
            case 0 -> key == k.a || key == k.b;
            case 1 -> key != k.a;
            case 2 -> truth(c, k.a, key, memo);
            default -> !truth(c, k.a, key, memo);
        };
        memo[i] = v ? 1 : 2;
        return v;
    }

    public static List<Integer> solveKeys(Claim[] c, int truths) {
        List<Integer> out = new ArrayList<>();
        for (int key = 0; key < c.length; key++) {
            int[] memo = new int[c.length];
            int n = 0;
            for (int i = 0; i < c.length; i++) if (truth(c, i, key, memo)) n++;
            if (n == truths) out.add(key);
        }
        return out;
    }

    /** The warm-up floor: four chests, plain "is in / is not in" carvings, exactly one of them true. */
    public static Keys keys(Random r) {
        int n = 4;
        while (true) {
            Claim[] c = new Claim[n];
            for (int i = 0; i < n; i++) {
                int a = r.nextInt(n);
                c[i] = r.nextBoolean() ? new Claim(0, a, a) : new Claim(1, a, -1);
            }
            if (Arrays.stream(c).distinct().count() < n) continue;
            List<Integer> s = solveKeys(c, 1);
            if (s.size() == 1) return new Keys(c, 1, s.get(0));
        }
    }

    /** The hard version (six chests, carvings about each other): the second lock of the Chamber of Stars. */
    public static Keys liars(Random r) {
        int n = 6;
        while (true) {
            Claim[] c = new Claim[n];
            int talk = 0;
            for (int i = 0; i < n; i++) {
                // carvings only refer to LATER chests, so there is never a paradox
                int kind = i >= n - 2 ? r.nextInt(2) : r.nextInt(4);
                if (kind >= 2) { c[i] = new Claim(kind, i + 1 + r.nextInt(n - i - 1), -1); talk++; }
                else {
                    int a = r.nextInt(n), b = (a + 1 + r.nextInt(n - 1)) % n;
                    c[i] = new Claim(kind, a, b);
                }
            }
            if (talk < 2) continue;
            int truths = 2 + r.nextInt(3);
            List<Integer> s = solveKeys(c, truths);
            if (s.size() == 1) return new Keys(c, truths, s.get(0));
        }
    }

    // ---- 2. cogs: linked dials ----
    public record Cogs(int[][] levers, int start, int optimal, int limit) {}
    public static final int GEARS = 6, LEVERS = 5;

    public static int turn(int state, int[] lever) {
        for (int g = 0; g < GEARS; g++) {
            int v = (state >> (2 * g)) & 3;
            state = (state & ~(3 << (2 * g))) | (((v + lever[g]) & 3) << (2 * g));
        }
        return state;
    }

    static int[] distances(int[][] levers) {
        int[] d = new int[1 << (2 * GEARS)];
        Arrays.fill(d, -1);
        d[0] = 0;
        ArrayDeque<Integer> q = new ArrayDeque<>(List.of(0));
        while (!q.isEmpty()) {
            int s = q.poll();
            for (int[] l : levers) {
                // walk backwards from the goal: undo a pull
                int[] inv = new int[GEARS];
                for (int g = 0; g < GEARS; g++) inv[g] = (4 - l[g]) & 3;
                int t = turn(s, inv);
                if (d[t] < 0) { d[t] = d[s] + 1; q.add(t); }
            }
        }
        return d;
    }

    public static Cogs cogs(Random r) {
        while (true) {
            int[][] l = new int[LEVERS][GEARS];
            for (int i = 0; i < LEVERS; i++) {
                List<Integer> g = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5));
                Collections.shuffle(g, r);
                int n = 2 + r.nextInt(2);
                for (int k = 0; k < n; k++) l[i][g.get(k)] = k == 0 ? 1 : 1 + r.nextInt(3);
            }
            int[] d = distances(l);
            List<Integer> far = new ArrayList<>();
            for (int s = 0; s < d.length; s++) if (d[s] >= 8 && d[s] <= 11) far.add(s);
            if (far.isEmpty()) continue;
            int start = far.get(r.nextInt(far.size()));
            return new Cogs(l, start, d[start], d[start] + 4);
        }
    }

    // ---- 3. drowned vault: three sluice tanks ----
    public record Jugs(int[] cap, int[] start, int[] goal, int optimal, int limit) {}
    public static final int[][] POURS = {{0, 1}, {0, 2}, {1, 0}, {1, 2}, {2, 0}, {2, 1}};

    public static int[] pour(int[] cap, int[] w, int from, int to) {
        int[] o = w.clone();
        int m = Math.min(o[from], cap[to] - o[to]);
        o[from] -= m;
        o[to] += m;
        return o;
    }

    public static Map<Integer, Integer> jugDistances(int[] cap, int[] start) {
        Map<Integer, Integer> d = new HashMap<>();
        d.put(code(start), 0);
        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(start);
        while (!q.isEmpty()) {
            int[] s = q.poll();
            for (int[] p : POURS) {
                int[] t = pour(cap, s, p[0], p[1]);
                if (!d.containsKey(code(t))) { d.put(code(t), d.get(code(s)) + 1); q.add(t); }
            }
        }
        return d;
    }

    static int code(int[] w) { return w[0] * 10000 + w[1] * 100 + w[2]; }

    public static Jugs jugs(Random r) {
        int[][] sets = {{12, 7, 5}, {12, 11, 5}, {11, 9, 4}, {12, 9, 7}, {11, 7, 6}, {12, 11, 7}};
        while (true) {
            int[] cap = sets[r.nextInt(sets.length)];
            int[] start = {cap[0], 0, 0};
            List<Map.Entry<Integer, Integer>> far = new ArrayList<>();
            for (var e : new TreeMap<>(jugDistances(cap, start)).entrySet()) if (e.getValue() >= 7) far.add(e);
            if (far.isEmpty()) continue;
            var e = far.get(r.nextInt(far.size()));
            int c = e.getKey();
            return new Jugs(cap, start, new int[] {c / 10000, c / 100 % 100, c % 100}, e.getValue(), e.getValue() + 4);
        }
    }

    // ---- 4. mirrors: beam on a 4x4 lattice ----
    public static final int SIDE = 4;
    /** directions 0 east(+x) 1 south(+z) 2 west 3 north */
    static final int[] DX = {1, 0, -1, 0}, DZ = {0, 1, 0, -1};

    /** mirrors are bit i = node index (z*4+x): 0 is "/", 1 is "\". */
    public record Trace(List<Integer> nodes, int exitX, int exitZ, int crystals) {}

    public static Trace trace(int config, int crystalMask, int row) {
        int x = 0, z = row, d = 0, seen = 0;
        List<Integer> path = new ArrayList<>();
        while (x >= 0 && x < SIDE && z >= 0 && z < SIDE && path.size() < 64) {
            int n = z * SIDE + x;
            path.add(n);
            if ((crystalMask >> n & 1) != 0) seen |= 1 << n;
            else if ((config >> n & 1) == 0) d = 3 - d;          // "/" : east<->north, south<->west
            else d = d ^ 1;                                        // "\" : east<->south, west<->north
            x += DX[d];
            z += DZ[d];
        }
        return new Trace(path, x, z, Integer.bitCount(seen));
    }

    public record Mirrors(int row, int crystalMask, int exitX, int exitZ, int[] flips, int start, int solution) {}

    public static Set<Integer> reachable(int start, int[] flips, int crystalMask) {
        Set<Integer> s = new HashSet<>();
        s.add(start);
        for (int n = 0; n < 16; n++) {
            if ((crystalMask >> n & 1) != 0) continue;
            List<Integer> add = new ArrayList<>();
            for (int c : s) add.add(c ^ flips[n]);
            s.addAll(add);
        }
        return s;
    }

    public static boolean lit(Mirrors m, int config) {
        Trace t = trace(config, m.crystalMask, m.row);
        return t.crystals == 3 && t.exitX == m.exitX && t.exitZ == m.exitZ;
    }

    public static Mirrors mirrors(Random r) {
        while (true) {
            int crystals = 0;
            while (Integer.bitCount(crystals) < 3) crystals |= 1 << r.nextInt(16);
            List<Integer> nodes = new ArrayList<>();
            for (int n = 0; n < 16; n++) if ((crystals >> n & 1) == 0) nodes.add(n);
            int[] flips = new int[16];
            for (int n : nodes) flips[n] = 1 << n;
            List<Integer> mix = new ArrayList<>(nodes);
            Collections.shuffle(mix, r);
            for (int i = 0; i < 5; i++) flips[mix.get(i)] |= 1 << mix.get(i + 5);   // five mirrors drag a partner
            int sol = r.nextInt(1 << 16) & ~crystals;
            int row = r.nextInt(SIDE);
            Trace t = trace(sol, crystals, row);
            int turns = 0;
            for (int n : new HashSet<>(t.nodes)) if ((crystals >> n & 1) == 0) turns++;
            if (t.crystals != 3 || turns < 7 || t.nodes.size() >= 64) continue;
            int start = sol;
            for (int n : nodes) if (r.nextBoolean()) start ^= flips[n];
            Mirrors m = new Mirrors(row, crystals, t.exitX, t.exitZ, flips, start, sol);
            boolean unique = true;
            for (int c : reachable(start, flips, crystals)) {
                if (lit(m, c) && !trace(c, crystals, row).nodes.equals(t.nodes)) { unique = false; break; }
            }
            if (unique && !lit(m, start)) return m;
        }
    }

    // ---- 5. forge: the smith's torn journal ----
    public static final int STEPS = 7;
    /** type 0: a before b. 1: a immediately before b. 2: a and b never side by side. 3: exactly one step between a and b. 4: a is neither first nor last. */
    public record Page(int type, int a, int b) {}
    public record Forge(List<Page> pages, int[] order) {}

    public static boolean holds(Page p, int[] pos) {
        return switch (p.type) {
            case 0 -> pos[p.a] < pos[p.b];
            case 1 -> pos[p.a] + 1 == pos[p.b];
            case 2 -> Math.abs(pos[p.a] - pos[p.b]) > 1;
            case 3 -> Math.abs(pos[p.a] - pos[p.b]) == 2;
            default -> pos[p.a] != 0 && pos[p.a] != STEPS - 1;
        };
    }

    static final List<int[]> PERMS = perms();

    static List<int[]> perms() {
        List<int[]> out = new ArrayList<>();
        permute(new int[STEPS], 0, 0, out);
        return out;
    }

    private static void permute(int[] pos, int i, int used, List<int[]> out) {
        if (i == STEPS) { out.add(pos.clone()); return; }
        for (int p = 0; p < STEPS; p++) if ((used >> p & 1) == 0) { pos[i] = p; permute(pos, i + 1, used | 1 << p, out); }
    }

    public static int solutions(List<Page> pages) {
        int n = 0;
        outer:
        for (int[] pos : PERMS) {
            for (Page p : pages) if (!holds(p, pos)) continue outer;
            n++;
        }
        return n;
    }

    public static Forge forge(Random r) {
        while (true) {
            int[] pos = PERMS.get(r.nextInt(PERMS.size()));
            List<Page> pages = new ArrayList<>();
            int immediate = 0;
            for (int tries = 0; tries < 400 && solutions(pages) != 1; tries++) {
                int a = r.nextInt(STEPS), b = (a + 1 + r.nextInt(STEPS - 1)) % STEPS;
                Page p = new Page(r.nextInt(5), a, b);
                if (!holds(p, pos) || pages.contains(p) || (p.type == 1 && immediate >= 2)) continue;
                int before = solutions(pages);
                pages.add(p);
                if (solutions(pages) == before) pages.remove(pages.size() - 1);
                else if (p.type == 1) immediate++;
            }
            if (solutions(pages) != 1) continue;
            for (int i = pages.size() - 1; i >= 0; i--) {
                Page p = pages.remove(i);
                if (solutions(pages) != 1) pages.add(i, p);
            }
            if (pages.size() < 6 || pages.size() > 10) continue;
            int[] order = new int[STEPS];
            for (int a = 0; a < STEPS; a++) order[pos[a]] = a;
            return new Forge(pages, order);
        }
    }

    // ---- 6. stars: a turned (and maybe mirrored) sky on a 5x5 floor without its centre ----
    public static final int PATH = 10;
    /** cells are 0..24 (row*5+col); 12 is the pillar. marks = red, blue, white landmark cells. */
    public record Sky(int[] path, int[] marks) {}

    public static int transform(int cell, int t) {
        int x = cell % 5 - 2, z = cell / 5 - 2;
        if ((t & 4) != 0) x = -x;
        for (int i = 0; i < (t & 3); i++) { int k = x; x = -z; z = k; }
        return (z + 2) * 5 + (x + 2);
    }

    public static Sky sky(Random r) {
        List<Integer> cells = new ArrayList<>();
        for (int i = 0; i < 25; i++) if (i != 12) cells.add(i);
        while (true) {
            Collections.shuffle(cells, r);
            int[] marks = {cells.get(0), cells.get(1), cells.get(2)};
            Set<String> seen = new HashSet<>();
            for (int t = 0; t < 8; t++) seen.add(transform(marks[0], t) + "," + transform(marks[1], t) + "," + transform(marks[2], t));
            if (seen.size() != 8) continue;
            int[] path = new int[PATH];
            for (int i = 0; i < PATH; i++) path[i] = cells.get(3 + i);
            return new Sky(path, marks);
        }
    }
}
