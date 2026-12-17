package dev.dead4w.terrain.client;

import dev.dead4w.terrain.TerrainBlocks;
import dev.dead4w.terrain.VoxelMaterials;
import dev.dead4w.terrain.block.VoxelBlock;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.resources.model.Material;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.level.GrassColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;

/** Swaps the full-cube baked model of every voxel block for the 1/16 mesh. */
public final class TerrainClient {
    private TerrainClient() {}

    public static void init(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        VoxelDetail.init(container);
        EntityCullingCompat.init();
        modBus.addListener(TerrainClient::models);
        modBus.addListener(TerrainClient::blockColors);
        ShotRunner.init();
    }

    private static void models(ModelEvent.ModifyBakingResult event) {
        for (var state : net.minecraft.world.level.block.Blocks.CACTUS.getStateDefinition().getPossibleStates()) {
            var loc = BlockModelShaper.stateToModelLocation(state);
            event.getModels().computeIfPresent(loc, (key, model) -> new CactusModel(model));
        }
        var atlas = InventoryMenu.BLOCK_ATLAS;
        var snow = sprite(event, atlas, "minecraft:block/snow");
        var materials = VoxelMaterials.all();
        for (int i = 0; i < materials.size() && i < TerrainBlocks.VOXEL.size(); i++) {
            VoxelMaterials.Material material = materials.get(i);
            VoxelBlock block = TerrainBlocks.VOXEL.get(i);
            var top = sprite(event, atlas, material.top());
            var side = sprite(event, atlas, material.side());
            var bottom = sprite(event, atlas, material.bottom());
            for (var state : block.getStateDefinition().getPossibleStates()) {
                var loc = BlockModelShaper.stateToModelLocation(state);
                var original = event.getModels().get(loc);
                if (original == null) continue;
                boolean wrapTop = material.side().endsWith("_side");
                event.getModels().put(loc, new VoxelBakedModel(original, top, side, bottom, snow, material.tintTop(), wrapTop));
            }
        }
    }

    private static net.minecraft.client.renderer.texture.TextureAtlasSprite sprite(
            ModelEvent.ModifyBakingResult event, ResourceLocation atlas, String texture) {
        return event.getTextureGetter().apply(new Material(atlas, ResourceLocation.parse(texture)));
    }

    private static void blockColors(RegisterColorHandlersEvent.Block event) {
        // Any primary block can carry tinted grass as its second material.
        for (VoxelBlock block : TerrainBlocks.VOXEL) {
            event.register((state, level, pos, tint) -> level != null && pos != null
                    ? BiomeColors.getAverageGrassColor(level, pos) : GrassColor.getDefaultColor(),
                    block);
        }
    }
}
