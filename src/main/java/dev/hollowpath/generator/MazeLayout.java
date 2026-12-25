package dev.hollowpath.generator;

import java.util.List;

/**
 * Immutable, pure-Java representation of a generated multi-floor procedural maze.
 * Safe to compute on async threads and later materialize into any Minecraft world.
 */
public record MazeLayout(
        long seed,
        int cellsX,
        int cellsZ,
        int floors,
        int corridorWidth,
        int wallHeight,
        boolean ceiling,
        boolean[][][] openEast,   // [floor][x][z] passage from (x,z) to (x+1,z)
        boolean[][][] openSouth,  // [floor][x][z] passage from (x,z) to (x,z+1)
        CellPos startCell,
        CellPos exitCell,
        List<StairLink> stairs,
        List<CellPos> keyCells,
        List<CellPos> lootCells,
        List<WallSegment> shiftableWalls
) {
    public record CellPos(int floor, int x, int z) {}

    public record StairLink(int fromFloor, int x, int z) {}

    /**
     * An internal wall segment between (x,z) and either (x+1,z) [east=true] or (x,z+1) [east=false].
     * Guaranteed not to belong to the spanning tree backbone, so toggling it never breaks solvability.
     */
    public record WallSegment(int floor, int x, int z, boolean east) {}

    public int cellStride() {
        return corridorWidth + 1;
    }

    public int blockWidth() {
        return cellsX * cellStride() + 1;
    }

    public int blockLength() {
        return cellsZ * cellStride() + 1;
    }

    public int floorStrideY() {
        return wallHeight + 1;
    }

    public int totalHeight() {
        return floors * floorStrideY() + (ceiling ? 1 : 0);
    }

    /** Local X coordinate of the center of cell x (relative to maze origin). */
    public int cellCenterLocalX(int cx) {
        return 1 + cx * cellStride() + corridorWidth / 2;
    }

    /** Local Z coordinate of the center of cell z (relative to maze origin). */
    public int cellCenterLocalZ(int cz) {
        return 1 + cz * cellStride() + corridorWidth / 2;
    }

    /** Local Y coordinate of the walkable floor surface for a given floor index. */
    public int floorSurfaceLocalY(int floor) {
        return floor * floorStrideY() + 1;
    }
}
