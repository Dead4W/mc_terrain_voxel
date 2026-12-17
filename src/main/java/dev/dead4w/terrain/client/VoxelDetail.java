package dev.dead4w.terrain.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;

import java.util.Iterator;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Workers bake whole sections. Rebuild only sections crossing the detail boundary. */
final class VoxelDetail {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    private static final ModConfigSpec.IntValue DISTANCE = BUILDER
            .comment("Detailed voxel radius in blocks, measured to section centers. Farther terrain uses cubes.")
            .defineInRange("voxelRenderDistance", 128, 0, 1024);
    private static volatile View view;

    private static final class Sections {
        final ConcurrentHashMap<Long, Boolean> detail = new ConcurrentHashMap<>();
        final ConcurrentHashMap<Long, Long> hidden = new ConcurrentHashMap<>();
        Iterator<Long> cursor; // Owned by the culling thread.
    }

    @FunctionalInterface
    interface Visibility {
        boolean visible(long key) throws Throwable;
    }

    static void checkVisibility(Visibility test) throws Throwable {
        View snapshot = view;
        if (snapshot == null) return;
        Sections sections = snapshot.sections;
        if (sections.cursor == null || !sections.cursor.hasNext())
            sections.cursor = sections.detail.keySet().iterator();
        int budget = 8;
        while (budget > 0 && sections.cursor.hasNext()) {
            long key = sections.cursor.next();
            if (!snapshot.candidate(key)) continue;
            budget--;
            if (test.visible(key)) sections.hidden.remove(key);
            else sections.hidden.put(key, System.nanoTime());
        }
    }

    private record View(Level level, BlockPos camera, int radius,
                        Sections sections) {
        double distanceSquared(long key) {
            double dx = SectionPos.x(key) * 16 + 8 - camera.getX();
            double dy = SectionPos.y(key) * 16 + 8 - camera.getY();
            double dz = SectionPos.z(key) * 16 + 8 - camera.getZ();
            return dx * dx + dy * dy + dz * dz;
        }

        boolean candidate(long key) {
            double distance = distanceSquared(key);
            return SectionPos.y(key) * 16 + 16 <= camera.getY() && distance > 32 * 32
                    && distance <= Math.min(radius * radius, 112 * 112);
        }

        boolean detailed(long key) {
            if (radius == 0 || distanceSquared(key) > radius * radius) return false;
            if (!EntityCullingCompat.active() || !candidate(key)) return true;
            Long lastHidden = sections.hidden.get(key);
            return lastHidden == null || System.nanoTime() - lastHidden > TimeUnit.SECONDS.toNanos(5);
        }
    }

    static void init(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, BUILDER.build());
        NeoForge.EVENT_BUS.addListener(VoxelDetail::tick);
    }

    static boolean detailed(Level level, BlockPos pos) {
        View current = view;
        if (current == null || current.level != level) return true;
        long key = SectionPos.asLong(pos);
        Boolean cached = current.sections.detail.get(key);
        return cached != null ? cached : current.sections.detail.computeIfAbsent(key, current::detailed);
    }

    private static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.getCameraEntity() == null) {
            view = null;
            return;
        }
        BlockPos camera = mc.gameRenderer.getMainCamera().getBlockPosition().immutable();
        int radius = DISTANCE.get();
        View old = view;
        if (old == null || old.level != mc.level) {
            view = new View(mc.level, camera, radius, new Sections());
            return;
        }
        // Periodically catch sections first registered by a worker during the previous traversal.
        if (old.camera.equals(camera) && old.radius == radius && mc.level.getGameTime() % (EntityCullingCompat.active() ? 2 : 20) != 0) return;
        View next = new View(mc.level, camera, radius, old.sections);
        view = next;
        old.sections.detail.forEach((key, previous) -> {
            int x = SectionPos.x(key), z = SectionPos.z(key);
            if (!mc.level.hasChunk(x, z)) {
                old.sections.detail.remove(key);
                old.sections.hidden.remove(key);
            } else if (previous != next.detailed(key)) {
                old.sections.detail.put(key, !previous);
                mc.levelRenderer.setSectionDirty(x, SectionPos.y(key), z);
            }
        });
    }
}
