package erodia.worldgen;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GenerationCacheTest {
    @Test
    void sharesWorkWithoutBlockingOtherKeys() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var loads = new AtomicInteger();
        var cache = new GenerationCache<Integer, Integer>(2, key -> {
            if (key == 1) {
                loads.incrementAndGet();
                started.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("Timed out");
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            return key;
        });
        try (var pool = Executors.newFixedThreadPool(3)) {
            var first = pool.submit(() -> cache.get(1));
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS));
                // More keys than the limit. The pending load must stay available.
                assertEquals(2, pool.submit(() -> cache.get(2)).get(5, TimeUnit.SECONDS));
                assertEquals(3, pool.submit(() -> cache.get(3)).get(5, TimeUnit.SECONDS));
                var second = pool.submit(() -> cache.get(1));
                release.countDown();
                assertEquals(1, first.get(5, TimeUnit.SECONDS));
                assertEquals(1, second.get(5, TimeUnit.SECONDS));
                assertEquals(1, loads.get());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void failedAndEvictedKeysCanBeRecomputed() {
        var calls = new AtomicInteger();
        var cache = new GenerationCache<String, Integer>(1, key -> {
            int attempt = calls.incrementAndGet();
            if (attempt == 1) throw new IllegalStateException();
            return attempt;
        });
        assertThrows(IllegalStateException.class, () -> cache.get("a"));
        assertEquals(2, cache.get("a"));
        assertEquals(2, cache.get("a"));
        assertEquals(3, cache.get("b"));
        assertEquals(4, cache.get("a"));
    }
}
