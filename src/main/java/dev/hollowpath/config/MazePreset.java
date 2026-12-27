package dev.hollowpath.config;

import dev.hollowpath.generator.MazeAlgorithm;
import java.util.List;
import java.util.Random;
import org.bukkit.Material;
import org.bukkit.potion.PotionEffectType;

public record MazePreset(
        String id,
        boolean enabled,
        String displayName,
        String description,
        Material icon,
        String worldName,
        MazeMode mode,
        int maxPlayers,
        int autoResetMinutes,
        GeneratorSettings generator,
        BlockPalette palette,
        ShiftingSettings shifting,
        AtmosphereSettings atmosphere,
        WorldRules worldRules,
        LootTable loot,
        RewardSettings rewards
) {
    public enum MazeMode {
        SHARED,
        INSTANCED
    }

    public record GeneratorSettings(
            MazeAlgorithm algorithm,
            double braidChance,
            int cellsX,
            int cellsZ,
            int floors,
            int corridorWidth,
            int wallHeight,
            boolean ceiling,
            int baseY,
            int keysRequired,
            int lootChests
    ) {
        public int blockWidth() {
            return cellsX * (corridorWidth + 1) + 1;
        }

        public int blockLength() {
            return cellsZ * (corridorWidth + 1) + 1;
        }

        public int floorHeight() {
            return wallHeight + 1; // floor layer + wallHeight air/wall layers
        }

        public int totalHeight() {
            return floors * floorHeight() + (ceiling ? 1 : 0);
        }
    }

    public record WeightedMaterial(Material material, int weight) {}

    public record BlockPalette(
            List<WeightedMaterial> floor,
            List<WeightedMaterial> wall,
            List<WeightedMaterial> wallBase,
            List<WeightedMaterial> ceiling,
            Material accentLight,
            Material startBlock,
            Material exitBlock,
            Material keyPedestal,
            Material stairBlock
    ) {
        public static Material pick(List<WeightedMaterial> pool, Random rng, Material fallback) {
            if (pool == null || pool.isEmpty()) return fallback;
            int total = 0;
            for (WeightedMaterial wm : pool) total += Math.max(1, wm.weight());
            int roll = rng.nextInt(total);
            int acc = 0;
            for (WeightedMaterial wm : pool) {
                acc += Math.max(1, wm.weight());
                if (roll < acc) return wm.material();
            }
            return pool.getFirst().material();
        }
    }

    public record ShiftingSettings(
            boolean enabled,
            int intervalSeconds,
            int segmentsPerShift
    ) {}

    public record AtmosphereSettings(
            boolean exitGate,
            int keyProximityRadius,
            boolean exitBeaconParticles,
            String ambientSoundKey,
            int ambientIntervalSeconds,
            float ambientVolume,
            float ambientPitch
    ) {}

    public record EffectSpec(PotionEffectType type, int amplifier) {}

    public record WorldRules(
            long time,
            boolean lockTime,
            boolean weatherClear,
            boolean pvp,
            boolean fallDamage,
            boolean hunger,
            List<EffectSpec> effects
    ) {}

    public record LootEntry(Material material, int minAmount, int maxAmount, int weight) {}

    public record LootTable(int minItems, int maxItems, List<LootEntry> entries) {}

    public record RewardSettings(List<String> commands) {}
}
