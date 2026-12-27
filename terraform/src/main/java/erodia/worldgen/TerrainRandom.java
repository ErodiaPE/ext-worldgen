package erodia.worldgen;

import java.util.Random;

/** The adapted plugin must never borrow a simultaneous worker's random stream. */
public final class TerrainRandom {
    private static final ThreadLocal<Random> STREAM = ThreadLocal.withInitial(() -> new Random(0L));

    public static Random current() {
        return STREAM.get();
    }

    static Random swap(Random next) {
        Random previous = current();
        STREAM.set(next);
        return previous;
    }

    private TerrainRandom() {}
}
