# Сборка и свои блоки

Java 21, NeoForge 21.1.268, Minecraft 1.21.1.

```bash
./gradlew build
```

Jar: `build/libs/terrain_voxel-0.1.0.jar`.

`./gradlew runClient` запускает клиент (в конфиге запуска 8 ГБ). `./gradlew runData` заново пишет модели и теги в `src/generated/resources`.

## Чужие блоки

Вызов из конструктора своего мода, до заморозки реестров. Сам базовый блок регистрируется как обычно.

```java
VoxelMaterials.add(VoxelMaterials.uniform("mymod", "marble"));
```

Двойнику нужен blockstate в пространстве имён `terrain_voxel`, иначе клиент не подменит модель:

`assets/terrain_voxel/blockstates/voxel_mymod_marble.json` → модель `terrain_voxel:block/voxel/voxel_mymod_marble`.

Читать и писать содержимое:

```java
long[] bits = Voxels.read(level, pos, state);
Voxels.write(level, pos, Voxels.twin(state), bits);
```

`read` для целого блока возвращает полный битсет. `write` сам ставит воздух, исходный блок или двойник.

## Чего мод не делает

Не ломает блоки буром и не выдаёт дроп с частичного блока: у двойника нет лут-таблицы. Добычу считает тот мод, который пишет биты. В сборке Space Engineers это `se_core`: ручной и корабельный бур остаются там, свои руды он добавляет через `VoxelMaterials.add`.

Миры, где блоки ещё назывались `se_core:voxel_*`, нужно перегенерировать.
