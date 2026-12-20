/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class BoundedCacheTest {
    @Test
    public void evictsEldestEntryInAccessOrder() {
        BoundedCache<String, String> cache = new BoundedCache<>(2, 100, value -> 1L);
        cache.put("a", "A");
        cache.put("b", "B");
        assertNotNull(cache.get("a")); // touch a, b becomes eldest
        cache.put("c", "C");

        assertNotNull(cache.get("a"));
        assertNull(cache.get("b"));
        assertNotNull(cache.get("c"));
        assertEquals(2, cache.size());
    }

    @Test
    public void enforcesWeightLimitAndSkipsOversizedValue() {
        BoundedCache<String, String> cache = new BoundedCache<>(10, 5, String::length);
        cache.put("a", "123");
        cache.put("b", "456"); // total weight 6 -> evict a
        assertNull(cache.get("a"));
        assertNotNull(cache.get("b"));

        cache.put("huge", "1234567890"); // weight 10 > maxWeight 5, not cached
        assertFalse(cache.containsKey("huge"));
        assertTrue(cache.getTotalWeight() <= 5);
    }

    @Test
    public void concurrentAccessKeepsSizeBound() throws Exception {
        final BoundedCache<Integer, String> cache = new BoundedCache<>(32, 64, value -> 1L);
        final int threads = 8;
        final CountDownLatch start = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(threads);
        final AtomicReference<Throwable> error = new AtomicReference<>();
        ExecutorService executor = Executors.newFixedThreadPool(threads);

        for (int t = 0; t < threads; t++) {
            final int base = t * 1000;
            executor.execute(() -> {
                try {
                    start.await();
                    for (int i = 0; i < 5000; i++) {
                        int key = base + i;
                        cache.put(key, "value-" + key);
                        if ((i & 3) == 0) {
                            cache.get(key);
                        }
                    }
                } catch (Throwable e) {
                    error.compareAndSet(null, e);
                } finally {
                    done.countDown();
                }
            });
        }

        start.countDown();
        assertTrue(done.await(30, TimeUnit.SECONDS));
        executor.shutdownNow();
        assertNull(error.get());
        assertTrue(cache.size() <= 32);
        assertTrue(cache.getTotalWeight() <= 64);
    }
}
