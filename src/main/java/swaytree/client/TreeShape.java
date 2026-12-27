package swaytree.client;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Works out how much each point of a tree moves. Contains no Minecraft code.
 *
 * Movement is worked out at block corners, which neighbouring blocks share, and blended inside each block.
 * Blocks that touch therefore always move together at the point where they touch, so nothing comes loose.
 * Coordinates are relative to the ground block under the trunk, with the trunk starting at y = 1.
 */
public final class TreeShape {
    private static final int TRUNK = -1;
    private static final int UNSET = -2;
    /** Blocks from the trunk at which a branch reaches full sway. */
    private static final float FULL_BRANCH = 6f;
    /** Blocks from the nearest wood at which leaves reach full flutter. */
    private static final float FULL_LEAF = 2f;

    /** Sway of one point: branch movement as a sine and cosine part, then leaf flutter. */
    public record Weights(float branchSin, float branchCos, float leaf) {}

    private final int[] x;
    private final int[] y;
    private final int[] z;
    private final boolean[] wood;
    private final Map<Long, Integer> index = new HashMap<>();
    private final Map<Long, float[]> corners = new HashMap<>();
    /** Branch number per block, or TRUNK. */
    private final int[] branch;
    private final float[] branchDistance;
    private final float[] leafDistance;
    private int branches;
    private int height = 1;

    public TreeShape(int[] x, int[] y, int[] z, boolean[] wood) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.wood = wood;
        int n = x.length;
        branch = new int[n];
        branchDistance = new float[n];
        leafDistance = new float[n];
        Arrays.fill(branch, UNSET);
        for (int i = 0; i < n; i++) {
            index.put(key(x[i], y[i], z[i]), i);
            height = Math.max(height, y[i]);
        }
        findTrunk();
        findBranches();
        attachLeaves();
        buildCorners();
    }

    public int height() {
        return height;
    }

    public int branchCount() {
        return branches;
    }

    public boolean isTrunk(int i) {
        return branch[i] == TRUNK && wood[i];
    }

    /** Blocks along the wood from the trunk, for wood that is part of a branch. */
    public float branchDistance(int i) {
        return branchDistance[i];
    }

    public boolean isWood(int i) {
        return wood[i];
    }

    /** The branch a block moves with, or a negative number if it moves with the trunk. */
    public int branchOf(int i) {
        return branch[i];
    }

    /** Follows the wood upwards one layer at a time, stepping diagonally only where nothing is directly above. */
    private void findTrunk() {
        ArrayDeque<Integer> layer = new ArrayDeque<>();
        Integer start = null;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < x.length; i++) {
            double d = y[i] * 10000.0 + x[i] * x[i] + z[i] * z[i];
            if (wood[i] && d < best) {
                best = d;
                start = i;
            }
        }
        if (start == null) {
            return;
        }
        // Everything joined to the first log on its own layer is the base of the trunk.
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        branch[start] = TRUNK;
        queue.add(start);
        while (!queue.isEmpty()) {
            int i = queue.poll();
            layer.add(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    claimTrunk(x[i] + dx, y[i], z[i] + dz, queue);
                }
            }
        }
        while (!layer.isEmpty()) {
            ArrayDeque<Integer> next = new ArrayDeque<>();
            for (int i : layer) {
                claimTrunk(x[i], y[i] + 1, z[i], next);
            }
            if (next.isEmpty()) {
                for (int i : layer) {
                    for (int dx = -1; dx <= 1 && next.isEmpty(); dx++) {
                        for (int dz = -1; dz <= 1 && next.isEmpty(); dz++) {
                            claimTrunk(x[i] + dx, y[i] + 1, z[i] + dz, next);
                        }
                    }
                }
            }
            layer = next;
        }
    }

    private void claimTrunk(int bx, int by, int bz, ArrayDeque<Integer> out) {
        Integer i = index.get(key(bx, by, bz));
        if (i != null && wood[i] && branch[i] == UNSET) {
            branch[i] = TRUNK;
            out.add(i);
        }
    }

    /** Each group of wood left after removing the trunk is one branch, however much it forks. */
    private void findBranches() {
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < x.length; i++) {
            if (branch[i] == TRUNK) {
                queue.add(i);
            }
        }
        int seed = 0;
        while (true) {
            while (!queue.isEmpty()) {
                int i = queue.poll();
                for (int j : neighbours(i)) {
                    if (wood[j] && branch[j] == UNSET) {
                        // A block touching the trunk starts a branch, then claims the rest of it.
                        branch[j] = branch[i] == TRUNK ? branches++ : branch[i];
                        branchDistance[j] = branchDistance[i] + 1;
                        if (branch[i] == TRUNK) {
                            claimBranch(j);
                        }
                        queue.add(j);
                    }
                }
            }
            // Wood that doesn't touch the rest of the tree becomes its own branch.
            while (seed < x.length && !(wood[seed] && branch[seed] == UNSET)) {
                seed++;
            }
            if (seed == x.length) {
                return;
            }
            branch[seed] = branches++;
            branchDistance[seed] = 1;
            queue.add(seed);
        }
    }

    /** Gives every joined piece of wood the same branch number, then measures distances from the trunk. */
    private void claimBranch(int first) {
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        ArrayDeque<Integer> touching = new ArrayDeque<>();
        Map<Integer, Boolean> seen = new HashMap<>();
        queue.add(first);
        seen.put(first, true);
        while (!queue.isEmpty()) {
            int i = queue.poll();
            boolean touchesTrunk = false;
            for (int j : neighbours(i)) {
                if (branch[j] == TRUNK) {
                    touchesTrunk = true;
                } else if (wood[j] && (branch[j] == UNSET || j == first) && seen.putIfAbsent(j, true) == null) {
                    queue.add(j);
                }
            }
            if (touchesTrunk) {
                touching.add(i);
            }
        }
        int id = branch[first];
        for (int i : touching) {
            branch[i] = id;
            branchDistance[i] = 1;
        }
        queue.addAll(touching);
        while (!queue.isEmpty()) {
            int i = queue.poll();
            for (int j : neighbours(i)) {
                if (wood[j] && branch[j] == UNSET) {
                    branch[j] = id;
                    branchDistance[j] = branchDistance[i] + 1;
                    queue.add(j);
                }
            }
        }
    }

    /** Leaves join whichever wood is closest through the leaves. */
    private void attachLeaves() {
        ArrayDeque<Integer> queue = new ArrayDeque<>();
        for (int i = 0; i < x.length; i++) {
            if (wood[i]) {
                queue.add(i);
            }
        }
        while (!queue.isEmpty()) {
            int i = queue.poll();
            for (int j : neighbours(i)) {
                if (!wood[j] && branch[j] == UNSET) {
                    branch[j] = branch[i];
                    leafDistance[j] = leafDistance[i] + 1;
                    branchDistance[j] = branchDistance[i] + 0.5f;
                    queue.add(j);
                }
            }
        }
        for (int i = 0; i < x.length; i++) {
            if (branch[i] == UNSET) {
                branch[i] = TRUNK;
            }
        }
    }

    private void buildCorners() {
        for (int i = 0; i < x.length; i++) {
            float amount = branch[i] == TRUNK ? 0 : (float) Math.pow(Math.min(1, branchDistance[i] / FULL_BRANCH), 1.2);
            double phase = branch[i] * 2.39996;
            float s = (float) Math.cos(phase) * amount;
            float c = (float) Math.sin(phase) * amount;
            float leaf = wood[i] ? 0 : Math.min(1, leafDistance[i] / FULL_LEAF);
            for (int k = 0; k < 8; k++) {
                // sin, cos, leaf, count, touches trunk, touches wood
                float[] v = corners.computeIfAbsent(
                        key(x[i] + (k & 1), y[i] + (k >> 1 & 1), z[i] + (k >> 2)), unused -> new float[6]);
                v[0] += s;
                v[1] += c;
                v[2] += leaf;
                v[3]++;
                if (wood[i]) {
                    v[5] = 1;
                    if (branch[i] == TRUNK) {
                        v[4] = 1;
                    }
                }
            }
        }
        for (float[] v : corners.values()) {
            v[0] = v[4] > 0 ? 0 : v[0] / v[3];
            v[1] = v[4] > 0 ? 0 : v[1] / v[3];
            v[2] = v[5] > 0 ? 0 : v[2] / v[3];
        }
    }

    /** Sway at a point inside block i, where fx, fy and fz run from 0 to 1 across the block. */
    public Weights weightsAt(int i, float fx, float fy, float fz) {
        fx = Math.max(0, Math.min(1, fx));
        fy = Math.max(0, Math.min(1, fy));
        fz = Math.max(0, Math.min(1, fz));
        float s = 0;
        float c = 0;
        float leaf = 0;
        for (int k = 0; k < 8; k++) {
            float w = ((k & 1) == 1 ? fx : 1 - fx) * ((k >> 1 & 1) == 1 ? fy : 1 - fy) * ((k >> 2) == 1 ? fz : 1 - fz);
            if (w > 0) {
                float[] v = corners.get(key(x[i] + (k & 1), y[i] + (k >> 1 & 1), z[i] + (k >> 2)));
                s += v[0] * w;
                c += v[1] * w;
                leaf += v[2] * w;
            }
        }
        return new Weights(s, c, leaf);
    }

    /** 0 at the bottom of the trunk, 1 at the top of the tree. */
    public float heightWeight(float py) {
        return (float) Math.pow(Math.max(0, (py - 1) / height), 1.8);
    }

    private int[] neighbours(int i) {
        int[] out = new int[26];
        int n = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    Integer j = (dx | dy | dz) == 0 ? null : index.get(key(x[i] + dx, y[i] + dy, z[i] + dz));
                    if (j != null) {
                        out[n++] = j;
                    }
                }
            }
        }
        return Arrays.copyOf(out, n);
    }

    private static long key(int x, int y, int z) {
        return ((long) (x + 0x80000) << 40) | ((long) (y + 0x80000) << 20) | (z + 0x80000);
    }
}
