package swaytree;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/**
 * A client-only stand-in for one animated tree. Being an entity means the tree is drawn in the
 * normal view and in shader shadow passes without any special handling.
 */
public class SwayTreeEntity extends Entity {
    /** The client's tree data (a TreeInstance). Kept as Object so a server can load this class. */
    public Object tree;
    private AABB cullingBox;

    public SwayTreeEntity(EntityType<? extends SwayTreeEntity> type, Level level) {
        super(type, level);
        noPhysics = true;
    }

    public void setCullingBox(AABB box) {
        cullingBox = box;
    }

    @Override
    public AABB getBoundingBoxForCulling() {
        return cullingBox != null ? cullingBox : getBoundingBox();
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double distance) {
        return true;
    }

    @Override
    public void tick() {
    }

    @Override
    protected void defineSynchedData() {
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
    }
}
