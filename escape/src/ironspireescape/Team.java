package ironspireescape;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/** A company of one to four climbing together. */
final class Team {
    final UUID leader;
    final Set<UUID> members = new LinkedHashSet<>();
    final Set<UUID> invited = new HashSet<>();
    /** next chamber to solve, 1..7 (8 = done) */
    int floor = 1;
    boolean fullRun;
    long solvingMillis, penalty;
    int hints;
    Room room;
    final int[] marks = new int[7];
    final List<Entity> markEntities = new ArrayList<>();

    Team(UUID leader, Random r) {
        this.leader = leader;
        members.add(leader);
        for (int i = 0; i < 7; i++) marks[i] = r.nextInt(7);
    }

    List<Player> online() {
        List<Player> out = new ArrayList<>();
        for (UUID u : members) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) out.add(p);
        }
        return out;
    }

    String names() {
        return String.join("+", online().stream().map(Player::getName).toList());
    }

    void say(String msg) {
        for (Player p : online()) p.sendMessage(IronspireEscape.PRE + msg);
    }
}
