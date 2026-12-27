package swaytree.client;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import swaytree.TreeMarkers;

/** One tree type, loaded from a .schem that contains a tree root. */
public final class TreeTemplate {
    /**
     * How much of the tree has to be there. In a dense forest, neighbouring trees replace many leaves,
     * so the wood counts for more than the leaves.
     */
    private static final float MIN_WOOD_MATCH = 0.8f;
    private static final float MIN_MATCH = 0.45f;
    private static final int SAMPLE = 200;

    /** A moving block, positioned relative to the root. */
    private record Cell(int x, int y, int z, Block block, BlockState state, boolean wood) {}

    /** A block found in the world that belongs to a tree. */
    public record Match(BlockPos pos, Block block, boolean wood) {}

    public final String name;
    public final int type;
    private final List<Cell> cells = new ArrayList<>();
    /** Every kind of block in the file, including those that don't move. */
    public final Set<Block> blocks = new LinkedHashSet<>();

    private TreeTemplate(String name, int type) {
        this.name = name;
        this.type = type;
    }

    public int size() {
        return cells.size();
    }

    /** Empty if the file has no SwayTree sign in it. */
    public static Optional<TreeTemplate> load(Path path, BlockParts parts) throws IOException {
        SchemFile schem = new SchemFile(path);
        int[] sign = schem.signMarker();
        if (sign == null) {
            return Optional.empty();
        }
        return Optional.of(read(schem, path.getFileName().toString(), sign[3], sign[0], sign[1] + TreeMarkers.SIGN_DEPTH, sign[2], parts));
    }

    /** Reads a tree whose root is, or is going to be, at (rx, ry, rz). */
    public static TreeTemplate read(SchemFile schem, String name, int type, int rx, int ry, int rz, BlockParts parts) {
        TreeTemplate template = new TreeTemplate(name, type);
        BlockState[] states = new BlockState[schem.palette.length];
        for (int y = 0; y < schem.height; y++) {
            for (int z = 0; z < schem.length; z++) {
                for (int x = 0; x < schem.width; x++) {
                    String id = schem.blockId(schem.index(x, y, z));
                    Block block = blockFor(id);
                    if (block == null || block.defaultBlockState().isAir() || id.startsWith("swaytree:")) {
                        continue;
                    }
                    template.blocks.add(block);
                    Part part = parts.of(block);
                    if (part != Part.STATIC && y > ry) {
                        int paletteId = schem.data[schem.index(x, y, z)];
                        if (states[paletteId] == null) {
                            states[paletteId] = stateFor(schem.palette[paletteId], block);
                        }
                        template.cells.add(new Cell(x - rx, y - ry, z - rz, block, states[paletteId], part == Part.WOOD));
                    }
                }
            }
        }
        return template;
    }

    private static BlockState stateFor(String text, Block block) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), text, false).blockState();
        } catch (CommandSyntaxException e) {
            return block.defaultBlockState();
        }
    }

    /** The tree as it is in the file, standing on a root at (0, 0, 0). */
    public Map<BlockPos, BlockState> states() {
        Map<BlockPos, BlockState> out = new HashMap<>();
        cells.forEach(c -> out.put(new BlockPos(c.x, c.y, c.z), c.state));
        return out;
    }

    public List<Match> matches() {
        return cells.stream().map(c -> new Match(new BlockPos(c.x, c.y, c.z), c.block, c.wood)).toList();
    }

    /** A starting point for the sway, from how tall the tree is for its width. */
    public String suggestedPreset() {
        int height = cells.stream().mapToInt(c -> c.y).max().orElse(1);
        int width = 1 + 2 * cells.stream().mapToInt(c -> Math.max(Math.abs(c.x), Math.abs(c.z))).max().orElse(0);
        float ratio = (float) height / width;
        return ratio > 1.8f ? "tall_skinny" : ratio < 0.9f ? "short_wide" : "balanced";
    }

    public static Block blockFor(String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        return key == null ? null : BuiltInRegistries.BLOCK.getOptional(key).orElse(null);
    }

    /**
     * Finds this tree standing on a root, whichever way WorldPainter turned or mirrored it.
     * Returns null if not enough of it is there.
     */
    public List<Match> findAt(Level level, BlockPos root) {
        if (cells.isEmpty()) {
            return null;
        }
        int stride = Math.max(1, cells.size() / SAMPLE);
        int best = 0;
        int bestHits = -1;
        for (int orientation = 0; orientation < 8; orientation++) {
            int hits = 0;
            for (int i = 0; i < cells.size(); i += stride) {
                Cell cell = cells.get(i);
                if (level.getBlockState(position(cell, root, orientation)).is(cell.block)) {
                    hits++;
                }
            }
            if (hits > bestHits) {
                bestHits = hits;
                best = orientation;
            }
        }
        List<Match> found = new ArrayList<>(cells.size());
        int wood = 0;
        int woodFound = 0;
        for (Cell cell : cells) {
            BlockPos pos = position(cell, root, best);
            boolean there = level.getBlockState(pos).is(cell.block);
            if (cell.wood) {
                wood++;
                if (there) {
                    woodFound++;
                }
            }
            if (there) {
                found.add(new Match(pos, cell.block, cell.wood));
            }
        }
        boolean enough = woodFound >= wood * MIN_WOOD_MATCH && found.size() >= cells.size() * MIN_MATCH;
        return enough ? found : null;
    }

    /** Orientations 0 to 3 are quarter turns, and 4 to 7 are the same turns after mirroring. */
    private static BlockPos position(Cell cell, BlockPos root, int orientation) {
        int x = orientation >= 4 ? -cell.x : cell.x;
        int z = cell.z;
        for (int i = 0; i < (orientation & 3); i++) {
            int turned = -z;
            z = x;
            x = turned;
        }
        return root.offset(x, cell.y, z);
    }
}
