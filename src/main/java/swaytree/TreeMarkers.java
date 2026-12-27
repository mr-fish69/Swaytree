package swaytree;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;

/**
 * How a tree is marked: a vanilla sign buried three blocks under the trunk, so two blocks below the ground surface,
 * reading "swaytree" on its first line and the tree type on its second. Signs with anything else on them are
 * ignored. The "root" is the ground block directly under the trunk.
 */
public final class TreeMarkers {
    public static final String SIGN_WORD = "swaytree";
    public static final int MAX_SIGN_TYPE = 9999;
    /** How far the sign is below the root, the ground block directly under the trunk. */
    public static final int SIGN_DEPTH = 2;

    private TreeMarkers() {}

    /** The tree type on a sign, or -1 if it isn't a SwayTree sign. */
    public static int signType(BlockEntity blockEntity) {
        if (!(blockEntity instanceof SignBlockEntity sign)) {
            return -1;
        }
        String first = sign.getFrontText().getMessage(0, false).getString().trim();
        if (!first.equalsIgnoreCase(SIGN_WORD)) {
            return -1;
        }
        return parseType(sign.getFrontText().getMessage(1, false).getString());
    }

    /** The tree type of a tree whose trunk starts just above root, or -1 if it has no marker. */
    public static int typeAt(BlockGetter level, BlockPos root) {
        return signType(level.getBlockEntity(root.below(SIGN_DEPTH)));
    }

    /** The text of one line of a sign as saved in a schematic, which is JSON. */
    public static String lineText(String json) {
        try {
            JsonElement e = JsonParser.parseString(json);
            if (e.isJsonPrimitive()) {
                return e.getAsString();
            }
            if (e.isJsonObject() && e.getAsJsonObject().has("text")) {
                return e.getAsJsonObject().get("text").getAsString();
            }
        } catch (RuntimeException ignored) {
            // Not JSON: plain text.
        }
        return json;
    }

    public static int parseType(String text) {
        try {
            int type = Integer.parseInt(text.trim());
            return type >= 0 && type <= MAX_SIGN_TYPE ? type : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
