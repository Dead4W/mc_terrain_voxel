package dev.dead4w.terrain.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Smooth walking up 1/16 voxel slopes. Vanilla step-up takes the lowest candidate height that gets any further,
 * which on fine steps is often a partial move: the entity then counts a horizontal collision and loses its speed
 * every tick. Here, when the move was cut short, the candidate that reaches farthest (lowest among equals) wins.
 */
@Mixin(Entity.class)
public abstract class EntityStepMixin {
    @Shadow public abstract AABB getBoundingBox();
    @Shadow public abstract float maxUpStep();
    @Shadow public abstract boolean onGround();
    @Shadow public abstract Level level();

    @Shadow
    private static List<VoxelShape> collectColliders(Entity entity, Level level, List<VoxelShape> collisions, AABB box) {
        throw new AssertionError();
    }

    @Shadow
    private static float[] collectCandidateStepUpHeights(AABB box, List<VoxelShape> colliders, float deltaY, float maxUpStep) {
        throw new AssertionError();
    }

    @Shadow
    private static Vec3 collideWithShapes(Vec3 delta, AABB box, List<VoxelShape> shapes) {
        throw new AssertionError();
    }

    @Inject(method = "collide", at = @At("RETURN"), cancellable = true)
    private void terrain_voxel$farthestStep(Vec3 vec, CallbackInfoReturnable<Vec3> cir) {
        Vec3 res = cir.getReturnValue();
        double want = vec.horizontalDistanceSqr();
        if (want < 1e-8 || res.horizontalDistanceSqr() >= want - 1e-9) return;
        if (maxUpStep() <= 0 || !onGround() || vec.y > 0) return;
        Entity self = (Entity) (Object) this;
        AABB box = getBoundingBox();
        List<VoxelShape> near = level().getEntityCollisions(self, box.expandTowards(vec));
        AABB reach = box.expandTowards(vec.x, maxUpStep(), vec.z).expandTowards(0, -1.0E-5F, 0);
        List<VoxelShape> colliders = collectColliders(self, level(), near, reach);
        Vec3 best = null;
        for (float h : collectCandidateStepUpHeights(box, colliders, maxUpStep(), (float) res.y)) {
            Vec3 v = collideWithShapes(new Vec3(vec.x, h, vec.z), box, colliders);
            if (best == null || v.horizontalDistanceSqr() > best.horizontalDistanceSqr() + 1e-9) best = v;
            if (v.horizontalDistanceSqr() >= want - 1e-9) break;
        }
        if (best != null && best.horizontalDistanceSqr() > res.horizontalDistanceSqr() + 1e-9) cir.setReturnValue(best);
    }
}
