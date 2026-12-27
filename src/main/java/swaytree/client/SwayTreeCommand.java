package swaytree.client;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

/** /swaytree opens the menu. /swaytree status, reload and debug are for finding problems. */
final class SwayTreeCommand {
    private SwayTreeCommand() {}

    static void register(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        dispatcher.register(ClientCommandManager.literal("swaytree")
                .executes(c -> {
                    SwayTreeClient.openMenuNextTick();
                    return 1;
                })
                .then(ClientCommandManager.literal("status").executes(c -> {
                    TreeManager.INSTANCE.status().forEach(line -> say(c.getSource(), line));
                    return 1;
                }))
                .then(ClientCommandManager.literal("reload").executes(c -> {
                    boolean ok = TreeManager.INSTANCE.reload();
                    say(c.getSource(), ok ? "Reloaded." : "There's a mistake in a settings file, so the old settings are still in use.");
                    TreeManager.INSTANCE.status().forEach(line -> say(c.getSource(), line));
                    return ok ? 1 : 0;
                }))
                .then(ClientCommandManager.literal("debug").executes(c -> {
                    TreeManager.INSTANCE.setDebug(!TreeManager.INSTANCE.debug());
                    say(c.getSource(), TreeManager.INSTANCE.debug()
                            ? "Debug colours on: trunk red, each branch its own colour, leaves a paler version of their branch."
                            : "Debug colours off.");
                    return 1;
                })));
    }

    private static void say(FabricClientCommandSource source, String text) {
        source.sendFeedback(Component.literal(text));
    }
}
