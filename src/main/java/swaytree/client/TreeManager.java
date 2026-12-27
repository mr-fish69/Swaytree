package swaytree.client;

import com.google.gson.JsonParseException;
import com.mojang.blaze3d.vertex.PoseStack;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import swaytree.SwayTreeEntity;
import swaytree.SwayTree;
import swaytree.TreeMarkers;

/** Finds tree roots near the camera and swaps their trees between normal blocks and animated ones. */
public final class TreeManager {
    public static final TreeManager INSTANCE = new TreeManager();
    public static final Path TREES_FOLDER = SwaySettings.FOLDER.resolve("trees");
    public static final Logger LOG = LoggerFactory.getLogger("SwayTree");
    private static final String[] TEST_TREES = {"test_oak_type12.schem", "test_spruce_type37.schem"};

    private static final int RETRY_TICKS = 100;
    private static final int CHECKS_PER_TICK = 150;
    /** The fewest vertices allowed when lowering the load to keep the frame rate up. */
    private static final int MIN_BUDGET = 40_000;
    private static final int TREES_CHECKED_PER_TICK = 3;
    /** How long an animated tree stays while its normal blocks are added back to the chunk. */
    private static final int LINGER_TICKS = 20;
    /** Trees this close are animated whichever way you face, so turning round doesn't show trees swapping. */
    private static final double ALWAYS_RANGE = 14;
    private static final int ADDS_PER_TICK = 2;
    private static final int REMOVALS_PER_TICK = 4;
    /** Blocks further away a tree must be before a nearer one takes its place, to stop trees swapping back and forth. */
    private static final double SWAP_MARGIN = 6;
    private static final double OUT_OF_VIEW = Double.MAX_VALUE;
    /** Ticks before a tree let go to save frame rate can be animated again, so trees don't flick in and out. */
    private static final int COOLDOWN_TICKS = 80;
    /** Trees are only added while comfortably under the vertex limit, and only dropped once over it. */
    private static final double ADD_BELOW = 0.9;

    private record Active(TreeInstance tree, SwayTreeEntity entity) {}

    /** Frames a visible tree may go undrawn before its normal blocks are shown instead. */
    private static final int UNDRAWN_FRAMES = 30;
    /** Ticks before a tree that wasn't being drawn is tried again. */
    private static final int UNDRAWN_COOLDOWN = 200;

    /** Ticks a newly animated tree takes to reach full sway, and a released one to settle back to rest. */
    private static final int EASE_IN_TICKS = 30;
    private static final int EASE_OUT_TICKS = 25;

    /**
     * A tree being let go. It first settles back to rest while its normal blocks are still hidden, then its normal
     * blocks come back while the still tree covers them, and then it is taken away.
     */
    private static final class Leaving {
        final SwayTreeEntity entity;
        final TreeInstance tree;
        int ticks;
        boolean settling;

        Leaving(SwayTreeEntity entity, TreeInstance tree, int ticks, boolean settling) {
            this.entity = entity;
            this.tree = tree;
            this.ticks = ticks;
            this.settling = settling;
        }
    }

    private SwaySettings settings = new SwaySettings();
    private BlockParts parts = new BlockParts();
    private final Map<Integer, TreeTemplate> templates = new TreeMap<>();
    private final List<String> problems = new ArrayList<>();

    private ClientLevel level;
    private long ticks;
    private int nextEntityId = -1_000_000;
    private int scanCursor;
    private int checkCursor;
    private boolean debug;
    /** Where the sway fades out. Shorter than the set distance when the tree limit has been reached. */
    private double reach;
    /** How many vertices may be animated now. Shrinks while the frame rate is low. */
    private double budget = -1;
    private int frames;
    private long frameClock;
    private int fps = -1;
    private long frameCount;
    private long callsTotal;
    private long nanosTotal;
    private long callsPerFrame;
    private double msPerFrame;
    private int undrawn;
    private int restored;
    /** Schematics in the trees folder that haven't been set up yet. */
    private final List<Path> newFiles = new ArrayList<>();
    private final Map<Long, List<BlockPos>> rootsByChunk = new HashMap<>();
    /** The tree type of each root found. */
    private final Map<BlockPos, Integer> rootTypes = new HashMap<>();
    /** Roots whose tree couldn't be found, with the tick to try again. */
    private final Map<BlockPos, Long> retryAt = new HashMap<>();
    private final Map<BlockPos, Active> active = new HashMap<>();
    private final List<Leaving> leaving = new ArrayList<>();

    private TreeManager() {}

    public void tick(ClientLevel current) {
        if (current != level) {
            forget();
            level = current;
            // Block tags only exist once a world has been joined, so trees are loaded here and not at startup.
            reload();
        }
        ticks++;
        for (Iterator<Leaving> it = leaving.iterator(); it.hasNext(); ) {
            Leaving l = it.next();
            if (--l.ticks > 0) {
                continue;
            }
            if (l.settling) {
                // At rest now, so the normal blocks can come back without the tree jumping.
                l.settling = false;
                l.ticks = LINGER_TICKS;
                l.tree.holdStill();
                HiddenBlocks.set(l.tree.positions, false);
                rebuildChunks(l.tree);
            } else {
                l.entity.discard();
                l.tree.close();
                it.remove();
            }
        }
        if (templates.isEmpty()) {
            return;
        }
        Vec3 camera = camera();
        scanChunks(camera);
        adjustBudget();
        View view = new View();
        dropUnwanted(view);
        dropOverBudget(view);
        for (int i = 0; i < ADDS_PER_TICK; i++) {
            addBest(view);
        }
        updateReach(camera);
        long frame = frameCount;
        active.values().forEach(a -> a.tree.freeUnused(frame));
        for (int i = 0; i < TREES_CHECKED_PER_TICK; i++) {
            checkOne();
        }
    }

    /** Drops everything without touching the chunks, for when they are all going to be rebuilt anyway. */
    public void forget() {
        active.values().forEach(a -> {
            a.entity.discard();
            a.tree.close();
        });
        leaving.forEach(l -> {
            l.entity.discard();
            l.tree.close();
        });
        active.clear();
        leaving.clear();
        rootsByChunk.clear();
        rootTypes.clear();
        retryAt.clear();
        HiddenBlocks.clear();
    }

    public void leaveWorld() {
        forget();
        level = null;
    }

    /** Reads the config folder again. Returns false if the old settings were kept because of a mistake in a file. */
    public boolean reload() {
        problems.clear();
        boolean ok = true;
        try {
            settings = SwaySettings.load();
            parts = BlockParts.load();
        } catch (IOException | JsonParseException | IllegalStateException | NumberFormatException e) {
            ok = false;
            problems.add("Settings not loaded: " + e.getMessage());
            LOG.error("Couldn't read the settings", e);
        }
        loadTemplates();
        for (BlockPos pos : new ArrayList<>(active.keySet())) {
            release(pos);
        }
        retryAt.clear();
        return ok;
    }

    private void loadTemplates() {
        templates.clear();
        newFiles.clear();
        try {
            if (!Files.exists(TREES_FOLDER)) {
                Files.createDirectories(TREES_FOLDER);
                for (String name : TEST_TREES) {
                    try (InputStream in = TreeManager.class.getResourceAsStream("/swaytree/default_trees/" + name)) {
                        if (in != null) {
                            Files.copy(in, TREES_FOLDER.resolve(name));
                        }
                    }
                }
            }
            List<Path> files;
            try (Stream<Path> list = Files.list(TREES_FOLDER)) {
                files = list.filter(TreeManager::isTreeFile).sorted().toList();
            }
            for (Path file : files) {
                if (file.toString().endsWith(".schem")) {
                    loadTemplate(file);
                } else {
                    // Other formats can't hold a SwayTree sign, so they are always waiting to be set up.
                    newFiles.add(file);
                }
            }
            parts.saveIfChanged();
        } catch (IOException e) {
            problems.add("Trees not loaded: " + e.getMessage());
            LOG.error("Couldn't read the trees folder", e);
        }
    }

    private void loadTemplate(Path file) {
        String name = file.getFileName().toString();
        try {
            if (new SchemFile(file).saveCleaned(file)) {
                problems.add(name + " had block properties this game doesn't use removed, so tools like Axiom can read it.");
            }
            if (new SchemFile(file).moveSignDown(file)) {
                problems.add(name + " had its sign moved two blocks below the ground. Use the new copy in WorldPainter and export again.");
            } else if (new SchemFile(file).addMissingLegacyText(file)) {
                problems.add(name + " was updated so its sign keeps its text in WorldPainter. Use the new copy in WorldPainter and export again.");
            }
            TreeTemplate t = TreeTemplate.load(file, parts).orElse(null);
            if (t == null) {
                newFiles.add(file);
            } else if (t.size() == 0) {
                problems.add(name + " has no wood or leaves that the mod recognises");
            } else if (templates.containsKey(t.type)) {
                problems.add(name + " uses type " + t.type + ", which " + templates.get(t.type).name + " already has");
            } else {
                templates.put(t.type, t);
            }
        } catch (IOException | RuntimeException e) {
            problems.add(name + " couldn't be read: " + e.getMessage());
            LOG.error("Couldn't read {}", file, e);
        }
    }

    /** Moves the fade-out smoothly, so trees don't freeze suddenly at the edge when there are too many to animate. */
    private void updateReach(Vec3 camera) {
        double target = settings.range;
        if (active.size() >= settings.maxTrees || animatedVertices() >= budget * 0.9) {
            target = 0;
            for (BlockPos pos : active.keySet()) {
                target = Math.max(target, distance(pos, camera));
            }
            target = Math.min(target, settings.range);
        }
        reach += (target - reach) * 0.1;
    }

    /** Called once a frame. */
    public void frameDrawn() {
        frames++;
        frameCount++;
        callsTotal += TreeInstance.drawCalls;
        nanosTotal += TreeInstance.drawNanos;
        TreeInstance.drawCalls = 0;
        TreeInstance.drawNanos = 0;
    }

    /** Sends every tree's meshes again, after a setting that changes them. */
    public void markAllDirty() {
        active.values().forEach(a -> a.tree.markDirty());
    }

    public long frameCount() {
        return frameCount;
    }

    /**
     * Runs every client tick, even while the game is paused. Another mod, such as a replay or camera mod, may
     * remove the mod's tree entities or draw the world without them. Either way the tree's normal blocks are
     * hidden, so the tree would vanish. This puts lost entities back, and lets go of trees that aren't being
     * drawn so their normal blocks show again.
     */
    public void watch(Minecraft mc) {
        if (level == null || mc.level != level || active.isEmpty()) {
            return;
        }
        View view = new View();
        for (Map.Entry<BlockPos, Active> e : new ArrayList<>(active.entrySet())) {
            BlockPos root = e.getKey();
            Active a = e.getValue();
            if (a.entity.isRemoved() || level.getEntity(a.entity.getId()) != a.entity) {
                SwayTreeEntity entity = newEntity(a.tree);
                active.put(root, new Active(a.tree, entity));
                restored++;
                continue;
            }
            boolean shouldShow = view.score(root, 0) < OUT_OF_VIEW && distance(root, view.camera) < settings.range * 0.8;
            long since = frameCount - Math.max(0, a.tree.lastDrawn);
            if (shouldShow && frameCount > UNDRAWN_FRAMES && since > UNDRAWN_FRAMES) {
                remove(root, 0);
                retryAt.put(root, ticks + UNDRAWN_COOLDOWN);
                undrawn++;
            }
        }
    }

    private SwayTreeEntity newEntity(TreeInstance tree) {
        SwayTreeEntity entity = new SwayTreeEntity(SwayTree.TREE_ENTITY, level);
        entity.setId(nextEntityId--);
        entity.tree = tree;
        entity.setCullingBox(tree.cullingBox());
        entity.setPos(tree.root.getX() + 0.5, tree.root.getY() + 1, tree.root.getZ() + 0.5);
        entity.setOldPosAndRot();
        level.putNonPlayerEntity(entity.getId(), entity);
        // Stops the new entity being treated as just arrived, so it is drawn straight away.
        tree.lastDrawn = frameCount;
        return entity;
    }

    private int animatedVertices() {
        return active.values().stream().mapToInt(a -> a.tree.vertexCount()).sum();
    }

    /** Once a second, takes trees away while the frame rate is too low, and allows more back once it recovers. */
    private void adjustBudget() {
        if (budget < 0 || budget > settings.maxVertices) {
            budget = settings.maxVertices;
        }
        long now = System.nanoTime();
        if (frameClock == 0) {
            frameClock = now;
            frames = 0;
        }
        if (now - frameClock < 1_000_000_000L) {
            return;
        }
        fps = (int) Math.round(frames * 1e9 / (now - frameClock));
        callsPerFrame = frames > 0 ? callsTotal / frames : 0;
        msPerFrame = frames > 0 ? nanosTotal / 1e6 / frames : 0;
        callsTotal = 0;
        nanosTotal = 0;
        frameClock = now;
        frames = 0;
        if (settings.minFps <= 0) {
            budget = settings.maxVertices;
        } else if (fps < settings.minFps) {
            budget = Math.max(MIN_BUDGET, Math.min(budget, animatedVertices()) * 0.85);
        } else if (fps > settings.minFps * 1.15) {
            budget = Math.min(settings.maxVertices, budget * 1.08 + 5_000);
        }
    }

    /** Lets go of the least important trees while more are animated than the frame rate allows. */
    private void dropOverBudget(View view) {
        for (int i = 0; i < REMOVALS_PER_TICK && active.size() > 1 && animatedVertices() > budget; i++) {
            BlockPos worst = worst(view);
            release(worst);
            retryAt.put(worst, ticks + COOLDOWN_TICKS);
        }
    }

    /** File types SwayTree can read trees from. Trees are always saved as .schem. */
    public static boolean isTreeFile(Path path) {
        String name = path.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        return name.endsWith(".schem") || name.endsWith(".schematic") || name.endsWith(".bp");
    }

    /** The file name without .schem, .schematic or .bp. */
    public static String baseName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return dot > 0 ? fileName.substring(0, dot) : fileName;
    }

    public SwaySettings settings() {
        return settings;
    }

    public Map<Integer, TreeTemplate> templates() {
        return templates;
    }

    public List<Path> newFiles() {
        return newFiles;
    }

    /** Applies a type's current settings to the trees already on screen. */
    public void refreshSway(int type) {
        SwaySettings.Sway sway = settings.swayFor(type);
        active.values().stream().filter(a -> a.tree.type == type).forEach(a -> a.tree.setSway(sway));
    }

    /** A number that has never been used, or -1 if they have all gone. Numbers of deleted trees aren't reused. */
    public int nextType() {
        int next = 0;
        for (String used : settings.trees.keySet()) {
            next = Math.max(next, Integer.parseInt(used) + 1);
        }
        for (int used : templates.keySet()) {
            next = Math.max(next, used + 1);
        }
        return next <= TreeMarkers.MAX_SIGN_TYPE ? next : -1;
    }

    public BlockParts parts() {
        return parts;
    }

    public void setDebug(boolean on) {
        debug = on;
        if (level != null) {
            active.values().forEach(a -> a.tree.refreshLight(level, Integer.MAX_VALUE, debug));
        }
    }

    public boolean debug() {
        return debug;
    }

    public List<String> status() {
        List<String> lines = new ArrayList<>();
        int roots = rootsByChunk.values().stream().mapToInt(List::size).sum();
        int vertices = active.values().stream().mapToInt(a -> a.tree.vertexCount()).sum();
        lines.add("Tree types loaded: " + templates.size());
        templates.values().forEach(t -> lines.add("  type " + t.type + ": " + t.name + ", " + t.size() + " blocks"));
        lines.add("Nearby trees with markers: " + roots + ", animated: " + active.size() + " (" + vertices + " vertices)");
        lines.add("Frame rate: " + fps + ", vertex limit now: " + (int) budget + " of " + settings.maxVertices);
        lines.add(String.format(java.util.Locale.ROOT, "Drawing trees: %d draw calls and %.1f ms per frame, shadows included",
                callsPerFrame, msPerFrame));
        Set<Integer> missing = new HashSet<>();
        rootTypes.values().forEach(t -> {
            if (!templates.containsKey(t)) {
                missing.add(t);
            }
        });
        missing.stream().sorted().forEach(t -> lines.add("No schematic for type " + t));
        if (undrawn > 0 || restored > 0) {
            lines.add("Trees not being drawn, so shown as normal blocks: " + undrawn
                    + ". Tree entities removed by something else and put back: " + restored);
        }
        if (!retryAt.isEmpty()) {
            lines.add("Markers without a matching tree: " + retryAt.size()
                    + ", for example " + retryAt.keySet().iterator().next().toShortString());
        }
        lines.addAll(problems);
        return lines;
    }

    private void scanChunks(Vec3 camera) {
        int reach = (settings.range >> 4) + 1;
        int size = reach * 2 + 1;
        // Covers the whole area about every two seconds, whatever the distance.
        int count = Math.max(8, size * size / 40);
        ChunkPos centre = new ChunkPos(BlockPos.containing(camera));
        for (int i = 0; i < count; i++) {
            scanCursor = (scanCursor + 1) % (size * size);
            int cx = centre.x - reach + scanCursor % size;
            int cz = centre.z - reach + scanCursor / size;
            LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
            List<BlockPos> old = rootsByChunk.remove(ChunkPos.asLong(cx, cz));
            if (old != null) {
                old.forEach(rootTypes::remove);
            }
            List<BlockPos> roots = chunk == null ? Collections.emptyList() : findRoots(chunk, rootTypes);
            if (!roots.isEmpty()) {
                rootsByChunk.put(ChunkPos.asLong(cx, cz), roots);
            }
        }
        if (scanCursor < count) {
            rootsByChunk.entrySet().removeIf(e -> {
                boolean far = Math.abs(ChunkPos.getX(e.getKey()) - centre.x) > reach
                        || Math.abs(ChunkPos.getZ(e.getKey()) - centre.z) > reach;
                if (far) {
                    e.getValue().forEach(rootTypes::remove);
                }
                return far;
            });
            retryAt.values().removeIf(t -> t < ticks - RETRY_TICKS);
        }
    }

    private static List<BlockPos> findRoots(LevelChunk chunk, Map<BlockPos, Integer> types) {
        List<BlockPos> out = new ArrayList<>();
        // Signs are found from the chunk's block entities, which is quick.
        for (BlockEntity be : chunk.getBlockEntities().values()) {
            int type = TreeMarkers.signType(be);
            if (type >= 0) {
                BlockPos root = be.getBlockPos().above(TreeMarkers.SIGN_DEPTH);
                out.add(root);
                types.put(root, type);
            }
        }
        return out;
    }

    /** Where the camera is and which way it faces, worked out once a tick. */
    private final class View {
        final Vec3 camera = camera();
        final Vector3f look = Minecraft.getInstance().gameRenderer.getMainCamera().getLookVector();
        /** Half the angle across the corners of the screen, plus some room for turning. */
        final double halfAngle;

        View() {
            Minecraft mc = Minecraft.getInstance();
            double fov = Math.toRadians(mc.options.fov().get());
            double aspect = (double) mc.getWindow().getWidth() / Math.max(1, mc.getWindow().getHeight());
            // Trees just off the edge of the screen are included, so they are already moving as they come into view.
            halfAngle = Math.atan(Math.tan(fov / 2) * Math.sqrt(aspect * aspect + 1)) + Math.toRadians(18);
        }

        /**
         * Lower is more important: the distance, for trees close by or on screen. Trees off screen get
         * OUT_OF_VIEW. The extra angle lets trees already animated stay a little longer as you turn.
         */
        double score(BlockPos root, double extraAngle) {
            double d = distance(root, camera);
            if (d > settings.range) {
                return OUT_OF_VIEW;
            }
            if (d < ALWAYS_RANGE) {
                return d;
            }
            double dx = root.getX() + 0.5 - camera.x;
            double dy = root.getY() + 6 - camera.y;
            double dz = root.getZ() + 0.5 - camera.z;
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            double cos = (dx * look.x() + dy * look.y() + dz * look.z()) / length;
            double angle = Math.acos(Math.max(-1, Math.min(1, cos)));
            // Trees are wide, so one can be on screen while its root is just off it.
            double allowance = Math.atan(8 / length);
            return angle <= halfAngle + allowance + extraAngle ? d : OUT_OF_VIEW;
        }
    }

    /** Lets go of trees that are now too far away or have been off screen for a moment. */
    private void dropUnwanted(View view) {
        int removed = 0;
        for (BlockPos pos : new ArrayList<>(active.keySet())) {
            if (removed >= REMOVALS_PER_TICK) {
                return;
            }
            if (distance(pos, view.camera) > settings.range + 6 || view.score(pos, Math.toRadians(30)) == OUT_OF_VIEW) {
                release(pos);
                removed++;
            }
        }
    }

    /** The least important tree being animated. */
    private BlockPos worst(View view) {
        BlockPos worst = null;
        double score = -1;
        for (BlockPos pos : active.keySet()) {
            double s = view.score(pos, Math.toRadians(30));
            if (s > score) {
                score = s;
                worst = pos;
            }
        }
        return worst;
    }

    /** Adds the most important tree that isn't animated yet, swapping out a less important one if needed. */
    private void addBest(View view) {
        BlockPos best = null;
        double bestScore = OUT_OF_VIEW;
        for (List<BlockPos> roots : rootsByChunk.values()) {
            for (BlockPos pos : roots) {
                if (active.containsKey(pos) || retryAt.getOrDefault(pos, 0L) > ticks) {
                    continue;
                }
                double s = view.score(pos, 0);
                if (s < bestScore) {
                    bestScore = s;
                    best = pos;
                }
            }
        }
        if (best == null) {
            return;
        }
        if (active.size() >= settings.maxTrees || animatedVertices() >= budget * ADD_BELOW) {
            BlockPos worst = worst(view);
            if (worst != null && view.score(worst, Math.toRadians(30)) > bestScore + SWAP_MARGIN) {
                release(worst);
                retryAt.put(worst, ticks + COOLDOWN_TICKS);
                add(best);
            }
            return;
        }
        add(best);
    }

    private void add(BlockPos root) {
        Integer type = rootTypes.get(root);
        TreeTemplate template = type == null ? null : templates.get(type);
        List<TreeTemplate.Match> blocks = template == null ? null : template.findAt(level, root);
        if (blocks != null) {
            // Where two trees overlap, a block stays with whichever tree was animated first.
            blocks.removeIf(b -> HiddenBlocks.isHidden(b.pos().getX(), b.pos().getY(), b.pos().getZ()));
        }
        if (blocks == null || blocks.isEmpty()) {
            retryAt.put(root, ticks + RETRY_TICKS);
            return;
        }
        retryAt.remove(root);
        // A still copy of this tree may be showing while its blocks come back. Take it away first, or both
        // would be drawn at once.
        for (Iterator<Leaving> it = leaving.iterator(); it.hasNext(); ) {
            Leaving l = it.next();
            if (l.tree.root.equals(root)) {
                l.entity.discard();
                l.tree.close();
                it.remove();
            }
        }
        TreeInstance tree = new TreeInstance(level, root, template.type, blocks, settings.swayFor(template.type), debug);
        tree.startedAt = ticks;
        SwayTreeEntity entity = newEntity(tree);
        active.put(root, new Active(tree, entity));
        HiddenBlocks.set(tree.positions, true);
        rebuildChunks(tree);
    }

    /** Lets go of a tree straight away, for when its blocks have changed or it can't be drawn. */
    private void remove(BlockPos root, int lingerTicks) {
        Active a = active.remove(root);
        a.tree.holdStill();
        leaving.add(new Leaving(a.entity, a.tree, lingerTicks, false));
        HiddenBlocks.set(a.tree.positions, false);
        rebuildChunks(a.tree);
    }

    /** Lets go of a tree gently: it settles back to rest first, so it doesn't jump when its normal blocks return. */
    private void release(BlockPos root) {
        Active a = active.remove(root);
        a.tree.endingAt = ticks;
        leaving.add(new Leaving(a.entity, a.tree, EASE_OUT_TICKS, true));
    }

    /** Each tick, looks over part of one tree for changed blocks and changed light. */
    private void checkOne() {
        if (active.isEmpty()) {
            return;
        }
        List<BlockPos> roots = new ArrayList<>(active.keySet());
        checkCursor = (checkCursor + 1) % roots.size();
        BlockPos root = roots.get(checkCursor);
        TreeInstance tree = active.get(root).tree;
        if (TreeMarkers.typeAt(level, root) != tree.type || !tree.checkBlocks(level, CHECKS_PER_TICK)) {
            remove(root, 3);
            return;
        }
        tree.refreshLight(level, CHECKS_PER_TICK, debug);
    }

    private static void rebuildChunks(TreeInstance tree) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockPos p : tree.positions) {
            minX = Math.min(minX, p.getX());
            minY = Math.min(minY, p.getY());
            minZ = Math.min(minZ, p.getZ());
            maxX = Math.max(maxX, p.getX());
            maxY = Math.max(maxY, p.getY());
            maxZ = Math.max(maxZ, p.getZ());
        }
        // One block wider, because neighbouring blocks gain or lose the faces that touch the tree.
        Minecraft.getInstance().levelRenderer.setBlocksDirty(minX - 1, minY - 1, minZ - 1, maxX + 1, maxY + 1, maxZ + 1);
    }

    /** The pass that has already been drawn: the frame, and whether it was the shadow pass. */
    private long drawnPass = -1;
    private Frustum frustum;

    /** Remembers the view being drawn, which is the same for every tree in a pass. */
    public void noteFrustum(Frustum frustum) {
        this.frustum = frustum;
    }

    /**
     * Called when Minecraft draws one of the tree entities. The first call in each pass, normal or shadow, draws
     * every visible tree at once, placed relative to that entity, so the shader is only set up once. The rest of
     * the calls in that pass do nothing.
     */
    public void drawAll(SwayTreeEntity drawing, float partialTick, PoseStack poses) {
        boolean shadow = ShadowPass.active();
        long pass = frameCount * 2 + (shadow ? 1 : 0);
        if (pass == drawnPass) {
            return;
        }
        drawnPass = pass;
        Vec3 camera = camera();
        double now = ticks + (double) partialTick;
        List<TreeInstance.Item> items = new ArrayList<>();
        for (Active a : active.values()) {
            addItem(items, a.entity, a.tree, drawing, camera, now, shadow);
        }
        for (Leaving l : leaving) {
            addItem(items, l.entity, l.tree, drawing, camera, now, shadow);
        }
        TreeInstance.drawBatch(poses.last(), items, settings.wind);
    }

    private void addItem(List<TreeInstance.Item> items, SwayTreeEntity entity, TreeInstance tree, SwayTreeEntity drawing,
                         Vec3 camera, double now, boolean shadow) {
        if (entity.isRemoved() || frustum != null && !frustum.isVisible(entity.getBoundingBoxForCulling())) {
            return;
        }
        double d = distance(tree.root, camera);
        double near = reach * 0.75;
        float t = Mth.clamp((float) ((d - near) / Math.max(1, reach - near)), 0, 1);
        float fade = 1 - t * t * (3 - 2 * t);
        // Ease into the wind when a tree starts moving, and back to rest when it is let go, instead of jumping.
        fade *= ease((now - tree.startedAt) / EASE_IN_TICKS);
        if (tree.endingAt >= 0) {
            fade *= 1 - ease((now - tree.endingAt) / EASE_OUT_TICKS);
        }
        int detail = shadow || d >= settings.mediumRange ? TreeInstance.FAR
                : d >= settings.detailRange ? TreeInstance.MEDIUM : TreeInstance.NEAR;
        items.add(new TreeInstance.Item(tree,
                (float) (entity.getX() - drawing.getX()),
                (float) (entity.getY() - drawing.getY()),
                (float) (entity.getZ() - drawing.getZ()),
                now, fade, detail));
    }

    private static float ease(double t) {
        float x = (float) Mth.clamp(t, 0, 1);
        return x * x * (3 - 2 * x);
    }

    private static Vec3 camera() {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }

    /** Distance ignoring height, so flying above a tree doesn't stop it early. */
    private static double distance(BlockPos pos, Vec3 camera) {
        return Math.hypot(pos.getX() + 0.5 - camera.x, pos.getZ() + 0.5 - camera.z);
    }
}
