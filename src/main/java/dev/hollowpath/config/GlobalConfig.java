package dev.hollowpath.config;

import org.bukkit.configuration.file.FileConfiguration;

public record GlobalConfig(
        int maxMillisPerTick,
        int instanceSlotSpacing,
        int schedulerCheckSeconds,
        String fallbackWorld,
        String worldPrefix,
        int partyMaxSize,
        int partyInviteTimeoutSeconds,
        boolean bedrockNativeForms,
        String sqliteFile
) {
    public static GlobalConfig from(FileConfiguration cfg) {
        int budget = Math.clamp(cfg.getInt("settings.max-millis-per-tick", 6), 1, 30);
        int spacing = Math.max(128, cfg.getInt("settings.instance-slot-spacing", 512));
        int checkSec = Math.max(5, cfg.getInt("settings.scheduler-check-seconds", 15));
        String fallback = cfg.getString("settings.fallback-world", "world");
        String prefix = cfg.getString("settings.world-prefix", "hollowpath_");
        int partyMax = Math.clamp(cfg.getInt("party.max-size", 4), 2, 16);
        int inviteTimeout = Math.clamp(cfg.getInt("party.invite-timeout-seconds", 60), 10, 300);
        boolean bedrockForms = cfg.getBoolean("bedrock.use-native-forms", true);
        String sqlite = cfg.getString("storage.sqlite-file", "data.db");
        return new GlobalConfig(budget, spacing, checkSec, fallback, prefix, partyMax, inviteTimeout, bedrockForms, sqlite);
    }
}
