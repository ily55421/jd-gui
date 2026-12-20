package org.jd.gui.service.indexer;

import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class ClassFileIndexerProviderTest {

    static class FakeEntry implements Container.Entry {
        final String path;
        final byte[] bytes;
        final Container container;
        Container.Entry parent;
        final Collection<Container.Entry> children = new ArrayList<>();

        FakeEntry(String path, byte[] bytes, Container container) {
            this.path = path;
            this.bytes = bytes;
            this.container = container;
        }

        @Override public Container getContainer() { return container; }
        @Override public Container.Entry getParent() { return parent; }
        @Override public URI getUri() { return URI.create("file:///test!/" + path); }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return bytes.length; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
        @Override public Collection<Container.Entry> getChildren() { return children; }
    }

    static class FakeContainer implements Container {
        Entry root = new Entry() {
            @Override public Container getContainer() { return FakeContainer.this; }
            @Override public Entry getParent() { return null; }
            @Override public URI getUri() { return URI.create("file:///test"); }
            @Override public String getPath() { return ""; }
            @Override public boolean isDirectory() { return true; }
            @Override public long length() { return 0; }
            @Override public InputStream getInputStream() { return null; }
            @Override public Collection<Entry> getChildren() { return Collections.emptyList(); }
        };

        @Override public String getType() { return "generic"; }
        @Override public Entry getRoot() { return root; }
    }

    static class IndexedMap extends HashMap<String, Collection> {
        @Override
        public Collection get(Object key) {
            Collection value = super.get(key);
            if (value == null) {
                value = new ArrayList();
                put((String) key, value);
            }
            return value;
        }
    }

    static class TestIndexes implements Indexes {
        final Map<String, Map<String, Collection>> map = new HashMap<>();
        final long version;

        TestIndexes(long version) {
            this.version = version;
        }

        @Override
        public Map<String, Collection> getIndex(String name) {
            Map<String, Collection> index = map.get(name);
            if (index == null) {
                index = new IndexedMap();
                map.put(name, index);
            }
            return index;
        }

        @Override
        public long getVersion() {
            return version;
        }
    }

    private static FakeEntry entryFor(Class<?> clazz) throws Exception {
        String path = clazz.getName().replace('.', '/') + ".class";
        try (InputStream is = clazz.getClassLoader().getResourceAsStream(path)) {
            assertNotNull("resource not found: " + path, is);
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = is.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            FakeContainer container = new FakeContainer();
            return new FakeEntry(path, out.toByteArray(), container);
        }
    }

    @Test
    public void indexProducesExpectedDeclarations() throws Exception {
        ClassFileIndexerProvider provider = new ClassFileIndexerProvider();
        FakeEntry entry = entryFor(AbstractIndexerProvider.class);
        TestIndexes indexes = new TestIndexes(1L);
        provider.index(null, entry, indexes);

        Map<String, Collection> declarations = indexes.getIndex("typeDeclarations");
        assertTrue(declarations.containsKey("org/jd/gui/service/indexer/AbstractIndexerProvider"));
        assertTrue(indexes.getIndex("methodDeclarations").containsKey("getPathPattern"));
        assertTrue(indexes.getIndex("fieldDeclarations").containsKey("externalSelectors"));
    }

    @Test
    public void concurrentIndexingDoesNotContaminateOtherIndexes() throws Exception {
        final List<Class<?>> classes = Arrays.asList(
            ClassFileIndexerProvider.class,
            AbstractIndexerProvider.class,
            ZipFileIndexerProvider.class,
            DirectoryIndexerProvider.class,
            JavaFileIndexerProvider.class,
            org.jd.gui.util.matcher.DescriptorMatcher.class,
            org.jd.gui.util.io.TextReader.class,
            org.jd.gui.service.type.ClassFileTypeFactoryProvider.class
        );

        final List<FakeEntry> entries = new ArrayList<>();
        final List<String> expectedTypes = new ArrayList<>();
        for (Class<?> clazz : classes) {
            entries.add(entryFor(clazz));
            expectedTypes.add(clazz.getName().replace('.', '/'));
        }

        final ClassFileIndexerProvider sharedProvider = new ClassFileIndexerProvider();
        final int iterations = 60;
        final int threads = entries.size();
        final CountDownLatch start = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(threads);
        final AtomicReference<Throwable> error = new AtomicReference<>();
        ExecutorService executor = Executors.newFixedThreadPool(threads);

        // 先记录单线程基线
        final List<Set<String>> baselineTypes = new ArrayList<>();
        for (FakeEntry entry : entries) {
            TestIndexes baseline = new TestIndexes(1L);
            sharedProvider.index(null, entry, baseline);
            baselineTypes.add(new HashSet<>(baseline.getIndex("typeDeclarations").keySet()));
        }

        for (int t = 0; t < threads; t++) {
            final int index = t;
            executor.execute(() -> {
                try {
                    start.await();
                    for (int i = 0; i < iterations; i++) {
                        TestIndexes indexes = new TestIndexes(index + 1L);
                        sharedProvider.index(null, entries.get(index), indexes);
                        Set<String> actualTypes = new HashSet<>(indexes.getIndex("typeDeclarations").keySet());
                        if (!baselineTypes.get(index).equals(actualTypes)) {
                            throw new AssertionError("index contamination for " + expectedTypes.get(index)
                                    + ": expected " + baselineTypes.get(index) + " but got " + actualTypes);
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
        assertTrue("concurrent indexing timed out", done.await(60, TimeUnit.SECONDS));
        executor.shutdownNow();
        assertNull("concurrent indexing failed: " + error.get(), error.get());
    }
}
