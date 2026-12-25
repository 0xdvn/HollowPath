package dev.hollowpath.session;

import dev.hollowpath.config.MazePreset;
import dev.hollowpath.generator.MazeLayout;
import dev.hollowpath.world.TickBudgetedPlacer;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.World;

/**
 * Represents a materialized maze inside a preset's world (either the single SHARED maze
 * at slot 0 or an INSTANCED maze at a dedicated slot offset).
 */
public final class MazeInstance {

    private volatile MazePreset preset;
    private final World world;
    private final int slotIndex;
    private final int originX;
    private final int originY;
    private final int originZ;

    private volatile MazeLayout layout;
    private volatile boolean generating;
    private volatile int generationPercent;
    private volatile List<TickBudgetedPlacer.BlockPos> keyLeverBlocks = List.of();
    private volatile TickBudgetedPlacer.BlockPos exitPadBlock;
    private volatile long nextResetEpochSec;
    private volatile long lastShiftEpochSec;
    private volatile boolean completed;

    private final Map<MazeLayout.WallSegment, Boolean> wallOpenState = new HashMap<>();
    private final Set<UUID> occupants = ConcurrentHashMap.newKeySet();

    public MazeInstance(MazePreset preset, World world, int slotIndex, int originX, int originY, int originZ) {
        this.preset = preset;
        this.world = world;
        this.slotIndex = slotIndex;
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        this.lastShiftEpochSec = System.currentTimeMillis() / 1000L;
    }

    public MazePreset preset() { return preset; }
    public void updatePreset(MazePreset preset) { this.preset = preset; }
    public boolean isCompleted() { return completed; }
    public void setCompleted(boolean completed) { this.completed = completed; }
    public World world() { return world; }
    public int slotIndex() { return slotIndex; }
    public int originX() { return originX; }
    public int originY() { return originY; }
    public int originZ() { return originZ; }

    public MazeLayout layout() { return layout; }
    public void setLayout(MazeLayout layout) {
        this.layout = layout;
        this.wallOpenState.clear();
        if (layout != null) {
            for (MazeLayout.WallSegment seg : layout.shiftableWalls()) {
                boolean open = seg.east()
                        ? layout.openEast()[seg.floor()][seg.x()][seg.z()]
                        : layout.openSouth()[seg.floor()][seg.x()][seg.z()];
                wallOpenState.put(seg, open);
            }
        }
    }

    public boolean isGenerating() { return generating; }
    public void setGenerating(boolean generating) { this.generating = generating; }

    public int generationPercent() { return generationPercent; }
    public void setGenerationPercent(int pct) { this.generationPercent = pct; }

    public List<TickBudgetedPlacer.BlockPos> keyLeverBlocks() { return keyLeverBlocks; }
    public void setKeyLeverBlocks(List<TickBudgetedPlacer.BlockPos> blocks) { this.keyLeverBlocks = blocks; }

    public TickBudgetedPlacer.BlockPos exitPadBlock() { return exitPadBlock; }
    public void setExitPadBlock(TickBudgetedPlacer.BlockPos pos) { this.exitPadBlock = pos; }

    public long nextResetEpochSec() { return nextResetEpochSec; }
    public void setNextResetEpochSec(long epochSec) { this.nextResetEpochSec = epochSec; }

    public long lastShiftEpochSec() { return lastShiftEpochSec; }
    public void setLastShiftEpochSec(long epochSec) { this.lastShiftEpochSec = epochSec; }

    public Map<MazeLayout.WallSegment, Boolean> wallOpenState() { return wallOpenState; }

    public Set<UUID> occupants() { return Collections.unmodifiableSet(occupants); }
    public void addOccupant(UUID uuid) { occupants.add(uuid); }
    public void removeOccupant(UUID uuid) { occupants.remove(uuid); }
    public int occupantCount() { return occupants.size(); }

    public Location spawnLocation() {
        MazeLayout l = this.layout;
        if (l == null) {
            return new Location(world, originX + 2.5, originY + 1.0, originZ + 2.5);
        }
        MazeLayout.CellPos s = l.startCell();
        double x = originX + l.cellCenterLocalX(s.x()) + 0.5;
        double y = originY + l.floorSurfaceLocalY(s.floor());
        double z = originZ + l.cellCenterLocalZ(s.z()) + 0.5;
        return new Location(world, x, y, z);
    }

    public boolean isExitPad(int bx, int by, int bz) {
        TickBudgetedPlacer.BlockPos ep = this.exitPadBlock;
        return ep != null && ep.x() == bx && ep.y() == by && ep.z() == bz;
    }

    public int indexOfKeyLever(int bx, int by, int bz) {
        List<TickBudgetedPlacer.BlockPos> keys = this.keyLeverBlocks;
        for (int i = 0; i < keys.size(); i++) {
            TickBudgetedPlacer.BlockPos k = keys.get(i);
            if (k.x() == bx && k.y() == by && k.z() == bz) {
                return i;
            }
        }
        return -1;
    }
}
