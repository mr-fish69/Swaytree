package swaytree.client;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Block;
import swaytree.TreeMarkers;

/** The blocks of a Sponge .schem file (versions 1 to 3). */
public final class SchemFile {
    private final CompoundTag file;
    /** Where the size and offset are stored. */
    private final CompoundTag root;
    /** Where the blocks are stored: the same as root before version 3. */
    private final CompoundTag blocks;
    private final String dataKey;

    public final int width;
    public final int height;
    public final int length;
    /** Block state text for each palette number. */
    public final String[] palette;
    /** Palette numbers in x, then z, then y order. */
    public final int[] data;

    public SchemFile(Path path) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            file = NbtIo.readCompressed(in);
        }
        root = file.contains("Schematic", Tag.TAG_COMPOUND) ? file.getCompound("Schematic") : file;
        boolean v3 = root.contains("Blocks", Tag.TAG_COMPOUND);
        blocks = v3 ? root.getCompound("Blocks") : root;
        dataKey = v3 ? "Data" : "BlockData";
        width = root.getShort("Width") & 0xFFFF;
        height = root.getShort("Height") & 0xFFFF;
        length = root.getShort("Length") & 0xFFFF;

        CompoundTag paletteTag = blocks.getCompound("Palette");
        byte[] bytes = blocks.getByteArray(dataKey);
        if (paletteTag.isEmpty() || bytes.length == 0) {
            throw new IOException("not a Sponge .schem file");
        }
        int highest = 0;
        for (String key : paletteTag.getAllKeys()) {
            highest = Math.max(highest, paletteTag.getInt(key));
        }
        palette = new String[highest + 1];
        for (String key : paletteTag.getAllKeys()) {
            palette[paletteTag.getInt(key)] = key;
        }
        data = decode(bytes, width * height * length);
    }

    public int index(int x, int y, int z) {
        return x + z * width + y * width * length;
    }

    /** The block ID at an index, without its properties. */
    public String blockId(int i) {
        String state = palette[data[i]];
        if (state == null) {
            return "minecraft:air";
        }
        int bracket = state.indexOf('[');
        String id = bracket < 0 ? state : state.substring(0, bracket);
        return id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }

    public boolean hasRoot() {
        return signMarker() != null;
    }

    /** The position of a SwayTree sign and its tree type, or null. */
    public int[] signMarker() {
        ListTag list = blocks.getList("BlockEntities", Tag.TAG_COMPOUND);
        if (list.isEmpty()) {
            list = root.getList("BlockEntities", Tag.TAG_COMPOUND);
        }
        if (list.isEmpty()) {
            list = root.getList("TileEntities", Tag.TAG_COMPOUND);
        }
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entity = list.getCompound(i);
            int[] pos = entity.getIntArray("Pos");
            CompoundTag body = entity.contains("Data", Tag.TAG_COMPOUND) ? entity.getCompound("Data") : entity;
            ListTag lines = body.getCompound("front_text").getList("messages", Tag.TAG_STRING);
            if (pos.length < 3 || lines.size() < 2) {
                continue;
            }
            if (TreeMarkers.lineText(lines.getString(0)).trim().equalsIgnoreCase(TreeMarkers.SIGN_WORD)) {
                int type = TreeMarkers.parseType(TreeMarkers.lineText(lines.getString(1)));
                if (type >= 0) {
                    return new int[] {pos[0], pos[1], pos[2], type};
                }
            }
        }
        return null;
    }

    /**
     * Adds the sign's text in the format used before Minecraft 1.20 as well. WorldPainter's "Minecraft 1.19 -
     * 1.20.4" export marks worlds as 1.19 data, so Minecraft upgrades every sign when it loads them, and the upgrade
     * only reads the old format. Without it the signs would come out blank.
     */
    private static void addLegacyText(CompoundTag sign, String first, String second) {
        sign.putString("Text1", "\"" + first + "\"");
        sign.putString("Text2", "\"" + second + "\"");
        sign.putString("Text3", "\"\"");
        sign.putString("Text4", "\"\"");
        sign.putString("Color", "black");
        sign.putBoolean("GlowingText", false);
    }

    /**
     * Moves the sign down in a schematic saved by an earlier SwayTree 1.0.0, which put it one block higher, with
     * only one empty block between the sign and the trunk. Returns true if the file was changed.
     */
    public boolean moveSignDown(Path target) throws IOException {
        int[] m = signMarker();
        if (m == null || m[1] + 2 >= height) {
            return false;
        }
        boolean gapOfOne = blockId(index(m[0], m[1] + 1, m[2])).equals("minecraft:air")
                && !blockId(index(m[0], m[1] + 2, m[2])).equals("minecraft:air");
        if (!gapOfOne) {
            return false;
        }
        saveWithSign(target, m[0], m[1] + 2, m[2], m[3]);
        return true;
    }

    /**
     * Adds the older sign format to a schematic saved by SwayTree 1.0.0 before this fix, so that worlds exported
     * from it keep their sign text. Returns true if the file was changed.
     */
    public boolean addMissingLegacyText(Path target) throws IOException {
        int[] marker = signMarker();
        if (marker == null) {
            return false;
        }
        ListTag list = blocks.getList("BlockEntities", Tag.TAG_COMPOUND);
        if (list.isEmpty()) {
            list = root.getList("BlockEntities", Tag.TAG_COMPOUND);
        }
        boolean changed = false;
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entity = list.getCompound(i);
            int[] pos = entity.getIntArray("Pos");
            if (pos.length >= 3 && pos[0] == marker[0] && pos[1] == marker[1] && pos[2] == marker[2]
                    && !entity.contains("Data", Tag.TAG_COMPOUND) && !entity.contains("Text1")) {
                addLegacyText(entity, TreeMarkers.SIGN_WORD, Integer.toString(marker[3]));
                changed = true;
            }
        }
        if (changed) {
            try (OutputStream stream = Files.newOutputStream(target)) {
                NbtIo.writeCompressed(file, stream);
            }
        }
        return changed;
    }

    /**
     * Saves a copy for WorldPainter with a SwayTree sign three blocks under the trunk base at (x, trunkY, z).
     * Layers are added underneath if needed. The two blocks between the sign and the trunk are left empty, so
     * WorldPainter keeps the ground there, and the offset puts the upper one level with the top of the ground.
     * Always saved in the older version 2 format, which WorldPainter reads block entities from reliably.
     */
    public void saveWithSign(Path target, int x, int trunkY, int z, int type) throws IOException {
        int layer = width * length;
        int depth = TreeMarkers.SIGN_DEPTH + 1;
        int extra = Math.max(0, depth - trunkY);
        int newHeight = height + extra;
        CompoundTag paletteTag = new CompoundTag();
        int[] remap = new int[palette.length];
        int nextId = 0;
        paletteTag.putInt("minecraft:air", nextId++);
        for (int i = 0; i < palette.length; i++) {
            String state = palette[i] == null || palette[i].startsWith("swaytree:") ? "minecraft:air" : palette[i];
            if (!paletteTag.contains(state)) {
                paletteTag.putInt(state, nextId++);
            }
            remap[i] = paletteTag.getInt(state);
        }
        String signState = "minecraft:oak_sign[rotation=0,waterlogged=false]";
        paletteTag.putInt(signState, nextId++);
        int[] next = new int[data.length + extra * layer];
        for (int i = 0; i < data.length; i++) {
            next[i + extra * layer] = remap[data[i]];
        }
        int ground = trunkY - 1 + extra;
        int signY = trunkY - depth + extra;
        for (int g = signY + 1; g <= ground; g++) {
            next[x + z * width + g * layer] = 0;
        }
        next[x + z * width + signY * layer] = paletteTag.getInt(signState);

        CompoundTag sign = new CompoundTag();
        sign.putString("Id", "minecraft:sign");
        sign.put("Pos", new IntArrayTag(new int[] {x, signY, z}));
        CompoundTag front = new CompoundTag();
        ListTag messages = new ListTag();
        messages.add(StringTag.valueOf("\"" + TreeMarkers.SIGN_WORD + "\""));
        messages.add(StringTag.valueOf("\"" + type + "\""));
        messages.add(StringTag.valueOf("\"\""));
        messages.add(StringTag.valueOf("\"\""));
        front.put("messages", messages);
        front.putString("color", "black");
        front.putBoolean("has_glowing_text", false);
        sign.put("front_text", front);
        CompoundTag back = front.copy();
        ListTag empty = new ListTag();
        for (int i = 0; i < 4; i++) {
            empty.add(StringTag.valueOf("\"\""));
        }
        back.put("messages", empty);
        sign.put("back_text", back);
        sign.putBoolean("is_waxed", true);
        addLegacyText(sign, TreeMarkers.SIGN_WORD, Integer.toString(type));
        ListTag blockEntities = new ListTag();
        blockEntities.add(sign);

        CompoundTag out = new CompoundTag();
        out.putInt("Version", 2);
        out.putInt("DataVersion", root.contains("DataVersion") ? root.getInt("DataVersion") : 3465);
        out.putShort("Width", (short) width);
        out.putShort("Height", (short) newHeight);
        out.putShort("Length", (short) length);
        out.put("Offset", new IntArrayTag(new int[] {-x, -ground - 1, -z}));
        out.putInt("PaletteMax", nextId);
        out.put("Palette", paletteTag);
        out.putByteArray("BlockData", encode(next));
        out.put("BlockEntities", blockEntities);
        try (OutputStream stream = Files.newOutputStream(target)) {
            NbtIo.writeCompressed(out, stream);
        }
    }

    /** The wood block nearest the middle of the lowest layer that has any wood, or null if there is none. */
    public int[] findTrunkBase(BlockParts parts) {
        boolean[] known = new boolean[palette.length];
        boolean[] wood = new boolean[palette.length];
        for (int i = 0; i < data.length; i++) {
            int id = data[i];
            if (!known[id]) {
                known[id] = true;
                Block block = TreeTemplate.blockFor(blockId(i));
                wood[id] = block != null && !block.defaultBlockState().isAir() && parts.of(block) == Part.WOOD;
            }
        }
        for (int y = 0; y < height; y++) {
            double sumX = 0;
            double sumZ = 0;
            int count = 0;
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    if (wood[data[index(x, y, z)]]) {
                        sumX += x;
                        sumZ += z;
                        count++;
                    }
                }
            }
            if (count == 0) {
                continue;
            }
            int[] best = null;
            double bestDistance = Double.MAX_VALUE;
            for (int z = 0; z < length; z++) {
                for (int x = 0; x < width; x++) {
                    double d = Math.hypot(x - sumX / count, z - sumZ / count);
                    if (wood[data[index(x, y, z)]] && d < bestDistance) {
                        bestDistance = d;
                        best = new int[] {x, y, z};
                    }
                }
            }
            return best;
        }
        return null;
    }

    private static int[] decode(byte[] bytes, int count) throws IOException {
        int[] out = new int[count];
        int p = 0;
        for (int i = 0; i < count; i++) {
            int value = 0;
            int shift = 0;
            while (true) {
                if (p >= bytes.length || shift > 28) {
                    throw new IOException("block data is damaged");
                }
                byte b = bytes[p++];
                value |= (b & 0x7F) << shift;
                shift += 7;
                if (b >= 0) {
                    break;
                }
            }
            out[i] = value;
        }
        return out;
    }

    private static byte[] encode(int[] values) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(values.length);
        for (int v : values) {
            while ((v & ~0x7F) != 0) {
                out.write(v & 0x7F | 0x80);
                v >>>= 7;
            }
            out.write(v);
        }
        return out.toByteArray();
    }
}
