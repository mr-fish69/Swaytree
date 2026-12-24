package swaytree;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricEntityTypeBuilder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;

/** SwayTree only runs on the client. Nothing it adds is saved in worlds or sent over the network. */
public class SwayTree implements ModInitializer {
    public static final String MOD_ID = "swaytree";

    /** Only ever created on the client, to draw an animated tree. Never saved or sent over the network. */
    public static final EntityType<SwayTreeEntity> TREE_ENTITY =
            FabricEntityTypeBuilder.<SwayTreeEntity>create(MobCategory.MISC, SwayTreeEntity::new)
                    .dimensions(EntityDimensions.fixed(0.5f, 0.5f))
                    .disableSaving()
                    .disableSummon()
                    .build();

    @Override
    public void onInitialize() {
        Registry.register(BuiltInRegistries.ENTITY_TYPE, new ResourceLocation(MOD_ID, "swaying_tree"), TREE_ENTITY);
    }
}
