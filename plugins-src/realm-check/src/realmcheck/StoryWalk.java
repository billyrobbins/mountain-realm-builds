package realmcheck;

import java.util.*;
import java.util.regex.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Reads the RealmStory config and walks a blank player through it on paper. Reads only; no server needed. */
public final class StoryWalk {
    public static final int OK = 0, WARN = 1, FAIL = 2;
    public static final class F { public final int lvl; public final String sec, text; F(int l, String s, String t) { lvl = l; sec = s; text = t; } }
    public static final class Chapter {
        public int n; public String id, name, shardFlag, doneFlag, nextGate, game;
        public boolean shard, chronicle, done, gate, keepsake, telling; public String firstGoal = "", note = "";
        public int state() { boolean gateOk = nextGate == null || nextGate.isEmpty() || gate; boolean doneOk = doneFlag == null || doneFlag.isEmpty() || done;
            if (shard && chronicle && doneOk && gateOk) return OK; if (!shard && !chronicle && !done) return FAIL; return WARN; }
    }
    static final class Rule { String key, label, cond; List<String> acts = new ArrayList<>(); String gainItem; String counter; String foundId; List<String> warps = new ArrayList<>(); boolean external; String watchFile; }
    static final class State {
        Set<String> flags = new HashSet<>(), ever = new LinkedHashSet<>(), itemsEver = new HashSet<>(), cmds = new LinkedHashSet<>(), tellings = new HashSet<>(), warps = new LinkedHashSet<>(), fired = new HashSet<>();
        Map<String, Integer> n = new HashMap<>(), items = new HashMap<>();
    }

    public final List<F> findings = new ArrayList<>();
    public final List<Chapter> chapters = new ArrayList<>();
    public final List<String> trace = new ArrayList<>();          // "what happened -> goal"
    public final Set<String> warpsGranted = new LinkedHashSet<>(), gatesUnlocked = new LinkedHashSet<>(), shardsAwarded = new LinkedHashSet<>(), commandsUsed = new LinkedHashSet<>();
    public final List<String> flagOrder = new ArrayList<>(), cmdOrder = new ArrayList<>();
    public final Map<String, Integer> flagStep = new HashMap<>(), cmdStep = new HashMap<>();
    public String lastGoal = ""; public boolean reachedEnd; public int reachedChapter;
    public final Map<String, double[]> characterSpots = new LinkedHashMap<>(); public final List<int[]> containerSpots = new ArrayList<>(), clickBoxes = new ArrayList<>();
    public final List<String> watchFiles = new ArrayList<>();
    public final Map<String, String> flagFromFile = new HashMap<>();
    private Set<String> outsideShards = Set.of(); private boolean outsideKnown;
    /** shard ids that some other plugin awards with "chronicle admin shard" (found in its files) */
    public void setOutsideShards(Set<String> s) { outsideShards = s == null ? Set.of() : s; outsideKnown = s != null; }

    private final YamlConfiguration c; private final Map<String, String> external; private final Set<String> autoShards;
    private final List<Rule> simple = new ArrayList<>(); private final Map<String, List<Rule>> talk = new LinkedHashMap<>(); private final Map<String, String[]> chars = new LinkedHashMap<>();
    private final Map<String, List<Rule>> clickGroups = new LinkedHashMap<>(); private final List<Rule> allRules = new ArrayList<>();
    private final Set<String> settable = new HashSet<>(), usedPos = new LinkedHashSet<>(), unknownVerbs = new TreeSet<>();
    private final Set<String> goalsShown = new LinkedHashSet<>();
    private static final Set<String> VERBS = Set.of("flag", "unflag", "inc", "give", "take", "givemat", "takemat", "giveifnone", "choice", "tp", "cmd", "tell", "voice", "say", "telling", "sound", "stampday", "givenamed", "pony", "unpony", "wait", "steal");
    private static final int CAP = 20;

    /** @param external flags other plugins set with "quest flag" (flag -> where found); @param autoShards Chronicle shards it awards by itself */
    public StoryWalk(YamlConfiguration cfg, Map<String, String> external, Set<String> autoShards) { c = cfg; this.external = external == null ? Map.of() : external; this.autoShards = autoShards == null ? Set.of() : autoShards; }

    private static String str(Object o) { return o == null ? null : String.valueOf(o); }
    @SuppressWarnings("unchecked") private static List<String> strs(Object o) { List<String> r = new ArrayList<>(); if (o instanceof List<?> l) for (Object x : l) r.add(String.valueOf(x)); else if (o != null) r.add(String.valueOf(o)); return r; }
    private static double num(Object o) { return o instanceof Number n ? n.doubleValue() : Double.parseDouble(String.valueOf(o)); }
    private void add(int lvl, String text) { findings.add(new F(lvl, "Story", text)); }

    private void load() {
        ConfigurationSection cs = c.getConfigurationSection("characters");
        if (cs != null) for (String id : cs.getKeys(false)) { ConfigurationSection s = cs.getConfigurationSection(id); if (s == null) continue;
            chars.put(id, new String[] { s.getString("talk-as", id), s.getString("show"), s.getString("name", id) });
            List<?> at = s.getList("at"); if (at != null && at.size() >= 3) characterSpots.put(id + " (" + s.getString("name", id) + ")", new double[] { num(at.get(0)), num(at.get(1)), num(at.get(2)) }); }
        ConfigurationSection ts = c.getConfigurationSection("talk");
        if (ts != null) for (String id : ts.getKeys(false)) { List<Rule> l = new ArrayList<>(); int i = 0;
            for (Map<?, ?> m : ts.getMapList(id)) { Rule r = new Rule(); i++; r.key = "talk." + id + "#" + i; r.label = "talk to " + id; r.cond = str(m.get("if")); r.acts = strs(m.get("do")); l.add(r); allRules.add(r); }
            talk.put(id, l); }
        int i = 0;
        for (Map<?, ?> m : c.getMapList("containers")) { i++; List<?> at = (List<?>) m.get("at"); String where = at == null ? "?" : at.toString();
            if (at != null && at.size() >= 3) containerSpots.add(new int[] { (int) num(at.get(0)), (int) num(at.get(1)), (int) num(at.get(2)) });
            String locked = str(m.get("locked-if")); Object its = m.get("items"); int j = 0;
            if (its instanceof List<?> l) for (Object o : l) if (o instanceof Map<?, ?> im) { j++; Rule r = new Rule(); r.key = "container#" + i + "." + j; r.label = "open the container at " + where;
                String ic = str(im.get("if")); r.cond = (locked == null ? "" : negate(locked) + " ") + (ic == null ? "" : ic); r.acts = strs(im.get("do"));
                if (!Boolean.TRUE.equals(im.get("vanish"))) r.gainItem = str(im.get("item")); if (im.get("item") != null) checkItem(str(im.get("item")), r.key);
                simple.add(r); allRules.add(r); } }
        i = 0;
        for (Map<?, ?> m : c.getMapList("triggers")) { i++; String type = String.valueOf(m.get("type")); Rule r = new Rule(); r.key = "trigger#" + i + "(" + type + ")"; r.cond = str(m.get("if")); r.acts = strs(m.get("do"));
            List<?> box = (List<?>) m.get("box");
            switch (type) {
                case "craft" -> { r.label = "craft " + m.get("material"); r.counter = str(m.get("counter")); }
                case "stall" -> r.label = "buy at the stall";
                case "wake" -> r.label = "sleep in a bed";
                case "teleport" -> r.label = "warp into " + box;
                case "region" -> r.label = "walk into " + box;
                case "discover" -> { r.label = "discover " + m.get("name"); r.foundId = str(m.get("id")); r.warps = strs(m.get("warps")); }
                case "click" -> { r.label = "click at " + box; if (box != null && box.size() >= 6) { int[] b = new int[6]; for (int k = 0; k < 6; k++) b[k] = (int) num(box.get(k)); clickBoxes.add(b); } }
                default -> { r.label = type + " trigger"; add(WARN, "Trigger type \"" + type + "\" is new to the realm check; it is assumed to work."); }
            }
            allRules.add(r);
            if (type.equals("click")) clickGroups.computeIfAbsent(String.valueOf(box), k -> new ArrayList<>()).add(r); else simple.add(r); }
        i = 0;
        for (Map<?, ?> m : c.getMapList("watch")) { i++; Rule r = new Rule(); r.key = "watch#" + i; String file = str(m.get("file")); if (file != null && !watchFiles.contains(file)) watchFiles.add(file);
            r.label = file != null && file.startsWith("Chronicle/") ? "win the game there (shard in the Chronicle)" : "win in " + (file == null ? "another plugin" : file.replaceAll("/.*", "")); String fl = str(m.get("flag")); r.cond = ((m.get("if") == null ? "" : m.get("if") + " ") + (fl == null ? "" : "!" + fl)).trim();
            r.acts = new ArrayList<>(); if (fl != null) r.acts.add("flag:" + fl); r.acts.addAll(strs(m.get("do"))); r.external = true; r.watchFile = file; if (fl != null && file != null) flagFromFile.put(fl, file); simple.add(r); allRules.add(r); }
        // flags that only an outside plugin can set (through "quest flag")
        ConfigurationSection of = c.getConfigurationSection("on-flag");
        Set<String> ext = new LinkedHashSet<>(external.keySet()); if (of != null) ext.addAll(of.getKeys(false));
        collectSettable();
        for (String fl : ext) { if (settable.contains(fl)) continue; Rule r = new Rule(); r.key = "outside:" + fl; r.external = true;
            r.label = external.containsKey(fl) ? "win the game (" + external.get(fl) + " reports " + fl + ")" : "an outside game reports " + fl;
            String oc = of == null ? null : of.getString(fl + ".if"); r.cond = ((oc == null ? "" : oc + " ") + "!" + fl).trim(); r.acts.add("flag:" + fl); if (of != null) r.acts.addAll(of.getStringList(fl + ".do"));
            simple.add(r); allRules.add(r); if (!external.containsKey(fl) && usedPos.contains(fl)) add(FAIL, "The story waits for \"" + fl + "\" from a game, but no installed plugin is set to report it (quest flag <player> " + fl + ")."); }
        collectSettable();
    }
    private static String negate(String cond) { String[] t = cond.trim().split("\\s+"); return t.length == 1 ? (t[0].startsWith("!") ? t[0].substring(1) : "!" + t[0]) : ""; }
    private void checkItem(String id, String where) { if (id != null && !c.isConfigurationSection("items." + id)) add(FAIL, "Unknown story item \"" + id + "\" (" + where + ")."); }

    private void collectSettable() {
        settable.clear(); ConfigurationSection ch = c.getConfigurationSection("choices");
        List<List<String>> all = new ArrayList<>(); for (Rule r : allRules) all.add(r.acts);
        if (ch != null) for (String k : ch.getKeys(false)) { ConfigurationSection o = ch.getConfigurationSection(k + ".options"); if (o != null) for (String ok : o.getKeys(false)) all.add(o.getStringList(ok + ".do")); }
        ConfigurationSection of = c.getConfigurationSection("on-flag"); if (of != null) for (String k : of.getKeys(false)) all.add(of.getStringList(k + ".do"));
        for (List<String> acts : all) for (String a : acts) { String[] v = split(a);
            if (v[0].equals("flag")) settable.add(v[1]); else if (v[0].equals("give") && bagSlot(v[1])) settable.add("own_" + v[1]);
            else if (v[0].equals("cmd")) { Matcher m = QF.matcher(v[1]); if (m.find()) settable.add(m.group(1)); } }
        for (Rule r : allRules) if (r.foundId != null) settable.add("found_" + r.foundId);
        ConfigurationSection stg = c.getConfigurationSection("stages");   // flags that /quest skip or /quest set hand out (kept for older saves)
        if (stg != null) for (String k : stg.getKeys(false)) settable.addAll(stg.getStringList(k + ".flags"));
    }
    private static final Pattern QF = Pattern.compile("^quest flag \\S+ ([A-Za-z0-9_]+)"), SH = Pattern.compile("^chronicle admin shard \\S+ (\\S+)$"), HU = Pattern.compile("^hub unlock \\S+ (\\S+)"), LW = Pattern.compile("^lp user \\S+ permission set essentials\\.warps\\.(\\S+) true");
    private static String[] split(String a) { int i = a.indexOf(':'); return i < 0 ? new String[] { a.trim(), "" } : new String[] { a.substring(0, i).trim(), a.substring(i + 1) }; }
    private boolean bagSlot(String id) { return c.contains("items." + id + ".bag-slot"); }

    private boolean test(State s, String cond) {
        if (cond == null || cond.isBlank()) return true;
        for (String t : cond.trim().split("\\s+")) { boolean neg = t.startsWith("!"); if (neg) t = t.substring(1); boolean v;
            if (t.startsWith("mat:") || t.startsWith("newday:")) continue;
            if (t.startsWith("has:")) { String[] x = t.substring(4).split("\\*"); v = s.items.getOrDefault(x[0], 0) >= (x.length > 1 ? Integer.parseInt(x[1]) : 1); }
            else if (t.startsWith("n:")) { String e = t.substring(2); int i;
                if ((i = e.indexOf(">=")) > 0) v = s.n.getOrDefault(e.substring(0, i), 0) >= Integer.parseInt(e.substring(i + 2));
                else if ((i = e.indexOf('<')) > 0) v = s.n.getOrDefault(e.substring(0, i), 0) < Integer.parseInt(e.substring(i + 1));
                else if ((i = e.indexOf('=')) > 0) v = s.n.getOrDefault(e.substring(0, i), 0) == Integer.parseInt(e.substring(i + 1));
                else v = s.n.getOrDefault(e, 0) > 0; }
            else v = s.flags.contains(t);
            if (v == neg) return false; }
        return true;
    }
    /** Could this condition hold at some moment? Only the things it needs are looked at, not the things it forbids. */
    private boolean possible(String cond, Set<String> flags, Set<String> items, Set<String> counters) {
        if (cond == null || cond.isBlank()) return true;
        for (String t : cond.trim().split("\\s+")) { if (t.startsWith("!") || t.startsWith("mat:") || t.startsWith("newday:") || t.equals("nether")) continue;
            if (t.startsWith("has:")) { if (!items.contains(t.substring(4).split("\\*")[0])) return false; }
            else if (t.startsWith("n:")) { String e = t.substring(2); if (e.contains("<")) continue; String name = e.split(">=|=")[0]; if (!counters.contains(name)) return false; }
            else if (!flags.contains(t)) return false; }
        return true;
    }
    private List<String> choiceActs(String key, int variant) {
        ConfigurationSection o = c.getConfigurationSection("choices." + key + ".options"); if (o == null) return List.of();
        List<String> ks = new ArrayList<>(o.getKeys(false)); if (ks.isEmpty()) return List.of();
        return o.getStringList(ks.get(variant == 0 ? 0 : ks.size() - 1) + ".do");
    }
    private boolean novel(State s, Rule r, int variant) {
        if (r.gainItem != null && !s.itemsEver.contains(r.gainItem)) return true;
        if (r.counter != null && s.n.getOrDefault(r.counter, 0) < CAP) return true;
        if (r.foundId != null && !s.ever.contains("found_" + r.foundId)) return true;
        return novelActs(s, r.acts, variant, 0);
    }
    private boolean novelActs(State s, List<String> acts, int variant, int depth) {
        for (String a : acts) { String[] v = split(a);
            switch (v[0]) {
                case "flag" -> { if (!s.ever.contains(v[1])) return true; }
                case "inc" -> { if (s.n.getOrDefault(v[1], 0) < CAP) return true; }
                case "give", "giveifnone" -> { if (c.isConfigurationSection("items." + v[1]) && !s.itemsEver.contains(v[1])) return true; }
                case "cmd" -> { if (!s.cmds.contains(v[1])) return true; }
                case "telling" -> { if (!s.tellings.contains(v[1])) return true; }
                case "choice" -> { if (depth < 3 && novelActs(s, choiceActs(v[1], variant), variant, depth + 1)) return true; }
                default -> { }
            } }
        return false;
    }
    private void setFlag(State s, String f, int step) { s.flags.add(f); if (s.ever.add(f) && !quiet) { flagOrder.add(f); flagStep.put(f, step); } }
    private void apply(State s, List<String> acts, int variant, int step, int depth) {
        for (String a : acts) { String[] v = split(a);
            if (!VERBS.contains(v[0]) && !quiet) unknownVerbs.add(v[0]);
            switch (v[0]) {
                case "flag" -> setFlag(s, v[1], step);
                case "unflag" -> s.flags.remove(v[1]);
                case "inc" -> s.n.merge(v[1], 1, Integer::sum);
                case "give" -> { s.items.merge(v[1], 1, Integer::sum); s.itemsEver.add(v[1]); if (bagSlot(v[1])) setFlag(s, "own_" + v[1], step); }
                case "giveifnone" -> { if (c.isConfigurationSection("items." + v[1]) && s.items.getOrDefault(v[1], 0) == 0) { s.items.put(v[1], 1); s.itemsEver.add(v[1]); } }
                case "take" -> s.items.remove(v[1]);
                case "telling" -> s.tellings.add(v[1]);
                case "choice" -> { if (depth < 3) apply(s, choiceActs(v[1], variant), variant, step, depth + 1); }
                case "cmd" -> { if (s.cmds.add(v[1]) && !quiet) { cmdOrder.add(v[1]); cmdStep.put(v[1], step); } Matcher m;
                    if ((m = QF.matcher(v[1])).find()) { String fl = m.group(1); boolean first = !s.ever.contains(fl); String oc = c.getString("on-flag." + fl + ".if");
                        if (test(s, oc)) { setFlag(s, fl, step); if (first && depth < 3) apply(s, c.getStringList("on-flag." + fl + ".do"), variant, step, depth + 1); } }
                    else if ((m = SH.matcher(v[1])).find()) { if (!quiet) shardsAwarded.add(m.group(1)); }
                    else if ((m = HU.matcher(v[1])).find()) { if (!quiet) gatesUnlocked.add(m.group(1)); }
                    else if ((m = LW.matcher(v[1])).find()) { s.warps.add(m.group(1)); } }
                default -> { }
            } }
    }
    private String goal(State s) {
        for (Map<?, ?> g : c.getMapList("goals")) if (test(s, str(g.get("if")))) { lastIsEnd = Boolean.TRUE.equals(g.get("last")); return String.valueOf(g.get("text")); }
        lastIsEnd = false; return "";
    }
    private boolean lastIsEnd;

    private List<Rule> candidates(State s, int variant) {
        List<Rule> out = new ArrayList<>();
        for (Map.Entry<String, String[]> ch : chars.entrySet()) { String[] d = ch.getValue(); if (!test(s, d[1])) continue; List<Rule> rules = talk.get(d[0]); if (rules == null) continue;
            for (Rule r : rules) if (test(s, r.cond)) { if (novel(s, r, variant) && !out.contains(r)) out.add(r); break; } }
        for (List<Rule> grp : clickGroups.values()) for (Rule r : grp) if (test(s, r.cond)) { if (novel(s, r, variant)) out.add(r); break; }
        for (Rule r : simple) if (test(s, r.cond) && novel(s, r, variant)) out.add(r);
        return out;
    }
    private int goalIndex(State s) { int i = 0; for (Map<?, ?> g : c.getMapList("goals")) { if (test(s, str(g.get("if")))) return i; i++; } return i; }
    private State copy(State s) { State t = new State(); t.flags.addAll(s.flags); t.ever.addAll(s.ever); t.itemsEver.addAll(s.itemsEver); t.cmds.addAll(s.cmds); t.tellings.addAll(s.tellings); t.warps.addAll(s.warps); t.n.putAll(s.n); t.items.putAll(s.items); return t; }
    private void fire(State s, Rule r, int variant, int step, boolean record) {
        if (r.gainItem != null) { s.items.merge(r.gainItem, 1, Integer::sum); s.itemsEver.add(r.gainItem); }
        if (r.counter != null) s.n.merge(r.counter, 1, Integer::sum);
        if (r.foundId != null) { if (record) setFlag(s, "found_" + r.foundId, step); else { s.flags.add("found_" + r.foundId); s.ever.add("found_" + r.foundId); } s.warps.addAll(r.warps); }
        if (record) apply(s, r.acts, variant, step, 0); else { quiet = true; try { apply(s, r.acts, variant, step, 0); } finally { quiet = false; } }
    }
    private boolean quiet;
    /** A player follows the goal line, so pick the move that moves the goal on the least (story order). */
    private Rule next(State s, int variant) {
        List<Rule> cs = candidates(s, variant); if (cs.isEmpty()) return null; if (cs.size() == 1) return cs.get(0);
        Rule best = null; int bestIdx = Integer.MAX_VALUE, cur = goalIndex(s);
        for (Rule r : cs) { State t = copy(s); fire(t, r, variant, 0, false); int gi = goalIndex(t); int score = gi > cur ? gi : gi < cur ? 100000 + gi : 200000; if (score < bestIdx) { bestIdx = score; best = r; } }
        return best;
    }

    /** Walks once. variant 0 = first option of every choice, 1 = last option. */
    private State walk(int variant, boolean record) {
        State s = new State(); String g = goal(s); if (record) { trace.add("(new player) -> " + g); goalsShown.add(g); }
        for (int step = 1; step < 4000; step++) { Rule r = next(s, variant); if (r == null) break;
            s.fired.add(r.key);
            fire(s, r, variant, step, record);
            String ng = goal(s); if (record) { goalsShown.add(ng); if (!ng.equals(g)) trace.add(r.label + " -> " + ng); } g = ng; }
        if (record) { lastGoal = g; reachedEnd = lastIsEnd; }
        return s;
    }

    public void run(List<Chapter> manifest, Set<String> chronicleShards, Set<String> hubGates) {
        load();
        // static checks
        for (Rule r : allRules) scanCond(r.cond);
        for (Map<?, ?> g : c.getMapList("goals")) scanCond(str(g.get("if")));
        for (Map<?, ?> g : c.getMapList("compass")) scanCond(str(g.get("if")));
        for (String[] d : chars.values()) scanCond(d[1]);
        List<String> mute = new ArrayList<>(); for (String[] d : chars.values()) if (!talk.containsKey(d[0])) mute.add(d[2]);
        if (!mute.isEmpty()) add(WARN, mute.size() + " characters stand in the world but have no lines (fine if they are meant as a silent crowd): " + String.join(", ", mute) + ".");
        Set<String> talkers = new HashSet<>(); for (String[] d : chars.values()) talkers.add(d[0]);
        for (String t : talk.keySet()) if (!talkers.contains(t)) add(WARN, "There are lines for \"" + t + "\" but no such character stands anywhere.");
        for (String fl : usedPos) if (!settable.contains(fl) && !fl.startsWith("_")) add(FAIL, "Something waits for \"" + fl + "\", but nothing in the story ever sets it. Whatever is behind it can never happen.");
        List<List<String>> allActs = new ArrayList<>(); for (Rule r : allRules) allActs.add(r.acts);
        for (List<String> acts : allActs) for (String a : acts) { String[] v = split(a);
            if (v[0].equals("give") || v[0].equals("take")) checkItem(v[1], a);
            if (v[0].equals("telling") && !c.contains("tellings." + v[1])) add(FAIL, "Telling \"" + v[1] + "\" is called for but not written.");
            if (v[0].equals("say")) { String who = split(v[1])[0]; if (!chars.containsKey(who)) add(FAIL, "A line is spoken by \"" + who + "\", who does not exist."); }
            if (v[0].equals("choice") && !c.isConfigurationSection("choices." + v[1])) add(FAIL, "Choice \"" + v[1] + "\" is offered but not defined.");
            if (v[0].equals("cmd")) { commandsUsed.add(v[1].trim().split("\\s+")[0]); Matcher m;
                if ((m = SH.matcher(v[1])).find() && chronicleShards != null && !chronicleShards.isEmpty() && !chronicleShards.contains(m.group(1))) add(FAIL, "The story awards shard \"" + m.group(1) + "\", which the Chronicle does not know.");
                if ((m = HU.matcher(v[1])).find() && hubGates != null && !hubGates.isEmpty() && !hubGates.contains(m.group(1)) && !m.group(1).equals("all")) add(FAIL, "The story lights hub gate \"" + m.group(1) + "\", which the hub does not have."); } }
        // the walk, both ways through every choice
        State a = walk(0, true); State b = c.isConfigurationSection("choices") ? walk(1, false) : a;
        if (!unknownVerbs.isEmpty()) add(WARN, "Story actions the realm check does not know yet (assumed harmless): " + unknownVerbs);
        warpsGranted.addAll(a.warps);
        // what could ever happen, in any order (so a rule that only missed its moment in the dry run is not reported)
        Set<String> can = new HashSet<>(a.ever); can.addAll(b.ever); Set<String> canItems = new HashSet<>(a.itemsEver); canItems.addAll(b.itemsEver); Set<String> canCount = new HashSet<>(a.n.keySet()); canCount.addAll(b.n.keySet());
        ConfigurationSection chs = c.getConfigurationSection("choices");
        for (boolean grew = true; grew; ) { grew = false;
            for (Rule r : allRules) { if (!possible(r.cond, can, canItems, canCount)) continue; int before = can.size() + canItems.size() + canCount.size();
                if (r.gainItem != null) canItems.add(r.gainItem); if (r.counter != null) canCount.add(r.counter); if (r.foundId != null) can.add("found_" + r.foundId);
                List<String> acts = new ArrayList<>(r.acts);
                for (int k = 0; k < acts.size() && k < 500; k++) { String[] v = split(acts.get(k));
                    switch (v[0]) { case "flag" -> can.add(v[1]); case "inc" -> canCount.add(v[1]); case "give", "giveifnone" -> { canItems.add(v[1]); if (bagSlot(v[1])) can.add("own_" + v[1]); }
                        case "choice" -> { if (chs != null) { ConfigurationSection o = chs.getConfigurationSection(v[1] + ".options"); if (o != null) for (String ok : o.getKeys(false)) acts.addAll(o.getStringList(ok + ".do")); } }
                        case "cmd" -> { Matcher m = QF.matcher(v[1]); if (m.find()) { can.add(m.group(1)); acts.addAll(c.getStringList("on-flag." + m.group(1) + ".do")); } }
                        default -> { } } }
                if (can.size() + canItems.size() + canCount.size() > before) grew = true; } }
        for (Rule r : allRules) if (!r.acts.isEmpty() && !possible(r.cond, can, canItems, canCount)) add(WARN, "Can never happen: " + r.label + " (" + r.key + ", needs: " + r.cond + ").");
        for (Map<?, ?> g : c.getMapList("goals")) if (!possible(str(g.get("if")), can, canItems, canCount)) add(WARN, "Goal that can never show: \"" + g.get("text") + "\"");
        boolean further = false; for (Chapter ch : manifest) if (can.contains(ch.shardFlag) && !(a.ever.contains(ch.shardFlag) && b.ever.contains(ch.shardFlag))) further = true;
        if (further) add(WARN, "The dry run got stuck at \"" + lastGoal + "\" although later chapters exist. Doing things in a certain order may lock a player out there. Worth a look.");
        // chapters
        int prevStep = 0;
        for (Chapter ch : manifest) {
            ch.shard = a.ever.contains(ch.shardFlag) && b.ever.contains(ch.shardFlag);
            String from = flagFromFile.get(ch.shardFlag);
            ch.chronicle = shardsAwarded.contains(ch.id) || (autoShards.contains(ch.id) && ch.shard) || outsideShards.contains(ch.id) || (ch.shard && !outsideKnown);
            if (!ch.chronicle && ch.shard) { boolean waits = from != null && from.startsWith("Chronicle/"); ch.note = "the game there does not award its shard yet";
                add(waits ? FAIL : WARN, "Chapter " + ch.n + " (" + ch.name + "): " + (waits ? "the story waits for the " + ch.id + " shard, but no installed game awards it yet" : "the story moves on, but nothing puts the " + ch.id + " shard in the player's Chronicle") + " (chronicle admin shard <player> " + ch.id + ")."); }
            if (ch.doneFlag != null && !ch.doneFlag.isEmpty() && !settable.contains(ch.doneFlag)) ch.doneFlag = "";   // this chapter has no separate closing talk
            ch.done = ch.doneFlag != null && !ch.doneFlag.isEmpty() && a.ever.contains(ch.doneFlag) && b.ever.contains(ch.doneFlag);
            ch.gate = ch.nextGate != null && !ch.nextGate.isEmpty() && gatesUnlocked.contains(ch.nextGate);
            ch.telling = c.contains("tellings." + ch.id);
            int end = ch.doneFlag != null && flagStep.containsKey(ch.doneFlag) ? flagStep.get(ch.doneFlag) : flagStep.getOrDefault(ch.shardFlag, -1);
            if (end >= 0) { for (String fl : flagOrder) if (fl.startsWith("own_") && flagStep.get(fl) > prevStep && flagStep.get(fl) <= end) ch.keepsake = true; prevStep = end; }
            if (ch.shard) reachedChapter = ch.n;
            chapters.add(ch);
        }
        if (reachedEnd && reachedChapter >= manifest.size()) add(OK, "A new player can get from the first step to the end of chapter " + reachedChapter + ".");
        else add(reachedChapter >= manifest.size() ? WARN : OK, "The story as installed carries a new player through chapter " + reachedChapter + " of " + manifest.size() + ". It stops at the goal: \"" + lastGoal + "\"");
    }
    private void scanCond(String cond) { if (cond == null) return; for (String t : cond.trim().split("\\s+")) { if (t.isEmpty() || t.startsWith("!") || t.equals("nether")) continue; /* "nether" is the story plugin's own word for being in the Nether */ if (t.contains(":")) { if (t.startsWith("has:")) checkItem(t.substring(4).split("\\*")[0], cond); continue; } usedPos.add(t); } }

    /** Flags and console commands a player would have collected by the time `flag` is set (for the test jump). */
    public List<String> flagsUpTo(String flag) { List<String> r = new ArrayList<>(); Integer st = flagStep.get(flag); if (st == null) return r; for (String f : flagOrder) if (flagStep.get(f) <= st) r.add(f); return r; }
    public List<String> cmdsUpTo(String flag) { List<String> r = new ArrayList<>(); Integer st = flagStep.get(flag); if (st == null) return r; for (String f : cmdOrder) if (cmdStep.get(f) <= st) r.add(f); return r; }

    // ---- local test: java realmcheck.StoryWalk <RealmStory config.yml> ----
    public static void main(String[] a) throws Exception {
        YamlConfiguration cfg = new YamlConfiguration(); cfg.load(new java.io.File(a[0]));
        StoryWalk w = new StoryWalk(cfg, Map.of(), Set.of("dunmarrow", "deepwall"));
        List<Chapter> m = new ArrayList<>(); String[] ids = { "hollowmere", "crossway", "eldwood", "dunmarrow", "aurelwood", "watchhill", "highmead", "deepwall", "ironspire", "veilfall", "valcrest", "duskspire", "ashmar" };
        String[] gates = { "", "eld", "dun", "aur", "watch", "high", "deep", "iron", "val", "", "", "", "" };
        for (int i = 0; i < 13; i++) { Chapter ch = new Chapter(); ch.n = i + 1; ch.id = ids[i]; ch.name = ids[i]; ch.shardFlag = "shard" + (i + 1); ch.doneFlag = i == 0 ? "" : "ch" + (i + 1) + "_done"; ch.nextGate = gates[i]; m.add(ch); }
        w.run(m, new HashSet<>(Arrays.asList(ids)), Set.of("eld", "dun", "aur", "watch", "high", "deep", "iron", "val", "dusk", "ash", "veil", "silver", "hollow", "kingsfell"));
        for (String t : w.trace) System.out.println("  " + t);
        for (F f : w.findings) System.out.println(new String[] { "OK  ", "WARN", "FAIL" }[f.lvl] + " " + f.text);
        for (Chapter ch : w.chapters) System.out.println(ch.n + " " + ch.id + " shard=" + ch.shard + " chronicle=" + ch.chronicle + " done=" + ch.done + " gate(" + ch.nextGate + ")=" + ch.gate + " keepsake=" + ch.keepsake + " telling=" + ch.telling);
        System.out.println("warps earned: " + w.warpsGranted);
    }
}
