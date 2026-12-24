package swaytree.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.InvalidateRenderStateCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import swaytree.SwayTree;
import swaytree.client.gui.TreeListScreen;

public class SwayTreeClient implements ClientModInitializer {
    private static boolean openMenu;

    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(SwayTree.TREE_ENTITY, SwayTreeRenderer::new);
        ClientTickEvents.END_WORLD_TICK.register(TreeManager.INSTANCE::tick);
        WorldRenderEvents.END.register(context -> TreeManager.INSTANCE.frameDrawn());
        // Runs when every chunk is rebuilt: F3+A, resource packs, switching shaders, video settings.
        InvalidateRenderStateCallback.EVENT.register(TreeManager.INSTANCE::forget);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(TreeManager.INSTANCE::leaveWorld));
        ClientCommandRegistrationCallback.EVENT.register(
                (dispatcher, registries) -> {
                    SwayTreeCommand.register(dispatcher);
                    TreeMarkersCommand.register(dispatcher);
                });

        KeyMapping menuKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.swaytree.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, "key.categories.swaytree"));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            openMenuIfAsked(client, menuKey);
            TreeManager.INSTANCE.watch(client);
        });
    }

    /** Waits a tick, because the chat closes whatever screen is open once a command has run. */
    static void openMenuNextTick() {
        openMenu = true;
    }

    private static void openMenuIfAsked(Minecraft client, KeyMapping key) {
        while (key.consumeClick()) {
            openMenu = true;
        }
        if (openMenu && client.level != null && client.screen == null) {
            openMenu = false;
            client.setScreen(new TreeListScreen());
        }
    }
}
