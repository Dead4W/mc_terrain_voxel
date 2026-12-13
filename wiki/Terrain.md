# How the terrain works

## Voxels

Stone, dirt, sand, gravel, clay, ice, sandstone, terracotta, and the vanilla iron, copper, and gold ores each have a twin `terrain_voxel:voxel_<namespace>_<path>`. When Create is loaded, the same applies to its stones and zinc ore.

A full block stays the original block, with no block entity. An empty block becomes air, or water when a source touches it. Anything in between is a voxel block: 16×16×16 bits stored on a block entity. Identical shapes share one data object, including collision and the mesh.

Collision matches the bits. The selection box is the bounding box. Rendering is a greedy mesh using the original block's texture. Faces on a block boundary are left to the neighbour so vanilla can cull them. Lighting is flat: vanilla smooth lighting is computed per block and shades the inner faces badly.

Walking up 1/16 steps does not reset speed every tick. Water flow uses precomputed face masks.

The twins are intentionally not in `#dirt` or `#sand`, so plants and snow do not stand on a changed surface.

## Surface

Feature `terrain_voxel:smooth_terrain`. Each column starts from its original height. A smoothed chunk stores that height in the `terrain_voxel:original_ground` attachment, and neighbours read it back, so chunk borders do not seam.

Heights are blurred with a round kernel at a shifted sample, plus uneven noise. Noise is stronger on slopes and only appears in patches on flat ground, so the rest stays ordinary blocks. Stone gets steps of about a quarter block. Dirt and sand stay soft. Cut and fill stay within two blocks. It works underwater: the voxels are waterloggable.

## Caves

Feature `terrain_voxel:smooth_caves`, on the same step, before the surface. Below the original ground, each block corner gets a density: the share of solid neighbours, plus noise where solid meets empty. Density is interpolated inside the block, with a threshold of 1/2. Solid blocks are cut back. Empty cells next to stone are filled with the neighbour's material.

Remove `data/terrain_voxel/neoforge/biome_modifier/add_smooth_terrain.json` to turn both features off.
