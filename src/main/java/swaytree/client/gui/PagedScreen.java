package swaytree.client.gui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A screen with a title, a list split into pages, and buttons along the bottom. */
abstract class PagedScreen extends Screen {
    private static final int TOP = 40;
    protected static final int ROW = 22;

    protected final Screen parent;
    protected String message = "";
    private int page;

    protected PagedScreen(String title, Screen parent) {
        super(Component.literal(title));
        this.parent = parent;
    }

    protected abstract int rowCount();

    /** Adds the widgets for one row of the list. */
    protected abstract void addRow(int index, int x, int y, int rowWidth);

    protected abstract void addBottomButtons(int y);

    @Override
    protected void init() {
        int perPage = Math.max(1, (height - TOP - 56) / ROW);
        int pages = Math.max(1, (rowCount() + perPage - 1) / perPage);
        page = Math.min(page, pages - 1);
        int rowWidth = Math.min(340, width - 20);
        int x = (width - rowWidth) / 2;
        for (int i = 0; i < perPage && page * perPage + i < rowCount(); i++) {
            addRow(page * perPage + i, x, TOP + i * ROW, rowWidth);
        }
        if (pages > 1) {
            Button back = button("<", x, height - 50, 20, () -> turn(-1));
            Button next = button(">", x + rowWidth - 20, height - 50, 20, () -> turn(1));
            back.active = page > 0;
            next.active = page < pages - 1;
        }
        addBottomButtons(height - 26);
    }

    private void turn(int by) {
        page += by;
        rebuildWidgets();
    }

    protected Button button(String text, int x, int y, int w, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(text), b -> action.run()).bounds(x, y, w, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        renderBackground(g);
        g.drawCenteredString(font, title, width / 2, 10, 0xFFFFFF);
        g.drawCenteredString(font, message, width / 2, 24, 0xA0A0A0);
        super.render(g, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    /** The game carries on behind the menu, so changes can be seen straight away. */
    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
