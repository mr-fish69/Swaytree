package swaytree.client.gui;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleConsumer;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.AABB;
import swaytree.client.SchemFile;
import swaytree.client.SwaySettings;
import swaytree.client.TreeInstance;
import swaytree.client.TreeManager;
import swaytree.client.TreeTemplate;

/** Sets how one tree type sways, next to a moving preview. Used for new trees and existing ones. */
public class EditTreeScreen extends Screen {
    private final Screen parent;
    private final String name;
    private final int type;
    /** The schematic to add a root to, or null when changing a tree that already exists. */
    private final Path newFile;
    private final SwaySettings.Tree original;

    private String preset;
    private SwaySettings.Sway sway;
    private SchemFile schem;
    private int[] trunk;
    private TreeTemplate template;
    private TreeInstance preview;
    private AABB previewBox;
    private boolean showParts;
    private String problem;
    private boolean saved;

    private EditTreeScreen(Screen parent, String name, int type, Path newFile) {
        super(Component.literal(displayName(name)));
        this.parent = parent;
        this.name = name;
        this.type = type;
        this.newFile = newFile;
        this.original = TreeManager.INSTANCE.settings().trees.get(Integer.toString(type));
        if (newFile == null) {
            SwaySettings.Tree tree = original != null ? original : new SwaySettings.Tree();
            preset = TreeManager.INSTANCE.settings().presets.containsKey(tree.preset) ? tree.preset : "balanced";
            sway = TreeManager.INSTANCE.settings().swayFor(tree);
        }
    }

    static EditTreeScreen forExisting(Screen parent, TreeTemplate template) {
        return new EditTreeScreen(parent, template.name, template.type, null);
    }

    static EditTreeScreen forNew(Screen parent, Path file) {
        return new EditTreeScreen(parent, file.getFileName().toString(), TreeManager.INSTANCE.nextType(), file);
    }

    static String displayName(String file) {
        return TreeManager.baseName(file).replace("_rooted", "").replace('_', ' ');
    }

    static String presetName(String preset) {
        return preset.replace('_', ' ');
    }

    @Override
    protected void init() {
        loadTree();
        int w = Math.min(180, width / 2 - 15);
        int x = 10;
        int y = 24;
        if (sway != null) {
            List<String> presets = new ArrayList<>(TreeManager.INSTANCE.settings().presets.keySet());
            addRenderableWidget(CycleButton.<String>builder(p -> Component.literal(presetName(p)))
                    .withValues(presets)
                    .withInitialValue(preset)
                    .create(x, y, w, 20, Component.literal("Preset"), (button, chosen) -> {
                        preset = chosen;
                        sway = presetSway();
                        apply();
                        rebuildWidgets();
                    }));
            slider(x, y + 22, w, "Trunk sway", 0, 5, sway.trunkSway, v -> sway.trunkSway = (float) v);
            slider(x, y + 44, w, "Trunk speed", 0, 3, sway.trunkSpeed, v -> sway.trunkSpeed = (float) v);
            slider(x, y + 66, w, "Branch sway", 0, 4, sway.branchSway, v -> sway.branchSway = (float) v);
            slider(x, y + 88, w, "Branch speed", 0, 3, sway.branchSpeed, v -> sway.branchSpeed = (float) v);
            slider(x, y + 110, w, "Leaf flutter", 0, 2, sway.leafFlutter, v -> sway.leafFlutter = (float) v);
            slider(x, y + 132, w, "Leaf speed", 0, 3, sway.leafSpeed, v -> sway.leafSpeed = (float) v);
        }
        int half = (w - 4) / 2;
        button(showParts ? "Real colours" : "Show parts", x, y + 160, half, () -> {
            showParts = !showParts;
            rebuildWidgets();
        }).active = preview != null;
        button("Blocks...", x + half + 4, y + 160, half,
                () -> minecraft.setScreen(new BlockPartsScreen(this, template.blocks))).active = template != null;
        button(newFile == null ? "Save" : "Create", x, y + 182, half, this::save).active = preview != null && problem == null;
        button("Cancel", x + half + 4, y + 182, half, this::onClose);
        apply();
    }

    private Button button(String text, int x, int y, int w, Runnable action) {
        return addRenderableWidget(Button.builder(Component.literal(text), b -> action.run()).bounds(x, y, w, 20).build());
    }

    private void slider(int x, int y, int w, String label, double min, double max, double value, DoubleConsumer set) {
        addRenderableWidget(new ValueSlider(x, y, w, label, "", min, max, 0.05, value, v -> {
            set.accept(v);
            apply();
        }));
    }

    private SwaySettings.Sway presetSway() {
        SwaySettings.Tree tree = new SwaySettings.Tree();
        tree.preset = preset;
        return TreeManager.INSTANCE.settings().swayFor(tree);
    }

    /** Reads the tree again each time the screen opens, as its blocks may have just been changed. */
    private void loadTree() {
        TreeManager manager = TreeManager.INSTANCE;
        template = null;
        closePreview();
        problem = null;
        if (newFile == null) {
            template = manager.templates().get(type);
            if (template == null) {
                problem = "This tree can't be read any more";
                return;
            }
        } else {
            if (type < 0) {
                problem = "All the tree type numbers have been used";
                return;
            }
            try {
                if (schem == null) {
                    schem = new SchemFile(newFile);
                }
            } catch (IOException | RuntimeException e) {
                problem = "Couldn't read it: " + e.getMessage();
                return;
            }
            if (schem.hasRoot()) {
                problem = "This file already has a SwayTree marker. Drag it onto the New tree screen instead.";
                return;
            }
            trunk = schem.findTrunkBase(manager.parts());
            if (trunk == null) {
                template = TreeTemplate.read(schem, name, type, 0, -1, 0, manager.parts());
                problem = noWoodMessage(schem);
                return;
            }
            template = TreeTemplate.read(schem, name, type, trunk[0], trunk[1] - 1, trunk[2], manager.parts());
            if (sway == null) {
                preset = template.suggestedPreset();
                sway = presetSway();
            }
        }
        if (template.size() == 0) {
            problem = "Nothing in this tree is marked as wood or leaves";
            return;
        }
        closePreview();
        PreviewWorld world = new PreviewWorld(template.states(), minecraft.level, minecraft.player.blockPosition());
        preview = new TreeInstance(world, BlockPos.ZERO, type, template.matches(), sway, showParts);
        previewBox = preview.bounds();
    }

    /** Shows the current values in the preview, and on trees of this type in the world. */
    private void apply() {
        if (preview != null && sway != null) {
            preview.setSway(sway);
        }
        if (newFile == null && sway != null) {
            TreeManager manager = TreeManager.INSTANCE;
            manager.settings().trees.put(Integer.toString(type), manager.settings().treeFrom(preset, sway));
            manager.refreshSway(type);
        }
    }

    private void save() {
        TreeManager manager = TreeManager.INSTANCE;
        try {
            String output = null;
            if (newFile != null) {
                String base = TreeManager.baseName(name).replaceAll("[^A-Za-z0-9 _.-]", "_");
                Path target = TreeManager.TREES_FOLDER.resolve(base + "_rooted.schem");
                for (int i = 2; Files.exists(target); i++) {
                    target = TreeManager.TREES_FOLDER.resolve(base + "_" + i + "_rooted.schem");
                }
                schem.saveWithSign(target, trunk[0], trunk[1], trunk[2], type);
                output = target.getFileName().toString();
            }
            manager.settings().trees.put(Integer.toString(type), manager.settings().treeFrom(preset, sway));
            manager.settings().save();
            saved = true;
            if (output == null) {
                minecraft.setScreen(parent);
            } else {
                manager.reload();
                minecraft.setScreen(new CreatedScreen(output));
            }
        } catch (IOException | RuntimeException e) {
            TreeManager.LOG.error("Couldn't save the tree", e);
            problem = "Couldn't save: " + e.getMessage();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        renderBackground(g);
        int left = Math.min(180, width / 2 - 15) + 20;
        g.drawString(font, title, 10, 9, 0xFFFFFF);
        if (preview != null) {
            drawPreview(g, left, 10, width - 10, height - 26);
        }
        String note = problem != null ? problem : showParts
                ? "Red is trunk, bright is branches, pale is leaves" : template.size() + " blocks, type " + type;
        int y = problem != null ? height / 2 - 20 : height - 20;
        for (var line : font.split(Component.literal(note), width - left - 10)) {
            g.drawString(font, line, left, y, problem != null ? 0xFF8080 : 0xA0A0A0);
            y += 10;
        }
        super.render(g, mouseX, mouseY, delta);
    }

    private void drawPreview(GuiGraphics g, int x1, int y1, int x2, int y2) {
        double tall = previewBox.maxY - previewBox.minY + 2;
        double wide = Math.max(previewBox.maxX - previewBox.minX, previewBox.maxZ - previewBox.minZ) * 1.3 + 2;
        float scale = (float) Math.min((y2 - y1) / tall, (x2 - x1) / wide);
        double time = Util.getMillis() / 50.0;
        g.flush();
        g.enableScissor(x1, y1, x2, y2);
        PoseStack poses = g.pose();
        poses.pushPose();
        poses.translate((x1 + x2) / 2f, y2 - scale, 400);
        // Turned over rather than mirrored, so faces still point the right way.
        poses.scale(scale, scale, scale);
        poses.mulPose(Axis.XP.rotationDegrees(192));
        poses.mulPose(Axis.YP.rotationDegrees((float) (time * 0.6 % 360)));
        preview.draw(poses.last(), time, 1, TreeInstance.NEAR, TreeManager.INSTANCE.settings().wind);
        poses.popPose();
        g.disableScissor();
    }

    /**
     * Explains why no trunk was found: either the file's blocks aren't in this game, or none of them is marked as
     * wood. Every block in the file is also written to the log, to help track down problems.
     */
    private static String noWoodMessage(SchemFile schem) {
        Map<String, Integer> counts = schem.blockCounts();
        TreeManager.LOG.info("Blocks in {} with no wood found: {}", schem.sourceName, counts);
        List<String> missing = new ArrayList<>();
        int known = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (e.getKey().equals("minecraft:air")) {
                continue;
            }
            if (TreeTemplate.blockFor(e.getKey()) == null) {
                missing.add(e.getKey());
            } else {
                known++;
            }
        }
        if (counts.size() <= 1) {
            return "No wood found: the file has no blocks in it.";
        }
        if (!missing.isEmpty()) {
            String list = String.join(", ", missing.subList(0, Math.min(4, missing.size())))
                    + (missing.size() > 4 ? " and " + (missing.size() - 4) + " more" : "");
            return "No wood found. These blocks aren't in this game, so they were skipped: " + list
                    + (known > 0 ? ". If the trunk is one of the other blocks, choose Blocks and mark it as wood." : ".");
        }
        return "No wood found. Choose Blocks and mark the trunk as wood.";
    }

    private void closePreview() {
        if (preview != null) {
            preview.close();
            preview = null;
        }
    }

    @Override
    public void removed() {
        closePreview();
    }

    /** Puts an existing tree back how it was unless it was saved. */
    @Override
    public void onClose() {
        if (!saved && newFile == null) {
            TreeManager manager = TreeManager.INSTANCE;
            if (original != null) {
                manager.settings().trees.put(Integer.toString(type), original);
            } else {
                manager.settings().trees.remove(Integer.toString(type));
            }
            manager.refreshSway(type);
        }
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
