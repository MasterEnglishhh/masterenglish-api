package com.masterenglish.api.modules.results.service.impl;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Thread-safe bounded cache with lock-free reads and FIFO eviction at {@link #maxEntries}. */
final class BoundedTemplateCache<K, V> {

    static final int DEFAULT_MAX_ENTRIES = 1024;

    private final int maxEntries;
    private final ConcurrentHashMap<K, V> map;
    private final ArrayDeque<K> order;

    BoundedTemplateCache() {
        this(DEFAULT_MAX_ENTRIES);
    }

    BoundedTemplateCache(int maxEntries) {
        if (maxEntries < 1) {
            throw new IllegalArgumentException("maxEntries must be positive: " + maxEntries);
        }
        this.maxEntries = maxEntries;
        this.map = new ConcurrentHashMap<>(Math.min(maxEntries, 256));
        this.order = new ArrayDeque<>(Math.min(maxEntries, 256));
    }

    V getOrCompute(K key, Function<K, V> loader) {
        Objects.requireNonNull(key, "key must not be null");
        V cached = map.get(key);
        if (cached != null) {
            return cached;
        }
        V computed = Objects.requireNonNull(loader.apply(key), "computed value must not be null");
        synchronized (order) {
            V existing = map.putIfAbsent(key, computed);
            if (existing != null) {
                return existing;
            }
            order.addLast(key);
            while (order.size() > maxEntries) {
                K evicted = order.removeFirst();
                map.remove(evicted);
            }
            return computed;
        }
    }
}
