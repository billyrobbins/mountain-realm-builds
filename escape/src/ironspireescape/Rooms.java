package ironspireescape;

import java.util.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;

/** The seven chambers. */
final class Rooms {
    static Room create(IronspireEscape pl, Team t, int level, World w) {
        return switch (level) {
            case 1 -> new KeysRoom(pl, t, level, w);
            case 2 -> new CogsRoom(pl, t, level, w);
            case 3 -> new VaultRoom(pl, t, level, w);
            case 4 -> new MirrorRoom(pl, t, level, w);
            case 5 -> new ForgeRoom(pl, t, level, w);
            case 6 -> new StarRoom(pl, t, level, w);
            default -> new StoneRoom(pl, t, level, w);
        };
    }

    // ------------------------------------------------------------------ 1
    static final class KeysRoom extends Room {
        static final String[] NUM = {"I", "II", "III", "IV", "V", "VI"};
        static final int ROUNDS = 2;
        Puzzles.Keys keys;
        int round, armed = -1;
        long armedAt;
        final List<TextDisplay> carvings = new ArrayList<>();
        final List<TextDisplay> boards = new ArrayList<>();

        KeysRoom(IronspireEscape p, Team t, int l, World w) { super(p, t, l, w); }

        void build() {
            for (int i = 0; i < 4; i++) {
                int[] c = spot(Layout.KEY_CHESTS[i]);
                final int n = i;
                fixture(c, Material.ENDER_CHEST, null, () -> open(n));
                carvings.add(label(c[0], 2.3, c[1], "", 0.27f));
            }
            boards.add(label(0, 6.0, 0, "", 1.2f));
            reset();
        }

        void reset() { round = 0; deal(); }
        /** stops a held mouse button or a double click from spilling into the next lock */
        long readyAt;

        void deal() {
            keys = Puzzles.keys(r);
            armed = -1;
            for (int i = 0; i < 4; i++) {
                Puzzles.Claim c = keys.claims()[i];
                String s = switch (c.kind()) {
                    case 0 -> "The key is in " + NUM[c.a()];
                    case 1 -> "The key is not in " + NUM[c.a()];
                    default -> "?";
                };
                carvings.get(i).setText("§6§l" + NUM[i] + "\n§f" + s);
            }
            for (TextDisplay board : boards) board.setText("§e§lLock " + (round + 1) + " of " + ROUNDS + "\n§fOnly §c§lONE§f of these four carvings is true.\n§fOne chest holds the key.\n§7A wrong chest changes this lock.");
        }

        void open(int n) {
            if (System.currentTimeMillis() < readyAt) return;
            if (armed != n || System.currentTimeMillis() - armedAt > 5000) {
                armed = n;
                armedAt = System.currentTimeMillis();
                say("§eChest " + NUM[n] + ": click it again to turn the lid.");
                return;
            }
            readyAt = System.currentTimeMillis() + 4000;
            boolean right = n == keys.answer();
            plugin.getLogger().info(team.names() + " keys lock " + (round + 1) + ": chest " + NUM[n] + (right ? " right" : " wrong, key was " + NUM[keys.answer()]));
            if (right) {
                sound(Sound.BLOCK_ENDER_CHEST_OPEN, 1.2f);
                if (++round >= ROUNDS) solve();
                else {
                    title("§aLock " + round + " is open", "§fNew carvings. Now solve lock " + (round + 1) + " of " + ROUNDS + ".");
                    deal();
                }
            } else {
                sound(Sound.ENTITY_VILLAGER_NO, 0.6f);
                title("§cWrong chest", "§fNew carvings for this lock. 60 seconds added.");
                say("§cEmpty. The carvings shift, and 60 seconds are added to your time.");
                penalty(60);
                deal();
            }
        }

        String hint(int n) {
            return n == 0 ? "Pretend the key is in chest I and count the true carvings. Only one may be true. Then try II, III and IV."
                    : "The key is not in chest " + NUM[(keys.answer() + 1) % 4] + ".";
        }
    }

    // ------------------------------------------------------------------ 2
    static final class CogsRoom extends Room {
        static final int[][] RING = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        Puzzles.Cogs cogs;
        int state, pulls;
        TextDisplay board;

        CogsRoom(IronspireEscape p, Team t, int l, World w) { super(p, t, l, w); }

        void build() {
            cogs = Puzzles.cogs(r);
            for (int i = 0; i < Puzzles.LEVERS; i++) {
                final int n = i;
                fixture(spot(Layout.COG_LEVERS[i]), Material.CHISELED_COPPER, "§6Lever " + (i + 1), () -> pull(n));
            }
            fixture(spot(Layout.COG_RESET), Material.REDSTONE_BLOCK, "§cRewind the works", this::reset);
            for (int g = 0; g < Puzzles.GEARS; g++) {
                int[] d = Layout.COG_DIALS[g];
                label(d[0], 1.4, d[1], "§7Cog " + (g + 1), 0.6f);
            }
            board = label(0, 4.2, 0, "", 0.9f);
            reset();
        }

        void reset() { state = cogs.start(); pulls = 0; draw(); }

        void draw() {
            for (int g = 0; g < Puzzles.GEARS; g++) {
                int[] d = Layout.COG_DIALS[g];
                int at = state >> (2 * g) & 3;
                set(block(d[0], 0, d[1]), at == 0 ? Material.EMERALD_BLOCK : Material.IRON_BLOCK);
                for (int k = 0; k < 4; k++)
                    set(block(d[0] + RING[k][0], 0, d[1] + RING[k][1]), k == at ? Material.GOLD_BLOCK : k == 0 ? Material.SEA_LANTERN : Material.POLISHED_BLACKSTONE);
            }
            board.setText("§e§lThe Great Cogs\n§fPoint every golden tooth to the north lamp.\n§fPulls left: §c§l" + (cogs.limit() - pulls));
        }

        void pull(int n) {
            state = Puzzles.turn(state, cogs.levers()[n]);
            pulls++;
            sound(Sound.BLOCK_PISTON_EXTEND, 0.7f + n * 0.1f);
            draw();
            if (state == 0) solve();
            else if (pulls >= cogs.limit()) {
                say("§cThe works jam and spin back. 30 seconds lost.");
                penalty(30);
                reset();
            }
        }

        String hint(int n) {
            if (n == 0) return "Rewind, pull one lever, and write down which cogs move and how far. Do that for all five. Order never matters, and four pulls of one lever do nothing.";
            int[] count = new int[Puzzles.LEVERS];
            // cheapest answer from the start position, as pulls per lever
            int best = 99;
            int[] bestCount = count;
            for (int code = 0; code < 1024; code++) {
                int s = cogs.start(), total = 0;
                int[] c = new int[Puzzles.LEVERS];
                for (int i = 0; i < Puzzles.LEVERS; i++) {
                    c[i] = code >> (2 * i) & 3;
                    total += c[i];
                    for (int k = 0; k < c[i]; k++) s = Puzzles.turn(s, cogs.levers()[i]);
                }
                if (s == 0 && total < best) { best = total; bestCount = c; }
            }
            int most = 0;
            for (int i = 1; i < Puzzles.LEVERS; i++) if (bestCount[i] > bestCount[most]) most = i;
            return "From a rewound start, lever " + (most + 1) + " must be pulled " + bestCount[most] + " time(s).";
        }
    }

    // ------------------------------------------------------------------ 3
    static final class VaultRoom extends Room {
        static final String[] NAME = {"Left", "Middle", "Right"};
        static final Material[] GLASS = {Material.BLUE_STAINED_GLASS, Material.CYAN_STAINED_GLASS, Material.LIGHT_BLUE_STAINED_GLASS};
        Puzzles.Jugs jugs;
        int[] water;
        int pours;
        final int[][] tank = new int[3][];
        final TextDisplay[] gauge = new TextDisplay[3];
        TextDisplay board;

        VaultRoom(IronspireEscape p, Team t, int l, World w) { super(p, t, l, w); }

        void build() {
            jugs = Puzzles.jugs(r);
            for (int i = 0; i < 3; i++) {
                tank[i] = spot(Layout.TANKS[i]);
                gauge[i] = label(tank[i][0], 1.6, tank[i][1] + 1, "", 0.8f);
            }
            for (int i = 0; i < Puzzles.POURS.length; i++) {
                int[] p = Puzzles.POURS[i];
                fixture(spot(Layout.POUR_STONES[i]), Material.DARK_PRISMARINE,
                        "§b" + NAME[p[0]] + " §f→ §b" + NAME[p[1]], () -> pour(p[0], p[1]));
            }
            fixture(spot(Layout.JUG_RESET), Material.REDSTONE_BLOCK, "§cDrain and refill", this::reset);
            board = label(0, 4.6, 3, "", 0.9f);
            reset();
        }

        void reset() { water = jugs.start().clone(); pours = 0; draw(); }

        void draw() {
            for (int i = 0; i < 3; i++) {
                for (int h = 1; h <= jugs.cap()[i]; h++)
                    set(block(tank[i][0], h, tank[i][1]), h <= water[i] ? GLASS[i] : Material.GLASS);
                gauge[i].setText("§b§l" + NAME[i] + "\n§f" + water[i] + " §7of " + jugs.cap()[i] + "\n§eneeds " + jugs.goal()[i]);
            }
            board.setText("§e§lThe Drowned Lock\n§fA sluice pours until one tank is empty\n§for the other is full.\n§fGive every tank what it needs.\n§fPours left: §c§l" + (jugs.limit() - pours));
        }

        void pour(int a, int b) {
            int[] next = Puzzles.pour(jugs.cap(), water, a, b);
            if (Arrays.equals(next, water)) return;
            water = next;
            pours++;
            sound(Sound.ITEM_BUCKET_EMPTY, 1f);
            draw();
            if (Arrays.equals(water, jugs.goal())) solve();
            else if (pours >= jugs.limit()) {
                say("§cThe sluices seize and the vault drains. 45 seconds lost.");
                penalty(45);
                reset();
            }
        }

        String hint(int n) {
            if (n == 0) return "No tank has marks on it, so the only amounts you can trust come from filling one up or emptying one.";
            for (int[] p : Puzzles.POURS) {
                int[] t = Puzzles.pour(jugs.cap(), jugs.start(), p[0], p[1]);
                Integer d = Puzzles.jugDistances(jugs.cap(), t).get(jugs.goal()[0] * 10000 + jugs.goal()[1] * 100 + jugs.goal()[2]);
                if (d != null && d == jugs.optimal() - 1)
                    return "From a full Left tank, the first pour is " + NAME[p[0]] + " into " + NAME[p[1]] + ".";
            }
            return "Try the other first pour.";
        }
    }

    // ------------------------------------------------------------------ 4
    static final class MirrorRoom extends Room {
        Puzzles.Mirrors m;
        int config;
        final TextDisplay[] glyph = new TextDisplay[16];

        MirrorRoom(IronspireEscape p, Team t, int l, World w) { super(p, t, l, w); }

        void build() {
            m = Puzzles.mirrors(r);
            for (int n = 0; n < 16; n++) {
                int[] c = {Layout.LATTICE[n % 4], Layout.LATTICE[n / 4]};
                used.add(c);
                final int node = n;
                if ((m.crystalMask() >> n & 1) != 0) fixture(c, Material.AMETHYST_BLOCK, "§d✦ crystal", () -> say("§dThe crystal lets light pass straight through."));
                else {
                    fixture(c, Material.QUARTZ_PILLAR, null, () -> turn(node));
                    glyph[n] = label(c[0], 2.15, c[1], "", 2.2f);
                }
            }
            label(Layout.LATTICE[0] - 2, 2.6, Layout.LATTICE[m.row()], "§e☀ The light\n§7enters here", 0.8f);
            int ex = m.exitX(), ez = m.exitZ();
            double x = ex < 0 ? Layout.LATTICE[0] - 2 : ex > 3 ? Layout.LATTICE[3] + 2 : Layout.LATTICE[ex];
            double z = ez < 0 ? Layout.LATTICE[0] - 2 : ez > 3 ? Layout.LATTICE[3] + 2 : Layout.LATTICE[ez];
            label(x, 2.6, z, "§b◎ The eye\n§7end the light here,\n§7through all three crystals.\n§8Mirrors read as if you face north.", 0.8f);
            reset();
        }

        void reset() { config = m.start(); draw(); }

        void draw() {
            for (int n = 0; n < 16; n++) if (glyph[n] != null) {
                boolean partner = Integer.bitCount(m.flips()[n]) > 1;
                glyph[n].setText(((config >> n & 1) == 0 ? "§f╱" : "§f╲") + (partner ? "§8•" : ""));
            }
        }

        void turn(int n) {
            config ^= m.flips()[n];
            sound(Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f);
            draw();
            if (Puzzles.lit(m, config)) solve();
        }

        @Override void tick(int ticks) {
            if (ticks % 2 != 0) return;
            Puzzles.Trace t = Puzzles.trace(config, m.crystalMask(), m.row());
            List<double[]> pts = new ArrayList<>();
            pts.add(new double[] {Layout.LATTICE[0] - 2, Layout.LATTICE[m.row()]});
            for (int n : t.nodes()) pts.add(new double[] {Layout.LATTICE[n % 4], Layout.LATTICE[n / 4]});
            int last = t.nodes().get(t.nodes().size() - 1);
            double ex = t.exitX() < 0 ? -7 : t.exitX() > 3 ? 7 : Layout.LATTICE[t.exitX()];
            double ez = t.exitZ() < 0 ? -7 : t.exitZ() > 3 ? 7 : Layout.LATTICE[t.exitZ()];
            if (last >= 0 && t.nodes().size() < 64) pts.add(new double[] {ex, ez});
            Particle.DustOptions dust = new Particle.DustOptions(solved ? Color.LIME : Color.YELLOW, 0.8f);
            for (int i = 0; i + 1 < pts.size(); i++) {
                double[] a = pts.get(i), b = pts.get(i + 1);
                int steps = (int) (Math.hypot(b[0] - a[0], b[1] - a[1]) * 3);
                for (int k = 0; k < steps; k++) {
                    double f = (double) k / steps;
                    w.spawnParticle(Particle.DUST, Layout.CX + a[0] + (b[0] - a[0]) * f + 0.5, floor() + 2.3,
                            Layout.CZ + a[1] + (b[1] - a[1]) * f + 0.5, 1, 0, 0, 0, 0, dust);
                }
            }
        }

        String hint(int n) {
            if (n == 0) return "Work backwards from the eye as well as forwards from the sun. Mirrors with a dot drag another mirror with them.";
            Puzzles.Trace t = Puzzles.trace(m.solution(), m.crystalMask(), m.row());
            for (int node : t.nodes()) if ((m.crystalMask() >> node & 1) == 0)
                return "The first mirror the light touches should read " + ((m.solution() >> node & 1) == 0 ? "╱" : "╲") + ".";
            return "Follow the light.";
        }
    }

    // ------------------------------------------------------------------ 5
    static final class ForgeRoom extends Room {
        static final String[] NAME = {"Heat", "Hammer", "Quench", "Grind", "Fold", "Temper", "Oil"};
        static final Material[] BLOCK = {Material.BLAST_FURNACE, Material.ANVIL, Material.WATER_CAULDRON, Material.GRINDSTONE,
                Material.SMITHING_TABLE, Material.SMOKER, Material.COMPOSTER};
        static final int SECONDS = 60;
        Puzzles.Forge forge;
        int done;
        long started;
        TextDisplay board;

        ForgeRoom(IronspireEscape p, Team t, int l, World w) { super(p, t, l, w); }

        final List<TextDisplay> pageText = new ArrayList<>();

        void newJournal() {
            forge = Puzzles.forge(r);
            pageText.forEach(t -> { t.remove(); entities.remove(t); });
            pageText.clear();
            // the torn pages, hung around the walls
            List<Puzzles.Page> pages = new ArrayList<>(forge.pages());
            Collections.shuffle(pages, r);
            int h = Layout.HALF[level];
            for (int i = 0; i < pages.size(); i++) {
                double a = 2 * Math.PI * (i + 0.5) / pages.size();
                double x = Math.cos(a), z = Math.sin(a), k = (h - 1.6) / Math.max(Math.abs(x), Math.abs(z));
                double px = x * k, pz = z * k;
                if (Math.abs(px) > 5.5 && Math.abs(pz) > 5.5) { px *= 0.72; pz *= 0.72; }
                pageText.add(label(px, 3.6, pz, "§e⸺ torn page ⸺\n§f" + words(pages.get(i)), 0.6f));
            }
        }

        void build() {
            List<Integer> where = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5, 6));
            Collections.shuffle(where, r);
            for (int i = 0; i < 7; i++) {
                final int n = i;
                fixture(spot(Layout.STATIONS[where.get(i)]), BLOCK[i], "§6" + NAME[i], () -> work(n));
            }
            newJournal();
            board = label(0, 4.6, 0, "", 0.9f);
            reset();
        }

        static String words(Puzzles.Page p) {
            String a = "§6" + NAME[p.a()] + "§f", b = "§6" + NAME[p.b()] + "§f";
            return switch (p.type()) {
                case 0 -> a + " comes before " + b + ", sooner or later.";
                case 1 -> "Straight after " + a + " comes " + b + ".";
                case 2 -> "Never " + a + " and " + b + " back to back.";
                case 3 -> "One other task lies between " + a + " and " + b + ".";
                default -> a + " is neither the first task nor the last.";
            };
        }

        void reset() { done = 0; started = 0; draw(); }

        void draw() {
            String left = started == 0 ? "§7The iron is cold. It cools " + SECONDS + "s after your first task."
                    : "§fHeat left: §c§l" + Math.max(0, SECONDS - (System.currentTimeMillis() - started) / 1000) + "s";
            board.setText("§e§lThe Smith's Lost Key\n§fDo all seven tasks, once each,\n§fin the one order the journal allows.\n§fDone: §a" + done + "§f of 7\n" + left);
        }

        void work(int n) {
            if (started == 0) started = System.currentTimeMillis();
            if (forge.order()[done] != n) {
                sound(Sound.BLOCK_ANVIL_DESTROY, 0.8f);
                say("§cThe key cracks. The journal is torn anew, so read the pages again. 30 seconds lost.");
                penalty(30);
                newJournal();
                reset();
                return;
            }
            done++;
            sound(Sound.BLOCK_ANVIL_USE, 0.8f + done * 0.08f);
            draw();
            if (done == 7) solve();
        }

        @Override void tick(int ticks) {
            if (ticks % 20 != 0 || started == 0 || solved) return;
            if (System.currentTimeMillis() - started > SECONDS * 1000L) {
                say("§cThe iron has gone cold. Start again.");
                sound(Sound.BLOCK_FIRE_EXTINGUISH, 1f);
                reset();
            } else draw();
        }

        String hint(int n) {
            return n == 0 ? "The first task is " + NAME[forge.order()[0]] + "."
                    : "The last task is " + NAME[forge.order()[6]] + ".";
        }
    }

    // ------------------------------------------------------------------ 6
    static final class StarRoom extends Room {
        static final Material[] MARK = {Material.REDSTONE_BLOCK, Material.SNOW_BLOCK, Material.LAPIS_BLOCK};
        static final String[] COLOUR = {"§c", "§f", "§9"};
        Puzzles.Sky sky;
        int turned, lit;
        TextDisplay chart;

        StarRoom(IronspireEscape p, Team t, int l, World w) { super(p, t, l, w); }

        void build() {
            sky = Puzzles.sky(r);
            chart = label(0, 6.5, 0, "", 1.0f);
            reset();
        }

        static int[] at(int cell) { return new int[] {Layout.STAR_AT[cell % 5], Layout.STAR_AT[cell / 5]}; }

        int markAt(int cell) {
            for (int i = 0; i < 3; i++) if (Puzzles.transform(sky.marks()[i], turned) == cell) return i;
            return -1;
        }

        void reset() {
            if (lit == Puzzles.PATH) return;
            int old = turned;
            while (turned == old) turned = r.nextInt(8);
            lit = 0;
            draw();
        }

        void draw() {
            for (int cell = 0; cell < 25; cell++) {
                if (cell == 12) continue;
                int[] c = at(cell);
                Block above = block(c[0], 1, c[1]);
                if (above.getType().name().endsWith("PRESSURE_PLATE")) set(above, Material.AIR);
                int mark = markAt(cell);
                boolean on = false;
                for (int i = 0; i < lit; i++) on |= Puzzles.transform(sky.path()[i], turned) == cell;
                set(block(c[0], 0, c[1]), mark >= 0 ? MARK[mark] : on ? Material.SEA_LANTERN : Material.GILDED_BLACKSTONE);
            }
            StringBuilder s = new StringBuilder("§e§lThe Old Star Chart\n§7Walk the stars from 01 to " + Puzzles.PATH + ".\n§7The sky has turned since it was drawn.\n\n");
            for (int cell = 0; cell < 25; cell++) {
                String text = "§8--";
                if (cell == 12) text = "§0--";
                for (int i = 0; i < 3; i++) if (sky.marks()[i] == cell) text = COLOUR[i] + "##";
                for (int i = 0; i < Puzzles.PATH; i++) if (sky.path()[i] == cell) text = "§e" + (i < 9 ? "0" : "") + (i + 1);
                s.append(text).append(cell % 5 == 4 ? "\n" : "§r   ");
            }
            chart.setText(s.toString());
        }

        // ---- the second lock: six chests whose carvings speak about each other ----
        static final int[][] CHESTS = {{-8, -2}, {-8, 2}, {8, -2}, {8, 2}, {-2, 8}, {2, 8}};
        static final String[] NUM = {"I", "II", "III", "IV", "V", "VI"};
        Puzzles.Keys liars;
        final List<TextDisplay> carvings = new ArrayList<>();
        TextDisplay rules;
        int armed = -1;
        long armedAt, readyAt;

        void secondLock() {
            readyAt = System.currentTimeMillis() + 3000;
            for (int i = 0; i < 6; i++) {
                int[] c = spot(CHESTS[i]);
                final int n = i;
                fixture(c, Material.ENDER_CHEST, null, () -> open(n));
                carvings.add(label(c[0], 2.3, c[1], "", 0.27f));
            }
            rules = label(0, 4.5, 0, "", 1.2f);
            title("§eThe stars are read", "§fOne more lock: six chests have appeared.");
            deal();
        }

        void deal() {
            liars = Puzzles.liars(r);
            armed = -1;
            for (int i = 0; i < 6; i++) {
                Puzzles.Claim c = liars.claims()[i];
                String s = switch (c.kind()) {
                    case 0 -> "The key sleeps in " + NUM[c.a()] + " or " + NUM[c.b()];
                    case 1 -> "The key is not in " + NUM[c.a()];
                    case 2 -> "Chest " + NUM[c.a()] + " speaks true";
                    default -> "Chest " + NUM[c.a()] + " lies";
                };
                carvings.get(i).setText("§6§l" + NUM[i] + "\n§f" + s);
            }
            rules.setText("§e§lThe Last Star Lock\n§fExactly §c§l" + liars.truths() + "§f of these six carvings are true.\n§fOne chest holds the key.");
        }

        void open(int n) {
            if (System.currentTimeMillis() < readyAt) return;
            if (armed != n || System.currentTimeMillis() - armedAt > 5000) {
                armed = n;
                armedAt = System.currentTimeMillis();
                say("§eChest " + NUM[n] + ": click it again to turn the lid.");
                return;
            }
            readyAt = System.currentTimeMillis() + 3000;
            boolean right = n == liars.answer();
            plugin.getLogger().info(team.names() + " star lock: chest " + NUM[n] + (right ? " right" : " wrong, key was " + NUM[liars.answer()]));
            if (right) solve();
            else {
                sound(Sound.ENTITY_VILLAGER_NO, 0.6f);
                title("§cWrong chest", "§fNew carvings. 60 seconds added.");
                penalty(60);
                deal();
            }
        }

        @Override void step(Player p, int x, int z) {
            if (solved || lit == Puzzles.PATH) return;
            for (int cell = 0; cell < 25; cell++) {
                if (cell == 12 || markAt(cell) >= 0) continue;
                int[] c = at(cell);
                if (c[0] != x || c[1] != z) continue;
                for (int i = 0; i < lit; i++) if (Puzzles.transform(sky.path()[i], turned) == cell) return;
                if (Puzzles.transform(sky.path()[lit], turned) == cell) {
                    lit++;
                    sound(Sound.BLOCK_NOTE_BLOCK_CHIME, 0.6f + lit * 0.1f);
                    draw();
                    if (lit == Puzzles.PATH) secondLock();
                } else {
                    sound(Sound.BLOCK_BEACON_DEACTIVATE, 1f);
                    say("§cThe wrong star. The sky wheels round again. 20 seconds lost.");
                    penalty(20);
                    reset();
                }
                return;
            }
        }

        String hint(int n) {
            if (lit == Puzzles.PATH) return "Suppose the key is in chest I and count the true carvings. Carvings about another chest need that chest's truth first, so start from VI.";
            if (n == 0) return "Find the red, white and blue stones on the floor first. Turn the chart in your head, or flip it, until all three match.";
            int[] c = at(Puzzles.transform(sky.path()[0], turned));
            String ns = c[1] < 0 ? "north" : c[1] > 0 ? "south" : "middle", ew = c[0] < 0 ? "west" : c[0] > 0 ? "east" : "middle";
            return "Star 01 lies " + Math.abs(c[1]) + " steps " + ns + " and " + Math.abs(c[0]) + " steps " + ew + " of the pillar.";
        }
    }

    // ------------------------------------------------------------------ 7
    static final class StoneRoom extends Room {
        static final Material[] WOOL = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL, Material.YELLOW_WOOL,
                Material.WHITE_WOOL, Material.PURPLE_WOOL, Material.CYAN_WOOL};
        static final String[] NUM = {"I", "II", "III", "IV", "V", "VI", "VII"};
        final int[] shown = new int[7];
        final Block[] top = new Block[7];

        StoneRoom(IronspireEscape p, Team t, int l, World w) { super(p, t, l, w); }

        void build() {
            for (int i = 0; i < 7; i++) {
                final int n = i;
                top[i] = fixture(spot(Layout.LANTERNS[i]), WOOL[0], "§fLantern " + NUM[i], () -> cycle(n));
            }
            fixture(spot(Layout.STONE), Material.CRYING_OBSIDIAN, "§5§lLook into the Stone", this::look);
            label(0, 5, 0, "§5§lThe Seeing Stone\n§fSeven lanterns, seven marks.\n§fYou passed every one of them on the way up.", 0.9f);
            reset();
        }

        void reset() {
            for (int i = 0; i < 7; i++) { shown[i] = r.nextInt(7); set(top[i], WOOL[shown[i]]); }
        }

        void cycle(int n) {
            shown[n] = (shown[n] + 1) % 7;
            set(top[n], WOOL[shown[n]]);
            sound(Sound.BLOCK_LEVER_CLICK, 1f);
        }

        void look() {
            if (Arrays.equals(shown, team.marks)) solve();
            else {
                sound(Sound.ENTITY_WITHER_AMBIENT, 1.4f);
                say("§cThe Stone shows only shadow. 60 seconds lost. The marks are still where you passed them.");
                penalty(60);
            }
        }

        String hint(int n) {
            return n == 0 ? "Each chamber below, and the Hall of Seals, hides one small mark: a coloured star and a numeral. Look low, near the walls. The stairs are still open."
                    : "Mark I is in the " + plugin.markPlace(team, 0) + ".";
        }
    }
}
