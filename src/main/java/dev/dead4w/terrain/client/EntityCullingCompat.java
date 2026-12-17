package dev.dead4w.terrain.client;

import dev.dead4w.terrain.TerrainVoxel;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.util.function.Consumer;

/** Keep the optional API out of class signatures, including on older Entity Culling releases. */
final class EntityCullingCompat {
    private static volatile boolean active;
    private static boolean suggested;

    static boolean active() {
        return active;
    }

    static void init() {
        if (!ModList.get().isLoaded("entityculling")) {
            NeoForge.EVENT_BUS.addListener(EntityCullingCompat::suggest);
            return;
        }
        try {
            String pkg = "dev.tr7zw.entityculling.versionless.";
            Class<?> api = Class.forName(pkg + "api.EntityCullingAPIVersionless");
            Class<?> provider = Class.forName(pkg + "api.CullingProvider");
            Class<?> vec = Class.forName(pkg + "occlusionculling.util.Vec3d");
            var lookup = MethodHandles.publicLookup();
            var constructor = lookup.unreflectConstructor(vec.getConstructor(double.class, double.class, double.class));
            var visible = lookup.unreflect(provider.getMethod("isAABBVisible", vec, vec));
            var event = api.getMethod("getCULLING_EVENT");
            Consumer<Object> callback = source -> check(source, constructor, visible);
            event.getReturnType().getMethod("register", Consumer.class).invoke(event.invoke(null), callback);
            active = true;
            TerrainVoxel.LOG.info("Entity Culling section visibility enabled");
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            TerrainVoxel.LOG.warn("Entity Culling API unavailable, using distance only", e);
        }
    }

    // The provider and its ray cache are valid only on the culling thread during this event.
    private static void check(Object source, MethodHandle constructor, MethodHandle visible) {
        if (!active) return;
        try {
            VoxelDetail.checkVisibility(key -> {
                double x = SectionPos.x(key) * 16, y = SectionPos.y(key) * 16, z = SectionPos.z(key) * 16;
                Object min = constructor.invoke(x, y, z);
                Object max = constructor.invoke(x + 16, y + 16, z + 16);
                return (boolean) visible.invoke(source, min, max);
            });
        } catch (Throwable failure) {
            if (failure instanceof VirtualMachineError error) throw error;
            active = false;
            TerrainVoxel.LOG.warn("Section visibility failed, using distance only", failure);
        }
    }

    private static void suggest(ClientPlayerNetworkEvent.LoggingIn event) {
        if (suggested) return;
        suggested = true;
        Minecraft.getInstance().gui.getChat().addMessage(Component.translatable("terrain_voxel.entity_culling_tip")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withClickEvent(new ClickEvent(
                        ClickEvent.Action.OPEN_URL, "https://modrinth.com/mod/entityculling"))));
    }
}
