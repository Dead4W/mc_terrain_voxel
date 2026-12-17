package dev.dead4w.terrain;

import dev.dead4w.terrain.datagen.TerrainDataGen;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import org.slf4j.Logger;
import com.mojang.logging.LogUtils;

@Mod(TerrainVoxel.MOD_ID)
public final class TerrainVoxel {
    public static final String MOD_ID = "terrain_voxel";
    public static final Logger LOG = LogUtils.getLogger();

    public TerrainVoxel(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        TerrainAttachments.TYPES.register(modBus);
        TerrainWorldgen.register(modBus);
        // LOWEST: other mods register their base blocks (and call VoxelMaterials.add) first.
        modBus.addListener(EventPriority.LOWEST, TerrainBlocks::register);
        if (FMLEnvironment.dist.isClient()) dev.dead4w.terrain.client.TerrainClient.init(modBus, container);
        MemoryProfiler.start();
        modBus.addListener(TerrainDataGen::gather);
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
