package dev.hollowpath.generator;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Pure-Java procedural 3D maze generator.
 * Produces guaranteed-solvable multi-floor layouts with special rooms and mathematically safe shifting walls.
 */
public final class MazeGenerator {

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private MazeGenerator() {}

    public static MazeLayout generate(
            long seed,
            MazeAlgorithm algorithm,
            double braidChance,
            int cellsX,
            int cellsZ,
            int floors,
            int corridorWidth,
            int wallHeight,
            boolean ceiling,
            int keysRequired,
            int lootChests
    ) {
        Random rng = new Random(seed);

        boolean[][][] openEast = new boolean[floors][cellsX][cellsZ];
        boolean[][][] openSouth = new boolean[floors][cellsX][cellsZ];
        boolean[][][] backboneEast = new boolean[floors][cellsX][cellsZ];
        boolean[][][] backboneSouth = new boolean[floors][cellsX][cellsZ];

        // 1. Carve spanning tree per floor
        for (int f = 0; f < floors; f++) {
            if (algorithm == MazeAlgorithm.PRIMS) {
                carvePrims(f, cellsX, cellsZ, rng, openEast, openSouth, backboneEast, backboneSouth);
            } else {
                carveDfs(f, cellsX, cellsZ, rng, openEast, openSouth, backboneEast, backboneSouth);
            }
        }

        // 2. Determine Start, Staircases between floors, and Exit using BFS farthest-cell search
        MazeLayout.CellPos startCell = new MazeLayout.CellPos(0, 0, 0);
        List<MazeLayout.StairLink> stairs = new ArrayList<>();
        Set<MazeLayout.CellPos> reserved = new HashSet<>();
        reserved.add(startCell);

        int entryX = 0;
        int entryZ = 0;
        for (int f = 0; f < floors - 1; f++) {
            int[] farthest = findFarthestCell(f, entryX, entryZ, cellsX, cellsZ, openEast, openSouth, reserved);
            int sx = farthest[0];
            int sz = farthest[1];
            stairs.add(new MazeLayout.StairLink(f, sx, sz));
            reserved.add(new MazeLayout.CellPos(f, sx, sz));
            reserved.add(new MazeLayout.CellPos(f + 1, sx, sz));
            entryX = sx;
            entryZ = sz;
        }

        int[] exitCoord = findFarthestCell(floors - 1, entryX, entryZ, cellsX, cellsZ, openEast, openSouth, reserved);
        MazeLayout.CellPos exitCell = new MazeLayout.CellPos(floors - 1, exitCoord[0], exitCoord[1]);
        reserved.add(exitCell);

        // 3. Apply braiding (carve extra loops) — these edges are NOT in backbone
        double effectiveBraid = algorithm == MazeAlgorithm.BRAIDED ? Math.max(0.10, braidChance) : braidChance;
        if (effectiveBraid > 0.0) {
            for (int f = 0; f < floors; f++) {
                for (int x = 0; x < cellsX; x++) {
                    for (int z = 0; z < cellsZ; z++) {
                        if (x + 1 < cellsX && !openEast[f][x][z] && rng.nextDouble() < effectiveBraid) {
                            openEast[f][x][z] = true;
                        }
                        if (z + 1 < cellsZ && !openSouth[f][x][z] && rng.nextDouble() < effectiveBraid) {
                            openSouth[f][x][z] = true;
                        }
                    }
                }
            }
        }

        // 4. Collect candidate cells (prefer dead-ends first, then general cells) for keys & loot
        List<MazeLayout.CellPos> deadEnds = new ArrayList<>();
        List<MazeLayout.CellPos> others = new ArrayList<>();
        for (int f = 0; f < floors; f++) {
            for (int x = 0; x < cellsX; x++) {
                for (int z = 0; z < cellsZ; z++) {
                    MazeLayout.CellPos pos = new MazeLayout.CellPos(f, x, z);
                    if (reserved.contains(pos)) continue;
                    int deg = cellDegree(f, x, z, cellsX, cellsZ, openEast, openSouth);
                    if (deg <= 1) {
                        deadEnds.add(pos);
                    } else {
                        others.add(pos);
                    }
                }
            }
        }
        Collections.shuffle(deadEnds, rng);
        Collections.shuffle(others, rng);
        List<MazeLayout.CellPos> candidates = new ArrayList<>(deadEnds.size() + others.size());
        candidates.addAll(deadEnds);
        candidates.addAll(others);

        List<MazeLayout.CellPos> keyCells = new ArrayList<>();
        int idx = 0;
        while (keyCells.size() < keysRequired && idx < candidates.size()) {
            MazeLayout.CellPos c = candidates.get(idx++);
            keyCells.add(c);
            reserved.add(c);
        }

        List<MazeLayout.CellPos> lootCells = new ArrayList<>();
        while (lootCells.size() < lootChests && idx < candidates.size()) {
            MazeLayout.CellPos c = candidates.get(idx++);
            lootCells.add(c);
            reserved.add(c);
        }

        // 5. Collect shiftable walls (internal edges NOT in the spanning tree backbone)
        // Because the spanning tree remains open at all times, toggling these never traps a player.
        List<MazeLayout.WallSegment> shiftable = new ArrayList<>();
        for (int f = 0; f < floors; f++) {
            for (int x = 0; x < cellsX; x++) {
                for (int z = 0; z < cellsZ; z++) {
                    if (x + 1 < cellsX && !backboneEast[f][x][z]) {
                        shiftable.add(new MazeLayout.WallSegment(f, x, z, true));
                    }
                    if (z + 1 < cellsZ && !backboneSouth[f][x][z]) {
                        shiftable.add(new MazeLayout.WallSegment(f, x, z, false));
                    }
                }
            }
        }
        Collections.shuffle(shiftable, rng);

        return new MazeLayout(
                seed, cellsX, cellsZ, floors, corridorWidth, wallHeight, ceiling,
                openEast, openSouth, startCell, exitCell,
                List.copyOf(stairs), List.copyOf(keyCells), List.copyOf(lootCells), List.copyOf(shiftable)
        );
    }

    private static void carveDfs(
            int floor, int w, int h, Random rng,
            boolean[][][] openEast, boolean[][][] openSouth,
            boolean[][][] backEast, boolean[][][] backSouth
    ) {
        boolean[][] visited = new boolean[w][h];
        ArrayDeque<int[]> stack = new ArrayDeque<>();
        int startX = rng.nextInt(w);
        int startZ = rng.nextInt(h);
        visited[startX][startZ] = true;
        stack.push(new int[]{startX, startZ});

        while (!stack.isEmpty()) {
            int[] cur = stack.peek();
            int cx = cur[0], cz = cur[1];
            List<int[]> neighbors = new ArrayList<>(4);
            for (int[] d : DIRS) {
                int nx = cx + d[0], nz = cz + d[1];
                if (nx >= 0 && nx < w && nz >= 0 && nz < h && !visited[nx][nz]) {
                    neighbors.add(new int[]{nx, nz});
                }
            }
            if (neighbors.isEmpty()) {
                stack.pop();
            } else {
                int[] next = neighbors.get(rng.nextInt(neighbors.size()));
                openEdge(floor, cx, cz, next[0], next[1], openEast, openSouth, backEast, backSouth);
                visited[next[0]][next[1]] = true;
                stack.push(next);
            }
        }
    }

    private static void carvePrims(
            int floor, int w, int h, Random rng,
            boolean[][][] openEast, boolean[][][] openSouth,
            boolean[][][] backEast, boolean[][][] backSouth
    ) {
        boolean[][] inMaze = new boolean[w][h];
        List<int[]> frontier = new ArrayList<>(); // {fromX, fromZ, toX, toZ}
        int sx = rng.nextInt(w);
        int sz = rng.nextInt(h);
        inMaze[sx][sz] = true;
        addFrontier(sx, sz, w, h, inMaze, frontier);

        while (!frontier.isEmpty()) {
            int pick = rng.nextInt(frontier.size());
            int[] edge = frontier.remove(pick);
            int tx = edge[2], tz = edge[3];
            if (inMaze[tx][tz]) continue;
            openEdge(floor, edge[0], edge[1], tx, tz, openEast, openSouth, backEast, backSouth);
            inMaze[tx][tz] = true;
            addFrontier(tx, tz, w, h, inMaze, frontier);
        }
    }

    private static void addFrontier(int x, int z, int w, int h, boolean[][] inMaze, List<int[]> frontier) {
        for (int[] d : DIRS) {
            int nx = x + d[0], nz = z + d[1];
            if (nx >= 0 && nx < w && nz >= 0 && nz < h && !inMaze[nx][nz]) {
                frontier.add(new int[]{x, z, nx, nz});
            }
        }
    }

    private static void openEdge(
            int f, int x1, int z1, int x2, int z2,
            boolean[][][] openEast, boolean[][][] openSouth,
            boolean[][][] backEast, boolean[][][] backSouth
    ) {
        if (x2 == x1 + 1) {
            openEast[f][x1][z1] = true;
            backEast[f][x1][z1] = true;
        } else if (x1 == x2 + 1) {
            openEast[f][x2][z2] = true;
            backEast[f][x2][z2] = true;
        } else if (z2 == z1 + 1) {
            openSouth[f][x1][z1] = true;
            backSouth[f][x1][z1] = true;
        } else if (z1 == z2 + 1) {
            openSouth[f][x2][z2] = true;
            backSouth[f][x2][z2] = true;
        }
    }

    private static int[] findFarthestCell(
            int f, int startX, int startZ, int w, int h,
            boolean[][][] openEast, boolean[][][] openSouth,
            Set<MazeLayout.CellPos> reserved
    ) {
        boolean[][] visited = new boolean[w][h];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(new int[]{startX, startZ});
        visited[startX][startZ] = true;

        int[] best = {w - 1, h - 1};
        while (!queue.isEmpty()) {
            int[] cur = queue.poll();
            int x = cur[0], z = cur[1];
            if (!reserved.contains(new MazeLayout.CellPos(f, x, z))) {
                best = cur;
            }
            if (x + 1 < w && openEast[f][x][z] && !visited[x + 1][z]) {
                visited[x + 1][z] = true;
                queue.add(new int[]{x + 1, z});
            }
            if (x - 1 >= 0 && openEast[f][x - 1][z] && !visited[x - 1][z]) {
                visited[x - 1][z] = true;
                queue.add(new int[]{x - 1, z});
            }
            if (z + 1 < h && openSouth[f][x][z] && !visited[x][z + 1]) {
                visited[x][z + 1] = true;
                queue.add(new int[]{x, z + 1});
            }
            if (z - 1 >= 0 && openSouth[f][x][z - 1] && !visited[x][z - 1]) {
                visited[x][z - 1] = true;
                queue.add(new int[]{x, z - 1});
            }
        }
        return best;
    }

    private static int cellDegree(int f, int x, int z, int w, int h, boolean[][][] openEast, boolean[][][] openSouth) {
        int deg = 0;
        if (x + 1 < w && openEast[f][x][z]) deg++;
        if (x - 1 >= 0 && openEast[f][x - 1][z]) deg++;
        if (z + 1 < h && openSouth[f][x][z]) deg++;
        if (z - 1 >= 0 && openSouth[f][x][z - 1]) deg++;
        return deg;
    }
}
