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
import org.terraform.utils.blockdata.CommonMat;

import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumMap;

/** In-memory, blocks-only region of 5x5 chunks. Not thread-safe. */
public final class TerrainRegion extends PopulatorDataAbstract {
    private static final int RADIUS = 2;
    private static final int SIZE = RADIUS * 2 + 1;
    private static final int MIN_Y = -64;
    private static final int MAX_Y = 320;
    private static final int HEIGHT = MAX_Y - MIN_Y;

    // Each decoration origin reads pristine terrain and records its own writes
    // partitioned by destination, including branches crossing two chunk borders.
    private record Key(TerraformWorld world, int x, int z) {}
    private record Patch(int[] offsets, BlockData[] values) {
        void apply(BlockData[] blocks) {
            for (int i = 0; i < offsets.length; ++i) blocks[offsets[i]] = values[i];
        }
    }
    private static final GenerationCache<Key, BlockData[]> BASE = new GenerationCache<>(256, TerrainRegion::fill);
    private static final GenerationCache<Key, Patch[]> DECORATIONS = new GenerationCache<>(512, TerrainRegion::decorate);

    private final TerraformWorld world;
    private final int centerX;
    private final int centerZ;
    private final BlockData[][] chunks = new BlockData[SIZE * SIZE][];
    private final Writes[] changes = new Writes[SIZE * SIZE];

    // Allocate only the 16-block vertical runs actually written. Untouched
    // positions read through to the immutable terrain, including inside a run.
    private static final class Writes {
        final BlockData[][] runs = new BlockData[16 * 16 * HEIGHT / 16][];
        final BitSet dirty = new BitSet();

        void put(int at, BlockData value) {
            int run = at >>> 4;
            if (runs[run] == null) runs[run] = new BlockData[16];
            runs[run][at & 15] = value;
            dirty.set(at);
        }

        BlockData get(int at) {
            var run = runs[at >>> 4];
            return run == null ? null : run[at & 15];
        }
    }

    private final EnumMap<Material, BlockData> defaults = new EnumMap<>(Material.class);

    TerrainRegion(TerraformWorld world, int centerX, int centerZ) {
        this.world = world;
        this.centerX = centerX;
        this.centerZ = centerZ;
    }

    private static int slot(int dx, int dz) {
        return (dx + RADIUS) * SIZE + dz + RADIUS;
    }

    private static BlockData[] fill(Key key) {
        var region = new TerrainRegion(key.world, key.x, key.z);
        var base = new BlockData[16 * 16 * HEIGHT];
        var previous = TerrainRandom.swap(key.world.getHashedRand(781076, key.x, key.z));
        try {
            TerraformGenerator.tfgFillChunk(key.world, key.world.getHashedRand(key.x, key.z, 1),
                key.x, key.z, region.new Data(base));
        } finally {
            TerrainRandom.swap(previous);
        }
        return base;
    }

    private static Patch[] decorate(Key key) {
        // Warm the four chunks sampled by TerraformPopulator's inclusive 17x17
        // surface loop before entering the plugin's mutable decoration stage.
        var region = new TerrainRegion(key.world, key.x, key.z);
        for (int dx = 0; dx <= 1; ++dx) {
            for (int dz = 0; dz <= 1; ++dz) region.chunk(key.x + dx, key.z + dz);
        }
        var previous = TerrainRandom.swap(key.world.getHashedRand(781075, key.x, key.z));
        try {
            TerraformEngine.populate(key.world, region);
        } finally {
            TerrainRandom.swap(previous);
        }
        var patches = new Patch[SIZE * SIZE];
        for (int i = 0; i < patches.length; ++i) {
            var writes = region.changes[i];
            if (writes == null) continue;
            var changed = writes.dirty;
            var offsets = new int[changed.cardinality()];
            var values = new BlockData[offsets.length];
            int j = 0;
            for (int at = changed.nextSetBit(0); at >= 0; at = changed.nextSetBit(at + 1)) {
                offsets[j] = at;
                values[j++] = writes.get(at);
            }
            patches[i] = new Patch(offsets, values);
        }
        return patches;
    }

    BlockData[] render() {
        var output = BASE.get(new Key(world, centerX, centerZ)).clone();
        // Merge in absolute coordinate order even if workers finish in another order.
        for (int dx = -RADIUS; dx <= RADIUS; ++dx) {
            for (int dz = -RADIUS; dz <= RADIUS; ++dz) {
                var patches = DECORATIONS.get(new Key(world, centerX + dx, centerZ + dz));
                Patch patch = patches[slot(-dx, -dz)];
                if (patch != null) patch.apply(output);
            }
        }
        return output;
    }

    private boolean hasChunk(int chunkX, int chunkZ) {
        return Math.abs(chunkX - centerX) <= RADIUS && Math.abs(chunkZ - centerZ) <= RADIUS;
    }

    private BlockData[] chunk(int chunkX, int chunkZ) {
        int i = slot(chunkX - centerX, chunkZ - centerZ);
        var blocks = chunks[i];
        if (blocks == null) {
            blocks = BASE.get(new Key(world, chunkX, chunkZ));
            chunks[i] = blocks;
        }
        return blocks;
    }

    private void write(int x, int y, int z, BlockData value) {
        int i = slot((x >> 4) - centerX, (z >> 4) - centerZ);
        if (changes[i] == null) changes[i] = new Writes();
        changes[i].put(index(x & 15, y, z & 15), value);
    }

    private BlockData read(int x, int y, int z) {
        int at = index(x & 15, y, z & 15);
        var writes = changes[slot((x >> 4) - centerX, (z >> 4) - centerZ)];
        if (writes != null) {
            var value = writes.get(at);
            if (value != null) return value;
        }
        return chunk(x >> 4, z >> 4)[at];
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
        BlockData data = read(x, y, z);
        return data == null ? Material.AIR : data.getMaterial();
    }

    @Override
    public @NotNull BlockData getBlockData(int x, int y, int z) {
        BlockData data = isInBound(x, y, z) ? read(x, y, z) : null;
        return (data == null ? defaultData(Material.AIR) : data).clone();
    }

    @Override
    public void setType(int x, int y, int z, Material type) {
        if (isInBound(x, y, z)) {
            write(x, y, z, defaultData(type));
        }
    }

    @Override
    public void setBlockData(int x, int y, int z, @NotNull BlockData data) {
        if (isInBound(x, y, z)) {
            write(x, y, z, data.clone());
        }
    }

    @Override
    public Biome getBiome(int rawX, int rawZ) {
        return world.getBiomeBank(rawX, rawZ).getHandler().getBiome();
    }

    @Override
    public int getChunkX() {
        return centerX;
    }

    @Override
    public int getChunkZ() {
        return centerZ;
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

        // TerraformGenerator reuses these default states for every column.
        // Keep one snapshot per material instead of cloning thousands of
        // identical mock Bukkit objects. Other inputs may be mutated by callers.
        private BlockData snapshot(BlockData data) {
            if (data == CommonMat.STONE || data == CommonMat.DEEPSLATE || data == CommonMat.BEDROCK
                || data == CommonMat.WATER || data.getMaterial().isAir()) {
                return defaultData(data.getMaterial());
            }
            return data.clone();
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
            var state = snapshot(data);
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
                blocks[index(x, y, z)] = snapshot(data);
            }
        }

        @Override
        public @NotNull Material getType(int x, int y, int z) {
            BlockData data = inChunk(x, y, z) ? blocks[index(x, y, z)] : null;
            return data == null ? Material.AIR : data.getMaterial();
        }
    }
}
