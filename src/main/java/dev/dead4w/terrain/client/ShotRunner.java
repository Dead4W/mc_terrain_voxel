package dev.dead4w.terrain.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.dead4w.terrain.TerrainVoxel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Dev-only client: {@code -Dterrain_voxel.shots=/path} creates a world, walks to a slope, a shore and a cave,
 * and writes PNGs there. Used by the {@code runShots} Gradle run.
 */
public final class ShotRunner {
    private static final String LEVEL = "shots";
    private static final long SEED = 20261213L;
    private static final int MAX_HOPS = 3;

    private enum Phase { BOOT, WAIT_LEVEL, SETTLED, SCANNING, TRAVEL, SHOOT, DONE }

    private record Shot(String name, double x, double y, double z, float yaw, float pitch, boolean night) {}

    private static Path out;
    private static Phase phase = Phase.BOOT;
    private static boolean creating;
    private static int ticks;
    private static int hops;
    private static List<Shot> shots = List.of();
    private static int shotIndex;
    private static boolean hopOnly;
    private static Shot traveling;
    private static boolean shoot;

    private ShotRunner() {}

    public static void init() {
        String dir = System.getProperty("terrain_voxel.shots", "");
        if (dir.isBlank()) return;
        out = Path.of(dir);
        NeoForge.EVENT_BUS.addListener(ShotRunner::onScreen);
        NeoForge.EVENT_BUS.addListener(ShotRunner::onTick);
        NeoForge.EVENT_BUS.addListener(ShotRunner::onFrame);
        TerrainVoxel.LOG.info("Screenshot run, output {}", out);
    }

    private static void onScreen(ScreenEvent.Init.Post event) {
        if (phase != Phase.BOOT || !(event.getScreen() instanceof TitleScreen) || creating) return;
        creating = true;
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> openWorld(mc));
    }

    private static void openWorld(Minecraft mc) {
        mc.options.pauseOnLostFocus = false;
        mc.options.hideGui = true;
        mc.options.renderDistance().set(6);
        mc.options.simulationDistance().set(8);
        mc.options.bobView().set(false);
        mc.options.fov().set(70);
        mc.options.gamma().set(1.0);
        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        var settings = new net.minecraft.world.level.LevelSettings(LEVEL, GameType.SPECTATOR, false, Difficulty.PEACEFUL,
                true, rules, WorldDataConfiguration.DEFAULT);
        delete(new File(mc.gameDirectory, "saves/" + LEVEL));
        mc.createWorldOpenFlows().createFreshLevel(LEVEL, settings, new WorldOptions(SEED, false, false),
                WorldPresets::createNormalWorldDimensions, mc.screen);
        phase = Phase.WAIT_LEVEL;
        ticks = 0;
    }

    private static void onTick(net.neoforged.neoforge.client.event.ClientTickEvent.Post event) {
        if (phase == Phase.BOOT || phase == Phase.DONE) return;
        Minecraft mc = Minecraft.getInstance();
        if (++ticks > 20 * 60 * 15) {
            TerrainVoxel.LOG.error("Screenshot run timed out in {}", phase);
            finish(mc);
            return;
        }
        if (mc.player == null || mc.level == null || mc.screen != null || mc.getSingleplayerServer() == null) return;
        switch (phase) {
            case WAIT_LEVEL -> {
                if (ticks > 40) {
                    phase = Phase.SETTLED;
                    ticks = 0;
                }
            }
            case SETTLED -> scanOrHop(mc);
            case SCANNING -> {}
            case TRAVEL -> {
                int need = hopOnly ? 60 : 160;
                if ((!areaLoaded(mc) || ticks < need) && ticks < 20 * 50) return;
                if (hopOnly) {
                    phase = Phase.SETTLED;
                    ticks = 0;
                    return;
                }
                phase = Phase.SHOOT;
                ticks = 0;
            }
            case SHOOT -> {
                if (ticks < 20) return;
                shoot = true;
            }
            default -> {}
        }
    }

    private static void scanOrHop(Minecraft mc) {
        var server = mc.getSingleplayerServer();
        server.execute(() -> {
            Found found = scan(server.overworld());
            mc.execute(() -> {
                if (phase != Phase.SCANNING) return;
                if (found.relief < 5 && hops < MAX_HOPS) {
                    hops++;
                    BlockPos at = mc.player.blockPosition();
                    travel(mc, new Shot(null, at.getX() + 320.0, at.getY() + 40, at.getZ(), 0, 20, false), true);
                    return;
                }
                shots = found.shots();
                shotIndex = 0;
                TerrainVoxel.LOG.info("Shots: {}", shots.stream().map(Shot::name).toList());
                if (shots.isEmpty()) {
                    finish(mc);
                    return;
                }
                travel(mc, shots.get(0), false);
            });
        });
        phase = Phase.SCANNING;
    }

    private static void travel(Minecraft mc, Shot shot, boolean hop) {
        hopOnly = hop;
        traveling = shot;
        phase = Phase.TRAVEL;
        ticks = 0;
        var server = mc.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerPlayer player = server.getPlayerList().getPlayer(mc.player.getUUID());
            if (player == null) return;
            ServerLevel level = server.overworld();
            level.setDayTime(6000);
            level.setWeatherParameters(6000, 0, false, false);
            player.removeEffect(MobEffects.NIGHT_VISION);
            if (shot.night) player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 20 * 120, 0, false, false, false));
            player.teleportTo(level, shot.x, shot.y, shot.z, shot.yaw, shot.pitch);
        });
    }

    private static boolean areaLoaded(Minecraft mc) {
        if (traveling == null || mc.level == null) return false;
        int cx = Mth.floor(traveling.x) >> 4, cz = Mth.floor(traveling.z) >> 4;
        var chunks = mc.level.getChunkSource();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                if (!chunks.hasChunk(cx + dx, cz + dz)) return false;
        return true;
    }

    private static void onFrame(RenderFrameEvent.Post event) {
        if (!shoot || phase != Phase.SHOOT) return;
        shoot = false;
        Minecraft mc = Minecraft.getInstance();
        mc.getToasts().clear();
        Shot shot = shots.get(shotIndex);
        try {
            NativeImage image = Screenshot.takeScreenshot(mc.getMainRenderTarget());
            File file = out.resolve(shot.name + ".png").toFile();
            file.getParentFile().mkdirs();
            image.writeToFile(file);
            image.close();
            TerrainVoxel.LOG.info("Wrote {}", file);
        } catch (IOException e) {
            TerrainVoxel.LOG.error("Could not write screenshot {}", shot.name, e);
        }
        shotIndex++;
        if (shotIndex >= shots.size()) finish(mc);
        else travel(mc, shots.get(shotIndex), false);
    }

    private static void finish(Minecraft mc) {
        phase = Phase.DONE;
        mc.execute(mc::stop);
    }

    private record Found(int relief, List<Shot> shots) {}

    /** Reads already loaded chunks only, so the server tick is not stuck generating the world. */
    private static Found scan(ServerLevel level) {
        BlockPos center = level.players().isEmpty() ? level.getSharedSpawnPos() : level.players().get(0).blockPosition();
        var chunks = level.getChunkSource();
        int bestRelief = 0, slopeX = center.getX(), slopeZ = center.getZ(), slopeH = 80;
        int shoreX = Integer.MIN_VALUE, shoreZ = 0, shoreH = 0;
        int caveX = Integer.MIN_VALUE, caveY = 0, caveZ = 0;
        int minCx = Integer.MAX_VALUE, maxCx = Integer.MIN_VALUE, minCz = Integer.MAX_VALUE, maxCz = Integer.MIN_VALUE;
        for (int cx = (center.getX() >> 4) - 12; cx <= (center.getX() >> 4) + 12; cx++)
            for (int cz = (center.getZ() >> 4) - 12; cz <= (center.getZ() >> 4) + 12; cz++) {
                if (!chunks.hasChunk(cx, cz)) continue;
                minCx = Math.min(minCx, cx);
                maxCx = Math.max(maxCx, cx);
                minCz = Math.min(minCz, cz);
                maxCz = Math.max(maxCz, cz);
            }
        if (minCx == Integer.MAX_VALUE) return new Found(0, List.of());
        for (int x = minCx * 16; x < (maxCx + 1) * 16; x += 8)
            for (int z = minCz * 16; z < (maxCz + 1) * 16; z += 8) {
                if (!chunks.hasChunk(x >> 4, z >> 4)) continue;
                int h = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                int min = h, max = h;
                for (int ox = -1; ox <= 1; ox++)
                    for (int oz = -1; oz <= 1; oz++) {
                        int nx = x + ox * 8, nz = z + oz * 8;
                        if (!chunks.hasChunk(nx >> 4, nz >> 4)) continue;
                        int hh = level.getHeight(Heightmap.Types.WORLD_SURFACE, nx, nz);
                        min = Math.min(min, hh);
                        max = Math.max(max, hh);
                    }
                int relief = max - min;
                if (h > 63 && relief > bestRelief) {
                    bestRelief = relief;
                    slopeX = x;
                    slopeZ = z;
                    slopeH = h;
                }
                if (shoreX == Integer.MIN_VALUE && h >= 62 && h <= 70 && waterNear(level, x, h, z)) {
                    shoreX = x;
                    shoreZ = z;
                    shoreH = h;
                }
                if (caveX == Integer.MIN_VALUE && h > 72) {
                    BlockPos cave = caveAt(level, x, z, h);
                    if (cave != null) {
                        caveX = cave.getX();
                        caveY = cave.getY();
                        caveZ = cave.getZ();
                    }
                }
            }
        float yaw = downhillYaw(level, slopeX, slopeZ);
        List<Shot> list = new ArrayList<>();
        double rad = Math.toRadians(yaw);
        double lookX = -Math.sin(rad), lookZ = Math.cos(rad);
        list.add(new Shot("hills", slopeX + 0.5 - lookX * 42, slopeH + 26, slopeZ + 0.5 - lookZ * 42, yaw, 34, false));
        list.add(new Shot("surface", slopeX + 0.5 - lookX * 4, slopeH - 0.2, slopeZ + 0.5 - lookZ * 4, yaw, 42, false));
        if (shoreX != Integer.MIN_VALUE)
            list.add(new Shot("shore", shoreX + 0.5, shoreH + 1, shoreZ + 0.5, yaw, 18, false));
        if (caveX != Integer.MIN_VALUE)
            list.add(new Shot("cave", caveX + 0.5, caveY, caveZ + 0.5, yaw, 8, true));
        return new Found(bestRelief, list);
    }

    private static float downhillYaw(ServerLevel level, int x, int z) {
        int hE = height(level, x + 8, z), hW = height(level, x - 8, z);
        int hS = height(level, x, z + 8), hN = height(level, x, z - 8);
        double downX = hW - hE, downZ = hN - hS;
        if (downX * downX + downZ * downZ < 1) return 20;
        return (float) Math.toDegrees(Math.atan2(-downX, downZ));
    }

    private static int height(ServerLevel level, int x, int z) {
        if (!level.getChunkSource().hasChunk(x >> 4, z >> 4)) return 64;
        return level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
    }

    private static boolean waterNear(ServerLevel level, int x, int y, int z) {
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos pos = new BlockPos(x, y, z).relative(dir, 4);
            if (!level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) continue;
            if (!level.getFluidState(pos).isEmpty() || !level.getFluidState(pos.below()).isEmpty()) return true;
        }
        return false;
    }

    /** A 3-block-tall air pocket under the surface, with a floor and a ceiling. */
    private static BlockPos caveAt(ServerLevel level, int x, int z, int surface) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int y = 16; y < surface - 8; y += 3) {
            if (!open(level, pos.set(x, y, z)) || !open(level, pos.set(x, y + 1, z)) || !open(level, pos.set(x, y + 2, z)))
                continue;
            if (open(level, pos.set(x, y - 1, z)) || open(level, pos.set(x, y + 3, z))) continue;
            return new BlockPos(x, y, z);
        }
        return null;
    }

    private static boolean open(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.isAir() || !state.getFluidState().isEmpty();
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }
}
