package dev.dead4w.terrain;

import dev.dead4w.terrain.mixin.KelpItemAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Old ocean chunks can contain hundreds of loose kelp items each. Only batch saved drops on load. */
@EventBusSubscriber(modid = TerrainVoxel.MOD_ID)
final class KelpDrops {
    private record Batch(ServerLevel level, long chunk) {}
    private static final Map<Batch, List<ItemEntity>> loaded = new HashMap<>();

    @SubscribeEvent
    static void load(EntityJoinLevelEvent event) {
        if (!event.loadedFromDisk() || !(event.getEntity() instanceof ItemEntity item)
                || !(event.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()
                || !item.getItem().is(Items.KELP) || item.getTarget() != null
                || ((KelpItemAccess) item).terrain_voxel$thrower() != null) return;
        loaded.computeIfAbsent(new Batch(level, item.chunkPosition().toLong()), k -> new ArrayList<>()).add(item);
    }

    @SubscribeEvent
    static void tick(ServerTickEvent.Post event) {
        // Wait until the entity manager has finished inserting the whole chunk.
        for (var entry : loaded.entrySet()) {
            if (entry.getValue().size() < 16) continue;
            Map<Long, ItemEntity> stacks = new HashMap<>();
            for (ItemEntity item : entry.getValue()) {
                if (!item.isAddedToLevel() || !item.isAlive() || item.level() != entry.getKey().level()
                        || item.hasPickUpDelay() || item.getAge() < 0 || item.getAge() >= 6000
                        || item.lifespan != 6000 || !item.getItem().is(Items.KELP)
                        || item.hasCustomName() || item.isPassenger() || item.isVehicle()) continue;
                // Four-block cells keep the drops close. Vanilla checks stack limits and components,
                // keeps the younger age and removes the emptied entity.
                long cell = BlockPos.asLong(item.getBlockX() >> 2, item.getBlockY() >> 2, item.getBlockZ() >> 2);
                ItemEntity previous = stacks.put(cell, item);
                if (previous == null) continue;
                ((KelpItemAccess) item).terrain_voxel$merge(previous);
                if (item.isRemoved()) stacks.put(cell, previous);
            }
        }
        loaded.clear();
    }

    @SubscribeEvent
    static void stop(ServerStoppedEvent event) {
        loaded.clear();
    }
}
