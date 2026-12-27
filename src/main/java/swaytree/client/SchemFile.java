package swaytree.client;

import com.mojang.serialization.Dynamic;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.NbtOps;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.BlockStateData;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.properties.Property;
import swaytree.TreeMarkers;

/** The blocks of a tree file: a Sponge .schem (versions 1 to 3), an older .schematic, or an Axiom blueprint. */
public final class SchemFile {
    /** Axiom blueprints start with this number. */
    private static final int AXIOM_MAGIC = 0x0AE5BB36;
    /** Minecraft 1.20.1, written into schematics converted from other formats. */
    private static final int DATA_VERSION = 3465;
    /** The data version of Minecraft's table of old block numbers. */
    private static final int FIRST_NAMED_VERSION = 1451;
    /** Minecraft 1.13, for Sponge schematics too old to record which version saved them. */
    private static final int FIRST_SPONGE_VERSION = 1519;

    private CompoundTag file;
    /** Where the size and offset are stored. */
    private CompoundTag root;
    /** Where the blocks are stored: the same as root before version 3. */
    private CompoundTag blocks;
    private String dataKey;

    /** True if reading the file changed any of its blocks, so a SwayTree file needs saving again. */
    public boolean cleaned;
    /** The name of the file this was read from. */
    public String sourceName = "";
    public int width;
    public int height;
    public int length;
    /** Block state text for each palette number. */
    public String[] palette;
    /** Palette numbers in x, then z, then y order. */
    public int[] data;

    /**
     * Reads a Sponge .schem file, an older MCEdit or Schematica .schematic file, or an Axiom blueprint (.bp).
     * Files in the older formats are converted to modern blocks as they are read.
     */
    public SchemFile(Path path) throws IOException {
        sourceName = path.getFileName().toString();
        byte[] bytes = Files.readAllBytes(path);
        if (bytes.length >= 4 && ByteBuffer.wrap(bytes, 0, 4).getInt() == AXIOM_MAGIC) {
            readAxiom(bytes);
            return;
        }
        CompoundTag tag;
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            tag = NbtIo.readCompressed(in);
        }
        CompoundTag top = tag.contains("Schematic", Tag.TAG_COMPOUND) ? tag.getCompound("Schematic") : tag;
        if (top.contains("Palette", Tag.TAG_COMPOUND) || top.contains("Blocks", Tag.TAG_COMPOUND)) {
            readSponge(tag, top);
        } else if (top.contains("Blocks", Tag.TAG_BYTE_ARRAY)) {
            readLegacy(top);
        } else {
            throw new IOException("not a schematic SwayTree can read");
        }
    }

    private void readSponge(CompoundTag tag, CompoundTag top) throws IOException {
        file = tag;
        root = top;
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
        // Files without a version are from before Sponge version 2 recorded one, which began with Minecraft 1.13.
        int version = root.contains("DataVersion") ? root.getInt("DataVersion") : FIRST_SPONGE_VERSION;
        for (String key : paletteTag.getAllKeys()) {
            String fixed = clean(upgradeText(key, version));
            if (!fixed.equals(key)) {
                cleaned = true;
            }
            palette[paletteTag.getInt(key)] = fixed;
        }
        data = decode(bytes, width * height * length);
    }

    /** Renames a block written as text, such as "minecraft:grass_path[...]", to its name in this Minecraft. */
    private static String upgradeText(String state, int version) {
        if (version <= 0 || version >= DATA_VERSION) {
            return state;
        }
        CompoundTag entry = new CompoundTag();
        int bracket = state.indexOf('[');
        entry.putString("Name", bracket < 0 ? state : state.substring(0, bracket));
        if (bracket >= 0 && state.endsWith("]")) {
            CompoundTag properties = new CompoundTag();
            for (String pair : state.substring(bracket + 1, state.length() - 1).split(",")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    properties.putString(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
            entry.put("Properties", properties);
        }
        return stateText(upgrade(entry, version));
    }

    /**
     * MCEdit and Schematica files from before Minecraft 1.13, which store each block as a number and a data value.
     * Minecraft's own table converts them to modern blocks. Blocks from mods are read from the file's own list of
     * names where it has one, and get their default state.
     */
    private void readLegacy(CompoundTag top) throws IOException {
        width = top.getShort("Width") & 0xFFFF;
        height = top.getShort("Height") & 0xFFFF;
        length = top.getShort("Length") & 0xFFFF;
        byte[] ids = top.getByteArray("Blocks");
        byte[] meta = top.getByteArray("Data");
        byte[] add = top.getByteArray("AddBlocks");
        int count = width * height * length;
        if (ids.length < count) {
            throw new IOException("block data is damaged");
        }
        Map<Integer, String> modded = new HashMap<>();
        CompoundTag schematica = top.getCompound("SchematicaMapping");
        for (String name : schematica.getAllKeys()) {
            modded.put((int) schematica.getShort(name), name);
        }
        CompoundTag mcedit = top.getCompound("BlockIDs");
        for (String id : mcedit.getAllKeys()) {
            try {
                modded.put(Integer.parseInt(id), mcedit.getString(id));
            } catch (NumberFormatException ignored) {
                // Not a block number.
            }
        }
        Map<Integer, Integer> seen = new HashMap<>();
        List<String> names = new ArrayList<>();
        names.add("minecraft:air");
        data = new int[count];
        for (int i = 0; i < count; i++) {
            int id = ids[i] & 0xFF;
            if (add.length > i >> 1) {
                id |= ((i & 1) == 0 ? add[i >> 1] & 0x0F : (add[i >> 1] & 0xF0) >> 4) << 8;
            }
            int value = i < meta.length ? meta[i] & 0x0F : 0;
            int key = id << 4 | value;
            Integer index = seen.get(key);
            if (index == null) {
                index = names.size();
                names.add(legacyState(id, value, modded));
                seen.put(key, index);
            }
            data[i] = index;
        }
        palette = names.toArray(new String[0]);
        cleanPalette();
        makeEmptyFile();
    }

    private static String legacyState(int id, int value, Map<Integer, String> modded) {
        if (id == 0) {
            return "minecraft:air";
        }
        String name = modded.get(id);
        if (name != null && !name.startsWith("minecraft:")) {
            return name;
        }
        return describe(BlockStateData.getTag(id << 4 | value));
    }

    /**
     * Minecraft's table of old block numbers gives the names blocks had when they first got names, in the 1.13
     * snapshots. Some were renamed later, such as spruce_bark to spruce_wood, so the block goes through the same
     * fixes Minecraft uses when it loads an old world.
     */
    private static <T> String describe(Dynamic<T> state) {
        try {
            state = DataFixers.getDataFixer().update(References.BLOCK_STATE, state, FIRST_NAMED_VERSION, DATA_VERSION);
        } catch (RuntimeException e) {
            // Keep the name from the table.
        }
        String name = state.get("Name").asString("minecraft:air");
        Map<String, String> properties = state.get("Properties").asMap(k -> k.asString(""), v -> v.asString(""));
        if (properties.isEmpty()) {
            return name;
        }
        StringBuilder out = new StringBuilder(name).append('[');
        new TreeMap<>(properties).forEach((k, v) -> out.append(k).append('=').append(v).append(','));
        out.setCharAt(out.length() - 1, ']');
        return out.toString();
    }

    /**
     * Axiom blueprints: a header, a thumbnail picture, then the blocks in 16 by 16 by 16 sections, each stored the
     * way Minecraft stores a chunk section. Only the blocks are read.
     */
    private void readAxiom(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        in.readInt();
        in.skipNBytes(in.readInt());
        in.skipNBytes(in.readInt());
        byte[] blockBytes = in.readNBytes(in.readInt());
        CompoundTag blockData;
        try (InputStream blockIn = new ByteArrayInputStream(blockBytes)) {
            blockData = NbtIo.readCompressed(blockIn);
        }
        int version = blockData.getInt("DataVersion");
        ListTag regions = blockData.getList("BlockRegion", Tag.TAG_COMPOUND);
        if (regions.isEmpty()) {
            throw new IOException("the blueprint has no blocks");
        }
        Map<Long, String> found = new HashMap<>();
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int r = 0; r < regions.size(); r++) {
            CompoundTag region = regions.getCompound(r);
            int sx = region.getInt("X") << 4;
            int sy = region.getInt("Y") << 4;
            int sz = region.getInt("Z") << 4;
            CompoundTag states = region.getCompound("BlockStates");
            ListTag paletteList = states.getList("palette", Tag.TAG_COMPOUND);
            String[] sectionPalette = new String[paletteList.size()];
            for (int p = 0; p < sectionPalette.length; p++) {
                sectionPalette[p] = stateText(upgrade(paletteList.getCompound(p), version));
            }
            if (sectionPalette.length == 0) {
                continue;
            }
            int[] indices = unpackSection(states.getLongArray("data"), sectionPalette.length);
            for (int i = 0; i < 4096; i++) {
                String state = sectionPalette[Math.min(indices[i], sectionPalette.length - 1)];
                if (isEmpty(state)) {
                    continue;
                }
                int x = sx + (i & 15);
                int y = sy + (i >> 8);
                int z = sz + (i >> 4 & 15);
                found.put(BlockPos.asLong(x, y, z), state);
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                minZ = Math.min(minZ, z);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
                maxZ = Math.max(maxZ, z);
            }
        }
        if (found.isEmpty()) {
            throw new IOException("the blueprint has no blocks");
        }
        width = maxX - minX + 1;
        height = maxY - minY + 1;
        length = maxZ - minZ + 1;
        Map<String, Integer> paletteIndex = new HashMap<>();
        List<String> names = new ArrayList<>();
        names.add("minecraft:air");
        paletteIndex.put("minecraft:air", 0);
        data = new int[width * height * length];
        for (Map.Entry<Long, String> e : found.entrySet()) {
            long pos = e.getKey();
            int index = paletteIndex.computeIfAbsent(e.getValue(), state -> {
                names.add(state);
                return names.size() - 1;
            });
            data[index(BlockPos.getX(pos) - minX, BlockPos.getY(pos) - minY, BlockPos.getZ(pos) - minZ)] = index;
        }
        palette = names.toArray(new String[0]);
        cleanPalette();
        makeEmptyFile();
    }

    /** Renames a block saved by an older Minecraft, as Minecraft does when it loads old worlds. */
    private static CompoundTag upgrade(CompoundTag entry, int version) {
        if (version <= 0 || version >= DATA_VERSION) {
            return entry;
        }
        try {
            Dynamic<Tag> fixed = DataFixers.getDataFixer().update(References.BLOCK_STATE,
                    new Dynamic<>(NbtOps.INSTANCE, entry), version, DATA_VERSION);
            return fixed.getValue() instanceof CompoundTag tag ? tag : entry;
        } catch (RuntimeException e) {
            return entry;
        }
    }

    private void cleanPalette() {
        for (int i = 0; i < palette.length; i++) {
            if (palette[i] != null) {
                palette[i] = clean(palette[i]);
            }
        }
    }

    /**
     * Makes a block's properties ones this game accepts, as some tools refuse a schematic that has any they don't
     * know. Leaves from before Minecraft 1.13 had decayable and check_decay instead of persistent, and Minecraft only
     * replaces those when it loads a whole world, so they are replaced here. Any other property the block doesn't
     * have, or a value it can't take, is dropped. Blocks that aren't in this game are left as they are.
     */
    static String clean(String state) {
        int bracket = state.indexOf('[');
        if (bracket < 0 || !state.endsWith("]")) {
            return state;
        }
        String name = state.substring(0, bracket);
        Map<String, String> properties = new TreeMap<>();
        for (String pair : state.substring(bracket + 1, state.length() - 1).split(",")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                properties.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        String decayable = properties.remove("decayable");
        properties.remove("check_decay");
        if (decayable != null && !properties.containsKey("persistent")) {
            properties.put("persistent", decayable.equals("false") ? "true" : "false");
        }
        Block block = TreeTemplate.blockFor(name);
        if (block != null) {
            properties.entrySet().removeIf(e -> {
                Property<?> property = block.getStateDefinition().getProperty(e.getKey());
                return property == null || property.getValue(e.getValue()).isEmpty();
            });
        }
        if (properties.isEmpty()) {
            return name;
        }
        StringBuilder out = new StringBuilder(name).append('[');
        properties.forEach((k, v) -> out.append(k).append('=').append(v).append(','));
        out.setCharAt(out.length() - 1, ']');
        return out.toString();
    }

    /** Saves a SwayTree file again after its blocks were cleaned up. Returns false if it isn't a SwayTree file. */
    public boolean saveCleaned(Path target) throws IOException {
        int[] m = signMarker();
        if (!cleaned || m == null) {
            return false;
        }
        saveWithSign(target, m[0], m[1] + TreeMarkers.SIGN_DEPTH + 1, m[2], m[3]);
        return true;
    }

    /** Air, and the blocks Axiom uses to mark empty space in blueprints. */
    private static boolean isEmpty(String state) {
        return state.equals("minecraft:air") || state.equals("minecraft:void_air")
                || state.equals("minecraft:cave_air") || state.equals("minecraft:structure_void");
    }

    private static String stateText(CompoundTag entry) {
        String name = entry.getString("Name");
        CompoundTag properties = entry.getCompound("Properties");
        if (properties.isEmpty()) {
            return name;
        }
        StringBuilder out = new StringBuilder(name).append('[');
        new TreeSet<>(properties.getAllKeys()).forEach(k -> out.append(k).append('=').append(properties.getString(k)).append(','));
        out.setCharAt(out.length() - 1, ']');
        return out.toString();
    }

    /**
     * Palette numbers for the 4096 blocks of a section, packed into longs without splitting a number across two
     * longs. The number of bits per block is worked out from how many longs there are, which works whatever
     * minimum the saving version used.
     */
    static int[] unpackSection(long[] longs, int paletteSize) throws IOException {
        int[] out = new int[4096];
        if (paletteSize <= 1 || longs.length == 0) {
            return out;
        }
        int bits = -1;
        for (int b = Math.max(1, 32 - Integer.numberOfLeadingZeros(paletteSize - 1)); b <= 32; b++) {
            int perLong = 64 / b;
            if ((4096 + perLong - 1) / perLong == longs.length) {
                bits = b;
                break;
            }
        }
        if (bits < 0) {
            throw new IOException("a section of the blueprint is damaged");
        }
        int perLong = 64 / bits;
        long mask = (1L << bits) - 1;
        for (int i = 0; i < 4096; i++) {
            out[i] = (int) (longs[i / perLong] >>> (i % perLong * bits) & mask);
        }
        return out;
    }

    /** Converted files get an empty Sponge schematic behind them, so saving works the same for every format. */
    private void makeEmptyFile() {
        file = new CompoundTag();
        file.putInt("Version", 2);
        file.putInt("DataVersion", DATA_VERSION);
        root = file;
        blocks = file;
        dataKey = "BlockData";
    }

    /** How many of each block ID are in the file, most common first. */
    public Map<String, Integer> blockCounts() {
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < data.length; i++) {
            counts.merge(blockId(i), 1, Integer::sum);
        }
        Map<String, Integer> sorted = new java.util.LinkedHashMap<>();
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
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
        // Blocks from older versions have been renamed as they were read, so the copy is marked as this version.
        out.putInt("DataVersion", Math.max(root.contains("DataVersion") ? root.getInt("DataVersion") : 0, DATA_VERSION));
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
