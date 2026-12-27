package dev.hollowpath.config;

import dev.hollowpath.generator.MazeAlgorithm;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;

public final class MazePresetLoader {

    private static final List<String> DEFAULT_PRESETS = List.of("hedge.yml", "crypt.yml", "backrooms.yml");

    private final Plugin plugin;
    private final Logger logger;

    public MazePresetLoader(Plugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    public Map<String, MazePreset> loadAll(GlobalConfig globalConfig) {
        File dir = new File(plugin.getDataFolder(), "mazes");
        if (!dir.exists()) {
            dir.mkdirs();
            for (String def : DEFAULT_PRESETS) {
                plugin.saveResource("mazes/" + def, false);
            }
        }

        Map<String, MazePreset> result = new LinkedHashMap<>();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".yml"));
        if (files == null) {
            return result;
        }

        java.util.Arrays.sort(files);
        for (File file : files) {
            String id = file.getName().substring(0, file.getName().length() - 4).toLowerCase(Locale.ROOT);
            try {
                MazePreset preset = loadOne(id, YamlConfiguration.loadConfiguration(file), globalConfig);
                result.put(id, preset);
            } catch (Exception ex) {
                logger.warning("Failed to load maze preset '" + file.getName() + "': " + ex.getMessage());
            }
        }
        return result;
    }

    private MazePreset loadOne(String id, YamlConfiguration y, GlobalConfig globalConfig) {
        boolean enabled = y.getBoolean("enabled", true);
        String displayName = y.getString("display-name", "<green>" + id + "</green>");
        String description = y.getString("description", "Procedural maze world.");
        Material icon = parseMaterial(y.getString("icon"), Material.COMPASS);
        String worldName = y.getString("world", globalConfig.worldPrefix() + id);

        MazePreset.MazeMode mode = parseEnum(y.getString("mode"), MazePreset.MazeMode.SHARED, MazePreset.MazeMode.class);
        int maxPlayers = Math.max(1, y.getInt("max-players", 20));
        int autoResetMinutes = Math.max(0, y.getInt("auto-reset-minutes", 180));

        ConfigurationSection g = y.getConfigurationSection("generator");
        MazeAlgorithm algorithm = parseEnum(g != null ? g.getString("algorithm") : null, MazeAlgorithm.BRAIDED, MazeAlgorithm.class);
        double braidChance = Math.clamp(g != null ? g.getDouble("braid-chance", 0.15) : 0.15, 0.0, 0.85);
        int cellsX = Math.clamp(g != null ? g.getInt("cells-x", 13) : 13, 5, 51);
        int cellsZ = Math.clamp(g != null ? g.getInt("cells-z", 13) : 13, 5, 51);
        int floors = Math.clamp(g != null ? g.getInt("floors", 1) : 1, 1, 5);
        int corridorWidth = Math.clamp(g != null ? g.getInt("corridor-width", 3) : 3, 2, 5);
        int wallHeight = Math.clamp(g != null ? g.getInt("wall-height", 4) : 4, 3, 10);
        boolean ceiling = g != null && g.getBoolean("ceiling", false);
        int baseY = Math.clamp(g != null ? g.getInt("base-y", 64) : 64, 0, 200);
        int keysRequired = Math.clamp(g != null ? g.getInt("keys-required", 2) : 2, 0, 12);
        int lootChests = Math.clamp(g != null ? g.getInt("loot-chests", 6) : 6, 0, 64);

        MazePreset.GeneratorSettings gen = new MazePreset.GeneratorSettings(
                algorithm, braidChance, cellsX, cellsZ, floors, corridorWidth, wallHeight, ceiling, baseY, keysRequired, lootChests
        );

        ConfigurationSection p = y.getConfigurationSection("palette");
        MazePreset.BlockPalette palette = new MazePreset.BlockPalette(
                parseWeighted(p != null ? p.getStringList("floor") : List.of(), Material.STONE_BRICKS),
                parseWeighted(p != null ? p.getStringList("wall") : List.of(), Material.COBBLESTONE),
                parseWeighted(p != null ? p.getStringList("wall-base") : List.of(), Material.MOSSY_COBBLESTONE),
                parseWeighted(p != null ? p.getStringList("ceiling") : List.of(), Material.STONE),
                parseMaterial(p != null ? p.getString("accent-light") : null, Material.LANTERN),
                parseMaterial(p != null ? p.getString("start-block") : null, Material.EMERALD_BLOCK),
                parseMaterial(p != null ? p.getString("exit-block") : null, Material.BEACON),
                parseMaterial(p != null ? p.getString("key-pedestal") : null, Material.CHISELED_STONE_BRICKS),
                parseMaterial(p != null ? p.getString("stair-block") : null, Material.STONE_BRICK_STAIRS)
        );

        ConfigurationSection s = y.getConfigurationSection("shifting-walls");
        MazePreset.ShiftingSettings shifting = new MazePreset.ShiftingSettings(
                s != null && s.getBoolean("enabled", false),
                Math.max(15, s != null ? s.getInt("interval-seconds", 90) : 90),
                Math.clamp(s != null ? s.getInt("segments-per-shift", 5) : 5, 1, 30)
        );

        ConfigurationSection atm = y.getConfigurationSection("atmosphere");
        MazePreset.AtmosphereSettings atmosphere = new MazePreset.AtmosphereSettings(
                atm == null || atm.getBoolean("exit-gate", true),
                Math.clamp(atm != null ? atm.getInt("key-proximity-radius", 10) : 10, 0, 32),
                atm == null || atm.getBoolean("exit-beacon-particles", true),
                atm != null ? atm.getString("ambient-sound", "") : "",
                Math.max(5, atm != null ? atm.getInt("ambient-interval-seconds", 25) : 25),
                (float) Math.clamp(atm != null ? atm.getDouble("ambient-volume", 0.45) : 0.45, 0.0, 2.0),
                (float) Math.clamp(atm != null ? atm.getDouble("ambient-pitch", 0.9) : 0.9, 0.5, 2.0)
        );

        ConfigurationSection wr = y.getConfigurationSection("world-rules");
        List<MazePreset.EffectSpec> effects = new ArrayList<>();
        if (wr != null) {
            for (String rawEff : wr.getStringList("effects")) {
                String[] parts = rawEff.split(":");
                NamespacedKey key = NamespacedKey.minecraft(parts[0].trim().toLowerCase(Locale.ROOT));
                PotionEffectType effType = Registry.EFFECT.get(key);
                if (effType != null) {
                    int amp = parts.length > 1 ? parseIntSafe(parts[1], 0) : 0;
                    effects.add(new MazePreset.EffectSpec(effType, Math.max(0, amp)));
                }
            }
        }
        MazePreset.WorldRules rules = new MazePreset.WorldRules(
                wr != null ? wr.getLong("time", 6000L) : 6000L,
                wr == null || wr.getBoolean("lock-time", true),
                wr == null || wr.getBoolean("weather-clear", true),
                wr != null && wr.getBoolean("pvp", false),
                wr != null && wr.getBoolean("fall-damage", false),
                wr != null && wr.getBoolean("hunger", false),
                List.copyOf(effects)
        );

        ConfigurationSection l = y.getConfigurationSection("loot");
        List<MazePreset.LootEntry> lootEntries = new ArrayList<>();
        if (l != null) {
            for (String rawLoot : l.getStringList("items")) {
                String[] parts = rawLoot.split(":");
                Material mat = parseMaterial(parts[0], null);
                if (mat != null && mat.isItem()) {
                    int minA = parts.length > 1 ? Math.max(1, parseIntSafe(parts[1], 1)) : 1;
                    int maxA = parts.length > 2 ? Math.max(minA, parseIntSafe(parts[2], minA)) : minA;
                    int weight = parts.length > 3 ? Math.max(1, parseIntSafe(parts[3], 10)) : 10;
                    lootEntries.add(new MazePreset.LootEntry(mat, minA, maxA, weight));
                }
            }
        }
        int minItems = l != null ? Math.max(0, l.getInt("min-items", 1)) : 1;
        int maxItems = l != null ? Math.max(minItems, l.getInt("max-items", 3)) : 3;
        MazePreset.LootTable loot = new MazePreset.LootTable(minItems, maxItems, List.copyOf(lootEntries));

        List<String> rewardCmds = y.getStringList("rewards.commands");
        MazePreset.RewardSettings rewards = new MazePreset.RewardSettings(List.copyOf(rewardCmds));

        return new MazePreset(
                id, enabled, displayName, description, icon, worldName,
                mode, maxPlayers, autoResetMinutes, gen, palette, shifting, atmosphere, rules, loot, rewards
        );
    }

    private List<MazePreset.WeightedMaterial> parseWeighted(List<String> list, Material fallback) {
        List<MazePreset.WeightedMaterial> out = new ArrayList<>();
        for (String entry : list) {
            String[] parts = entry.split(":");
            Material mat = parseMaterial(parts[0], null);
            if (mat != null && mat.isBlock()) {
                int weight = parts.length > 1 ? Math.max(1, parseIntSafe(parts[1], 10)) : 10;
                out.add(new MazePreset.WeightedMaterial(mat, weight));
            }
        }
        if (out.isEmpty()) {
            out.add(new MazePreset.WeightedMaterial(fallback, 100));
        }
        return List.copyOf(out);
    }

    private Material parseMaterial(String raw, Material fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        Material mat = Material.matchMaterial(raw.trim());
        return mat != null ? mat : fallback;
    }

    private <E extends Enum<E>> E parseEnum(String raw, E fallback, Class<E> type) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return fallback;
        }
    }

    private int parseIntSafe(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }
}
