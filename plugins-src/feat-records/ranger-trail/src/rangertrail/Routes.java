package rangertrail;

import java.util.*;

/** Pure route logic (no server classes) so it can be tested alone. */
public final class Routes {
    public record Pt(double x, double y, double z) {
        public double flat(Pt o) { return Math.hypot(x - o.x, z - o.z); }
    }
    public record Sign(String id, int ring, String kind, Pt at) {}

    /** Picks one of the (up to) three nearest signs of a ring, never one much further than the nearest. */
    static Sign pick(Collection<Sign> all, int ring, Pt from, Random r) {
        List<Sign> c = new ArrayList<>();
        for (Sign s : all) if (s.ring() == ring) c.add(s);
        c.sort(Comparator.comparingDouble(s -> s.at().flat(from)));
        if (c.isEmpty()) return null;
        double limit = c.get(0).at().flat(from) + 35;
        int n = 1;
        while (n < Math.min(3, c.size()) && c.get(n).at().flat(from) <= limit) n++;
        return c.get(r.nextInt(n));
    }

    /** Low road: one sign from each ring, closing on the gate. */
    static void inward(List<String> out, Collection<Sign> all, Pt from, int firstRing, Random r) {
        Pt p = from;
        for (int ring = firstRing; ring >= 1; ring--) {
            Sign s = pick(all, ring, p, r);
            if (s != null) { out.add(s.id()); p = s.at(); }
        }
    }

    public static List<String> fromRoad(Collection<Sign> all, Pt trailhead, Random r) {
        List<String> out = new ArrayList<>();
        inward(out, all, trailhead, 4, r);
        return out;
    }

    public static List<String> fromSign(Collection<Sign> all, Sign first, Random r) {
        List<String> out = new ArrayList<>();
        out.add(first.id());
        inward(out, all, first.at(), first.ring() - 1, r);
        return out;
    }

    /** High road from the ford: two signs on the cliff top, a goat stair down, then the inner rings. */
    public static List<String> fromFord(Collection<Sign> all, boolean south, Pt stairFoot, Random r) {
        List<String> out = new ArrayList<>(south ? List.of("H1", "H2") : List.of("H3", "H4"));
        inward(out, all, stairFoot, 3, r);
        return out;
    }

    public static String direction(Pt a, Pt b) {
        String[] d = {"north", "north-east", "east", "south-east", "south", "south-west", "west", "north-west"};
        double deg = Math.toDegrees(Math.atan2(b.x() - a.x(), -(b.z() - a.z())));
        return d[(int) Math.floor(((deg + 360 + 22.5) % 360) / 45)];
    }

    public static String distance(Pt a, Pt b) {
        double d = a.flat(b);
        return d < 25 ? "only a few paces" : d < 50 ? "a long stone's throw" : d < 90 ? "a good walk" : "far off";
    }

    public static String reading(String kind, String dir) {
        return switch (kind) {
            case "cairn of three stones" -> "The smallest stone of the cairn points " + dir + ".";
            case "rune scratched on a rock" -> "The rune is an arrow scratched toward the " + dir + ".";
            case "broken branch" -> "The branch was snapped toward the " + dir + ".";
            case "snagged green cloak" -> "A green thread trails off to the " + dir + ".";
            case "arrow stuck in a trunk" -> "A second notch is cut under the arrow: " + dir + ".";
            case "bootprints in the earth" -> "The soft bootprints lead " + dir + ".";
            case "white feather under a stone" -> "The quill of the feather lies toward the " + dir + ".";
            case "knotted grass on a stump" -> "The long end of the knot leans " + dir + ".";
            default -> "The sign points " + dir + ".";
        };
    }
}
