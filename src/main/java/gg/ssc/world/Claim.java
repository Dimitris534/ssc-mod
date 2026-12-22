package gg.ssc.world;

import net.minecraft.client.Minecraft;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The land claim the player stands in, as Stoneworks' sidebar shows it under
 * "Current Claim:" ("[Donfuer | Toolshop]"). Read at each scan, so a shop no
 * location owns is placed by its claim on Market board (ADR-0045). Game thread only.
 */
public final class Claim {
    private Claim() {}

    private static final String LABEL = "current claim";

    /** The claim's text, or null when the sidebar shows none. */
    public static String current() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return null;
        Scoreboard board = mc.level.getScoreboard();
        Objective sidebar = board.getDisplayObjective(DisplaySlot.SIDEBAR);
        if (sidebar == null) return null;
        // The sidebar's lines, top first, as the game draws them.
        List<PlayerScoreEntry> entries = new ArrayList<>(board.listPlayerScores(sidebar));
        entries.removeIf(PlayerScoreEntry::isHidden);
        entries.sort(Comparator.comparingInt(PlayerScoreEntry::value).reversed()
                .thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER));
        List<String> lines = new ArrayList<>(entries.size());
        for (PlayerScoreEntry e : entries)
            lines.add(PlayerTeam.formatNameForTeam(board.getPlayersTeam(e.owner()), e.ownerName()).getString()
                    .replaceAll("§.", "").trim());
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!line.toLowerCase(java.util.Locale.ROOT).startsWith(LABEL)) continue;
            // "Current Claim: [..]" on one line, or the claim on the next.
            String rest = line.substring(LABEL.length()).replaceFirst("^\\s*:\\s*", "").trim();
            if (!rest.isEmpty()) return rest;
            return i + 1 < lines.size() && !lines.get(i + 1).isEmpty() ? lines.get(i + 1) : null;
        }
        return null;
    }
}
