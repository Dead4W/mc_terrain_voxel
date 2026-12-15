package dev.dead4w.terrain.mixin;

import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.UUID;

@Mixin(ItemEntity.class)
public interface KelpItemAccess {
    @Accessor("thrower") UUID terrain_voxel$thrower();
    @Invoker("tryToMerge") void terrain_voxel$merge(ItemEntity other);
}
