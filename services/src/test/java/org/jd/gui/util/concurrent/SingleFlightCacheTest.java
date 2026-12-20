package org.jd.gui.util.concurrent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class SingleFlightCacheTest {

    @Test
    public void concurrentMissesForSameKeyLoadOnlyOnce() throws Exception {
        final BoundedCache<String, Integer> cache = new BoundedCache<>(16, 100, v -> 1L);
        final SingleFlightCache<String, Integer> singleFlight = new SingleFlightCache<>();
        final AtomicInteger loads = new AtomicInteger();
        final CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return singleFlight.getOrLoad(cache, "key", k -> {
                        loads.incrementAndGet();
                        try {
                            Thread.sleep(80);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return 42;
                    });
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                assertEquals(Integer.valueOf(42), future.get(5, TimeUnit.SECONDS));
            }
            assertEquals("loader must run once for concurrent same-key misses", 1, loads.get());
            assertEquals(Integer.valueOf(42), cache.get("key"));
            assertEquals(0, singleFlight.inFlightCount());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void newerVersionKeyDoesNotSeeOldCacheEntry() throws Exception {
        BoundedCache<String, String> cache = new BoundedCache<>(16, 100, v -> 1L);
        SingleFlightCache<String, String> singleFlight = new SingleFlightCache<>();
        String v1 = singleFlight.getOrLoad(cache, "v1***entry***Type", k -> "old");
        assertEquals("old", v1);
        // 索引/容器版本变化：清空缓存并使用新版本 key
        cache.clear();
        assertNull(cache.get("v1***entry***Type"));
        AtomicInteger loads = new AtomicInteger();
        String v2 = singleFlight.getOrLoad(cache, "v2***entry***Type", k -> {
            loads.incrementAndGet();
            return "new";
        });
        assertEquals("new", v2);
        assertEquals(1, loads.get());
        assertEquals("new", cache.get("v2***entry***Type"));
    }

    @Test
    public void failurePropagatesToWaitersAndDoesNotPoisonCache() throws Exception {
        BoundedCache<String, String> cache = new BoundedCache<>(16, 100, v -> 1L);
        SingleFlightCache<String, String> singleFlight = new SingleFlightCache<>();
        try {
            singleFlight.getOrLoad(cache, "key", k -> {
                throw new IllegalStateException("boom");
            });
            fail("expected loader failure");
        } catch (IllegalStateException expected) {
            assertEquals("boom", expected.getMessage());
        }
        assertNull(cache.get("key"));
        assertEquals("ok", singleFlight.getOrLoad(cache, "key", k -> "ok"));
    }
}
