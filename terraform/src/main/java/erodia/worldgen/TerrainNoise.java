package erodia.worldgen;

import org.terraform.data.TerraformWorld;
import org.terraform.utils.noise.FastNoise;
import org.terraform.utils.noise.NoiseCacheHandler.NoiseCacheEntry;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.function.Function;

/** One array per generating thread. Noise objects carry mutable frequency settings. */
public final class TerrainNoise {
    private static final int COUNT = NoiseCacheEntry.values().length;
    private static final ThreadLocal<TerrainNoise> LOCAL = ThreadLocal.withInitial(TerrainNoise::new);
    private final FastNoise[] noise = new FastNoise[COUNT];
    private final IdentityHashMap<Class<?>, FastNoise> variants = new IdentityHashMap<>();
    private TerraformWorld world;

    private TerrainNoise() {}

    public static FastNoise getNoise(TerraformWorld world, NoiseCacheEntry key, Function<TerraformWorld, FastNoise> factory) {
        var cache = LOCAL.get();
        if (cache.world != world) {
            Arrays.fill(cache.noise, null);
            cache.variants.clear();
            cache.world = world;
        }
        // The pinned plugin reuses each of these keys at two different lambda
        // sites with incompatible frequencies or seeds. Cache the six factories
        // separately so visiting a river first cannot change the next bog.
        if (key == NoiseCacheEntry.BIOME_MUDDYBOG_HEIGHTMAP || key == NoiseCacheEntry.BIOME_BADLANDS_WALLNOISE
            || key == NoiseCacheEntry.BIOME_SHATTERED_SAVANNANOISE) {
            var site = factory.getClass();
            var value = cache.variants.get(site);
            if (value == null) {
                value = factory.apply(world);
                cache.variants.put(site, value);
            }
            return value;
        }
        int index = key.ordinal();
        var value = cache.noise[index];
        if (value == null) {
            value = factory.apply(world);
            cache.noise[index] = value;
        }
        return value;
    }

    public static void flushNoiseCaches(TerraformWorld world) {
        if (LOCAL.get().world == world) LOCAL.remove();
    }
}
