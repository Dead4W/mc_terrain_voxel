package dev.dead4w.terrain;

import dev.dead4w.terrain.block.VoxelBlock;
import dev.dead4w.terrain.block.VoxelBlockEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Voxel twins, registered after other mods so extra materials and their base blocks already exist. */
public final class TerrainBlocks {
    /** Twins in {@link VoxelMaterials#all()} order. Filled while blocks are registered. */
    public static final List<VoxelBlock> VOXEL = new ArrayList<>();
    public static Supplier<BlockEntityType<VoxelBlockEntity>> VOXEL_BE;

    private TerrainBlocks() {}

    @SuppressWarnings("DataFlowIssue")
    static void register(RegisterEvent event) {
        if (event.getRegistryKey().equals(Registries.BLOCK)) {
            VOXEL.clear();
            for (VoxelMaterials.Material material : VoxelMaterials.all()) {
                ResourceLocation id = TerrainVoxel.id(material.voxelId());
                ResourceLocation baseId = ResourceLocation.parse(material.base());
                Supplier<Block> base = () -> {
                    Block block = BuiltInRegistries.BLOCK.get(baseId);
                    return block == null ? Blocks.AIR : block;
                };
                event.register(Registries.BLOCK, id, () -> {
                    Block copied = BuiltInRegistries.BLOCK.containsKey(baseId)
                            ? BuiltInRegistries.BLOCK.get(baseId) : Blocks.STONE;
                    return new VoxelBlock(base, BlockBehaviour.Properties.ofFullCopy(copied)
                            .noOcclusion().noLootTable().dynamicShape()
                            // "is a full cube" reads the collision shape and would fill the global shape cache
                            // with one entry per partial block
                            .isRedstoneConductor((s, l, p) -> false)
                            .isSuffocating((s, l, p) -> false)
                            .isViewBlocking((s, l, p) -> false));
                });
                if (BuiltInRegistries.BLOCK.get(id) instanceof VoxelBlock voxel) VOXEL.add(voxel);
            }
            TerrainVoxel.LOG.info("Registered {} voxel blocks", VOXEL.size());
        }
        if (event.getRegistryKey().equals(Registries.BLOCK_ENTITY_TYPE)) {
            event.register(Registries.BLOCK_ENTITY_TYPE, TerrainVoxel.id("voxel"), () -> {
                BlockEntityType<VoxelBlockEntity> type = BlockEntityType.Builder.of(
                        VoxelBlockEntity::new, VOXEL.toArray(Block[]::new)).build(null);
                VOXEL_BE = () -> type;
                return type;
            });
        }
    }
}
