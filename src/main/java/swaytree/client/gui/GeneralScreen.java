package swaytree.client.gui;

import java.io.IOException;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import swaytree.client.SwaySettings;
import swaytree.client.TreeManager;

/** Distance and wind. Changes apply to the world straight away and are saved when the screen closes. */
public class GeneralScreen extends Screen {
    private final Screen parent;

    public GeneralScreen(Screen parent) {
        super(Component.literal("Wind and distance"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        SwaySettings s = TreeManager.INSTANCE.settings();
        // Two columns: distance and performance on the left, wind on the right.
        int w = Math.min(200, (width - 30) / 2);
        int left = width / 2 - w - 5;
        int right = width / 2 + 5;
        int y = 34;
        addRenderableWidget(new ValueSlider(left, y, w, "Sway distance", " blocks", 16, 256, 8, s.range, v -> s.range = (int) v));
        addRenderableWidget(new ValueSlider(left, y + 22, w, "Full detail within", " blocks", 0, 128, 4, s.detailRange, v -> {
            s.detailRange = (int) v;
            s.mediumRange = Math.max(s.mediumRange, s.detailRange);
        }));
        addRenderableWidget(new ValueSlider(left, y + 44, w, "Medium detail within", " blocks", 0, 256, 4, s.mediumRange, v -> {
            s.mediumRange = (int) v;
            s.detailRange = Math.min(s.detailRange, s.mediumRange);
        }));
        addRenderableWidget(Button.builder(simpleLabel(s), b -> {
            s.simpleDistant = !s.simpleDistant;
            b.setMessage(simpleLabel(s));
            TreeManager.INSTANCE.markAllDirty();
        }).bounds(left, y + 66, w, 20).build());
        addRenderableWidget(new ValueSlider(left, y + 88, w, "Most trees at once", "", 10, 1000, 10, s.maxTrees, v -> s.maxTrees = (int) v));
        addRenderableWidget(new ValueSlider(left, y + 110, w, "Most vertices", "k", 100, 8000, 100, s.maxVertices / 1000.0, v -> s.maxVertices = (int) v * 1000));
        addRenderableWidget(new ValueSlider(left, y + 132, w, "Keep FPS above (0 = off)", "", 0, 240, 5, s.minFps, v -> s.minFps = (int) v));

        addRenderableWidget(new ValueSlider(right, y, w, "Wind strength", "", 0, 3, 0.05, s.wind.strength, v -> s.wind.strength = (float) v));
        addRenderableWidget(new ValueSlider(right, y + 22, w, "Wind speed", "", 0.1, 3, 0.05, s.wind.speed, v -> s.wind.speed = (float) v));
        addRenderableWidget(new ValueSlider(right, y + 44, w, "Wind direction", "\u00b0", 0, 355, 5, s.wind.direction, v -> s.wind.direction = (float) v));
        addRenderableWidget(new ValueSlider(right, y + 66, w, "Gusts", "", 0, 1, 0.05, s.wind.gusts, v -> s.wind.gusts = (float) v));
        addRenderableWidget(new ValueSlider(right, y + 88, w, "Variation", "", 0, 1, 0.05, s.wind.variation, v -> s.wind.variation = (float) v));
        addRenderableWidget(new ValueSlider(right, y + 110, w, "Lowest wind", "", 0, 1, 0.05, s.wind.minimum, v -> s.wind.minimum = (float) v));
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(width / 2 - 100, Math.min(y + 166, height - 24), 200, 20).build());
    }

    private static Component simpleLabel(SwaySettings s) {
        return Component.literal("Simple distant trees: " + (s.simpleDistant ? "On" : "Off"));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        // No dark background, so the trees can be seen changing.
        g.drawCenteredString(font, title, width / 2, 8, 0xFFFFFF);
        g.drawCenteredString(font, "Distance and performance", width / 2 - Math.min(200, (width - 30) / 2) / 2 - 5, 22, 0xA0A0A0);
        g.drawCenteredString(font, "Wind", width / 2 + Math.min(200, (width - 30) / 2) / 2 + 5, 22, 0xA0A0A0);
        super.render(g, mouseX, mouseY, delta);
    }

    @Override
    public void removed() {
        try {
            TreeManager.INSTANCE.settings().save();
        } catch (IOException e) {
            TreeManager.LOG.error("Couldn't save the settings", e);
        }
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
