package swaytree.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import swaytree.TreeMarkers;

/** /treeroots [radius]: counts the SwayTree signs in loaded chunks around you, by tree type. Changes nothing. */
final class TreeMarkersCommand {
    private static final int DEFAULT_RADIUS = 128;
    private static final int MAX_RADIUS = 512;
    private static final int MAX_LISTED = 5;

    private TreeMarkersCommand() {}

    static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(ClientCommandManager.literal("treeroots")
                .executes(c -> scan(c.getSource(), DEFAULT_RADIUS))
                .then(ClientCommandManager.argument("radius", IntegerArgumentType.integer(16, MAX_RADIUS))
                        .executes(c -> scan(c.getSource(), IntegerArgumentType.getInteger(c, "radius")))));
    }

    private static int scan(FabricClientCommandSource source, int radius) {
        ClientLevel level = source.getWorld();
        BlockPos centre = BlockPos.containing(source.getPosition());
        Map<Integer, Integer> countByType = new TreeMap<>();
        List<BlockPos> noTrunk = new ArrayList<>();
        int total = 0;
        for (int cx = (centre.getX() - radius) >> 4; cx <= (centre.getX() + radius) >> 4; cx++) {
            for (int cz = (centre.getZ() - radius) >> 4; cz <= (centre.getZ() + radius) >> 4; cz++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) {
                    continue;
                }
                for (BlockEntity be : chunk.getBlockEntities().values()) {
                    int type = TreeMarkers.signType(be);
                    if (type < 0) {
                        continue;
                    }
                    total++;
                    countByType.merge(type, 1, Integer::sum);
                    BlockPos trunk = be.getBlockPos().above(TreeMarkers.SIGN_DEPTH + 1);
                    if (!level.getBlockState(trunk).is(BlockTags.LOGS)) {
                        noTrunk.add(trunk);
                    }
                }
            }
        }
        say(source, "SwayTree signs found: " + total);
        countByType.forEach((type, count) -> say(source, "  type " + type + ": " + count));
        if (!noTrunk.isEmpty()) {
            say(source, "Without a log three blocks above the sign: " + noTrunk.size()
                    + " (normal for trunks not made of logs, such as some Conquest Reforged ones)");
            noTrunk.stream().limit(MAX_LISTED).forEach(p -> say(source, "  " + p.toShortString()));
        }
        return total;
    }

    private static void say(FabricClientCommandSource source, String text) {
        source.sendFeedback(Component.literal(text));
    }
}
