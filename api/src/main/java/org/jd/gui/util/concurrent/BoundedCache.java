/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * 线程安全、按访问顺序淘汰的 LRU 缓存，同时限制条目数与估算权重。
 */
public class BoundedCache<K, V> {
    private final int maxEntries;
    private final long maxWeight;
    private final ToLongFunction<? super V> weigher;
    private final LinkedHashMap<K, V> map;
    private long totalWeight;

    public BoundedCache(int maxEntries, long maxWeight, ToLongFunction<? super V> weigher) {
        this.maxEntries = Math.max(1, maxEntries);
        this.maxWeight = Math.max(1L, maxWeight);
        this.weigher = weigher;
        this.map = new LinkedHashMap<>(Math.min(maxEntries, 1024) * 3 / 2 + 1, 0.75f, true);
    }

    public synchronized V get(K key) {
        return map.get(key);
    }

    public synchronized boolean containsKey(K key) {
        return map.containsKey(key);
    }

    public synchronized V put(K key, V value) {
        long weight = Math.max(1L, weigher.applyAsLong(value));

        if (weight > maxWeight) {
            // 单个结果过大，不进入缓存，避免缓存本身成为内存瓶颈
            return value;
        }

        V previous = map.remove(key);
        if (previous != null) {
            totalWeight -= Math.max(1L, weigher.applyAsLong(previous));
        }

        map.put(key, value);
        totalWeight += weight;
        evict();
        return previous;
    }

    public synchronized void clear() {
        map.clear();
        totalWeight = 0L;
    }

    public synchronized int size() {
        return map.size();
    }

    public synchronized long getTotalWeight() {
        return totalWeight;
    }

    private void evict() {
        Iterator<Map.Entry<K, V>> iterator = map.entrySet().iterator();
        while (iterator.hasNext() && ((map.size() > maxEntries) || (totalWeight > maxWeight))) {
            Map.Entry<K, V> eldest = iterator.next();
            totalWeight -= Math.max(1L, weigher.applyAsLong(eldest.getValue()));
            iterator.remove();
        }
    }
}
