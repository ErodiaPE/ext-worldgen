package erodia.worldgen;

import org.terraform.data.TerraformWorld;
import org.terraform.utils.noise.FastNoise;
import org.terraform.utils.noise.NoiseCacheHandler.NoiseCacheEntry;

import java.util.Arrays;
import java.util.function.Function;

/** One array per generating thread. Noise objects carry mutable frequency settings. */
public final class TerrainNoise {
    private static final int COUNT = NoiseCacheEntry.values().length;
    private static final ThreadLocal<TerrainNoise> LOCAL = ThreadLocal.withInitial(TerrainNoise::new);
    private final FastNoise[] noise = new FastNoise[COUNT];
    private TerraformWorld world;

    private TerrainNoise() {}

    public static FastNoise getNoise(TerraformWorld world, NoiseCacheEntry key, Function<TerraformWorld, FastNoise> factory) {
        var cache = LOCAL.get();
        if (cache.world != world) {
            Arrays.fill(cache.noise, null);
            cache.world = world;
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
