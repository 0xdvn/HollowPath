package dev.hollowpath.generator;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MazeGeneratorTest {

    @Test
    void generatesConnectedMultiFloorMazeForAllAlgorithms() {
        for (MazeAlgorithm algo : MazeAlgorithm.values()) {
            MazeLayout layout = MazeGenerator.generate(
                    123456L, algo, 0.15,
                    11, 11, 2, 3, 4, true,
                    3, 6
            );

            assertEquals(11, layout.cellsX());
            assertEquals(11, layout.cellsZ());
            assertEquals(2, layout.floors());
            assertEquals(1, layout.stairs().size());
            assertEquals(3, layout.keyCells().size());
            assertEquals(6, layout.lootCells().size());

            // Verify every single cell on every floor is reachable from startCell via corridors + stairs
            Set<MazeLayout.CellPos> reachable = bfsReachable(layout);
            assertEquals(11 * 11 * 2, reachable.size(), "All cells must be reachable for " + algo);
            assertTrue(reachable.contains(layout.exitCell()), "Exit must be reachable for " + algo);
            for (MazeLayout.CellPos key : layout.keyCells()) {
                assertTrue(reachable.contains(key), "Key cell must be reachable for " + algo);
            }
        }
    }

    @Test
    void deterministicForSameSeed() {
        MazeLayout a = MazeGenerator.generate(999L, MazeAlgorithm.BRAIDED, 0.2, 9, 9, 1, 3, 4, false, 2, 4);
        MazeLayout b = MazeGenerator.generate(999L, MazeAlgorithm.BRAIDED, 0.2, 9, 9, 1, 3, 4, false, 2, 4);

        assertEquals(a.exitCell(), b.exitCell());
        assertEquals(a.keyCells(), b.keyCells());
        assertEquals(a.lootCells(), b.lootCells());
        assertEquals(a.shiftableWalls(), b.shiftableWalls());
    }

    @Test
    void closingAllShiftableWallsStillKeepsMazeFullySolvable() {
        MazeLayout layout = MazeGenerator.generate(4242L, MazeAlgorithm.BRAIDED, 0.35, 13, 13, 2, 3, 4, true, 4, 8);
        assertFalse(layout.shiftableWalls().isEmpty(), "Expected non-empty shiftable wall pool");

        // Close EVERY single shiftable wall segment simultaneously
        boolean[][][] eastCopy = copy3d(layout.openEast());
        boolean[][][] southCopy = copy3d(layout.openSouth());
        for (MazeLayout.WallSegment seg : layout.shiftableWalls()) {
            if (seg.east()) {
                eastCopy[seg.floor()][seg.x()][seg.z()] = false;
            } else {
                southCopy[seg.floor()][seg.x()][seg.z()] = false;
            }
        }

        MazeLayout closedLayout = new MazeLayout(
                layout.seed(), layout.cellsX(), layout.cellsZ(), layout.floors(),
                layout.corridorWidth(), layout.wallHeight(), layout.ceiling(),
                eastCopy, southCopy, layout.startCell(), layout.exitCell(),
                layout.stairs(), layout.keyCells(), layout.lootCells(), layout.shiftableWalls()
        );

        Set<MazeLayout.CellPos> reachable = bfsReachable(closedLayout);
        assertEquals(13 * 13 * 2, reachable.size(), "All cells must remain reachable even when all shiftable walls are closed");
        assertTrue(reachable.contains(closedLayout.exitCell()));
        for (MazeLayout.CellPos key : closedLayout.keyCells()) {
            assertTrue(reachable.contains(key));
        }
    }

    private static boolean[][][] copy3d(boolean[][][] src) {
        boolean[][][] dst = new boolean[src.length][][];
        for (int f = 0; f < src.length; f++) {
            dst[f] = new boolean[src[f].length][];
            for (int x = 0; x < src[f].length; x++) {
                dst[f][x] = src[f][x].clone();
            }
        }
        return dst;
    }

    private static Set<MazeLayout.CellPos> bfsReachable(MazeLayout l) {
        Set<MazeLayout.CellPos> visited = new HashSet<>();
        ArrayDeque<MazeLayout.CellPos> q = new ArrayDeque<>();
        q.add(l.startCell());
        visited.add(l.startCell());

        while (!q.isEmpty()) {
            MazeLayout.CellPos c = q.poll();
            int f = c.floor(), x = c.x(), z = c.z();
            if (x + 1 < l.cellsX() && l.openEast()[f][x][z]) tryVisit(new MazeLayout.CellPos(f, x + 1, z), visited, q);
            if (x - 1 >= 0 && l.openEast()[f][x - 1][z]) tryVisit(new MazeLayout.CellPos(f, x - 1, z), visited, q);
            if (z + 1 < l.cellsZ() && l.openSouth()[f][x][z]) tryVisit(new MazeLayout.CellPos(f, x, z + 1), visited, q);
            if (z - 1 >= 0 && l.openSouth()[f][x][z - 1]) tryVisit(new MazeLayout.CellPos(f, x, z - 1), visited, q);

            for (MazeLayout.StairLink s : l.stairs()) {
                if (s.fromFloor() == f && s.x() == x && s.z() == z) {
                    tryVisit(new MazeLayout.CellPos(f + 1, x, z), visited, q);
                } else if (s.fromFloor() + 1 == f && s.x() == x && s.z() == z) {
                    tryVisit(new MazeLayout.CellPos(f - 1, x, z), visited, q);
                }
            }
        }
        return visited;
    }

    private static void tryVisit(MazeLayout.CellPos next, Set<MazeLayout.CellPos> visited, ArrayDeque<MazeLayout.CellPos> q) {
        if (visited.add(next)) {
            q.add(next);
        }
    }
}
