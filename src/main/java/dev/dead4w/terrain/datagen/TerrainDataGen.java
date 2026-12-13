package dev.dead4w.terrain.datagen;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.dead4w.terrain.TerrainVoxel;
import dev.dead4w.terrain.VoxelMaterials;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.CachedOutput;
import net.minecraft.data.DataProvider;
import net.minecraft.data.PackOutput;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.common.data.BlockTagsProvider;
import net.neoforged.neoforge.common.data.ExistingFileHelper;
import net.neoforged.neoforge.data.event.GatherDataEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Blockstates, cube models and tool tags for the built-in voxel twins. Run with {@code ./gradlew runData}. */
public final class TerrainDataGen {
    private static final Set<String> SHOVEL = Set.of(
            "minecraft:dirt", "minecraft:coarse_dirt", "minecraft:rooted_dirt", "minecraft:sand", "minecraft:red_sand",
            "minecraft:gravel", "minecraft:clay", "minecraft:snow_block", "minecraft:grass_block", "minecraft:podzol",
            "minecraft:mycelium");

    private TerrainDataGen() {}

    public static void gather(GatherDataEvent event) {
        if (!event.getMods().contains(TerrainVoxel.MOD_ID)) return;
        PackOutput out = event.getGenerator().getPackOutput();
        event.getGenerator().addProvider(event.includeClient(), new Models(out));
        event.getGenerator().addProvider(event.includeServer(),
                new Tools(out, event.getLookupProvider(), event.getExistingFileHelper()));
    }

    static final class Models implements DataProvider {
        private final PackOutput out;

        Models(PackOutput out) { this.out = out; }

        @Override
        public CompletableFuture<?> run(CachedOutput cache) {
            List<CompletableFuture<?>> all = new ArrayList<>();
            var states = out.createPathProvider(PackOutput.Target.RESOURCE_PACK, "blockstates");
            var models = out.createPathProvider(PackOutput.Target.RESOURCE_PACK, "models");
            List<VoxelMaterials.Material> materials = new ArrayList<>(VoxelMaterials.vanilla());
            materials.addAll(VoxelMaterials.create());
            for (var material : materials) {
                String id = material.voxelId();
                String model = "block/voxel/" + id;
                var json = new JsonObject();
                json.addProperty("parent", "minecraft:block/block");
                var tex = new JsonObject();
                tex.addProperty("particle", material.side());
                tex.addProperty("top", material.top());
                tex.addProperty("side", material.side());
                tex.addProperty("bottom", material.bottom());
                json.add("textures", tex);
                var element = new JsonObject();
                element.add("from", vec(0, 0, 0));
                element.add("to", vec(16, 16, 16));
                var faces = new JsonObject();
                faces.add("down", face("#bottom", "down", false));
                faces.add("up", face("#top", "up", material.tintTop()));
                for (String dir : new String[]{"north", "south", "west", "east"}) faces.add(dir, face("#side", dir, false));
                element.add("faces", faces);
                var elements = new JsonArray();
                elements.add(element);
                json.add("elements", elements);
                all.add(DataProvider.saveStable(cache, json, models.json(TerrainVoxel.id(model))));
                var variant = new JsonObject();
                variant.addProperty("model", TerrainVoxel.MOD_ID + ":" + model);
                var variants = new JsonObject();
                variants.add("waterlogged=false", variant);
                variants.add("waterlogged=true", variant);
                var blockstate = new JsonObject();
                blockstate.add("variants", variants);
                all.add(DataProvider.saveStable(cache, blockstate, states.json(TerrainVoxel.id(id))));
            }
            return CompletableFuture.allOf(all.toArray(CompletableFuture[]::new));
        }

        private static JsonArray vec(int a, int b, int c) {
            var arr = new JsonArray();
            arr.add(a);
            arr.add(b);
            arr.add(c);
            return arr;
        }

        private static JsonObject face(String texture, String cull, boolean tint) {
            var face = new JsonObject();
            face.addProperty("texture", texture);
            face.addProperty("cullface", cull);
            if (tint) face.addProperty("tintindex", 0);
            return face;
        }

        @Override
        public String getName() { return "Terrain voxel models"; }
    }

    static final class Tools extends BlockTagsProvider {
        Tools(PackOutput out, CompletableFuture<HolderLookup.Provider> lookup, ExistingFileHelper helper) {
            super(out, lookup, TerrainVoxel.MOD_ID, helper);
        }

        @Override
        protected void addTags(HolderLookup.Provider provider) {
            for (var material : VoxelMaterials.vanilla()) {
                Block block = BuiltInRegistries.BLOCK.get(TerrainVoxel.id(material.voxelId()));
                if (block == null || block == Blocks.AIR) continue;
                tag(SHOVEL.contains(material.base()) ? BlockTags.MINEABLE_WITH_SHOVEL : BlockTags.MINEABLE_WITH_PICKAXE)
                        .add(block);
            }
            // present only when Create is installed; the entries are optional so the tag stays valid without it
            for (var material : VoxelMaterials.create())
                tag(BlockTags.MINEABLE_WITH_PICKAXE).addOptional(ResourceLocation.parse("terrain_voxel:" + material.voxelId()));
        }
    }
}
