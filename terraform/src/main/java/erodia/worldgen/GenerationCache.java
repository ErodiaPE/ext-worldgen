package erodia.worldgen;

import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Cache immutable chunks. Only the worker which reserved a miss runs its supplier. */
final class GenerationCache<K, V> {
    private final LinkedHashMap<K, CompletableFuture<V>> entries = new LinkedHashMap<>(256, 0.75f, true);
    private final int limit;
    private final Function<K, V> loader;

    GenerationCache(int limit, Function<K, V> loader) {
        this.limit = limit;
        this.loader = loader;
    }

    V get(K key) {
        CompletableFuture<V> future;
        boolean owner;
        synchronized (entries) {
            future = entries.get(key);
            owner = future == null;
            if (owner) {
                future = new CompletableFuture<>();
                entries.put(key, future);
                // Never evict in-flight work. The excess is bounded by the active callers.
                if (entries.size() > limit) {
                    var it = entries.values().iterator();
                    while (entries.size() > limit && it.hasNext()) {
                        if (it.next().isDone()) it.remove();
                    }
                }
            }
        }
        if (!owner) return future.join();
        try {
            V result = loader.apply(key);
            future.complete(result);
            return result;
        } catch (Throwable failure) {
            synchronized (entries) {
                entries.remove(key, future);
            }
            future.completeExceptionally(failure);
            throw failure;
        }
    }
}
