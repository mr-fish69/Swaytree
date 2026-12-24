package swaytree.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Says which file to use in WorldPainter once a tree has been created. */
public class CreatedScreen extends Screen {
    private final String file;

    public CreatedScreen(String file) {
        super(Component.literal("Tree created"));
        this.file = file;
    }

    @Override
    protected void init() {
        int x = width / 2 - 100;
        int y = height / 2 + 20;
        addRenderableWidget(Button.builder(Component.literal("Open folder"), b -> TreeListScreen.openFolder()).bounds(x, y, 98, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(x + 102, y, 98, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        renderBackground(g);
        g.drawCenteredString(font, title, width / 2, height / 2 - 50, 0xFFFFFF);
        g.drawCenteredString(font, "In WorldPainter, add this file to a custom object layer:", width / 2, height / 2 - 28, 0xA0A0A0);
        g.drawCenteredString(font, file, width / 2, height / 2 - 14, 0x80FF80);
        g.drawCenteredString(font, "Keep it in this folder too, because the mod needs it.", width / 2, height / 2, 0xA0A0A0);
        super.render(g, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(new TreeListScreen());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
