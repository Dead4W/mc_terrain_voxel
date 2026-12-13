# Terrain Voxel

A **Minecraft 1.21.1 / NeoForge** mod. The surface and caves of a normal world are rebuilt on a **1/16 block** grid. Worldgen is not replaced: one feature runs on top of the finished terrain.

Build: Java 21, NeoForge 21.1.268.

## What it looks like

A shore. Sand is cut in steps of about a quarter block, dirt on the slope is softer, and the waterline follows the shore.

![Shore](docs/screenshots/shore.png)

A small hollow in a flat forest. Flat grass stays as ordinary blocks. The cut edge and the dirt inside are already on the 1/16 grid.

![Hollow](docs/screenshots/hollow.png)

More detail is in the [wiki](https://github.com/Dead4W/mc_terrain_voxel/wiki).

## What the mod does

Stone, dirt, sand, gravel, clay, ice, sandstone, terracotta, and the vanilla iron, copper, and gold ores each have a twin `terrain_voxel:voxel_<namespace>_<path>`. When Create is loaded, the same applies to its stones and zinc ore.

- A full block stays the original block, with no block entity. An empty block becomes air, or water when a source touches it. Anything in between is a voxel block: 16×16×16 bits stored on a block entity.
- Collision matches the bits. The selection box is the bounding box. Rendering is a greedy mesh using the original block's texture. Faces on a block boundary are left to the neighbour, so vanilla can cull them.
- Walking up 1/16 steps does not reset speed every tick.
- Water flow uses precomputed face masks instead of merging two exact shapes on every check.

Smoothing (`terrain_voxel:smooth_terrain`) and caves (`terrain_voxel:smooth_caves`) run on the `top_layer_modification` step in every Overworld biome, caves first. Remove `data/terrain_voxel/neoforge/biome_modifier/add_smooth_terrain.json` to turn both off.

The surface is built from the *original* column height. A smoothed chunk stores that height in the `terrain_voxel:original_ground` attachment, and neighbours read it back, so chunk borders do not seam. Heights are blurred with a round kernel at a shifted sample, plus uneven noise: stronger on slopes, only in patches on flat ground. Stone gets steps of about a quarter block. Dirt and sand stay soft. Cut and fill stay within two blocks. Plants and snow above a changed surface are removed, because the voxel twins are intentionally not in `#dirt` or `#sand`.

Another mod registers its own blocks from its constructor, before registries freeze:

```java
VoxelMaterials.add(VoxelMaterials.uniform("mymod", "marble"));
```

Register the base block as usual. The twin needs a blockstate in the `terrain_voxel` namespace, or the client will not swap the model:

`assets/terrain_voxel/blockstates/voxel_mymod_marble.json` → model `terrain_voxel:block/voxel/voxel_mymod_marble`.

Read and write the contents:

```java
long[] bits = Voxels.read(level, pos, state);
Voxels.write(level, pos, Voxels.twin(state), bits);
```

`read` returns a full bitset for a solid block. `write` places air, the original block, or the twin.

## What it does not do

It does not mine blocks and it does not drop items from a partial block: the twin has no loot table. The mod that writes the bits decides what comes out.

## Build

```bash
./gradlew build
```

Jar: `build/libs/terrain_voxel-0.1.0.jar`.

`./gradlew runClient` starts the client. `./gradlew runData` regenerates models and tags into `src/generated/resources`. `./gradlew runShots` creates a world, writes frames into `docs/screenshots`, and exits. That run is for development only.
