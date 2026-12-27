package swaytree.mixin;

import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import swaytree.client.HiddenBlocks;

/**
 * With Sodium 0.5: the same as RenderChunkRegionMixin. Targets Sodium's own getBlockState(int, int, int),
 * which its BlockPos version also goes through. Skipped when Sodium isn't installed.
 */
@Pseudo
@Mixin(targets = "me.jellysquid.mods.sodium.client.world.WorldSlice", remap = false)
public class SodiumWorldSliceMixin {
    @Inject(method = "getBlockState", at = @At("RETURN"), cancellable = true, remap = false)
    private void swaytree$hide(int x, int y, int z, CallbackInfoReturnable<BlockState> cir) {
        if (HiddenBlocks.isHidden(x, y, z)) {
            cir.setReturnValue(HiddenBlocks.replacement(cir.getReturnValue()));
        }
    }
}
