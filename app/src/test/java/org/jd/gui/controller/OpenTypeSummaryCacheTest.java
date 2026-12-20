package org.jd.gui.controller;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Type;
import org.jd.gui.api.model.TypeSummary;
import org.jd.gui.spi.TypeFactory;
import org.jd.gui.util.concurrent.BoundedCache;
import org.jd.gui.util.concurrent.SingleFlightCache;
import org.jd.gui.view.bean.OpenTypeListCellBean;
import org.junit.Test;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/**
 * Open Type 轻量摘要缓存：版本 key 失效、重复 buildUpdate 命中缓存、same-key 并发 single-flight。
 */
public class OpenTypeSummaryCacheTest {

    static class CountingTypeFactory implements TypeFactory {
        final AtomicInteger summarizeCalls = new AtomicInteger();
        final AtomicInteger makeCalls = new AtomicInteger();
        @Override public String[] getSelectors() { return new String[0]; }
        @Override public Pattern getPathPattern() { return null; }
        @Override public Collection<Type> make(API api, Container.Entry entry) { return Collections.emptyList(); }
        @Override public Type make(API api, Container.Entry entry, String fragment) {
            makeCalls.incrementAndGet();
            return null;
        }
        @Override public TypeSummary summarize(API api, Container.Entry entry, String fragment) {
            summarizeCalls.incrementAndGet();
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new TypeSummary(1, fragment, null, null, fragment, null, "pkg", null);
        }
    }

    @Test
    public void buildUpdateUsesSummaryCacheAndVersionedKeys() {
        final CountingTypeFactory factory = new CountingTypeFactory();
        StubApi api = new StubApi() {
            @Override public TypeFactory getTypeFactory(Container.Entry entry) { return factory; }
        };
        Container.Entry entry = new OpenTypeControllerTest.FakeEntry("pkg/Type.class");
        Map<String, Collection<Container.Entry>> result = new LinkedHashMap<>();
        result.put("pkg/Type", Collections.singletonList(entry));

        BoundedCache<String, TypeSummary> cache = new BoundedCache<>(64, 1000, v -> 1L);
        SingleFlightCache<String, TypeSummary> singleFlight = new SingleFlightCache<>();

        OpenTypeController.Update first = OpenTypeController.buildUpdate(api, result, () -> false, cache, singleFlight, 7L);
        assertNotNull(first);
        assertEquals(1, first.cells.size());
        OpenTypeListCellBean cell = first.cells.get(0);
        assertEquals("pkg/Type", cell.label);
        assertEquals("pkg", cell.packag);
        assertEquals("make() should not be used for Open Type summaries", 0, factory.makeCalls.get());
        assertEquals(1, factory.summarizeCalls.get());

        // 相同版本再次构建：命中摘要缓存
        OpenTypeController.Update second = OpenTypeController.buildUpdate(api, result, () -> false, cache, singleFlight, 7L);
        assertNotNull(second);
        assertEquals(1, factory.summarizeCalls.get());

        // 版本变化：新 key，不复用旧摘要
        OpenTypeController.Update third = OpenTypeController.buildUpdate(api, result, () -> false, cache, singleFlight, 8L);
        assertNotNull(third);
        assertEquals(2, factory.summarizeCalls.get());

        assertNotEquals(OpenTypeController.buildSummaryCacheKey(7L, entry, "pkg/Type"),
                OpenTypeController.buildSummaryCacheKey(8L, entry, "pkg/Type"));
        assertTrue(OpenTypeController.buildSummaryCacheKey(7L, entry, "pkg/Type").contains(entry.getUri().toString()));
    }

    @Test
    public void concurrentSameKeySummaryLoadsRunOnce() throws Exception {
        final CountingTypeFactory factory = new CountingTypeFactory();
        StubApi api = new StubApi() {
            @Override public TypeFactory getTypeFactory(Container.Entry entry) { return factory; }
        };
        final Container.Entry entry = new OpenTypeControllerTest.FakeEntry("pkg/Type.class");
        final BoundedCache<String, TypeSummary> cache = new BoundedCache<>(64, 1000, v -> 1L);
        final SingleFlightCache<String, TypeSummary> singleFlight = new SingleFlightCache<>();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<TypeSummary>> futures = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return OpenTypeController.loadTypeSummary(api, entry, "pkg/Type", () -> false,
                            cache, singleFlight, 7L);
                }));
            }
            start.countDown();
            for (Future<TypeSummary> future : futures) {
                TypeSummary summary = future.get(5, TimeUnit.SECONDS);
                assertNotNull(summary);
                assertEquals("pkg/Type", summary.getName());
            }
            assertEquals("same-key concurrent misses must load summary once", 1, factory.summarizeCalls.get());
        } finally {
            pool.shutdownNow();
        }
    }
}
