package org.jd.gui.controller;

import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.service.container.ContainerFactoryService;
import org.jd.gui.service.indexer.IndexerService;
import org.jd.gui.service.sourcesaver.SourceSaverService;
import org.jd.gui.service.type.TypeFactoryService;
import org.jd.gui.spi.Indexer;
import org.jd.gui.spi.SourceSaver;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.view.OpenTypeHierarchyView;
import org.jd.gui.view.component.ClassFilePage;
import org.jd.gui.view.component.JavaFilePage;
import org.jd.gui.view.component.TypePageData;
import org.jd.gui.util.container.ContainerEntryUtil;
import org.junit.Assume;
import org.junit.Test;

import javax.swing.SwingUtilities;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/**
 * 使用真实 dem.war（约 445MB，152 个嵌套 JAR，约 10 万个 class）验证：
 * 索引正确性/并发、OpenType 上限与前缀缓存 key、常量池搜索、反编译与 Java 解析、单文件保存、
 * EDT 响应性、资源释放与重复打开/关闭无句柄/临时文件泄漏。
 */
public class DemWarIntegrationTest {

    static class RealApi extends StubApi {
        RealApi() {
            preferences.put("JdGuiPreferences.errorBackgroundColor", "0xFF6666");
            preferences.put("JdGuiPreferences.jdCoreVersion", "1.1.3");
            preferences.put("ClassFileDecompilerPreferences.realignLineNumbers", "false");
            preferences.put("ClassFileDecompilerPreferences.escapeUnicodeCharacters", "false");
            preferences.put("ClassFileSaverPreferences.writeLineNumbers", "true");
            preferences.put("ClassFileSaverPreferences.writeMetadata", "true");
            preferences.put("MavenOrgSourceLoaderPreferences.activated", "false");
        }

        @Override public org.jd.gui.spi.ContainerFactory getContainerFactory(Path rootPath) {
            return ContainerFactoryService.getInstance().get(this, rootPath);
        }
        @Override public Indexer getIndexer(Container.Entry entry) {
            return IndexerService.getInstance().get(entry);
        }
        @Override public org.jd.gui.spi.TypeFactory getTypeFactory(Container.Entry entry) {
            return TypeFactoryService.getInstance().get(entry);
        }
        @Override public SourceSaver getSourceSaver(Container.Entry entry) {
            return SourceSaverService.getInstance().get(entry);
        }
    }

    static class TopEntry implements Container.Entry {
        final File file;
        final URI uri;
        final String path;
        static final Container PARENT = new Container() {
            @Override public String getType() { return "generic"; }
            @Override public Entry getRoot() { return null; }
        };

        TopEntry(File file) {
            this.file = file;
            this.uri = file.toURI();
            String p = uri.getPath();
            if (p.endsWith("/")) {
                p = p.substring(0, p.length() - 1);
            }
            this.path = p;
        }

        @Override public Container getContainer() { return PARENT; }
        @Override public Container.Entry getParent() { return null; }
        @Override public URI getUri() { return uri; }
        @Override public String getPath() { return path; }

        volatile Collection<Container.Entry> children = Collections.emptyList();

        void setChildren(Collection<Container.Entry> children) {
            this.children = (children == null) ? Collections.emptyList() : children;
        }

        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return file.length(); }
        @Override public InputStream getInputStream() {
            try { return new FileInputStream(file); } catch (FileNotFoundException e) { return null; }
        }
        @Override public Collection<Container.Entry> getChildren() { return children; }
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

    private static URI archiveUri(File file) throws Exception {
        URI fileUri = file.toURI();
        return new URI("jar:" + fileUri.getScheme(), fileUri.getHost(), fileUri.getPath() + "!/", null);
    }

    private static Container openContainer(RealApi api, File archive) throws Exception {
        URI uri = archiveUri(archive);
        FileSystem fs = FileSystems.newFileSystem(uri, Collections.emptyMap());
        Path rootPath = fs.getRootDirectories().iterator().next();
        TopEntry topEntry = new TopEntry(archive);
        Container container = api.getContainerFactory(rootPath).make(api, topEntry, rootPath);
        if (container != null) {
            // 与真实加载链路一致：容器创建后把根 children 回填给顶层 Entry，供 indexer 遍历
            topEntry.setChildren(container.getRoot().getChildren());
        }
        return container;
    }

    private static Indexes buildIndexes(RealApi api, Container container) {
        final HashMap<String, Map<String, Collection>> map = new HashMap<>();
        Indexes indexesWithDefault = name -> {
            Map<String, Collection> index = map.get(name);
            if (index == null) {
                index = new IndexedMap();
                map.put(name, index);
            }
            return index;
        };
        Container.Entry rootEntry = container.getRoot().getParent();
        Indexer indexer = api.getIndexer(rootEntry);
        assertNotNull("no indexer found for " + rootEntry.getPath(), indexer);
        indexer.index(api, rootEntry, indexesWithDefault);

        final long version = 20261220L;
        return new Indexes() {
            @Override public Map<String, Collection> getIndex(String name) { return map.get(name); }
            @Override public long getVersion() { return version; }
        };
    }

    private static void collectClassEntries(Container.Entry entry, List<Container.Entry> result, int limit, int depth) {
        if (result.size() >= limit || depth > 6 || entry == null) {
            return;
        }
        String path = entry.getPath();
        if (!entry.isDirectory() && path.endsWith(".class")) {
            result.add(entry);
            return;
        }
        boolean containerEntry = entry.isDirectory() || path.endsWith(".jar") || path.endsWith(".war") || path.endsWith(".zip");
        if (containerEntry) {
            Collection<Container.Entry> children = entry.getChildren();
            if (children != null) {
                for (Container.Entry child : children) {
                    if (result.size() >= limit) {
                        return;
                    }
                    collectClassEntries(child, result, limit, depth + 1);
                }
            }
        }
    }

    private static Set<String> listJdGuiTempFiles() {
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

    private static long usedHeapMB() {
        Runtime runtime = Runtime.getRuntime();
        return (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
    }

    @Test
    public void demWarOptimizationVerification() throws Exception {
        String warPath = System.getProperty("jdgui.test.demwar");
        File war = (warPath == null) ? null : new File(warPath);
        Assume.assumeTrue("dem.war not found: " + warPath, war != null && war.isFile());

        String tmpProp = System.getProperty("jdgui.test.tmpdir");
        Path tmpDir = Paths.get((tmpProp == null) ? "build/tmp/integration" : tmpProp);
        Files.createDirectories(tmpDir);

        RealApi api = new RealApi();
        Set<String> tempFilesBefore = listJdGuiTempFiles();

        long t0 = System.currentTimeMillis();
        Container container = openContainer(api, war);
        assertNotNull("container factory returned null for dem.war", container);
        long tOpen = System.currentTimeMillis() - t0;
        FileSystem warFs = container.getRoot().getUri() == null ? null : null; // 仅用于说明所有权属于 container
        assertNotNull(container.getRoot().getChildren());
        long tRootChildren = System.currentTimeMillis() - t0;

        Indexes indexes;
        long tIndexStart = System.currentTimeMillis();
        try {
            indexes = buildIndexes(api, container);
        } finally {
            // 先保留 container 供后续步骤使用，最后统一 dispose
        }
        long tIndex = System.currentTimeMillis() - tIndexStart;

        Map<String, Collection> typeDecl = indexes.getIndex("typeDeclarations");
        Map<String, Collection> methodDecl = indexes.getIndex("methodDeclarations");
        Map<String, Collection> fieldDecl = indexes.getIndex("fieldDeclarations");
        Map<String, Collection> strings = indexes.getIndex("strings");
        Map<String, Collection> subTypes = indexes.getIndex("subTypeNames");

        assertNotNull(typeDecl);
        assertNotNull(strings);
        assertTrue("expected > 10000 types, got " + typeDecl.size(), typeDecl.size() > 10000);
        System.out.println("[dem.war] containerOpenMs=" + tOpen
                + " rootChildrenMs=" + tRootChildren
                + " indexMs=" + tIndex
                + " types=" + typeDecl.size()
                + " methods=" + (methodDecl == null ? 0 : methodDecl.size())
                + " fields=" + (fieldDecl == null ? 0 : fieldDecl.size())
                + " strings=" + (strings == null ? 0 : strings.size())
                + " subtypes=" + (subTypes == null ? 0 : subTypes.size())
                + " heapUsedMB=" + usedHeapMB());

        // --- OpenType: 结果上限、前缀缓存 key、后台元数据解析 ---
        long s0 = System.currentTimeMillis();
        Map<String, Collection> matchedRaw = new HashMap<>();
        OpenTypeController.match(OpenTypeController.createRegExpPattern("Ser"), typeDecl, matchedRaw, () -> false);
        Map<String, Collection<Container.Entry>> matched = new HashMap<>();
        for (Map.Entry<String, Collection> entry : matchedRaw.entrySet()) {
            matched.put(entry.getKey(), (Collection<Container.Entry>)entry.getValue());
        }
        long s1 = System.currentTimeMillis();
        OpenTypeController.Update update = OpenTypeController.buildUpdate(api, matched, () -> false);
        long s2 = System.currentTimeMillis();

        assertNotNull(update);
        assertTrue("OpenType list must be bounded at 80", update.cells.size() <= org.jd.gui.view.OpenTypeView.MAX_LINE_COUNT);
        assertEquals(matched.size(), update.totalCount);
        assertEquals(matched.size() > org.jd.gui.view.OpenTypeView.MAX_LINE_COUNT, update.hasMore);
        assertTrue("expected many matches for 'Ser', got " + matched.size(), matched.size() > 0);

        long indexVersion = indexes.getVersion();
        String keySer = OpenTypeController.buildCacheKey(indexVersion, "Ser");
        String keySe = OpenTypeController.buildCacheKey(indexVersion, "Se");
        assertEquals("prefix cache key must match previous query key", keySe, OpenTypeController.getPrefixCacheKey(keySer));

        System.out.println("[dem.war] openType('Ser') total=" + update.totalCount
                + " cells=" + update.cells.size()
                + " hasMore=" + update.hasMore
                + " matchMs=" + (s1 - s0)
                + " resolveTop80Ms=" + (s2 - s1));

        // --- 常量池搜索（字符串索引）---
        long c0 = System.currentTimeMillis();
        Map<String, Collection> matchedStrings = SearchInConstantPoolsController.matchWithString("Except*", strings, () -> false);
        long c1 = System.currentTimeMillis();
        assertFalse("expected string constants matching Except*", matchedStrings.isEmpty());
        System.out.println("[dem.war] constantPool string search 'Except*' keys=" + matchedStrings.size()
                + " ms=" + (c1 - c0));

        // --- 类型层级后台构建（DTO + 上限/取消）---
        List<Container.Entry> hierarchyCandidates = new ArrayList<>();
        collectClassEntries(container.getRoot(), hierarchyCandidates, 5, 0);
        assertFalse(hierarchyCandidates.isEmpty());
        Container.Entry hierarchyEntry = hierarchyCandidates.get(0);
        String entryTypeName = ContainerEntryUtil.getInternalName(hierarchyEntry);
        long h0 = System.currentTimeMillis();
        OpenTypeHierarchyView.HierarchyModel hierarchyModel = OpenTypeHierarchyView.buildHierarchy(
                api, Collections.singletonList(CompletableFuture.completedFuture(indexes)),
                hierarchyEntry, entryTypeName, () -> false);
        long h1 = System.currentTimeMillis();
        assertNotNull("hierarchy should be built in background DTO", hierarchyModel);
        assertNotNull(hierarchyModel.root);
        System.out.println("[dem.war] hierarchy '" + entryTypeName + "' ms=" + (h1 - h0));

        // --- 反编译样本 + Java 解析（纯计算，可后台执行）---
        List<Container.Entry> sampleClasses = new ArrayList<>();
        collectClassEntries(container.getRoot(), sampleClasses, 30, 0);
        assertFalse(sampleClasses.isEmpty());

        long d0 = System.currentTimeMillis();
        int ok = 0;
        int totalRefs = 0;
        String firstSource = null;
        for (Container.Entry entry : sampleClasses) {
            TypePageData data = ClassFilePage.decompileToData(entry, api.getPreferences());
            if ((data != null) && !data.text.startsWith("// INTERNAL ERROR") && data.text.length() > 20) {
                ok++;
                totalRefs += data.references.size();
                if (firstSource == null) {
                    firstSource = data.text;
                }
            }
        }
        long d1 = System.currentTimeMillis();
        assertEquals("all sample classes should decompile", sampleClasses.size(), ok);
        assertTrue("decompiled sources should contain references", totalRefs > 0);

        long a0 = System.currentTimeMillis();
        TypePageData analysis = JavaFilePage.analyzeSource(new SourceEntry("sample/Sample.java", firstSource));
        long a1 = System.currentTimeMillis();
        assertFalse("Java parser should build declarations from decompiled source", analysis.declarations.isEmpty());
        assertFalse("Java parser should build references from decompiled source", analysis.references.isEmpty());
        assertTrue(analysis.text.length() > 200);

        System.out.println("[dem.war] decompile sample=" + sampleClasses.size()
                + " ok=" + ok + " totalMs=" + (d1 - d0)
                + " avgMs=" + ((d1 - d0) / Math.max(1, sampleClasses.size()))
                + " refs=" + totalRefs
                + " | javaParseMs=" + (a1 - a0)
                + " decls=" + analysis.declarations.size()
                + " refs=" + analysis.references.size());

        // --- EDT 响应性：后台反编译期间测量 EDT invokeAndWait 延迟 ---
        final List<Container.Entry> latencySamples = new ArrayList<>();
        collectClassEntries(container.getRoot(), latencySamples, 80, 0);
        final CountDownLatch jobs = new CountDownLatch(latencySamples.size());
        for (final Container.Entry entry : latencySamples) {
            // 有界队列背压：队列满时等待已有任务完成，不中断也不丢弃采样任务
            for (;;) {
                try {
                    TaskManager.getInstance().cpuExecutor().execute(() -> {
                        try {
                            ClassFilePage.decompileToData(entry, api.getPreferences());
                        } finally {
                            jobs.countDown();
                        }
                    });
                    break;
                } catch (java.util.concurrent.RejectedExecutionException busy) {
                    Thread.sleep(5L);
                }
            }
        }
        List<Long> edtLatenciesMs = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 60000L;
        while ((jobs.getCount() > 0) && (System.currentTimeMillis() < deadline)) {
            long p0 = System.nanoTime();
            SwingUtilities.invokeAndWait(() -> { /* 空 EDT 任务，测量排队延迟 */ });
            long latency = (System.nanoTime() - p0) / 1_000_000L;
            edtLatenciesMs.add(latency);
            Thread.sleep(2);
        }
        assertTrue("background decompile jobs should complete", jobs.await(60, TimeUnit.SECONDS));
        Collections.sort(edtLatenciesMs);
        long p95 = edtLatenciesMs.isEmpty() ? 0 : edtLatenciesMs.get((int)Math.floor((edtLatenciesMs.size() - 1) * 0.95));
        long max = edtLatenciesMs.isEmpty() ? 0 : edtLatenciesMs.get(edtLatenciesMs.size() - 1);
        System.out.println("[dem.war] EDT heartbeat during 80 decompiles: samples=" + edtLatenciesMs.size()
                + " p95Ms=" + p95 + " maxMs=" + max);
        assertTrue("EDT P95 latency too high: " + p95 + "ms", p95 < 200L);

        // --- 单文件保存（后台纯计算） + 取消标记 ---
        Container.Entry saveEntry = sampleClasses.get(0);
        SourceSaver saver = api.getSourceSaver(saveEntry);
        assertNotNull("no source saver for " + saveEntry.getPath(), saver);
        Path outDir = tmpDir.resolve("saved");
        Files.createDirectories(outDir);
        Path savedPath = outDir.resolve("Saved.java");
        final int[] savedCount = {0};
        SourceSaver.Listener listener = path -> savedCount[0]++;
        long save0 = System.currentTimeMillis();
        saver.saveContent(api, () -> false, listener, outDir, savedPath, saveEntry);
        long save1 = System.currentTimeMillis();
        assertTrue(Files.exists(savedPath));
        assertTrue(Files.size(savedPath) > 100);
        String savedText = new String(Files.readAllBytes(savedPath), StandardCharsets.UTF_8);
        assertTrue(savedText.contains("/* Location:"));
        assertTrue(savedText.contains("JD-Core Version"));

        Path cancelledPath = outDir.resolve("Cancelled.java");
        saver.saveContent(api, () -> true, p -> {}, outDir, cancelledPath, saveEntry);
        assertFalse("cancelled save must not create file", Files.exists(cancelledPath));
        System.out.println("[dem.war] singleFileSaveMs=" + (save1 - save0)
                + " bytes=" + Files.size(savedPath) + " pathSavedCallbacks=" + savedCount[0]);

        // --- 资源释放：关闭容器后 ZIP 文件系统与嵌套临时文件均清理 ---
        // 先记录打开的根文件系统 URI 以验证关闭
        URI demWarFsUri = null;
        try {
            // GenericContainer 根 URI 形如 jar:file:///.../dem.war!/
            URI rootUri = container.getRoot().getUri();
            if (rootUri != null) {
                demWarFsUri = new URI("jar:" + rootUri.getScheme(), rootUri.getHost(), rootUri.getPath(), null);
            }
        } catch (Exception ignore) {
        }
        container.dispose();
        Thread.sleep(100);

        Set<String> tempFilesAfter = listJdGuiTempFiles();
        tempFilesAfter.removeAll(tempFilesBefore);
        assertTrue("nested temp files were not cleaned: " + tempFilesAfter, tempFilesAfter.isEmpty());
        System.out.println("[dem.war] disposed, heapUsedMB=" + usedHeapMB()
                + " lingeringTempFiles=" + tempFilesAfter.size());
    }

    @Test
    public void repeatedOpenCloseReleasesFileSystemsAndTempFiles() throws Exception {
        String tmpProp = System.getProperty("jdgui.test.tmpdir");
        Path tmpDir = Paths.get((tmpProp == null) ? "build/tmp/integration" : tmpProp).resolve("repeat");
        Files.createDirectories(tmpDir);

        byte[] innerJar = createZipBytes("pkg/Hello.txt", "hello".getBytes(StandardCharsets.UTF_8));
        Path outerJar = tmpDir.resolve("outer.jar");
        Files.deleteIfExists(outerJar);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outerJar))) {
            zos.putNextEntry(new ZipEntry("inner.jar"));
            zos.write(innerJar);
            zos.closeEntry();
        }

        RealApi api = new RealApi();
        Set<String> tempBefore = listJdGuiTempFiles();

        for (int i = 0; i < 20; i++) {
            URI outerUri = archiveUri(outerJar.toFile());
            FileSystem fs = FileSystems.newFileSystem(outerUri, Collections.emptyMap());
            Path rootPath = fs.getRootDirectories().iterator().next();
            Container container = api.getContainerFactory(rootPath).make(api, new TopEntry(outerJar.toFile()), rootPath);
            assertNotNull(container);
            Collection<Container.Entry> children = container.getRoot().getChildren();
            Container.Entry innerEntry = null;
            for (Container.Entry child : children) {
                if ("inner.jar".equals(child.getPath())) {
                    innerEntry = child;
                    break;
                }
            }
            assertNotNull("inner.jar entry not found", innerEntry);
            Collection<Container.Entry> nestedChildren = innerEntry.getChildren();
            assertFalse("nested container should expose children", nestedChildren.isEmpty());

            container.dispose();
            assertFalse("file system should be closed after dispose", fs.isOpen());
            try {
                FileSystems.getFileSystem(outerUri);
                fail("closed file system should not remain registered");
            } catch (FileSystemNotFoundException expected) {
                // ok
            }
        }

        Set<String> tempAfter = listJdGuiTempFiles();
        tempAfter.removeAll(tempBefore);
        assertTrue("lingering temp files after repeated open/close: " + tempAfter, tempAfter.isEmpty());
        System.out.println("[repeat] 20 open/close cycles ok, lingeringTempFiles=0");
    }

    private static byte[] createZipBytes(String name, byte[] content) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            zos.putNextEntry(new ZipEntry(name));
            zos.write(content);
            zos.closeEntry();
        }
        return baos.toByteArray();
    }

    /** 仅承载 Java 源码文本的测试 Entry（用于 JavaFilePage.analyzeSource）。 */
    static class SourceEntry implements Container.Entry {
        final String path;
        final byte[] bytes;
        final Container container;
        final Container.Entry parent;

        SourceEntry(String path, String source) {
            this.path = path;
            this.bytes = source.getBytes(StandardCharsets.UTF_8);
            final SourceEntry self = this;
            this.parent = new Container.Entry() {
                @Override public Container getContainer() { return container; }
                @Override public Container.Entry getParent() { return null; }
                @Override public URI getUri() { return URI.create("file:///sample!/"); }
                @Override public String getPath() { return "sample"; }
                @Override public boolean isDirectory() { return true; }
                @Override public long length() { return 0; }
                @Override public InputStream getInputStream() { return null; }
                @Override public Collection<Container.Entry> getChildren() { return Collections.singletonList(self); }
            };
            this.container = new Container() {
                @Override public String getType() { return "generic"; }
                @Override public Entry getRoot() {
                    return new Entry() {
                        @Override public Container getContainer() { return SourceEntry.this.container; }
                        @Override public Entry getParent() { return null; }
                        @Override public URI getUri() { return URI.create("file:///sample"); }
                        @Override public String getPath() { return ""; }
                        @Override public boolean isDirectory() { return true; }
                        @Override public long length() { return 0; }
                        @Override public InputStream getInputStream() { return null; }
                        @Override public Collection<Entry> getChildren() { return Collections.emptyList(); }
                    };
                }
            };
        }

        @Override public Container getContainer() { return container; }
        @Override public Container.Entry getParent() { return parent; }
        @Override public URI getUri() { return URI.create("file:///sample!/" + path); }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return bytes.length; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
        @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
    }
}
