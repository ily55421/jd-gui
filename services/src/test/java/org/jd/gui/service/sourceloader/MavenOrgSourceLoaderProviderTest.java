package org.jd.gui.service.sourceloader;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.service.preferencespanel.MavenOrgSourceLoaderPreferencesProvider;
import org.jd.gui.spi.*;
import org.junit.Test;

import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.JComponent;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Maven 源码下载：连接/读取超时设置、最大下载字节限制、single-flight、容器关闭清理缓存与临时文件。
 */
public class MavenOrgSourceLoaderProviderTest {

    static class TestApi implements API {
        final Map<String, String> prefs = new HashMap<>();
        @Override public boolean openURI(URI uri) { return false; }
        @Override public boolean openURI(int x, int y, Collection<Container.Entry> entries, String query, String fragment) { return false; }
        @Override public void addURI(URI uri) {}
        @Override public <T extends JComponent & UriGettable> void addPanel(String title, Icon icon, String tip, T component) {}
        @Override public Collection<Action> getContextualActions(Container.Entry entry, String fragment) { return null; }
        @Override public UriLoader getUriLoader(URI uri) { return null; }
        @Override public FileLoader getFileLoader(File file) { return null; }
        @Override public ContainerFactory getContainerFactory(Path rootPath) { return null; }
        @Override public PanelFactory getMainPanelFactory(Container container) { return null; }
        @Override public TreeNodeFactory getTreeNodeFactory(Container.Entry entry) { return null; }
        @Override public TypeFactory getTypeFactory(Container.Entry entry) { return null; }
        @Override public Indexer getIndexer(Container.Entry entry) { return null; }
        @Override public SourceSaver getSourceSaver(Container.Entry entry) { return null; }
        @Override public Map<String, String> getPreferences() { return prefs; }
        @Override public Collection<Future<Indexes>> getCollectionOfFutureIndexes() { return Collections.emptyList(); }
        @Override public String getSource(Container.Entry entry) { return null; }
        @Override public void loadSource(Container.Entry entry, LoadSourceListener listener) {}
        @Override public File loadSourceFile(Container.Entry entry) { return null; }
    }

    static class FakeContainer implements Container {
        final String type;
        final Entry root;
        FakeContainer(String type, Entry root) { this.type = type; this.root = root; }
        @Override public String getType() { return type; }
        @Override public Entry getRoot() { return root; }
    }

    static class FakeEntry implements Container.Entry {
        final Container container;
        final Container.Entry parent;
        final String path;
        final URI uri;
        final boolean directory;
        final byte[] bytes;
        final List<Container.Entry> children = new ArrayList<>();

        FakeEntry(Container container, Container.Entry parent, String path, URI uri, boolean directory, byte[] bytes) {
            this.container = container;
            this.parent = parent;
            this.path = path;
            this.uri = uri;
            this.directory = directory;
            this.bytes = bytes;
        }
        @Override public Container getContainer() { return container; }
        @Override public Container.Entry getParent() { return parent; }
        @Override public URI getUri() { return uri; }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return directory; }
        @Override public long length() { return bytes == null ? 0 : bytes.length; }
        @Override public InputStream getInputStream() {
            return bytes == null ? null : new ByteArrayInputStream(bytes);
        }
        @Override public Collection<Container.Entry> getChildren() { return children; }
    }

    static class FakeConnection extends URLConnection {
        final byte[] data;
        final long delayMs;
        FakeConnection(URL url, byte[] data, long delayMs) {
            super(url);
            this.data = data;
            this.delayMs = delayMs;
        }
        @Override public void connect() {}
        @Override public InputStream getInputStream() {
            if (delayMs > 0) {
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return new ByteArrayInputStream(data);
        }
    }

    static class FakeMavenProvider extends MavenOrgSourceLoaderProvider {
        final byte[] searchXml;
        final byte[] sourceJar;
        final long searchDelayMs;
        final long downloadDelayMs;
        final AtomicInteger searchCalls = new AtomicInteger();
        final AtomicInteger downloadCalls = new AtomicInteger();
        volatile int lastConnectTimeout = -1;
        volatile int lastReadTimeout = -1;
        volatile boolean failDownload = false;

        FakeMavenProvider(byte[] sourceJar, long searchDelayMs, long downloadDelayMs) {
            this.searchXml = ("<response><result numFound=\"1\"><doc>"
                    + "<str name=\"id\">com.example:demo:1.0</str>"
                    + "<str>-sources.jar</str>"
                    + "</doc></result></response>").getBytes(StandardCharsets.UTF_8);
            this.sourceJar = sourceJar;
            this.searchDelayMs = searchDelayMs;
            this.downloadDelayMs = downloadDelayMs;
        }

        @Override
        protected URLConnection openConnection(URL url, NetworkOptions options) throws IOException {
            lastConnectTimeout = options.connectTimeoutMs;
            lastReadTimeout = options.readTimeoutMs;
            FakeConnection connection;
            if (url.toString().contains("solrsearch")) {
                searchCalls.incrementAndGet();
                connection = new FakeConnection(url, searchXml, searchDelayMs);
            } else {
                downloadCalls.incrementAndGet();
                if (failDownload) {
                    throw new IOException("simulated download failure");
                }
                connection = new FakeConnection(url, sourceJar, downloadDelayMs);
            }
            connection.setConnectTimeout(options.connectTimeoutMs);
            connection.setReadTimeout(options.readTimeoutMs);
            return connection;
        }
    }

    static class Fixture {
        final TestApi api = new TestApi();
        final FakeEntry topEntry;
        final FakeEntry rootEntry;
        final FakeContainer container;

        Fixture() {
            Container parentContainer = new Container() {
                @Override public String getType() { return "generic"; }
                @Override public Entry getRoot() { return null; }
            };
            topEntry = new FakeEntry(parentContainer, null, "/tmp/demo.jar",
                    URI.create("file:/tmp/demo.jar"), false, "demo-jar-bytes".getBytes(StandardCharsets.UTF_8));
            rootEntry = new FakeEntry(null, topEntry, "", URI.create("file:/tmp/demo.jar!/"), true, null);
            container = new FakeContainer("jar", rootEntry);
            FakeEntry classEntry = new FakeEntry(container, rootEntry,
                    "com/example/Demo.class", URI.create("file:/tmp/demo.jar!/com/example/Demo.class"),
                    false, "class-bytes".getBytes(StandardCharsets.UTF_8));
            rootEntry.children.add(classEntry);
            api.prefs.put(MavenOrgSourceLoaderPreferencesProvider.ACTIVATED, "true");
        }
    }

    @Test
    public void downloadAppliesTimeoutsTracksCacheAndDisposesTempFile() throws Exception {
        Fixture fixture = new Fixture();
        fixture.api.prefs.put(MavenOrgSourceLoaderPreferencesProvider.CONNECT_TIMEOUT_MS, "1234");
        fixture.api.prefs.put(MavenOrgSourceLoaderPreferencesProvider.READ_TIMEOUT_MS, "2345");
        fixture.api.prefs.put(MavenOrgSourceLoaderPreferencesProvider.MAX_RETRIES, "0");
        byte[] jarBytes = "fake-source-jar-content".getBytes(StandardCharsets.UTF_8);
        FakeMavenProvider provider = new FakeMavenProvider(jarBytes, 0, 0);

        File file = provider.loadSourceFile(fixture.api, fixture.topEntry);
        assertNotNull("source jar file should be downloaded", file);
        assertArrayEquals(jarBytes, Files.readAllBytes(file.toPath()));
        assertEquals(1234, provider.lastConnectTimeout);
        assertEquals(2345, provider.lastReadTimeout);
        assertEquals(1, provider.searchCalls.get());
        assertEquals(1, provider.downloadCalls.get());
        assertTrue("cache should hold the downloaded file", provider.cache.containsKey(fixture.topEntry.getUri().toString()));

        provider.dispose(fixture.container);
        assertFalse("temp source jar must be deleted on container dispose", file.exists());
        assertTrue("cache entries for container must be removed", provider.cache.isEmpty());
    }

    @Test
    public void downloadSizeLimitRejectsOversizedFileAndLeavesNoTempFile() throws Exception {
        Fixture fixture = new Fixture();
        fixture.api.prefs.put(MavenOrgSourceLoaderPreferencesProvider.MAX_DOWNLOAD_BYTES, "8");
        fixture.api.prefs.put(MavenOrgSourceLoaderPreferencesProvider.MAX_RETRIES, "0");
        Set<String> before = jdGuiTempFiles();
        FakeMavenProvider provider = new FakeMavenProvider(
                "012345678901234567890123456789".getBytes(StandardCharsets.UTF_8), 0, 0);

        File file = provider.loadSourceFile(fixture.api, fixture.topEntry);
        assertNull("oversized download must be rejected", file);
        assertTrue("failed key should be recorded", provider.failed.contains(fixture.topEntry.getUri().toString()));
        Set<String> after = jdGuiTempFiles();
        after.removeAll(before);
        assertTrue("no temp file should linger: " + after, after.isEmpty());
    }

    @Test
    public void concurrentRequestsForSameEntryShareSingleDownload() throws Exception {
        Fixture fixture = new Fixture();
        fixture.api.prefs.put(MavenOrgSourceLoaderPreferencesProvider.MAX_RETRIES, "0");
        byte[] jarBytes = "single-flight-source-jar".getBytes(StandardCharsets.UTF_8);
        final FakeMavenProvider provider = new FakeMavenProvider(jarBytes, 150, 80);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<File>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return provider.loadSourceFile(fixture.api, fixture.topEntry);
                }));
            }
            start.countDown();
            Set<String> paths = new HashSet<>();
            for (Future<File> future : futures) {
                File file = future.get(10, TimeUnit.SECONDS);
                assertNotNull(file);
                paths.add(file.getAbsolutePath());
            }
            assertEquals("all concurrent callers must share the same downloaded file", 1, paths.size());
            assertEquals("search should only run once", 1, provider.searchCalls.get());
            assertEquals("download should only run once", 1, provider.downloadCalls.get());
            provider.dispose(fixture.container);
        } finally {
            pool.shutdownNow();
        }
    }

    private static Set<String> jdGuiTempFiles() {
        File tmp = new File(System.getProperty("java.io.tmpdir"));
        Set<String> names = new HashSet<>();
        File[] files = tmp.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().startsWith("jd-gui.tmp.")) {
                    names.add(f.getName());
                }
            }
        }
        return names;
    }
}
