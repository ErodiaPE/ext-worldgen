package erodia.worldgen;

import org.bukkit.Material;
import org.bukkit.block.Biome;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.EntityType;
import org.jetbrains.annotations.NotNull;
import org.terraform.coregen.TerraLootTable;
import org.terraform.coregen.bukkit.TerraformGenerator;
import org.terraform.coregen.chunkdata.ITfgChunkData;
import org.terraform.coregen.populatordata.PopulatorDataAbstract;
import org.terraform.data.TerraformWorld;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;

/** In-memory, blocks-only region of 5x5 chunks. Not thread-safe. */
public final class TerrainRegion extends PopulatorDataAbstract {
    private static final int RADIUS = 2;
    private static final int SIZE = RADIUS * 2 + 1;
    private static final int MIN_Y = -64;
    private static final int MAX_Y = 320;
    private static final int HEIGHT = MAX_Y - MIN_Y;

    // A decorator can write across the chunk boundary. Reuse only pristine terrain
    // and work on separate copies, so a failed run cannot contaminate later calls.
    private record Key(TerraformWorld world, int x, int z) {}
    private static final LinkedHashMap<Key, BlockData[]> BASE = new LinkedHashMap<>(256, 0.75f, true);
    private static final int CACHE_LIMIT = 192;

    private final TerraformWorld world;
    private final int centerX;
    private final int centerZ;
    private final BlockData[][] chunks = new BlockData[SIZE * SIZE][];
    private final EnumMap<Material, BlockData> defaults = new EnumMap<>(Material.class);
    private int selectedX;
    private int selectedZ;

    TerrainRegion(TerraformWorld world, int centerX, int centerZ) {
        this.world = world;
        this.centerX = centerX;
        this.centerZ = centerZ;
        select(centerX, centerZ);
    }

    void select(int chunkX, int chunkZ) {
        selectedX = chunkX;
        selectedZ = chunkZ;
    }

    /** Raw array, XZY order: (x * 16 + z) * 384 + y + 64; null is air. */
    BlockData[] center() {
        return chunk(centerX, centerZ);
    }

    private boolean hasChunk(int chunkX, int chunkZ) {
        return Math.abs(chunkX - centerX) <= RADIUS && Math.abs(chunkZ - centerZ) <= RADIUS;
    }

    private BlockData[] chunk(int chunkX, int chunkZ) {
        int slot = (chunkX - centerX + RADIUS) * SIZE + chunkZ - centerZ + RADIUS;
        BlockData[] blocks = chunks[slot];
        if (blocks == null) {
            Key key = new Key(world, chunkX, chunkZ);
            var base = BASE.get(key);
            if (base == null) {
                base = new BlockData[16 * 16 * HEIGHT];
                // Lazy generation of a neighbour must not advance the decorator's stream.
                var previous = TerrainRandom.current;
                try {
                    TerrainRandom.current = world.getHashedRand(781076, chunkX, chunkZ);
                    TerraformGenerator.tfgFillChunk(
                        world, world.getHashedRand(chunkX, chunkZ, 1), chunkX, chunkZ, new Data(base)
                    );
                } finally {
                    TerrainRandom.current = previous;
                }
                if (BASE.size() >= CACHE_LIMIT) BASE.pollFirstEntry();
                BASE.put(key, base);
            }
            chunks[slot] = blocks = base.clone();
        }
        return blocks;
    }

    private static int index(int x, int y, int z) {
        return (x * 16 + z) * HEIGHT + y - MIN_Y;
    }

    private BlockData defaultData(Material type) {
        return defaults.computeIfAbsent(type, Material::createBlockData);
    }

    @Override
    public boolean isInBound(int x, int y, int z) {
        return y >= MIN_Y && y < MAX_Y && hasChunk(x >> 4, z >> 4);
    }

    @Override
    public @NotNull Material getType(int x, int y, int z) {
        if (!isInBound(x, y, z)) {
            return Material.AIR;
        }
        BlockData data = chunk(x >> 4, z >> 4)[index(x & 15, y, z & 15)];
        return data == null ? Material.AIR : data.getMaterial();
    }

    @Override
    public @NotNull BlockData getBlockData(int x, int y, int z) {
        BlockData data = isInBound(x, y, z) ? chunk(x >> 4, z >> 4)[index(x & 15, y, z & 15)] : null;
        return (data == null ? defaultData(Material.AIR) : data).clone();
    }

    @Override
    public void setType(int x, int y, int z, Material type) {
        if (isInBound(x, y, z)) {
            chunk(x >> 4, z >> 4)[index(x & 15, y, z & 15)] = defaultData(type);
        }
    }

    @Override
    public void setBlockData(int x, int y, int z, @NotNull BlockData data) {
        if (isInBound(x, y, z)) {
            chunk(x >> 4, z >> 4)[index(x & 15, y, z & 15)] = data.clone();
        }
    }

    @Override
    public Biome getBiome(int rawX, int rawZ) {
        return world.getBiomeBank(rawX, rawZ).getHandler().getBiome();
    }

    @Override
    public int getChunkX() {
        return selectedX;
    }

    @Override
    public int getChunkZ() {
        return selectedZ;
    }

    @Override
    public void setSpawner(int rawX, int rawY, int rawZ, EntityType type) {
        setType(rawX, rawY, rawZ, Material.SPAWNER);
    }

    @Override
    public void addEntity(float rawX, float rawY, float rawZ, EntityType type) {
    }

    @Override
    public void lootTableChest(int x, int y, int z, TerraLootTable table) {
    }

    @Override
    public @NotNull TerraformWorld getTerraformWorld() {
        return world;
    }

    /** Coordinates are chunk-local; out of range writes are dropped, as in Bukkit's ChunkData. */
    private final class Data implements ITfgChunkData {
        private final BlockData[] blocks;

        Data(BlockData[] blocks) {
            this.blocks = blocks;
        }

        private boolean inChunk(int x, int y, int z) {
            return x >= 0 && x < 16 && z >= 0 && z < 16 && y >= MIN_Y && y < MAX_Y;
        }

        /** Max bounds are exclusive. */
        @Override
        public void setRegion(int xMin, int yMin, int zMin, int xMax, int yMax, int zMax, @NotNull BlockData data) {
            int from = Math.max(yMin, MIN_Y);
            int to = Math.min(yMax, MAX_Y);
            if (from >= to) return;
            var state = data.clone();
            for (int x = Math.max(xMin, 0); x < Math.min(xMax, 16); x++) {
                for (int z = Math.max(zMin, 0); z < Math.min(zMax, 16); z++) {
                    Arrays.fill(blocks, index(x, from, z), index(x, to, z), state);
                }
            }
        }

        @Override
        public void setBlock(int x, int y, int z, @NotNull Material material) {
            if (inChunk(x, y, z)) {
                blocks[index(x, y, z)] = defaultData(material);
            }
        }

        @Override
        public void setBlock(int x, int y, int z, @NotNull BlockData data) {
            if (inChunk(x, y, z)) {
                blocks[index(x, y, z)] = data.getMaterial().isAir() ? defaultData(data.getMaterial()) : data.clone();
            }
        }

        @Override
        public @NotNull Material getType(int x, int y, int z) {
            BlockData data = inChunk(x, y, z) ? blocks[index(x, y, z)] : null;
            return data == null ? Material.AIR : data.getMaterial();
        }
    }
}
