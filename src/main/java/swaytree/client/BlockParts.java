package swaytree.client;

import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** config/swaytree/block_parts.json: whether each block found in a tree is wood, leaves or static. */
public final class BlockParts {
    private static final Path FILE = SwaySettings.FOLDER.resolve("block_parts.json");
    private static final String[] LEAF_WORDS = {"leaves", "leaf", "foliage", "needles", "vine", "blossom", "moss", "ivy"};
    private static final String[] WOOD_WORDS = {"log", "wood", "branch", "trunk", "bark", "stem", "twig", "beam"};

    private Map<String, String> parts = new TreeMap<>();
    private boolean changed;

    public static BlockParts load() throws IOException, JsonParseException {
        BlockParts result = new BlockParts();
        if (Files.exists(FILE)) {
            try (Reader in = Files.newBufferedReader(FILE)) {
                Map<String, String> read = SwaySettings.GSON.fromJson(in, new TypeToken<TreeMap<String, String>>() {}.getType());
                if (read != null) {
                    result.parts = read;
                }
            }
        }
        return result;
    }

    /** Writes new guesses out so they can be corrected by hand. */
    public void saveIfChanged() throws IOException {
        if (changed) {
            try (Writer out = Files.newBufferedWriter(FILE)) {
                SwaySettings.GSON.toJson(parts, out);
            }
            changed = false;
        }
    }

    /** Records a correction. Call saveIfChanged afterwards. */
    public void set(Block block, Part part) {
        parts.put(BuiltInRegistries.BLOCK.getKey(block).toString(), part.name().toLowerCase(Locale.ROOT));
        changed = true;
    }

    public Part of(Block block) {
        String id = BuiltInRegistries.BLOCK.getKey(block).toString();
        String part = parts.get(id);
        if (part == null) {
            part = guess(block, id).name().toLowerCase(Locale.ROOT);
            parts.put(id, part);
            changed = true;
        }
        try {
            return Part.valueOf(part.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return Part.STATIC;
        }
    }

    private static Part guess(Block block, String id) {
        BlockState state = block.defaultBlockState();
        String name = id.substring(id.indexOf(':') + 1);
        if (state.is(BlockTags.LEAVES) || containsAny(name, LEAF_WORDS)) {
            return Part.LEAVES;
        }
        if (state.is(BlockTags.LOGS) || containsAny(name, WOOD_WORDS)) {
            return Part.WOOD;
        }
        // Unknown full blocks are probably ground. Unknown thin ones are probably something growing on the tree.
        return state.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) ? Part.STATIC : Part.LEAVES;
    }

    private static boolean containsAny(String name, String[] words) {
        for (String word : words) {
            if (name.contains(word)) {
                return true;
            }
        }
        return false;
    }
}
