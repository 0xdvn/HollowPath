package dev.hollowpath.hook;

import dev.hollowpath.HollowPathPlugin;
import dev.hollowpath.session.ActiveRun;
import dev.hollowpath.storage.StorageService;
import dev.hollowpath.text.TextFormatter;
import java.util.Locale;
import java.util.Optional;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Optional soft-hook PlaceholderAPI expansion backed by non-blocking LeaderboardCache.
 *
 * Supported placeholders:
 * - %hollowpath_maze%
 * - %hollowpath_time%
 * - %hollowpath_keys%
 * - %hollowpath_keys_required%
 * - %hollowpath_players_<id>%
 * - %hollowpath_best_<id>%
 * - %hollowpath_clears_<id>%
 * - %hollowpath_top_<id>_<rank>_name%   (rank 1..10, supports underscores in <id>)
 * - %hollowpath_top_<id>_<rank>_time%
 * - %hollowpath_top_<id>_<rank>_clears%
 */
public final class HollowPathExpansion extends PlaceholderExpansion {

    public record TopQuery(String mazeId, int rank, String field) {}

    private final HollowPathPlugin plugin;

    public HollowPathExpansion(HollowPathPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "hollowpath";
    }

    @Override
    public @NotNull String getAuthor() {
        return "HollowPath";
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        String lower = params.toLowerCase(Locale.ROOT);

        if (lower.startsWith("players_")) {
            String mazeId = lower.substring("players_".length());
            return String.valueOf(plugin.mazeManager().activePlayerCount(mazeId));
        }

        if (lower.startsWith("top_")) {
            TopQuery q = parseTopQuery(lower);
            if (q == null) return null;
            Optional<StorageService.PlayerRecord> rec = plugin.leaderboardCache().topAt(q.mazeId(), q.rank());
            return switch (q.field()) {
                case "name" -> rec.map(StorageService.PlayerRecord::playerName).orElse("---");
                case "time" -> rec.map(r -> TextFormatter.formatDuration(r.bestTimeMillis())).orElse("--:--.-");
                case "clears" -> rec.map(r -> String.valueOf(r.clears())).orElse("0");
                default -> null;
            };
        }

        if (player == null) return "";

        if (lower.startsWith("best_")) {
            String mazeId = lower.substring("best_".length());
            return plugin.leaderboardCache().playerRecord(player.getUniqueId(), mazeId)
                    .map(r -> TextFormatter.formatDuration(r.bestTimeMillis()))
                    .orElse("--:--.-");
        }

        if (lower.startsWith("clears_")) {
            String mazeId = lower.substring("clears_".length());
            return plugin.leaderboardCache().playerRecord(player.getUniqueId(), mazeId)
                    .map(r -> String.valueOf(r.clears()))
                    .orElse("0");
        }

        ActiveRun run = plugin.mazeManager().activeRun(player.getUniqueId());
        return switch (lower) {
            case "maze" -> run != null ? run.mazeId() : "none";
            case "time" -> run != null ? TextFormatter.formatDuration(run.elapsedMillis()) : "00:00.0";
            case "keys" -> run != null ? String.valueOf(run.keysFound()) : "0";
            case "keys_required" -> run != null ? String.valueOf(run.keysRequired()) : "0";
            default -> null;
        };
    }

    /**
     * Parses "top_<mazeId>_<rank>_<field>" from the right so maze IDs containing underscores
     * (e.g. "ice_cavern") are handled cleanly.
     */
    public static @Nullable TopQuery parseTopQuery(String lowerParams) {
        if (lowerParams == null || !lowerParams.startsWith("top_")) return null;
        String body = lowerParams.substring(4);
        int lastSep = body.lastIndexOf('_');
        if (lastSep <= 0 || lastSep >= body.length() - 1) return null;
        String field = body.substring(lastSep + 1);
        String prefix = body.substring(0, lastSep);

        int rankSep = prefix.lastIndexOf('_');
        if (rankSep <= 0 || rankSep >= prefix.length() - 1) return null;
        String mazeId = prefix.substring(0, rankSep);
        String rankStr = prefix.substring(rankSep + 1);

        int rank;
        try {
            rank = Integer.parseInt(rankStr);
        } catch (NumberFormatException ex) {
            return null;
        }
        if (rank < 1 || rank > 10) return null;
        return new TopQuery(mazeId, rank, field);
    }
}
