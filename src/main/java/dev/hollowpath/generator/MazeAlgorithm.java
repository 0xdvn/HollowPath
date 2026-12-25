package dev.hollowpath.generator;

public enum MazeAlgorithm {
    /** Recursive Backtracker: long, winding corridors with fewer branches. */
    DFS,
    /** Randomized Prim's: dense branching with shorter dead-ends. */
    PRIMS,
    /** DFS combined with loop carving (braiding) for multiple routes. */
    BRAIDED
}
