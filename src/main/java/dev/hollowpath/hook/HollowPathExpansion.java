package dev.hollowpath.hook;

import dev.hollowpath.HollowPathPlugin;
import dev.hollowpath.session.ActiveRun;
import dev.hollowpath.text.TextFormatter;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Optional soft-hook PlaceholderAPI expansion.
 * Placeholders: %hollowpath_maze%, %hollowpath_time%, %hollowpath_keys%, %hollowpath_keys_required%, %hollowpath_players_<id>%
 */
public final class HollowPathExpansion extends PlaceholderExpansion {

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
        if (params.startsWith("players_")) {
            String mazeId = params.substring("players_".length());
            return String.valueOf(plugin.mazeManager().activePlayerCount(mazeId));
        }
        if (player == null) return "";
        ActiveRun run = plugin.mazeManager().activeRun(player.getUniqueId());
        return switch (params.toLowerCase()) {
            case "maze" -> run != null ? run.mazeId() : "none";
            case "time" -> run != null ? TextFormatter.formatDuration(run.elapsedMillis()) : "00:00.0";
            case "keys" -> run != null ? String.valueOf(run.keysFound()) : "0";
            case "keys_required" -> run != null ? String.valueOf(run.keysRequired()) : "0";
            default -> null;
        };
    }
}
