package dev.hollowpath.world;

import dev.hollowpath.config.MazePreset;
import dev.hollowpath.generator.MazeLayout;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * Materializes or clears a MazeLayout inside a Minecraft world using a strict
 * per-tick millisecond budget so TPS remains smooth even for large mazes.
 */
public final class TickBudgetedPlacer {

    public record BlockOp(int x, int y, int z, Material material, boolean chest, boolean lever, BlockFace ladderFace) {}

    public record BuildResult(long elapsedMillis, int blocksPlaced, List<BlockPos> keyLeverBlocks, BlockPos exitPadBlock) {}

    public record BlockPos(int x, int y, int z) {}

    private final Plugin plugin;

    public TickBudgetedPlacer(Plugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Precomputes all block operations on an async thread (pure data, no Bukkit world writes).
     */
    public PreparedBuild prepareBuild(MazeLayout layout, MazePreset preset, int originX, int originY, int originZ) {
        Random rng = new Random(layout.seed() ^ 0x9E3779B97F4A7C15L);
        MazePreset.BlockPalette pal = preset.palette();

        int stride = layout.cellStride();
        int bw = layout.blockWidth();
        int bl = layout.blockLength();
        int cw = layout.corridorWidth();
        int wh = layout.wallHeight();
        int fStride = layout.floorStrideY();

        Set<MazeLayout.CellPos> stairFrom = new HashSet<>();
        Set<MazeLayout.CellPos> stairTo = new HashSet<>();
        for (MazeLayout.StairLink link : layout.stairs()) {
            stairFrom.add(new MazeLayout.CellPos(link.fromFloor(), link.x(), link.z()));
            stairTo.add(new MazeLayout.CellPos(link.fromFloor() + 1, link.x(), link.z()));
        }

        List<BlockOp> ops = new ArrayList<>(bw * bl * layout.totalHeight());

        for (int f = 0; f < layout.floors(); f++) {
            int floorY = originY + f * fStride;

            // 1. Floor layer
            for (int lx = 0; lx < bw; lx++) {
                for (int lz = 0; lz < bl; lz++) {
                    Material floorMat = MazePreset.BlockPalette.pick(pal.floor(), rng, Material.STONE_BRICKS);
                    ops.add(new BlockOp(originX + lx, floorY, originZ + lz, floorMat, false, false, null));
                }
            }

            // 2. Wall grid (true = solid wall, false = air corridor)
            boolean[][] solid = new boolean[bw][bl];
            for (int lx = 0; lx < bw; lx++) {
                for (int lz = 0; lz < bl; lz++) {
                    solid[lx][lz] = true;
                }
            }

            // Carve cells and open passages
            for (int cx = 0; cx < layout.cellsX(); cx++) {
                for (int cz = 0; cz < layout.cellsZ(); cz++) {
                    int baseLx = 1 + cx * stride;
                    int baseLz = 1 + cz * stride;
                    for (int dx = 0; dx < cw; dx++) {
                        for (int dz = 0; dz < cw; dz++) {
                            solid[baseLx + dx][baseLz + dz] = false;
                        }
                    }
                    if (cx + 1 < layout.cellsX() && layout.openEast()[f][cx][cz]) {
                        int wallLx = baseLx + cw;
                        for (int dz = 0; dz < cw; dz++) {
                            solid[wallLx][baseLz + dz] = false;
                        }
                    }
                    if (cz + 1 < layout.cellsZ() && layout.openSouth()[f][cx][cz]) {
                        int wallLz = baseLz + cw;
                        for (int dx = 0; dx < cw; dx++) {
                            solid[baseLx + dx][wallLz] = false;
                        }
                    }
                }
            }

            // Emit wall and air ops for this floor
            for (int lx = 0; lx < bw; lx++) {
                for (int lz = 0; lz < bl; lz++) {
                    boolean isSolid = solid[lx][lz];
                    for (int dy = 1; dy <= wh; dy++) {
                        Material mat;
                        if (!isSolid) {
                            mat = Material.AIR;
                        } else if (dy == 1) {
                            mat = MazePreset.BlockPalette.pick(pal.wallBase(), rng, Material.COBBLESTONE);
                        } else {
                            mat = MazePreset.BlockPalette.pick(pal.wall(), rng, Material.STONE_BRICKS);
                        }
                        ops.add(new BlockOp(originX + lx, floorY + dy, originZ + lz, mat, false, false, null));
                    }
                }
            }

            // 3. Accent lights: on top of wall pillars when open-sky, or ceiling-mounted when enclosed
            if (pal.accentLight() != null && pal.accentLight().isBlock() && wh >= 3) {
                for (int cx = 0; cx < layout.cellsX(); cx += 2) {
                    for (int cz = 0; cz < layout.cellsZ(); cz += 2) {
                        if (layout.ceiling()) {
                            int lx = 1 + cx * stride;
                            int lz = 1 + cz * stride;
                            ops.add(new BlockOp(originX + lx, floorY + wh, originZ + lz, pal.accentLight(), false, false, null));
                        } else {
                            int wx = cx * stride;
                            int wz = cz * stride;
                            ops.add(new BlockOp(originX + wx, floorY + wh + 1, originZ + wz, pal.accentLight(), false, false, null));
                        }
                    }
                }
            }

            // 4. Staircase shafts connecting floor f -> f+1 (clean ladder pillar + ceiling opening)
            for (MazeLayout.StairLink link : layout.stairs()) {
                if (link.fromFloor() == f) {
                    int centerX = originX + layout.cellCenterLocalX(link.x());
                    int centerZ = originZ + layout.cellCenterLocalZ(link.z());
                    // Pillar on (centerX, centerZ) and ladders on (centerX, centerZ - 1) facing NORTH
                    int ladderZ = centerZ - 1;
                    for (int dy = 1; dy <= fStride; dy++) {
                        Material pillarMat = MazePreset.BlockPalette.pick(pal.wallBase(), rng, Material.STONE_BRICKS);
                        ops.add(new BlockOp(centerX, floorY + dy, centerZ, pillarMat, false, false, null));
                        ops.add(new BlockOp(centerX, floorY + dy, ladderZ, Material.LADDER, false, false, BlockFace.NORTH));
                    }
                }
                if (link.fromFloor() + 1 == f) {
                    // Open the floor above the ladder shaft so player steps out cleanly onto floor f
                    int centerX = originX + layout.cellCenterLocalX(link.x());
                    int ladderZ = originZ + layout.cellCenterLocalZ(link.z()) - 1;
                    ops.add(new BlockOp(centerX, floorY, ladderZ, Material.LADDER, false, false, BlockFace.NORTH));
                }
            }
        }

        // 5. Optional top ceiling
        if (layout.ceiling()) {
            int topY = originY + layout.floors() * fStride;
            for (int lx = 0; lx < bw; lx++) {
                for (int lz = 0; lz < bl; lz++) {
                    Material ceilMat = MazePreset.BlockPalette.pick(pal.ceiling(), rng, Material.STONE);
                    ops.add(new BlockOp(originX + lx, topY, originZ + lz, ceilMat, false, false, null));
                }
            }
        }

        // 6. Special markers: Start pad, Exit pad, Key pedestals + levers, Loot chests
        MazeLayout.CellPos start = layout.startCell();
        int startX = originX + layout.cellCenterLocalX(start.x());
        int startY = originY + start.floor() * fStride;
        int startZ = originZ + layout.cellCenterLocalZ(start.z());
        ops.add(new BlockOp(startX, startY, startZ, pal.startBlock(), false, false, null));

        MazeLayout.CellPos exit = layout.exitCell();
        int exitX = originX + layout.cellCenterLocalX(exit.x());
        int exitY = originY + exit.floor() * fStride;
        int exitZ = originZ + layout.cellCenterLocalZ(exit.z());
        ops.add(new BlockOp(exitX, exitY, exitZ, pal.exitBlock(), false, false, null));
        BlockPos exitPadBlock = new BlockPos(exitX, exitY, exitZ);

        // Physical locked Exit Gate for INSTANCED mazes (SHARED uses per-player virtual gate)
        if (preset.mode() == MazePreset.MazeMode.INSTANCED
                && preset.atmosphere().exitGate()
                && !layout.keyCells().isEmpty()) {
            ops.add(new BlockOp(exitX, exitY + 1, exitZ, Material.IRON_BARS, false, false, null));
            ops.add(new BlockOp(exitX, exitY + 2, exitZ, Material.IRON_BARS, false, false, null));
        }

        List<BlockPos> keyLeverBlocks = new ArrayList<>();
        for (MazeLayout.CellPos kc : layout.keyCells()) {
            int kx = originX + layout.cellCenterLocalX(kc.x());
            int ky = originY + kc.floor() * fStride;
            int kz = originZ + layout.cellCenterLocalZ(kc.z());
            ops.add(new BlockOp(kx, ky + 1, kz, pal.keyPedestal(), false, false, null));
            ops.add(new BlockOp(kx, ky + 2, kz, Material.LEVER, false, true, null));
            keyLeverBlocks.add(new BlockPos(kx, ky + 2, kz));
        }

        for (MazeLayout.CellPos lc : layout.lootCells()) {
            int lx = originX + layout.cellCenterLocalX(lc.x());
            int ly = originY + lc.floor() * fStride;
            int lz = originZ + layout.cellCenterLocalZ(lc.z());
            ops.add(new BlockOp(lx, ly + 1, lz, Material.CHEST, true, false, null));
        }

        // Deduplicate by coordinate (later special ops override earlier floor/air ops) & sort by chunk for cache locality
        Map<Long, BlockOp> dedup = new HashMap<>(ops.size());
        for (BlockOp op : ops) {
            dedup.put(packPos(op.x(), op.y(), op.z()), op);
        }
        List<BlockOp> finalOps = new ArrayList<>(dedup.values());
        finalOps.sort(Comparator
                .comparingInt((BlockOp o) -> o.x() >> 4)
                .thenComparingInt(o -> o.z() >> 4)
                .thenComparingInt(BlockOp::y));

        return new PreparedBuild(finalOps, List.copyOf(keyLeverBlocks), exitPadBlock);
    }

    public record PreparedBuild(List<BlockOp> ops, List<BlockPos> keyLeverBlocks, BlockPos exitPadBlock) {}

    public ScheduledTask executeBuild(
            World world,
            PreparedBuild prepared,
            MazePreset preset,
            int maxMillisPerTick,
            Consumer<Integer> progressPercentCallback,
            Consumer<BuildResult> onComplete
    ) {
        List<BlockOp> ops = prepared.ops();
        int total = ops.size();
        long startNanos = System.nanoTime();
        AtomicInteger cursor = new AtomicInteger(0);
        Random lootRng = new Random();
        long budgetNanos = Math.max(1, maxMillisPerTick) * 1_000_000L;

        return Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
            long tickStart = System.nanoTime();
            int i = cursor.get();
            while (i < total) {
                BlockOp op = ops.get(i++);
                Block block = world.getBlockAt(op.x(), op.y(), op.z());
                if (op.ladderFace() != null) {
                    BlockData bd = Bukkit.createBlockData(Material.LADDER);
                    if (bd instanceof Directional dir) {
                        dir.setFacing(op.ladderFace());
                    }
                    block.setBlockData(bd, false);
                } else if (op.lever()) {
                    BlockData bd = Bukkit.createBlockData(Material.LEVER);
                    if (bd instanceof Switch sw) {
                        sw.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
                        sw.setPowered(false);
                    }
                    block.setBlockData(bd, false);
                } else {
                    block.setType(op.material(), false);
                    if (op.chest() && block.getState() instanceof Chest chest) {
                        populateLoot(chest.getBlockInventory(), preset.loot(), lootRng);
                    }
                }

                if ((i & 63) == 0 && (System.nanoTime() - tickStart) >= budgetNanos) {
                    break;
                }
            }
            cursor.set(i);

            if (progressPercentCallback != null && total > 0) {
                progressPercentCallback.accept((int) ((i * 100L) / total));
            }

            if (i >= total) {
                task.cancel();
                long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
                if (onComplete != null) {
                    onComplete.accept(new BuildResult(elapsedMs, total, prepared.keyLeverBlocks(), prepared.exitPadBlock()));
                }
            }
        }, 1L, 1L);
    }

    /**
     * Clears an entire maze bounding box back to AIR using the same per-tick budget.
     */
    public ScheduledTask clearRegion(World world, int originX, int originY, int originZ, int width, int height, int length, int maxMillisPerTick, Runnable onComplete) {
        List<BlockPos> positions = new ArrayList<>(width * height * length);
        for (int x = 0; x < width; x++) {
            for (int z = 0; z < length; z++) {
                for (int y = height - 1; y >= 0; y--) {
                    positions.add(new BlockPos(originX + x, originY + y, originZ + z));
                }
            }
        }
        int total = positions.size();
        AtomicInteger cursor = new AtomicInteger(0);
        long budgetNanos = Math.max(1, maxMillisPerTick) * 1_000_000L;

        return Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
            long tickStart = System.nanoTime();
            int i = cursor.get();
            while (i < total) {
                BlockPos p = positions.get(i++);
                Block b = world.getBlockAt(p.x(), p.y(), p.z());
                if (!b.getType().isAir()) {
                    b.setType(Material.AIR, false);
                }
                if ((i & 63) == 0 && (System.nanoTime() - tickStart) >= budgetNanos) {
                    break;
                }
            }
            cursor.set(i);
            if (i >= total) {
                task.cancel();
                if (onComplete != null) {
                    onComplete.run();
                }
            }
        }, 1L, 1L);
    }

    /**
     * Checks whether any given player location overlaps the wall segment's doorway
     * so Shifting Walls never suffocate or trap a player inside solid blocks.
     */
    public boolean isAnyPlayerNearWall(
            MazeLayout layout,
            int originX, int originY, int originZ,
            MazeLayout.WallSegment seg,
            Iterable<org.bukkit.Location> playerLocations
    ) {
        int stride = layout.cellStride();
        int cw = layout.corridorWidth();
        int wh = layout.wallHeight();
        int floorY = originY + seg.floor() * layout.floorStrideY();
        int baseLx = 1 + seg.x() * stride;
        int baseLz = 1 + seg.z() * stride;

        double minX, maxX, minZ, maxZ;
        if (seg.east()) {
            minX = originX + baseLx + cw - 0.8;
            maxX = originX + baseLx + cw + 1.8;
            minZ = originZ + baseLz - 0.8;
            maxZ = originZ + baseLz + cw + 0.8;
        } else {
            minX = originX + baseLx - 0.8;
            maxX = originX + baseLx + cw + 0.8;
            minZ = originZ + baseLz + cw - 0.8;
            maxZ = originZ + baseLz + cw + 1.8;
        }
        double minY = floorY;
        double maxY = floorY + wh + 1.0;

        for (org.bukkit.Location loc : playerLocations) {
            if (loc == null) continue;
            if (loc.getX() >= minX && loc.getX() <= maxX
                    && loc.getZ() >= minZ && loc.getZ() <= maxZ
                    && loc.getY() >= minY && loc.getY() <= maxY) {
                return true;
            }
        }
        return false;
    }

    /**
     * Toggles a single shiftable wall segment between open (AIR) and closed (palette wall).
     */
    public void setWallSegmentState(World world, MazeLayout layout, MazePreset preset, int originX, int originY, int originZ, MazeLayout.WallSegment seg, boolean open) {
        int stride = layout.cellStride();
        int cw = layout.corridorWidth();
        int wh = layout.wallHeight();
        int floorY = originY + seg.floor() * layout.floorStrideY();
        int baseLx = 1 + seg.x() * stride;
        int baseLz = 1 + seg.z() * stride;
        Random rng = new Random();

        if (seg.east()) {
            int wx = originX + baseLx + cw;
            for (int dz = 0; dz < cw; dz++) {
                int wz = originZ + baseLz + dz;
                for (int dy = 1; dy <= wh; dy++) {
                    Material mat = open ? Material.AIR : (dy == 1
                            ? MazePreset.BlockPalette.pick(preset.palette().wallBase(), rng, Material.COBBLESTONE)
                            : MazePreset.BlockPalette.pick(preset.palette().wall(), rng, Material.STONE_BRICKS));
                    world.getBlockAt(wx, floorY + dy, wz).setType(mat, false);
                }
            }
        } else {
            int wz = originZ + baseLz + cw;
            for (int dx = 0; dx < cw; dx++) {
                int wx = originX + baseLx + dx;
                for (int dy = 1; dy <= wh; dy++) {
                    Material mat = open ? Material.AIR : (dy == 1
                            ? MazePreset.BlockPalette.pick(preset.palette().wallBase(), rng, Material.COBBLESTONE)
                            : MazePreset.BlockPalette.pick(preset.palette().wall(), rng, Material.STONE_BRICKS));
                    world.getBlockAt(wx, floorY + dy, wz).setType(mat, false);
                }
            }
        }
    }

    private void populateLoot(Inventory inv, MazePreset.LootTable table, Random rng) {
        inv.clear();
        if (table == null || table.entries().isEmpty() || table.maxItems() <= 0) {
            return;
        }
        int count = table.minItems() + rng.nextInt(Math.max(1, table.maxItems() - table.minItems() + 1));
        int totalWeight = 0;
        for (MazePreset.LootEntry e : table.entries()) {
            totalWeight += Math.max(1, e.weight());
        }
        for (int k = 0; k < count; k++) {
            int roll = rng.nextInt(totalWeight);
            int acc = 0;
            MazePreset.LootEntry chosen = table.entries().getFirst();
            for (MazePreset.LootEntry e : table.entries()) {
                acc += Math.max(1, e.weight());
                if (roll < acc) {
                    chosen = e;
                    break;
                }
            }
            int amt = chosen.minAmount() + rng.nextInt(Math.max(1, chosen.maxAmount() - chosen.minAmount() + 1));
            int slot = rng.nextInt(inv.getSize());
            inv.setItem(slot, new ItemStack(chosen.material(), amt));
        }
    }

    private static long packPos(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38) | (((long) z & 0x3FFFFFFL) << 12) | ((long) y & 0xFFFL);
    }
}
