package org.jd.gui.service.export;

import org.jd.gui.api.model.Container;
import org.jd.gui.model.container.JarContainer;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/**
 * 导出调度回归：worker-loop 取消不中断 ZipFS、取消后不再领取新任务、复制取消删除半成品、不写 pom.xml。
 */
public class JavaProjectExporterCancellationTest {

    static byte[] classBytes(Class<?> clazz) throws IOException {
        String path = clazz.getName().replace('.', '/') + ".class";
        try (InputStream is = clazz.getClassLoader().getResourceAsStream(path)) {
            assertNotNull("class resource missing: " + path, is);
            return readAll(is);
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        try (InputStream is = in) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = is.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    static void put(ZipOutputStream zos, String name, byte[] bytes) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(bytes);
        zos.closeEntry();
    }

    static Path createJarWithResources(Path dir, int resourceCount) throws IOException {
        Path jar = dir.resolve("demo.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (int i = 0; i < resourceCount; i++) {
                put(zos, "res/file" + String.format("%04d", i) + ".txt",
                        ("resource-" + i).getBytes(StandardCharsets.UTF_8));
            }
        }
        return jar;
    }

    static Path createJarWithNestedJar(Path dir) throws IOException {
        Path inner = dir.resolve("inner-src.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(inner))) {
            put(zos, "org/jd/gui/util/decompiler/ContainerLoader.class",
                    classBytes(org.jd.gui.util.decompiler.ContainerLoader.class));
            put(zos, "org/jd/gui/util/matcher/DescriptorMatcher.class",
                    classBytes(org.jd.gui.util.matcher.DescriptorMatcher.class));
        }
        Path outer = dir.resolve("outer.jar");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(outer))) {
            for (int i = 0; i < 120; i++) {
                put(zos, "res/file" + String.format("%04d", i) + ".txt",
                        ("resource-" + i).getBytes(StandardCharsets.UTF_8));
            }
            put(zos, "WEB-INF/lib/inner.jar", Files.readAllBytes(inner));
        }
        return outer;
    }

    static JarContainer openJar(Path jar) throws Exception {
        URI fileUri = jar.toUri();
        URI uri = new URI("jar:" + fileUri.getScheme(), fileUri.getHost(), fileUri.getPath() + "!/", null);
        FileSystem fs = FileSystems.newFileSystem(uri, Collections.emptyMap());
        Path rootPath = fs.getRootDirectories().iterator().next();
        return new JarContainer(new JavaProjectExporterTest.TestApi(),
                new JavaProjectExporterTest.TopEntry(jar.toFile()), rootPath);
    }

    static void deleteRecursively(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignore) {
                }
            });
        } catch (IOException ignore) {
        }
    }

    static class GateMonitor implements JavaProjectExporter.Monitor {
        volatile boolean cancelled = false;
        @Override public boolean isCancelled() { return cancelled; }
        @Override public void onTotal(int total) {}
        @Override public void onProgress(int done) {}
    }

    @Test
    public void cancelDoesNotInterruptWorkersAndSubsequentZipReadsSucceed() throws Exception {
        Path dir = Files.createTempDirectory("jd-gui-export-cancel-");
        JarContainer container = null;
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Path jar = createJarWithNestedJar(dir);
            Path out = dir.resolve("project");
            container = openJar(jar);

            final GateMonitor monitor = new GateMonitor();
            final CountDownLatch entered = new CountDownLatch(1);
            final AtomicBoolean interruptedObserved = new AtomicBoolean(false);
            JavaProjectExporter exporter = new JavaProjectExporter(Collections.emptyMap(), 2) {
                @Override
                protected boolean runTask(ExportTask task, Monitor m) throws Exception {
                    entered.countDown();
                    try {
                        Thread.sleep(80);
                    } catch (InterruptedException ie) {
                        interruptedObserved.set(true);
                        Thread.currentThread().interrupt();
                        throw ie;
                    }
                    if (Thread.currentThread().isInterrupted()) {
                        interruptedObserved.set(true);
                    }
                    return super.runTask(task, m);
                }
            };

            final JarContainer finalContainer = container;
            Future<JavaProjectExporter.Result> future = pool.submit(
                    () -> exporter.export(finalContainer, out, monitor));
            assertTrue("worker should start", entered.await(5, TimeUnit.SECONDS));
            monitor.cancelled = true;
            JavaProjectExporter.Result result = future.get(15, TimeUnit.SECONDS);

            assertTrue("export must be cancelled", result.cancelled);
            assertFalse("worker threads must not be interrupted", interruptedObserved.get());
            assertFalse("pom.xml must not be written when cancelled", Files.exists(out.resolve("pom.xml")));
            assertTrue("worker count should stay bounded", result.workerCount <= 2);
            assertTrue("worker count should be reported", result.workerCount >= 0);

            // 取消后继续读取同一 ZipFS：资源文件与嵌套 JAR 内多个 class 均成功
            Container.Entry resource = findEntry(container.getRoot(), "res/file0000.txt", 0);
            Container.Entry nestedJar = findEntry(container.getRoot(), "WEB-INF/lib/inner.jar", 0);
            assertNotNull("resource entry should exist", resource);
            assertNotNull("nested jar entry should exist", nestedJar);
            assertEquals("resource-0", new String(readAll(resource.getInputStream()), StandardCharsets.UTF_8));

            Collection<Container.Entry> nestedChildren = nestedJar.getChildren();
            assertNotNull(nestedChildren);
            Container.Entry firstNestedClass = findEntry(nestedJar,
                    "org/jd/gui/util/decompiler/ContainerLoader.class", 0);
            Container.Entry secondNestedClass = findEntry(nestedJar,
                    "org/jd/gui/util/matcher/DescriptorMatcher.class", 0);
            assertNotNull("first nested class should be reachable", firstNestedClass);
            assertNotNull("second nested class should be reachable", secondNestedClass);
            int classCount = 0;
            for (Container.Entry nested : new Container.Entry[] { firstNestedClass, secondNestedClass }) {
                byte[] bytes = readAll(nested.getInputStream());
                assertTrue("class bytes should be readable after cancel", bytes.length > 100);
                assertEquals(0xCA, bytes[0] & 0xFF);
                assertEquals(0xFE, bytes[1] & 0xFF);
                classCount++;
            }
            assertEquals("both nested classes should be readable", 2, classCount);
        } finally {
            pool.shutdownNow();
            if (container != null) {
                container.dispose();
            }
            deleteRecursively(dir);
        }
    }
    @Test
    public void cancellationStopsClaimingNewTasksAndKeepsWorkersBounded() throws Exception {
        Path dir = Files.createTempDirectory("jd-gui-export-sched-");
        JarContainer container = null;
        try {
            Path jar = createJarWithResources(dir, 400);
            Path out = dir.resolve("project");
            container = openJar(jar);

            final AtomicInteger started = new AtomicInteger();
            final GateMonitor monitor = new GateMonitor() {
                @Override public boolean isCancelled() {
                    return cancelled || started.get() >= 8;
                }
            };
            JavaProjectExporter exporter = new JavaProjectExporter(Collections.emptyMap(), 2) {
                @Override
                protected boolean runTask(ExportTask task, Monitor m) throws Exception {
                    started.incrementAndGet();
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw ie;
                    }
                    return super.runTask(task, m);
                }
            };

            long t0 = System.currentTimeMillis();
            JavaProjectExporter.Result result = exporter.export(container, out, monitor);
            long elapsed = System.currentTimeMillis() - t0;

            assertTrue("export must be cancelled", result.cancelled);
            assertEquals("worker count must be bounded by configured workers", 2, result.workerCount);
            assertTrue("cancelled export must stop claiming new tasks: started=" + started.get(), started.get() <= 12);
            assertTrue("counts must be less than total tasks",
                    result.resourceFileCount + result.copiedJarCount + result.webFileCount + result.javaFileCount < 400);
            assertFalse(Files.exists(out.resolve("pom.xml")));
            assertTrue("cancel should finish promptly, elapsed=" + elapsed + "ms", elapsed < 5000L);
        } finally {
            if (container != null) {
                container.dispose();
            }
            deleteRecursively(dir);
        }
    }

    @Test
    public void copyCancellationDeletesPartialFileWithoutInterrupt() throws Exception {
        Path dir = Files.createTempDirectory("jd-gui-export-copy-");
        try {
            final byte[] chunk = new byte[8 * 1024];
            final int totalChunks = 8;
            final AtomicInteger chunkIndex = new AtomicInteger();
            Container.Entry entry = new Container.Entry() {
                @Override public Container getContainer() { return null; }
                @Override public Container.Entry getParent() { return null; }
                @Override public URI getUri() { return URI.create("file:///tmp/large.bin"); }
                @Override public String getPath() { return "large.bin"; }
                @Override public boolean isDirectory() { return false; }
                @Override public long length() { return (long) chunk.length * totalChunks; }
                @Override public InputStream getInputStream() {
                    return new InputStream() {
                        int offset = 0;
                        @Override public int read() { return 0; }
                        @Override public int read(byte[] b, int off, int len) {
                            if (chunkIndex.get() >= totalChunks) {
                                return -1;
                            }
                            if (offset >= chunk.length) {
                                offset = 0;
                                if (chunkIndex.get() >= totalChunks) {
                                    return -1;
                                }
                            }
                            int n = Math.min(len, chunk.length - offset);
                            System.arraycopy(chunk, offset, b, off, n);
                            offset += n;
                            if (offset >= chunk.length) {
                                chunkIndex.incrementAndGet();
                                offset = 0;
                            }
                            return n;
                        }
                    };
                }
                @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
            };

            final AtomicInteger checks = new AtomicInteger();
            JavaProjectExporter.Monitor monitor = new JavaProjectExporter.Monitor() {
                @Override public boolean isCancelled() { return checks.getAndIncrement() >= 1; }
                @Override public void onTotal(int total) {}
                @Override public void onProgress(int done) {}
            };
            Path target = dir.resolve("out/large.bin");
            boolean completed = JavaProjectExporter.copyFile(entry, target, monitor);

            assertFalse("copy should stop on cancellation", completed);
            assertFalse("partial file must be deleted", Files.exists(target));
            assertFalse("current thread must not be interrupted", Thread.currentThread().isInterrupted());
        } finally {
            deleteRecursively(dir);
        }
    }

    static Container.Entry findEntry(Container.Entry root, String targetPath, int depth) {
        if (root == null || depth > 8) {
            return null;
        }
        Collection<Container.Entry> children = root.getChildren();
        if (children == null) {
            return null;
        }
        for (Container.Entry child : children) {
            if (targetPath.equals(child.getPath())) {
                return child;
            }
        }
        for (Container.Entry child : children) {
            if (child.isDirectory()) {
                Container.Entry found = findEntry(child, targetPath, depth + 1);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
