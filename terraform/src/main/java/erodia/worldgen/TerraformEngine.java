package erodia.worldgen;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Beehive;
import org.bukkit.block.data.BlockData;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.block.data.CaveVineDataMock;
import org.mockbukkit.mockbukkit.block.data.MultipleFacingDataMock;
import org.mockbukkit.mockbukkit.world.WorldMock;
import org.terraform.biome.BiomeBank;
import org.terraform.coregen.ChunkCache;
import org.terraform.coregen.HeightMap;
import org.terraform.coregen.NMSInjectorAbstract;
import org.terraform.coregen.TerraformPopulator;
import org.terraform.coregen.bukkit.TerraformGenerator;
import org.terraform.coregen.populatordata.PopulatorDataAbstract;
import org.terraform.coregen.populatordata.PopulatorDataICAAbstract;
import org.terraform.data.TerraformWorld;
import org.terraform.main.TLogger;
import org.terraform.main.TerraformGeneratorPlugin;
import org.terraform.main.config.TConfig;
import org.terraform.structure.StructureRegistry;
import org.terraform.tree.FractalTypes;
import org.terraform.utils.BlockUtils;
import org.terraform.utils.GenUtils;
import org.terraform.utils.datastructs.ConcurrentLRUCache;
import org.terraform.watchdog.TfgWatchdogSuppressant;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Entry point called by the PHP module. The plugin uses global settings and caches. */
public final class TerraformEngine {
    private static final class TerrainInjector extends NMSInjectorAbstract {
        @Override public int getMinY() { return -64; }
        @Override public int getMaxY() { return 320; }
        @Override public boolean attemptInject(World world) { return false; }
        @Override public PopulatorDataICAAbstract getICAData(Chunk chunk) { return null; }
        @Override public PopulatorDataICAAbstract getICAData(PopulatorDataAbstract data) { return null; }
        @Override public void storeBee(Beehive hive) {}
    }

    private static Path directory;
    private static World activeWorld;
    private static Mappings mappings;
    private static TerraformPopulator populator;

    public static java.io.File engineDirectory() {
        return directory.toFile();
    }

    public static void init(String dir) throws IOException {
        Thread.currentThread().setContextClassLoader(TerraformEngine.class.getClassLoader());
        directory = Path.of(dir);
        mappings = new Mappings(Files.readAllLines(directory.resolve("mappings.tsv")), System.err::println);
        MockBukkit.mock(new ServerMock() {
            @Override
            public World getWorld(String name) {
                if (activeWorld != null && activeWorld.getName().equals(name)) return activeWorld;
                return super.getWorld(name);
            }

            @Override
            public BlockData createBlockData(Material material, String data) {
                if (data != null && data.contains("[") && data.endsWith("]")) {
                    int open = data.indexOf('[');
                    Material type = material != null ? material : Material.matchMaterial(data.substring(0, open));
                    String properties = data.substring(open + 1, data.length() - 1);
                    if (type != null && org.bukkit.Tag.WALLS.isTagged(type)) {
                        return new TerrainBlocks.Wall(type, properties);
                    }
                    if (data.contains("segment_amount=") || data.contains("flower_amount=")) {
                        return new TerrainBlocks.GroundCover(type, properties);
                    }
                }
                return super.createBlockData(material, data);
            }

            @Override
            public BlockData createBlockData(Material material) {
                if (org.bukkit.Tag.WALLS.isTagged(material)) return new TerrainBlocks.Wall(material);
                return switch (material) {
                    case POINTED_DRIPSTONE -> new TerrainBlocks.Dripstone();
                    case SEA_PICKLE -> new TerrainBlocks.Pickle();
                    case GLOW_LICHEN, SCULK_VEIN -> new MultipleFacingDataMock(material);
                    case CAVE_VINES_PLANT -> new CaveVineDataMock(material);
                    default -> super.createBlockData(material);
                };
            }
        });
        TConfig.c = new TConfig();
        TConfig.c.DEVSTUFF_SUPPRESS_WATCHDOG = false;
        TConfig.c.DEVSTUFF_SUPPRESS_CONSOLE_LOGS = false;
        TerraformGeneratorPlugin.logger = new TLogger();
        TerraformGeneratorPlugin.injector = new TerrainInjector();
        TerraformGeneratorPlugin.watchdogSuppressant = new TfgWatchdogSuppressant();
        GenUtils.initGenUtils();
        BlockUtils.initBlockUtils();
        int radius = TConfig.c.HEIGHT_MAP_SPAWN_FLAT_RADIUS;
        HeightMap.spawnFlatRadiusSquared = radius > 0 ? radius * radius : radius;
        BiomeBank.initSinglesConfig();
        TerraformGenerator.CHUNK_CACHE = new ConcurrentLRUCache<>("chunks", TConfig.c.DEVSTUFF_CHUNKCACHE_SIZE,
            key -> new ChunkCache(key.tw(), key.x(), key.z()));
        GenUtils.biomeQueryCache = new ConcurrentLRUCache<>("biomes", TConfig.c.DEVSTUFF_CHUNKBIOMES_SIZE, chunk -> {
            var biomes = EnumSet.noneOf(BiomeBank.class);
            for (int x = 0; x < 16; ++x) {
                for (int z = 0; z < 16; ++z) {
                    biomes.add(chunk.tw.getBiomeBank(chunk.chunkX * 16 + x, chunk.chunkZ * 16 + z));
                }
            }
            return biomes;
        });
        TerraformGenerator.updateSeaLevelFromConfig();
        StructureRegistry.init();
        // These structures run only in Bukkit's post-generation stage. Reserving
        // their sites here would leave bare clearings and missing cave decoration.
        StructureRegistry.largeStructureRegistry.clear();
        // Leaf templates construct random sources on first use. Initialize them
        // before any chunk starts consuming its own decoration stream.
        FractalTypes.Tree.values();
        populator = new TerraformPopulator();
    }

    // TConfig is global. Changing the active world requires exclusive access,
    // but terrain generation and encoding may run concurrently within a world.
    private static final ReentrantReadWriteLock WORLD_LOCK = new ReentrantReadWriteLock(true);

    public static byte[] generate(long seed, boolean structures, int x, int z) {
        Thread.currentThread().setContextClassLoader(TerraformEngine.class.getClassLoader());
        String name = "erodia_" + seed + "_" + structures;
        var read = WORLD_LOCK.readLock();
        read.lock();
        if (activeWorld == null || !activeWorld.getName().equals(name)) {
            read.unlock();
            var write = WORLD_LOCK.writeLock();
            write.lock();
            try {
                if (activeWorld == null || !activeWorld.getName().equals(name)) {
                    var next = new WorldMock(new WorldCreator(name).seed(seed).generateStructures(structures));
                    var world = TerraformWorld.get(name, seed);
                    world.minY = TerraformGeneratorPlugin.injector.getMinY();
                    world.maxY = TerraformGeneratorPlugin.injector.getMaxY();
                    TConfig.c.FEATURE_STRUCTURES_ENABLED = structures;
                    activeWorld = next;
                }
                read.lock();
            } finally {
                write.unlock();
            }
        }
        try {
            var region = new TerrainRegion(TerraformWorld.get(name, seed), x, z);
            return encode(region, region.render());
        } finally {
            read.unlock();
        }
    }

    private static final ReentrantLock DECORATION = new ReentrantLock();

    /** Entered by the adapted plugin after the region-local ore pass. */
    public static void beginDecoration() {
        DECORATION.lock();
    }

    static void populate(TerraformWorld world, TerrainRegion region) {
        try {
            populator.populate(world, region);
        } finally {
            // The plugin shares mutable tree templates. An earlier failure in
            // the ore pass may also unwind here before the lock was taken.
            if (DECORATION.isHeldByCurrentThread()) DECORATION.unlock();
        }
    }

    private record State(int hash, boolean wet) {}

    private static State state(BlockData data) {
        String key = data.getAsString();
        boolean wet = switch (data.getMaterial()) {
            case KELP, KELP_PLANT, SEAGRASS, TALL_SEAGRASS, BUBBLE_COLUMN -> true;
            default -> key.contains("waterlogged=true");
        };
        return new State(mappings.block(key), wet);
    }

    private static byte[] encode(TerrainRegion region, BlockData[] terrain) {
        var states = new IdentityHashMap<BlockData, State>();
        var codec = new Codec();
        int air = mappings.block("minecraft:air");
        int water = mappings.block("minecraft:water[level=0]");
        int[] biomes = new int[4096];
        for (int col = 0; col < 256; ++col) {
            var biome = region.getBiome(region.getChunkX() * 16 + (col >> 4), region.getChunkZ() * 16 + (col & 15));
            Arrays.fill(biomes, col * 16, col * 16 + 16, mappings.biome(biome.getKey().toString()));
        }
        codec.biomes(biomes);
        int[] blocks = new int[4096];
        for (int section = 0; section < 24; ++section) {
            int[] liquids = null;
            for (int i = 0; i < blocks.length; ++i) {
                BlockData data = terrain[(i >> 4) * 384 + section * 16 + (i & 15)];
                if (data == null) {
                    blocks[i] = air;
                    continue;
                }
                State state = states.computeIfAbsent(data, TerraformEngine::state);
                blocks[i] = state.hash();
                if (state.wet()) {
                    if (liquids == null) {
                        liquids = new int[4096];
                        Arrays.fill(liquids, air);
                    }
                    liquids[i] = water;
                }
            }
            codec.section(blocks, liquids);
        }
        return codec.bytes();
    }
}
