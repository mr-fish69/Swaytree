package swaytree.client.gui;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import swaytree.client.BlockParts;
import swaytree.client.Part;
import swaytree.client.TreeManager;

/** Corrects which blocks in a tree are wood, leaves, or not part of the moving tree. */
public class BlockPartsScreen extends PagedScreen {
    private final List<Block> blocks;

    public BlockPartsScreen(Screen parent, Collection<Block> blocks) {
        super("Blocks in this tree", parent);
        this.blocks = new ArrayList<>(blocks);
        message = "Static blocks don't move. This applies to every tree that uses the block.";
    }

    @Override
    protected int rowCount() {
        return blocks.size();
    }

    @Override
    protected void addRow(int index, int x, int y, int rowWidth) {
        Block block = blocks.get(index);
        BlockParts parts = TreeManager.INSTANCE.parts();
        addRenderableWidget(CycleButton.<Part>builder(p -> Component.literal(p.name().toLowerCase(Locale.ROOT)))
                .withValues(Part.values())
                .withInitialValue(parts.of(block))
                .create(x, y, rowWidth, 20, block.getName(), (button, part) -> parts.set(block, part)));
    }

    @Override
    protected void addBottomButtons(int y) {
        button("Done", width / 2 - 75, y, 150, this::onClose);
    }

    @Override
    public void onClose() {
        try {
            TreeManager.INSTANCE.parts().saveIfChanged();
        } catch (IOException e) {
            TreeManager.LOG.error("Couldn't save block_parts.json", e);
        }
        TreeManager.INSTANCE.reload();
        super.onClose();
    }
}
