package erodia.worldgen;

import java.util.Random;

/** Accessed from the adapted plugin. All calls are serialized by TerraformEngine. */
public final class TerrainRandom {
    public static Random current = new Random(0L);

    private TerrainRandom() {}
}
