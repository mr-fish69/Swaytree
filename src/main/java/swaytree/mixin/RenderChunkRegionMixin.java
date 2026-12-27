package swaytree.mixin;

import net.minecraft.client.renderer.chunk.RenderChunkRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import swaytree.client.HiddenBlocks;

/** Without Sodium: leaves the blocks of animated trees out of chunk meshes. */
@Mixin(RenderChunkRegion.class)
public class RenderChunkRegionMixin {
    @Inject(method = "getBlockState", at = @At("RETURN"), cancellable = true)
    private void swaytree$hide(BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
        if (HiddenBlocks.isHidden(pos.getX(), pos.getY(), pos.getZ())) {
            cir.setReturnValue(HiddenBlocks.replacement(cir.getReturnValue()));
        }
    }
}
