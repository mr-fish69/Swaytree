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
    private static final Path AXIOM = FabricLoader.getInstance().getConfigDir().resolve("axiom").resolve("blueprints");
    /** How many folders deep to look, as Axiom blueprints can be sorted into folders. */
    private static final int FOLDER_DEPTH = 4;

    private final List<Path> files = new ArrayList<>();
    private String dropMessage;

    public NewTreeScreen(Screen parent) {
        super("New tree", parent);
    }

    @Override
    protected void init() {
        files.clear();
        files.addAll(TreeManager.INSTANCE.newFiles());
        addFrom(WORLDEDIT);
        addFrom(AXIOM);
        message = dropMessage != null ? dropMessage
                : files.isEmpty() ? "Drag a tree's .schem, .schematic or .bp file onto this window"
                : "Choose a tree file, or drag one onto this window";
        super.init();
    }

    /** WorldEdit's and Axiom's folders are only shortcuts, so a problem reading one is ignored. */
    private void addFrom(Path folder) {
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (Stream<Path> list = Files.walk(folder, FOLDER_DEPTH)) {
            list.filter(p -> Files.isRegularFile(p) && TreeManager.isTreeFile(p)).sorted().forEach(files::add);
        } catch (IOException | RuntimeException e) {
            // Carry on without it.
        }
    }

    @Override
    protected int rowCount() {
        return files.size();
    }

    @Override
    protected void addRow(int index, int x, int y, int rowWidth) {
        Path file = files.get(index);
        String from = file.startsWith(WORLDEDIT) ? "  (WorldEdit)" : file.startsWith(AXIOM) ? "  (Axiom)" : "";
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
            if (!TreeManager.isTreeFile(file)) {
                problem = name + " isn't a .schem, .schematic or .bp file";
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
