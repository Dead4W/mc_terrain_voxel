package dev.dead4w.terrain;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class TerrainWorldgen {
    public static final DeferredRegister<Feature<?>> FEATURES =
            DeferredRegister.create(Registries.FEATURE, TerrainVoxel.MOD_ID);
    public static final DeferredHolder<Feature<?>, Feature<NoneFeatureConfiguration>> SMOOTH_TERRAIN =
            FEATURES.register("smooth_terrain", SmoothTerrainFeature::new);
    public static final DeferredHolder<Feature<?>, Feature<NoneFeatureConfiguration>> SMOOTH_CAVES =
            FEATURES.register("smooth_caves", SmoothCavesFeature::new);

    static void register(IEventBus modBus) {
        FEATURES.register(modBus);
    }

    private TerrainWorldgen() {}
}
