package dev.dead4w.terrain.mixin;

import dev.dead4w.terrain.ChunkLevel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;

/** Sodium passes its slice to getModelData. The voxel attachment lives on the owning client level. */
@Pseudo
@Mixin(targets = "net.caffeinemc.mods.sodium.client.world.LevelSlice", remap = false)
public abstract class SodiumLevelSliceMixin implements ChunkLevel {
    @Shadow @Final private ClientLevel level;

    @Override
    public Level terrain_voxel$level() {
        return level;
    }
}
