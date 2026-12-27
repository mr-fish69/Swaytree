package swaytree.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * One animated tree. Its blocks are split into pieces (sections of its height, and branches), and each piece's
 * mesh is sent to the graphics card once. Each frame only the pieces' positions change, which
 * is far cheaper than sending every vertex again.
 */
public final class TreeInstance {
    private static final Direction[] DIRECTIONS = Direction.values();
    private static final int MAX_BRANCHES = 16;
    /** Close-up trees get one section per block layer, up to this many. */
    private static final int MAX_SECTIONS = 48;
    private static final int MEDIUM_SECTIONS = 5;
    private static final int FAR_SECTIONS = 3;
    /** The bottom of the trunk barely moves, so this share of the height is always one section. */
    private static final float BASE_SHARE = 0.3f;
    /** How far in front of a leaf face to look for more canopy, for simple distant trees. */
    private static final int DEEP_CHECK = 3;
    /** Meshes sent to the graphics card in one frame, so walking into a forest doesn't stutter. */
    private static final int UPLOADS_PER_FRAME = 6;
    /** Frames a close-up or medium mesh is kept after it was last drawn. */
    private static final int KEEP_FRAMES = 600;

    /** How much detail to draw a tree with. Shadows always use FAR. */
    public static final int NEAR = 0;
    public static final int MEDIUM = 1;
    public static final int FAR = 2;

    /** One builder shared by every tree. Only used on the render thread. */
    private static BufferBuilder builder;
    private static long uploadFrame = -1;
    private static int uploadsThisFrame;
    /** Counted for /swaytree status. */
    public static long drawCalls;
    public static long drawNanos;

    public final BlockPos root;
    public final int type;
    /** Blocks this tree replaces while it is animated. */
    public final List<BlockPos> positions = new ArrayList<>();
    private final BlockState[] states;
    private final TreeShape shape;
    private SwaySettings.Sway sway;
    private boolean still;

    private record Source(BakedQuad quad, int cell, boolean face, boolean inner, boolean deep, Vec3 offset,
                          RenderType type) {}

    /** A branch that gets its own movement, with the wood and leaves that belong to it. */
    private record Branch(List<Integer> wood, List<Integer> leaves, Vector3f joint, Vector3f direction,
                          float length, float phase, int bottom, int top) {}

    /**
     * A part of the tree that moves as one: a section of the tree's height, or a branch. Each section leans by the
     * amount the wind gives its height and meets the sections above and below exactly, so a tree of any shape
     * bends without coming apart.
     */
    private static final class Piece {
        /** True if only leaves are in it, which flutter a little on top of the wood's movement. */
        final boolean leaves;
        /** Bottom and top heights, counted from the root. A branch spans the heights of its wood. */
        final float bottom;
        final float top;
        /** For a branch: where it meets the trunk, which way it points, and how long it is. Null for a section. */
        final Vector3f joint;
        final Vector3f direction;
        final float length;
        final float phase;
        /** One mesh per render type. */
        VertexBuffer[] buffers;

        Piece(boolean leaves, float bottom, float top) {
            this(leaves, bottom, top, null, null, 0, 0);
        }

        Piece(boolean leaves, float bottom, float top, Vector3f joint, Vector3f direction, float length, float phase) {
            this.leaves = leaves;
            this.bottom = bottom;
            this.top = top;
            this.joint = joint;
            this.direction = direction;
            this.length = length;
            this.phase = phase;
        }
    }

    /** The tree split into pieces at one level of detail, with its meshes once they have been sent. */
    private final class MeshSet {
        final int detail;
        final List<Piece> pieces = new ArrayList<>();
        /** The piece each block belongs to. */
        int[] cellPiece;
        Matrix4f[] matrices;
        boolean built;
        boolean dirty = true;
        long lastUsed;
        double movedTime = Double.NaN;
        float movedFade = -1;

        MeshSet(int detail) {
            this.detail = detail;
        }
    }

    private final MeshSet[] sets = new MeshSet[3];
    private final List<RenderType> types = new ArrayList<>();
    private final Source[] quads;
    private final int vertices;
    /** Resting position of each vertex, relative to the centre of the top of the root. */
    private final float[] px;
    private final float[] py;
    private final float[] pz;
    private final float[] u;
    private final float[] v;
    private final float[] red;
    private final float[] green;
    private final float[] blue;
    private final int[] light;
    /** The frame this tree was last drawn in. */
    public long lastDrawn = -1;
    /** Game ticks when the tree started being animated, and when it began easing back to rest (or -1). */
    public double startedAt;
    public double endingAt = -1;
    private boolean closed;

    private int checkCursor;
    private int lightCursor;

    public TreeInstance(BlockAndTintGetter level, BlockPos root, int type, List<TreeTemplate.Match> blocks,
                        SwaySettings.Sway sway, boolean debug) {
        this.root = root;
        this.type = type;
        this.sway = sway;
        int n = blocks.size();
        int[] x = new int[n];
        int[] y = new int[n];
        int[] z = new int[n];
        boolean[] wood = new boolean[n];
        states = new BlockState[n];
        LongOpenHashSet own = new LongOpenHashSet();
        for (int i = 0; i < n; i++) {
            BlockPos pos = blocks.get(i).pos();
            positions.add(pos);
            own.add(pos.asLong());
            states[i] = level.getBlockState(pos);
            x[i] = pos.getX() - root.getX();
            y[i] = pos.getY() - root.getY();
            z[i] = pos.getZ() - root.getZ();
            wood[i] = blocks.get(i).wood();
        }
        shape = new TreeShape(x, y, z, wood);
        quads = collectQuads(level, own, wood);
        List<Branch> branches = findBranches(x, y, z, wood);
        for (int detail = NEAR; detail <= FAR; detail++) {
            sets[detail] = buildSet(detail, y, wood, branches);
        }
        vertices = quads.length * 4;
        px = new float[vertices];
        py = new float[vertices];
        pz = new float[vertices];
        u = new float[vertices];
        v = new float[vertices];
        red = new float[vertices];
        green = new float[vertices];
        blue = new float[vertices];
        light = new int[vertices];

        for (int q = 0; q < quads.length; q++) {
            Source s = quads[q];
            int[] data = s.quad.getVertices();
            int stride = data.length / 4;
            for (int k = 0; k < 4; k++) {
                int i = q * 4 + k;
                px[i] = x[s.cell] + Float.intBitsToFloat(data[k * stride]) + (float) s.offset.x - 0.5f;
                py[i] = y[s.cell] + Float.intBitsToFloat(data[k * stride + 1]) + (float) s.offset.y - 1f;
                pz[i] = z[s.cell] + Float.intBitsToFloat(data[k * stride + 2]) + (float) s.offset.z - 0.5f;
                u[i] = Float.intBitsToFloat(data[k * stride + 4]);
                v[i] = Float.intBitsToFloat(data[k * stride + 5]);
            }
        }
        for (int q = 0; q < quads.length; q++) {
            updateLight(level, q, debug);
        }
    }

    /**
     * Splits the tree into pieces for one level of detail. Close up, each block layer is a section, wood and
     * leaves move separately, and branches move on their own. Further out there are fewer sections and wood and
     * leaves move together. Far away, and in shadows, branches move with the sections they are in.
     */
    private MeshSet buildSet(int detail, int[] y, boolean[] wood, List<Branch> branches) {
        MeshSet set = new MeshSet(detail);
        int height = shape.height();
        int top = height + 1;
        int base = Math.min(top, 1 + Math.max(1, Math.round(height * BASE_SHARE)));
        List<Integer> bounds = new ArrayList<>();
        bounds.add(1);
        if (detail == FAR) {
            for (int s = 1; s < FAR_SECTIONS; s++) {
                bounds.add(1 + Math.round((float) s * height / FAR_SECTIONS));
            }
        } else {
            // The base barely moves, so it is one section even close up.
            bounds.add(base);
            int count = detail == NEAR ? Math.min(top - base, MAX_SECTIONS) : MEDIUM_SECTIONS;
            for (int s = 1; s < count; s++) {
                bounds.add(base + Math.round((float) s * (top - base) / count));
            }
        }
        bounds.add(top);
        List<Integer> clean = new ArrayList<>();
        for (int b : bounds) {
            if (clean.isEmpty() || b > clean.get(clean.size() - 1)) {
                clean.add(b);
            }
        }
        boolean separateLeaves = detail == NEAR;
        int stride = separateLeaves ? 2 : 1;
        for (int s = 0; s + 1 < clean.size(); s++) {
            set.pieces.add(new Piece(false, clean.get(s), clean.get(s + 1)));
            if (separateLeaves) {
                set.pieces.add(new Piece(true, clean.get(s), clean.get(s + 1)));
            }
        }
        int sections = clean.size() - 1;
        int[] cellPiece = new int[y.length];
        for (int i = 0; i < y.length; i++) {
            int s = 0;
            while (s + 1 < sections && y[i] >= clean.get(s + 1)) {
                s++;
            }
            cellPiece[i] = s * stride + (separateLeaves && !wood[i] ? 1 : 0);
        }
        if (detail != FAR) {
            for (Branch b : branches) {
                int woodPiece = set.pieces.size();
                set.pieces.add(new Piece(false, b.bottom, b.top + 1, b.joint, b.direction, b.length, b.phase));
                int leafPiece = woodPiece;
                if (separateLeaves) {
                    leafPiece = set.pieces.size();
                    set.pieces.add(new Piece(true, b.bottom, b.top + 1, b.joint, b.direction, b.length, b.phase));
                }
                for (int i : b.wood) {
                    cellPiece[i] = woodPiece;
                }
                for (int i : b.leaves) {
                    cellPiece[i] = leafPiece;
                }
            }
        }
        set.cellPiece = cellPiece;
        set.matrices = new Matrix4f[set.pieces.size()];
        for (int i = 0; i < set.matrices.length; i++) {
            set.matrices[i] = new Matrix4f();
        }
        return set;
    }

    /**
     * Finds the larger branches. A branch only moves away from the trunk in proportion to how far it reaches out,
     * so where it meets the trunk it moves exactly as the trunk does.
     */
    private List<Branch> findBranches(int[] x, int[] y, int[] z, boolean[] wood) {
        int n = x.length;
        Map<Long, Integer> index = new HashMap<>();
        int trunkBlocks = 0;
        for (int i = 0; i < n; i++) {
            index.put(BlockPos.asLong(x[i], y[i], z[i]), i);
            if (shape.isTrunk(i)) {
                trunkBlocks++;
            }
        }
        Map<Integer, List<Integer>> byBranch = new HashMap<>();
        for (int i = 0; i < n; i++) {
            if (wood[i] && !shape.isTrunk(i) && shape.branchOf(i) >= 0) {
                byBranch.computeIfAbsent(shape.branchOf(i), unused -> new ArrayList<>()).add(i);
            }
        }
        List<List<Integer>> groups = new ArrayList<>(byBranch.values());
        groups.sort(Comparator.<List<Integer>>comparingInt(List::size).reversed());
        int height = shape.height();
        List<Branch> out = new ArrayList<>();
        for (List<Integer> blocks : groups) {
            if (out.size() >= MAX_BRANCHES || blocks.size() < 2) {
                continue;
            }
            int near = blocks.get(0);
            int far = blocks.get(0);
            int top = Integer.MIN_VALUE;
            int bottom = Integer.MAX_VALUE;
            int hugging = 0;
            for (int i : blocks) {
                if (shape.branchDistance(i) < shape.branchDistance(near)) {
                    near = i;
                }
                if (shape.branchDistance(i) > shape.branchDistance(far)) {
                    far = i;
                }
                top = Math.max(top, y[i]);
                bottom = Math.min(bottom, y[i]);
                if (trunkNeighbour(i, x, y, z, index) >= 0) {
                    hugging++;
                }
            }
            Vector3f joint = new Vector3f(x[near], y[near] - 0.5f, z[near]);
            int trunk = trunkNeighbour(near, x, y, z, index);
            if (trunk >= 0) {
                joint.add(x[trunk], y[trunk] - 0.5f, z[trunk]).mul(0.5f);
            }
            Vector3f direction = new Vector3f(x[far], y[far] - 0.5f, z[far]).sub(joint);
            float length = direction.length();
            // Wood that runs alongside the trunk, or is really part of a leaning trunk, bends with the sections.
            boolean alongside = hugging * 2 > blocks.size();
            boolean trunkLike = blocks.size() > trunkBlocks * 0.6f || (top >= height * 0.8f && length > height * 0.5f);
            if (alongside || trunkLike || length < 1) {
                continue;
            }
            direction.div(length);
            List<Integer> leaves = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                if (!wood[i] && shape.branchOf(i) == shape.branchOf(near)) {
                    leaves.add(i);
                }
            }
            out.add(new Branch(blocks, leaves, joint, direction, length, shape.branchOf(near) * 2.39996f, bottom, top));
        }
        return out;
    }

    /** A trunk block touching this one, or -1. */
    private int trunkNeighbour(int i, int[] x, int[] y, int[] z, Map<Long, Integer> index) {
        for (Direction side : DIRECTIONS) {
            Integer j = index.get(BlockPos.asLong(x[i] + side.getStepX(), y[i] + side.getStepY(), z[i] + side.getStepZ()));
            if (j != null && shape.isTrunk(j)) {
                return j;
            }
        }
        return -1;
    }

    private Source[] collectQuads(BlockAndTintGetter level, LongOpenHashSet own, boolean[] wood) {
        Minecraft mc = Minecraft.getInstance();
        RandomSource random = RandomSource.create();
        List<Source> out = new ArrayList<>();
        for (int i = 0; i < states.length; i++) {
            BlockState state = states[i];
            if (state.getRenderShape() != RenderShape.MODEL) {
                continue;
            }
            BlockPos pos = positions.get(i);
            BakedModel model = mc.getBlockRenderer().getBlockModel(state);
            RenderType renderType = ItemBlockRenderTypes.getMovingBlockRenderType(state);
            if (!types.contains(renderType)) {
                types.add(renderType);
            }
            Vec3 offset = state.getOffset(level, pos);
            long seed = state.getSeed(pos);
            for (Direction side : DIRECTIONS) {
                BlockPos next = pos.relative(side);
                // Only this tree's own blocks can cover a face: anything else stays put when the tree moves.
                if (own.contains(next.asLong()) && !Block.shouldRenderFace(state, level, pos, side, next)) {
                    continue;
                }
                boolean inner = hiddenAtDistance(level, own, wood[i], next);
                boolean deep = inner || (!wood[i] && coveredFurtherOut(level, own, pos, side));
                random.setSeed(seed);
                for (BakedQuad quad : model.getQuads(state, side, random)) {
                    out.add(new Source(quad, i, true, inner, deep, offset, renderType));
                }
            }
            random.setSeed(seed);
            for (BakedQuad quad : model.getQuads(state, null, random)) {
                out.add(new Source(quad, i, false, false, false, offset, renderType));
            }
        }
        return out.toArray(new Source[0]);
    }

    /** Faces that are only seen up close, through gaps in the leaves. */
    private static boolean hiddenAtDistance(BlockAndTintGetter level, LongOpenHashSet own, boolean wood, BlockPos next) {
        BlockState neighbour = level.getBlockState(next);
        if (neighbour.is(BlockTags.LEAVES)) {
            return true;
        }
        return !wood && (own.contains(next.asLong()) || neighbour.isSolidRender(level, next));
    }

    /**
     * For simple distant trees: a leaf face with more of the canopy a little further out in front of it is deep
     * inside a hollow in the canopy, and is hard to see from a distance.
     */
    private static boolean coveredFurtherOut(BlockAndTintGetter level, LongOpenHashSet own, BlockPos pos, Direction side) {
        for (int k = 2; k <= DEEP_CHECK; k++) {
            BlockPos ahead = pos.relative(side, k);
            if (own.contains(ahead.asLong()) || level.getBlockState(ahead).is(BlockTags.LEAVES)) {
                return true;
            }
        }
        return false;
    }

    /** Vertices on the graphics card when drawn close up. */
    public int vertexCount() {
        return vertices;
    }

    public int height() {
        return shape.height();
    }

    public void setSway(SwaySettings.Sway sway) {
        this.sway = sway;
        for (MeshSet set : sets) {
            set.movedTime = Double.NaN;
        }
    }

    /** Stops the tree moving, for the moment while its normal blocks come back. */
    public void holdStill() {
        still = true;
    }

    public AABB bounds() {
        AABB box = new AABB(root);
        for (BlockPos p : positions) {
            box = box.minmax(new AABB(p));
        }
        return box;
    }

    /** Leaves room for the tree to lean over. */
    public AABB cullingBox() {
        return bounds().inflate(2 + shape.height() * 0.2);
    }

    /** Checks some of the blocks, carrying on where it last stopped. False if any has changed. */
    public boolean checkBlocks(BlockAndTintGetter level, int count) {
        for (int i = 0; i < Math.min(count, states.length); i++) {
            checkCursor = (checkCursor + 1) % states.length;
            if (level.getBlockState(positions.get(checkCursor)) != states[checkCursor]) {
                return false;
            }
        }
        return true;
    }

    /** Refreshes the lighting on some of the quads. The meshes are sent again only if something changed. */
    public void refreshLight(BlockAndTintGetter level, int count, boolean debug) {
        for (int i = 0; i < Math.min(count, quads.length); i++) {
            lightCursor = (lightCursor + 1) % quads.length;
            int first = lightCursor * 4;
            int before = light[first];
            float r = red[first];
            float g = green[first];
            float b = blue[first];
            updateLight(level, lightCursor, debug);
            if (light[first] != before || red[first] != r || green[first] != g || blue[first] != b) {
                markDirty();
            }
        }
    }

    /** Copies Minecraft's smooth lighting closely enough that swapping a tree in and out is hard to see. */
    private void updateLight(BlockAndTintGetter level, int q, boolean debug) {
        Source s = quads[q];
        BlockState state = states[s.cell];
        BlockPos pos = positions.get(s.cell);
        Direction side = s.quad.getDirection();

        int tint = 0xFFFFFF;
        if (debug) {
            tint = debugColour(s.cell);
        } else if (s.quad.isTinted()) {
            tint = Minecraft.getInstance().getBlockColors().getColor(state, level, pos, s.quad.getTintIndex());
        }
        float shade = level.getShade(side, s.quad.isShade());
        float r = (tint >> 16 & 255) / 255f * shade;
        float g = (tint >> 8 & 255) / 255f * shade;
        float b = (tint & 255) / 255f * shade;

        BlockPos front = s.face || state.isSolidRender(level, pos) ? pos.relative(side) : pos;
        int frontLight = LevelRenderer.getLightColor(level, front);
        boolean smooth = s.face && Minecraft.useAmbientOcclusion();
        float frontShade = smooth ? level.getBlockState(front).getShadeBrightness(level, front) : 1;

        for (int k = 0; k < 4; k++) {
            int i = q * 4 + k;
            float ao = 1;
            int packed = frontLight;
            if (smooth) {
                int sx = px[i] + root.getX() + 0.5f - pos.getX() > 0.5f ? 1 : -1;
                int sy = py[i] + root.getY() + 1f - pos.getY() > 0.5f ? 1 : -1;
                int sz = pz[i] + root.getZ() + 0.5f - pos.getZ() > 0.5f ? 1 : -1;
                BlockPos a;
                BlockPos c;
                BlockPos d;
                switch (side.getAxis()) {
                    case X -> {
                        a = front.offset(0, sy, 0);
                        c = front.offset(0, 0, sz);
                        d = front.offset(0, sy, sz);
                    }
                    case Y -> {
                        a = front.offset(sx, 0, 0);
                        c = front.offset(0, 0, sz);
                        d = front.offset(sx, 0, sz);
                    }
                    default -> {
                        a = front.offset(sx, 0, 0);
                        c = front.offset(0, sy, 0);
                        d = front.offset(sx, sy, 0);
                    }
                }
                ao = (frontShade
                        + level.getBlockState(a).getShadeBrightness(level, a)
                        + level.getBlockState(c).getShadeBrightness(level, c)
                        + level.getBlockState(d).getShadeBrightness(level, d)) / 4;
                packed = blend(frontLight, LevelRenderer.getLightColor(level, a),
                        LevelRenderer.getLightColor(level, c), LevelRenderer.getLightColor(level, d));
            }
            red[i] = r * ao;
            green[i] = g * ao;
            blue[i] = b * ao;
            light[i] = packed;
        }
    }

    private static int blend(int front, int a, int b, int c) {
        a = a == 0 ? front : a;
        b = b == 0 ? front : b;
        c = c == 0 ? front : c;
        return front + a + b + c >> 2 & 0xFF00FF;
    }

    /** Trunk red, branches in different colours, and leaves a paler version of the branch they follow. */
    private int debugColour(int cell) {
        if (shape.isTrunk(cell)) {
            return 0xFF3030;
        }
        boolean isLeaf = !shape.isWood(cell);
        int branch = shape.branchOf(cell);
        if (branch < 0) {
            return 0xFFB0B0;
        }
        return Mth.hsvToRgb(0.1f + branch * 0.381966f % 0.8f, isLeaf ? 0.45f : 1f, 1f);
    }

    /** Sends the meshes again next time they are drawn, for example after the light or a setting changed. */
    public void markDirty() {
        for (MeshSet set : sets) {
            set.dirty = true;
        }
    }

    /** Sends one level of detail's meshes to the graphics card. */
    private void upload(MeshSet set) {
        set.dirty = false;
        set.built = true;
        if (builder == null) {
            builder = new BufferBuilder(1 << 18);
        }
        int pieceCount = set.pieces.size();
        List<List<List<Integer>>> lists = new ArrayList<>();
        for (int p = 0; p < pieceCount; p++) {
            List<List<Integer>> byType = new ArrayList<>();
            for (int t = 0; t < types.size(); t++) {
                byType.add(new ArrayList<>());
            }
            lists.add(byType);
        }
        // Read now rather than when the tree was found, so changing the setting applies to trees already shown.
        boolean simple = TreeManager.INSTANCE.settings().simpleDistant;
        for (int q = 0; q < quads.length; q++) {
            Source s = quads[q];
            boolean leftOut = set.detail != NEAR && s.inner || set.detail == FAR && simple && s.deep;
            if (!leftOut) {
                lists.get(set.cellPiece[s.cell]).get(types.indexOf(s.type)).add(q);
            }
        }
        for (int p = 0; p < pieceCount; p++) {
            Piece piece = set.pieces.get(p);
            if (piece.buffers == null) {
                piece.buffers = new VertexBuffer[types.size()];
            }
            for (int t = 0; t < types.size(); t++) {
                List<Integer> list = lists.get(p).get(t);
                VertexBuffer buffer = piece.buffers[t];
                if (list.isEmpty()) {
                    if (buffer != null) {
                        buffer.close();
                        piece.buffers[t] = null;
                    }
                    continue;
                }
                builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.BLOCK);
                for (int q : list) {
                    Direction side = quads[q].quad.getDirection();
                    for (int i = q * 4; i < q * 4 + 4; i++) {
                        builder.vertex(px[i], py[i], pz[i], red[i], green[i], blue[i], 1f, u[i], v[i],
                                OverlayTexture.NO_OVERLAY, light[i], side.getStepX(), side.getStepY(), side.getStepZ());
                    }
                }
                if (buffer == null) {
                    buffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
                    piece.buffers[t] = buffer;
                }
                buffer.bind();
                buffer.upload(builder.end());
            }
        }
        VertexBuffer.unbind();
        BufferUploader.invalidate();
    }

    private static void free(MeshSet set) {
        for (Piece piece : set.pieces) {
            if (piece.buffers != null) {
                for (int t = 0; t < piece.buffers.length; t++) {
                    if (piece.buffers[t] != null) {
                        piece.buffers[t].close();
                        piece.buffers[t] = null;
                    }
                }
            }
        }
        set.built = false;
        set.dirty = true;
    }

    /** Frees close-up and medium meshes that haven't been drawn for a while. */
    public void freeUnused(long frame) {
        for (int detail = NEAR; detail < FAR; detail++) {
            if (sets[detail].built && frame - sets[detail].lastUsed > KEEP_FRAMES) {
                free(sets[detail]);
            }
        }
    }

    /** Frees the tree's meshes on the graphics card. Must be called on the render thread. */
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        for (MeshSet set : sets) {
            free(set);
        }
    }

    /**
     * The level of detail to draw with. A mesh that isn't on the graphics card yet is only sent if this frame
     * hasn't sent too many already, and until then a coarser one that is ready is drawn instead.
     */
    private MeshSet pick(int detail, long frame) {
        if (uploadFrame != frame) {
            uploadFrame = frame;
            uploadsThisFrame = 0;
        }
        for (int d = detail; d <= FAR; d++) {
            MeshSet set = sets[d];
            boolean ready = set.built && !set.dirty;
            if (!ready && (uploadsThisFrame < UPLOADS_PER_FRAME || d == FAR && !set.built)) {
                uploadsThisFrame++;
                upload(set);
                ready = true;
            }
            if (ready || set.built) {
                return set;
            }
        }
        return sets[FAR];
    }

    /** One tree to draw in a batch, placed relative to the pose the batch is drawn with. */
    public record Item(TreeInstance tree, float dx, float dy, float dz, double time, float fade, int detail) {}

    /** Draws one tree on its own, for the preview in the tree editor. */
    public void draw(PoseStack.Pose pose, double time, float fade, int detail, SwaySettings.Wind wind) {
        drawBatch(pose, List.of(new Item(this, 0, 0, 0, time, fade, detail)), wind);
    }

    /**
     * Draws many trees together. The shader is set up once per render type for the whole batch, rather than once
     * per tree, which with a shader pack is most of the cost of drawing. Each piece only changes the matrices.
     */
    public static void drawBatch(PoseStack.Pose pose, List<Item> items, SwaySettings.Wind wind) {
        long started = System.nanoTime();
        long frame = TreeManager.INSTANCE.frameCount();
        List<Item> ready = new ArrayList<>(items.size());
        List<MeshSet> chosen = new ArrayList<>(items.size());
        List<RenderType> allTypes = new ArrayList<>();
        for (Item item : items) {
            TreeInstance tree = item.tree;
            if (tree.closed) {
                continue;
            }
            tree.lastDrawn = frame;
            MeshSet set = tree.pick(item.detail, frame);
            set.lastUsed = frame;
            tree.move(set, item.time, tree.still ? 0 : item.fade, wind);
            ready.add(item);
            chosen.add(set);
            for (RenderType type : tree.types) {
                if (!allTypes.contains(type)) {
                    allTypes.add(type);
                }
            }
        }
        Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(pose.pose());
        Matrix4f base = new Matrix4f();
        Matrix4f modelView = new Matrix4f();
        Matrix4f inverse = new Matrix4f();
        Matrix3f normal = new Matrix3f();
        for (RenderType renderType : allTypes) {
            renderType.setupRenderState();
            ShaderInstance shader = RenderSystem.getShader();
            if (shader != null) {
                prepare(shader);
                // Shader packs work these out from the model view matrix, so they must follow each piece.
                var inverseUniform = shader.getUniform("ModelViewMatInverse");
                var normalUniform = shader.getUniform("NormalMat");
                for (int n = 0; n < ready.size(); n++) {
                    Item item = ready.get(n);
                    int t = item.tree.types.indexOf(renderType);
                    if (t < 0) {
                        continue;
                    }
                    MeshSet set = chosen.get(n);
                    base.set(view).translate(item.dx, item.dy, item.dz);
                    for (int p = 0; p < set.pieces.size(); p++) {
                        VertexBuffer[] buffers = set.pieces.get(p).buffers;
                        VertexBuffer buffer = buffers == null ? null : buffers[t];
                        if (buffer == null) {
                            continue;
                        }
                        modelView.set(base).mul(set.matrices[p]);
                        if (shader.MODEL_VIEW_MATRIX != null) {
                            shader.MODEL_VIEW_MATRIX.set(modelView);
                            shader.MODEL_VIEW_MATRIX.upload();
                        }
                        if (inverseUniform != null) {
                            inverseUniform.set(inverse.set(modelView).invert());
                            inverseUniform.upload();
                        }
                        if (normalUniform != null) {
                            normalUniform.set(normal.set(modelView).invert().transpose());
                            normalUniform.upload();
                        }
                        buffer.bind();
                        buffer.draw();
                        drawCalls++;
                    }
                }
                shader.clear();
            }
            VertexBuffer.unbind();
            BufferUploader.invalidate();
            renderType.clearRenderState();
        }
        drawNanos += System.nanoTime() - started;
    }

    /** The same set-up Minecraft does before drawing a vertex buffer, done once for all of a tree's pieces. */
    private static void prepare(ShaderInstance shader) {
        for (int i = 0; i < 12; i++) {
            shader.setSampler("Sampler" + i, RenderSystem.getShaderTexture(i));
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(RenderSystem.getProjectionMatrix());
        }
        if (shader.INVERSE_VIEW_ROTATION_MATRIX != null) {
            shader.INVERSE_VIEW_ROTATION_MATRIX.set(RenderSystem.getInverseViewRotationMatrix());
        }
        if (shader.COLOR_MODULATOR != null) {
            shader.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
        }
        if (shader.FOG_START != null) {
            shader.FOG_START.set(RenderSystem.getShaderFogStart());
        }
        if (shader.FOG_END != null) {
            shader.FOG_END.set(RenderSystem.getShaderFogEnd());
        }
        if (shader.FOG_COLOR != null) {
            shader.FOG_COLOR.set(RenderSystem.getShaderFogColor());
        }
        if (shader.FOG_SHAPE != null) {
            shader.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
        }
        if (shader.TEXTURE_MATRIX != null) {
            shader.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
        }
        if (shader.GAME_TIME != null) {
            shader.GAME_TIME.set(RenderSystem.getShaderGameTime());
        }
        if (shader.SCREEN_SIZE != null) {
            var window = Minecraft.getInstance().getWindow();
            shader.SCREEN_SIZE.set((float) window.getWidth(), (float) window.getHeight());
        }
        RenderSystem.setupShaderLights(shader);
        shader.apply();
    }

    /** Works out where every piece is now. */
    private void move(MeshSet set, double time, float fade, SwaySettings.Wind wind) {
        if (time == set.movedTime && fade == set.movedFade) {
            return;
        }
        set.movedTime = time;
        set.movedFade = fade;
        WindState w = new WindState(time, root.getX(), root.getZ(), shape.height(), wind, sway, fade);
        float[] low = new float[2];
        float[] high = new float[2];
        for (int p = 0; p < set.pieces.size(); p++) {
            Piece piece = set.pieces.get(p);
            offset(w, piece.bottom, piece.leaves, low);
            offset(w, piece.top, piece.leaves, high);
            // Sheared rather than turned: the bottom of each layer stays level and meets the top of the one
            // below exactly, so nothing lifts off the ground or opens up at the joins.
            float length = Math.max(0.01f, piece.top - piece.bottom);
            float kx = (high[0] - low[0]) / length;
            float kz = (high[1] - low[1]) / length;
            float base = piece.bottom - 1;
            float tx = low[0] - kx * base;
            float tz = low[1] - kz * base;
            if (piece.joint == null) {
                set.matrices[p].identity().m10(kx).m12(kz).m30(tx).m32(tz);
                continue;
            }
            // How far the tip moves, pointing across the branch so it bends without stretching.
            float s = (float) Math.cos(piece.phase);
            float c = (float) Math.sin(piece.phase);
            float along = s * w.alongSin + c * w.alongCos;
            float across = s * w.acrossSin + c * w.acrossCos;
            float up = s * w.upSin + c * w.upCos;
            float amount = (float) Math.pow(Math.min(1, piece.length / 6), 1.2);
            Vector3f d = piece.direction;
            float vx = (w.dirX * along - w.dirZ * across) * amount;
            float vy = up * amount;
            float vz = (w.dirZ * along + w.dirX * across) * amount;
            float dot = vx * d.x + vy * d.y + vz * d.z;
            vx = (vx - d.x * dot) / piece.length;
            vy = (vy - d.y * dot) / piece.length;
            vz = (vz - d.z * dot) / piece.length;
            // Each point moves by the layers' lean at its height, plus the tip movement scaled by how far along
            // the branch it is. That is zero at the joint, so the branch stays on the trunk.
            float start = d.x * piece.joint.x + d.y * piece.joint.y + d.z * piece.joint.z;
            if (piece.leaves) {
                float rise = Math.max(0, (piece.bottom - 1) / shape.height());
                float flutter = w.leafAmount * (0.3f + 0.7f * rise);
                tx += flutter * Mth.sin(w.leafTime + piece.phase);
                tz += flutter * Mth.sin(w.leafTime * 1.3f - piece.phase);
            }
            set.matrices[p].set(
                    1 + vx * d.x, vy * d.x, vz * d.x, 0,
                    kx + vx * d.y, 1 + vy * d.y, kz + vz * d.y, 0,
                    vx * d.z, vy * d.z, 1 + vz * d.z, 0,
                    tx - vx * start, -vy * start, tz - vz * start, 1);
        }
    }

    /** How far the tree has moved sideways at a height. Leaves get a little flutter on top. */
    private void offset(WindState w, float y, boolean leaves, float[] out) {
        float bend = shape.heightWeight(y);
        float x = w.trunkX * bend;
        float z = w.trunkZ * bend;
        // Extra flexing on top of the lean. It uses the same curve as the lean and moves the whole height in the
        // same direction at once, so a tree of any height always bends in one smooth arc and never into an S.
        float rise = (float) Math.pow(Math.max(0, (y - 1) / shape.height()), 1.3);
        float along = w.whipAmount * bend * (float) Math.sin(w.whipTime);
        float across = w.whipAmount * bend * 0.6f * (float) Math.sin(w.whipTime * 0.77 + 1.9);
        x += w.dirX * along - w.dirZ * across;
        z += w.dirZ * along + w.dirX * across;
        if (leaves) {
            float flutter = w.leafAmount * (0.3f + 0.7f * rise);
            x += flutter * Mth.sin(w.leafTime + y * 0.5f);
            z += flutter * Mth.sin(w.leafTime * 1.3f - y * 0.4f);
        }
        out[0] = x;
        out[1] = z;
    }
}
