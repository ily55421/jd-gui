/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletionException;
import java.util.function.Function;

/**
 * 按 key 的 single-flight 加载器：并发未命中同一 key 时只执行一次加载，
 * 其他线程等待并共享结果；加载期间不持有全局缓存锁，允许其他 key 并行加载。
 */
public final class SingleFlightCache<K, V> {
    private final ConcurrentHashMap<K, CompletableFuture<V>> inFlight = new ConcurrentHashMap<>();

    public V getOrLoad(BoundedCache<K, V> cache, K key, Function<K, V> loader) {
        if (cache != null) {
            V cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
        }

        CompletableFuture<V> created = new CompletableFuture<>();
        CompletableFuture<V> existing = inFlight.putIfAbsent(key, created);
        if (existing != null) {
            return await(existing);
        }

        try {
            V value = loader.apply(key);
            created.complete(value);
            if (cache != null && value != null) {
                cache.put(key, value);
            }
            return value;
        } catch (Throwable t) {
            created.completeExceptionally(t);
            if (t instanceof RuntimeException) {
                throw (RuntimeException) t;
            }
            if (t instanceof Error) {
                throw (Error) t;
            }
            throw new RuntimeException(t);
        } finally {
            inFlight.remove(key, created);
        }
    }

    private static <V> V await(CompletableFuture<V> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) {
                throw (RuntimeException) cause;
            }
            if (cause instanceof Error) {
                throw (Error) cause;
            }
            throw e;
        }
    }

    public int inFlightCount() {
        return inFlight.size();
    }
}
