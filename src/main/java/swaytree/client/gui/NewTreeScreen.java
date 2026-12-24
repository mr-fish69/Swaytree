package swaytree.client.gui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.Screen;
import swaytree.client.TreeManager;

/** Picks the schematic for a new tree type. Files can also be dragged onto the window. */
public class NewTreeScreen extends PagedScreen {
    private static final Path WORLDEDIT = FabricLoader.getInstance().getConfigDir().resolve("worldedit").resolve("schematics");

    private final List<Path> files = new ArrayList<>();
    private String dropMessage;

    public NewTreeScreen(Screen parent) {
        super("New tree", parent);
    }

    @Override
    protected void init() {
        files.clear();
        files.addAll(TreeManager.INSTANCE.newFiles());
        if (Files.isDirectory(WORLDEDIT)) {
            try (Stream<Path> list = Files.list(WORLDEDIT)) {
                list.filter(p -> p.toString().endsWith(".schem")).sorted().forEach(files::add);
            } catch (IOException e) {
                // WorldEdit's folder is only a shortcut, so carry on without it.
            }
        }
        message = dropMessage != null ? dropMessage
                : files.isEmpty() ? "Drag a tree's .schem file onto this window" : "Choose a schematic, or drag one onto this window";
        super.init();
    }

    @Override
    protected int rowCount() {
        return files.size();
    }

    @Override
    protected void addRow(int index, int x, int y, int rowWidth) {
        Path file = files.get(index);
        String from = file.startsWith(WORLDEDIT) ? "  (WorldEdit)" : "";
        button(file.getFileName() + from, x, y, rowWidth, () -> minecraft.setScreen(EditTreeScreen.forNew(this, file)));
    }

    @Override
    protected void addBottomButtons(int y) {
        button("Open folder", width / 2 - 154, y, 100, TreeListScreen::openFolder);
        button("Refresh", width / 2 - 50, y, 100, () -> {
            dropMessage = null;
            TreeManager.INSTANCE.reload();
            rebuildWidgets();
        });
        button("Back", width / 2 + 54, y, 100, this::onClose);
    }

    @Override
    public void onFilesDrop(List<Path> dropped) {
        int added = 0;
        String problem = null;
        for (Path file : dropped) {
            String name = file.getFileName().toString();
            Path target = TreeManager.TREES_FOLDER.resolve(name);
            if (!name.endsWith(".schem")) {
                problem = name + " isn't a .schem file";
            } else if (Files.exists(target)) {
                problem = name + " is already in the trees folder";
            } else {
                try {
                    Files.copy(file, target);
                    added++;
                } catch (IOException e) {
                    problem = "Couldn't copy " + name;
                }
            }
        }
        dropMessage = problem != null ? problem : "Added " + added + (added == 1 ? " file" : " files") + ". Choose one to set it up.";
        TreeManager.INSTANCE.reload();
        rebuildWidgets();
    }
}
