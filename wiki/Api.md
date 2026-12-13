# Building and adding blocks

Java 21, NeoForge 21.1.268, Minecraft 1.21.1.

```bash
./gradlew build
```

Jar: `build/libs/terrain_voxel-0.1.0.jar`.

`./gradlew runClient` starts the client (the run is configured with 8 GB). `./gradlew runData` regenerates models and tags into `src/generated/resources`.

## Extra blocks

Call this from your mod's constructor, before registries freeze. Register the base block as usual.

```java
VoxelMaterials.add(VoxelMaterials.uniform("mymod", "marble"));
```

The twin needs a blockstate in the `terrain_voxel` namespace, or the client will not swap the model:

`assets/terrain_voxel/blockstates/voxel_mymod_marble.json` → model `terrain_voxel:block/voxel/voxel_mymod_marble`.

Read and write the contents:

```java
long[] bits = Voxels.read(level, pos, state);
Voxels.write(level, pos, Voxels.twin(state), bits);
```

`read` returns a full bitset for a solid block. `write` places air, the original block, or the twin.

## What the mod does not do

It does not mine blocks and it does not drop items from a partial block: the twin has no loot table. The mod that writes the bits decides what comes out.
