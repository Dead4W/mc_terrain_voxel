package dev.dead4w.terrain;

import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Natural blocks that become voxel terrain. Each gets a {@code terrain_voxel:voxel_<namespace>_<path>} twin.
 * Other mods add their own from the mod constructor, before registries are frozen.
 */
public final class VoxelMaterials {
    /** Base block id and textures (full resource ids). {@code tintTop} paints the top face with the grass colour. */
    public record Material(String base, String top, String side, String bottom, boolean tintTop) {
        public String voxelId() {
            return "voxel_" + base.replace(':', '_');
        }
    }

    private static final List<Material> EXTRA = new ArrayList<>();
    private static List<Material> resolved;

    private VoxelMaterials() {}

    /** Same texture on every face. {@code path} is the block path, without the namespace. */
    public static Material uniform(String namespace, String path) {
        String tex = namespace + ":block/" + path;
        return new Material(namespace + ":" + path, tex, tex, tex, false);
    }

    /**
     * Registers an extra material. Call from a mod constructor (or any time before this mod handles
     * {@code RegisterEvent} for blocks). The base block itself is registered by its own mod as usual.
     */
    public static void add(Material material) {
        if (resolved != null) throw new IllegalStateException("voxel materials are already frozen");
        EXTRA.add(material);
    }

    public static List<Material> vanilla() {
        return VANILLA;
    }

    /** Create stones and zinc ore. Registered only when Create is loaded; models are always generated. */
    public static List<Material> create() {
        return CREATE;
    }

    /** Vanilla, plus Create when that mod is loaded, plus {@link #add extras}. The list is frozen on first use. */
    public static List<Material> all() {
        if (resolved == null) {
            List<Material> list = new ArrayList<>(VANILLA);
            if (ModList.get().isLoaded("create")) list.addAll(CREATE);
            list.addAll(EXTRA);
            resolved = List.copyOf(list);
        }
        return resolved;
    }

    private static String mc(String path) {
        return "minecraft:block/" + path;
    }

    private static final List<Material> VANILLA;
    private static final List<Material> CREATE;

    static {
        List<Material> vanilla = new ArrayList<>();
        for (String s : new String[]{"stone", "granite", "diorite", "andesite", "tuff", "calcite", "dirt",
                "coarse_dirt", "rooted_dirt", "sand", "red_sand", "gravel", "clay", "terracotta", "packed_ice",
                "ice", "blue_ice", "dripstone_block", "smooth_basalt",
                "iron_ore", "deepslate_iron_ore", "copper_ore", "deepslate_copper_ore", "gold_ore",
                "deepslate_gold_ore"})
            vanilla.add(uniform("minecraft", s));
        for (String c : new String[]{"white", "orange", "light_gray", "yellow", "red", "brown"})
            vanilla.add(uniform("minecraft", c + "_terracotta"));
        vanilla.add(new Material("minecraft:snow_block", mc("snow"), mc("snow"), mc("snow"), false));
        vanilla.add(new Material("minecraft:deepslate", mc("deepslate_top"), mc("deepslate"), mc("deepslate_top"), false));
        vanilla.add(new Material("minecraft:grass_block", mc("grass_block_top"), mc("grass_block_side"), mc("dirt"), true));
        vanilla.add(new Material("minecraft:podzol", mc("podzol_top"), mc("podzol_side"), mc("dirt"), false));
        vanilla.add(new Material("minecraft:mycelium", mc("mycelium_top"), mc("mycelium_side"), mc("dirt"), false));
        vanilla.add(new Material("minecraft:sandstone", mc("sandstone_top"), mc("sandstone"), mc("sandstone_bottom"), false));
        vanilla.add(new Material("minecraft:red_sandstone", mc("red_sandstone_top"), mc("red_sandstone"),
                mc("red_sandstone_bottom"), false));
        VANILLA = Collections.unmodifiableList(vanilla);

        List<Material> create = new ArrayList<>();
        create.add(uniform("create", "zinc_ore"));
        create.add(uniform("create", "deepslate_zinc_ore"));
        for (String s : new String[]{"asurine", "crimsite", "ochrum", "veridium"}) {
            String t = "create:block/palettes/stone_types/natural/" + s + "_0";
            create.add(new Material("create:" + s, t, t, t, false));
        }
        for (String s : new String[]{"limestone", "scorchia", "scoria"}) {
            String t = "create:block/palettes/stone_types/" + s;
            create.add(new Material("create:" + s, t, t, t, false));
        }
        CREATE = Collections.unmodifiableList(create);
    }
}
