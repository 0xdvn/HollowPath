package dev.hollowpath.world;

import dev.hollowpath.config.MazePreset;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;

/**
 * Creates and manages dedicated void worlds for each configured MazePreset.
 */
public final class MazeWorldManager {

    private final Logger logger;
    private final Map<String, World> worldsByMazeId = new ConcurrentHashMap<>();
    private final Set<String> managedWorldNames = ConcurrentHashMap.newKeySet();

    public MazeWorldManager(Logger logger) {
        this.logger = logger;
    }

    public World ensureWorld(MazePreset preset) {
        String worldName = preset.worldName();
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            logger.info("[HollowPath] Creating/loading maze world '" + worldName + "' for preset '" + preset.id() + "'...");
            WorldCreator creator = new WorldCreator(worldName)
                    .environment(World.Environment.NORMAL)
                    .type(WorldType.FLAT)
                    .generator(new VoidChunkGenerator())
                    .generateStructures(false);
            world = creator.createWorld();
        }
        if (world == null) {
            throw new IllegalStateException("Failed to create maze world: " + worldName);
        }

        applyRules(world, preset);
        worldsByMazeId.put(preset.id(), world);
        managedWorldNames.add(worldName);
        return world;
    }

    public void applyRules(World world, MazePreset preset) {
        MazePreset.WorldRules rules = preset.worldRules();
        world.setTime(rules.time());
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, !rules.lockTime());
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, !rules.weatherClear());
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.DO_FIRE_TICK, false);
        world.setGameRule(GameRule.MOB_GRIEFING, false);
        world.setGameRule(GameRule.KEEP_INVENTORY, true);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setDifficulty(Difficulty.NORMAL);
        world.setPVP(rules.pvp());
        if (rules.weatherClear()) {
            world.setStorm(false);
            world.setThundering(false);
        }
    }

    public World getWorld(String mazeId) {
        return worldsByMazeId.get(mazeId);
    }

    public boolean isMazeWorld(World world) {
        return world != null && managedWorldNames.contains(world.getName());
    }

    public Set<String> managedWorldNames() {
        return Collections.unmodifiableSet(managedWorldNames);
    }
}
