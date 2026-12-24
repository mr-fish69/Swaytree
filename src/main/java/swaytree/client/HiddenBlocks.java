package swaytree.client;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.Collection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Positions left out of chunk meshes. Chunk building threads read this while the main thread changes it,
 * so every change publishes a fresh map and published maps are never modified.
 */
public final class HiddenBlocks {
    /** Section position to a 4096-bit set of hidden blocks. */
    private static volatile Long2ObjectOpenHashMap<long[]> hidden = new Long2ObjectOpenHashMap<>();

    private HiddenBlocks() {}

    public static boolean isHidden(int x, int y, int z) {
        Long2ObjectOpenHashMap<long[]> map = hidden;
        if (map.isEmpty()) {
            return false;
        }
        long[] bits = map.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        int i = index(x, y, z);
        return bits != null && (bits[i >> 6] >>> (i & 63) & 1L) != 0;
    }

    /** Air, or water if the hidden block was waterlogged. */
    public static BlockState replacement(BlockState original) {
        return original.getFluidState().createLegacyBlock();
    }

    public static void set(Collection<BlockPos> positions, boolean hide) {
        Long2ObjectOpenHashMap<long[]> next = new Long2ObjectOpenHashMap<>(hidden);
        Long2ObjectOpenHashMap<long[]> copied = new Long2ObjectOpenHashMap<>();
        for (BlockPos p : positions) {
            long key = SectionPos.asLong(p.getX() >> 4, p.getY() >> 4, p.getZ() >> 4);
            long[] bits = copied.get(key);
            if (bits == null) {
                long[] old = next.get(key);
                bits = old == null ? new long[64] : old.clone();
                copied.put(key, bits);
                next.put(key, bits);
            }
            int i = index(p.getX(), p.getY(), p.getZ());
            if (hide) {
                bits[i >> 6] |= 1L << (i & 63);
            } else {
                bits[i >> 6] &= ~(1L << (i & 63));
            }
        }
        if (!hide) {
            next.values().removeIf(HiddenBlocks::isBlank);
        }
        hidden = next;
    }

    public static void clear() {
        hidden = new Long2ObjectOpenHashMap<>();
    }

    private static boolean isBlank(long[] bits) {
        for (long b : bits) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private static int index(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }
}
