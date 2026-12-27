package swaytree.client.gui;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.Util;
import swaytree.client.SwaySettings;
import swaytree.client.TreeManager;
import swaytree.client.TreeTemplate;

/** The main menu: every tree type, with buttons to add more and to change the general settings. */
public class TreeListScreen extends PagedScreen {
    private List<TreeTemplate> trees = List.of();

    public TreeListScreen() {
        super("SwayTree", null);
    }

    @Override
    protected void init() {
        trees = new ArrayList<>(TreeManager.INSTANCE.templates().values());
        message = trees.isEmpty() ? "No trees yet. Choose New tree to add one." : "Choose a tree to change how it sways";
        super.init();
    }

    @Override
    protected int rowCount() {
        return trees.size();
    }

    @Override
    protected void addRow(int index, int x, int y, int rowWidth) {
        TreeTemplate t = trees.get(index);
        SwaySettings.Tree tree = TreeManager.INSTANCE.settings().trees.getOrDefault(
                Integer.toString(t.type), new SwaySettings.Tree());
        button(EditTreeScreen.displayName(t.name) + "  (type " + t.type + ", " + EditTreeScreen.presetName(tree.preset) + ")",
                x, y, rowWidth, () -> minecraft.setScreen(EditTreeScreen.forExisting(this, t)));
    }

    @Override
    protected void addBottomButtons(int y) {
        int w = Math.min(100, (width - 30) / 4);
        int x = (width - w * 4 - 12) / 2;
        button("New tree", x, y, w, () -> minecraft.setScreen(new NewTreeScreen(this)));
        button("Wind, distance", x + w + 4, y, w, () -> minecraft.setScreen(new GeneralScreen(this)));
        button("Open folder", x + (w + 4) * 2, y, w, TreeListScreen::openFolder);
        button("Done", x + (w + 4) * 3, y, w, this::onClose);
    }

    static void openFolder() {
        Util.getPlatform().openFile(TreeManager.TREES_FOLDER.toFile());
    }
}
