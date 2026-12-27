package swaytree.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.resources.ResourceLocation;
import swaytree.SwayTreeEntity;

public class SwayTreeRenderer extends EntityRenderer<SwayTreeEntity> {
    public SwayTreeRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @Override
    public boolean shouldRender(SwayTreeEntity entity, Frustum frustum, double x, double y, double z) {
        TreeManager.INSTANCE.noteFrustum(frustum);
        return entity.tree != null && frustum.isVisible(entity.getBoundingBoxForCulling());
    }

    @Override
    public void render(SwayTreeEntity entity, float yaw, float partialTick, PoseStack poses,
                       MultiBufferSource buffers, int packedLight) {
        if (entity.tree instanceof TreeInstance) {
            TreeManager.INSTANCE.drawAll(entity, partialTick, poses);
        }
    }

    @Override
    public ResourceLocation getTextureLocation(SwayTreeEntity entity) {
        return TextureAtlas.LOCATION_BLOCKS;
    }
}
