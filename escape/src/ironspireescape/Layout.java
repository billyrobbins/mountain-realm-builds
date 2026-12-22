package ironspireescape;

import java.util.*;

/** Where the puzzle pieces go. Chamber-relative (x, z); the caller says which cells are free. */
public final class Layout {
    public static final int CX = 0, CZ = 6050;
    /** floor block y of the hall (0) and chambers 1..7, and their half widths */
    public static final int[] FLOOR = {80, 100, 116, 132, 148, 164, 180, 196};
    public static final int[] HALF = {11, 11, 11, 10, 10, 9, 9, 8};
    public static final int PINNACLE = 212;

    public interface Free { boolean test(int x, int z); }

    public static boolean inside(int level, int x, int z) {
        int h = HALF[level];
        return Math.abs(x) <= h && Math.abs(z) <= h && !(Math.abs(x) >= 7 && Math.abs(z) >= 7);
    }

    /** Nearest free cell to (ax, az) that keeps one block of walking room around other pieces and the doors. */
    public static int[] near(int level, int ax, int az, List<int[]> used, Free free) {
        int[] best = null;
        double bd = 1e9;
        int h = HALF[level];
        for (int x = -h + 1; x <= h - 1; x++) {
            for (int z = -h + 1; z <= h - 1; z++) {
                if (!inside(level, x, z) || !free.test(x, z)) continue;
                if (cheb(x, z, -6, 8) <= 1 || cheb(x, z, 6, -8) <= 1) continue;
                if (level == 1 && cheb(x, z, PAD[0], PAD[1]) <= 2) continue;
                boolean clash = false;
                for (int[] u : used) if (cheb(x, z, u[0], u[1]) <= 1) { clash = true; break; }
                double d = Math.hypot(x - ax, z - az);
                if (!clash && d < bd) { bd = d; best = new int[] {x, z}; }
            }
        }
        if (best != null) used.add(best);
        return best;
    }

    static int cheb(int x, int z, int a, int b) { return Math.max(Math.abs(x - a), Math.abs(z - b)); }

    public static final int[][] KEY_CHESTS = {{-6, -4}, {0, -7}, {6, -4}, {6, 4}, {0, 7}, {-6, 4}};
    public static final int[][] COG_DIALS = {{-5, -5}, {0, -6}, {5, -5}, {-5, 4}, {0, 6}, {5, 4}};
    public static final int[][] COG_LEVERS = {{-9, -3}, {-9, 3}, {9, -3}, {9, 3}, {0, 9}};
    public static final int[] COG_RESET = {0, -9};
    public static final int[][] TANKS = {{-4, -8}, {2, -8}, {5, -8}};
    public static final int[][] POUR_STONES = {{-6, 5}, {-4, 8}, {-1, 8}, {2, 8}, {4, 7}, {7, 4}};
    public static final int[] JUG_RESET = {8, 0};
    public static final int[] LATTICE = {-5, -2, 2, 5};
    public static final int[][] STATIONS = {{-6, -2}, {-4, -6}, {2, -7}, {6, -3}, {6, 3}, {0, 7}, {-5, 4}};
    public static final int[] STAR_AT = {-6, -3, 0, 3, 6};
    public static final int[][] LANTERNS = {{-6, 3}, {-7, -1}, {-4, -5}, {0, -6}, {4, -5}, {7, -1}, {6, 3}};
    public static final int[] STONE = {0, 6};
    /** centre of the 3x3 start pad in chamber 1 */
    public static final int[] PAD = {-4, 7};
}
