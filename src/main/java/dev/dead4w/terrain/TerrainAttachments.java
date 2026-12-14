package dev.dead4w.terrain;

import com.mojang.serialization.Codec;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import java.util.Arrays;
import java.util.function.Supplier;
import java.util.stream.IntStream;

public final class TerrainAttachments {
    public static final DeferredRegister<AttachmentType<?>> TYPES =
            DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, TerrainVoxel.MOD_ID);

    /**
     * Original ground height of every column of a smoothed chunk ({@code x | z << 4}). Neighbour chunks smooth
     * against it, so seams match however deep the surface was cut.
     */
    public static final Supplier<AttachmentType<int[]>> ORIGINAL_GROUND = TYPES.register("original_ground",
            () -> AttachmentType.<int[]>builder(() -> new int[0])
                    .serialize(Codec.INT_STREAM.xmap(IntStream::toArray, Arrays::stream))
                    .build());

    /** Partial blocks in the chunk. Synced with the chunk; there is no block entity. */
    public static final Supplier<AttachmentType<VoxelStore>> VOXELS = TYPES.register("voxels",
            () -> AttachmentType.serializable(VoxelStore::new).sync(VoxelStore.STREAM).build());

    private TerrainAttachments() {}
}
