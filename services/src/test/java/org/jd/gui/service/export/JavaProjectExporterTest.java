package org.jd.gui.service.export;

import org.jd.gui.api.model.Container;
import org.jd.gui.model.container.WarContainer;
import org.jd.gui.model.container.JarContainer;
import org.jd.gui.api.API;
import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.api.model.Indexes;

import javax.swing.Action;
import javax.swing.Icon;
import javax.swing.JComponent;
import java.util.concurrent.Future;
import org.junit.Test;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/**
 * 导出完整 Java 项目（Maven Web 结构）：源码反编译、资源复制、WEB-INF/lib 第三方 jar 原样保留、pom.xml 生成。
 */
public class JavaProjectExporterTest {

    static class TopEntry implements Container.Entry {
        final java.io.File file;
        final URI uri;
        final String path;
        static final Container PARENT = new Container() {
            @Override public String getType() { return "generic"; }
            @Override public Entry getRoot() { return null; }
        };

        TopEntry(java.io.File file) {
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
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return file.length(); }
        @Override public InputStream getInputStream() {
            try {
                return new java.io.FileInputStream(file);
            } catch (IOException e) {
                return null;
            }
        }
        @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
    }

    static class TestApi implements API {
        @Override public boolean openURI(URI uri) { return false; }
        @Override public boolean openURI(int x, int y, Collection<Container.Entry> entries, String query, String fragment) { return false; }
        @Override public void addURI(URI uri) {}
        @Override public <T extends JComponent & UriGettable> void addPanel(String title, Icon icon, String tip, T component) {}
        @Override public Collection<Action> getContextualActions(Container.Entry entry, String fragment) { return Collections.emptyList(); }
        @Override public org.jd.gui.spi.UriLoader getUriLoader(URI uri) { return null; }
        @Override public org.jd.gui.spi.FileLoader getFileLoader(java.io.File file) { return null; }
        @Override public org.jd.gui.spi.ContainerFactory getContainerFactory(Path rootPath) {
            return new org.jd.gui.spi.ContainerFactory() {
                @Override public String getType() { return "jar"; }
                @Override public boolean accept(API api, Path path) { return true; }
                @Override public Container make(API api, Container.Entry parentEntry, Path path) {
                    return new org.jd.gui.model.container.JarContainer(api, parentEntry, path);
                }
            };
        }
        @Override public org.jd.gui.spi.PanelFactory getMainPanelFactory(Container container) { return null; }
        @Override public org.jd.gui.spi.TreeNodeFactory getTreeNodeFactory(Container.Entry entry) { return null; }
        @Override public org.jd.gui.spi.TypeFactory getTypeFactory(Container.Entry entry) { return null; }
        @Override public org.jd.gui.spi.Indexer getIndexer(Container.Entry entry) { return null; }
        @Override public org.jd.gui.spi.SourceSaver getSourceSaver(Container.Entry entry) { return null; }
        @Override public Map<String, String> getPreferences() { return Collections.emptyMap(); }
        @Override public Collection<Future<Indexes>> getCollectionOfFutureIndexes() { return Collections.emptyList(); }
        @Override public String getSource(Container.Entry entry) { return null; }
        @Override public void loadSource(Container.Entry entry, LoadSourceListener listener) {}
        @Override public java.io.File loadSourceFile(Container.Entry entry) { return null; }
    }

    static class RecordingMonitor implements JavaProjectExporter.Monitor {
        final AtomicInteger total = new AtomicInteger(-1);
        final AtomicInteger lastProgress = new AtomicInteger(0);
        volatile boolean cancelled = false;

        @Override public boolean isCancelled() { return cancelled; }
        @Override public void onTotal(int total) { this.total.set(total); }
        @Override public void onProgress(int done) {
            lastProgress.accumulateAndGet(done, Math::max);
        }
    }

    private static byte[] readAll(InputStream is) throws IOException {
        assertNotNull("input stream must not be null", is);
        try (InputStream in = is; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static byte[] resourceBytes(Class<?> clazz) throws IOException {
        String path = clazz.getName().replace('.', '/') + ".class";
        try (InputStream is = clazz.getClassLoader().getResourceAsStream(path)) {
            assertNotNull("resource not found: " + path, is);
            return readAll(is);
        }
    }

    private static byte[] createZip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(entry.getKey()));
                zos.write(entry.getValue());
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }

    private static void put(ZipOutputStream zos, String name, byte[] bytes) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(bytes);
        zos.closeEntry();
    }

    private static final byte[] OTHER_JAR_BYTES = "not-a-real-jar-other-lib".getBytes(StandardCharsets.UTF_8);
    private static final byte[] SDK_JAR_BYTES = "not-a-real-jar-demsdk".getBytes(StandardCharsets.UTF_8);
    private static final byte[] DRIVER_JAR_BYTES = "not-a-real-jar-driver".getBytes(StandardCharsets.UTF_8);

    private static Path createDemoWar(Path dir) throws IOException {
        Path war = dir.resolve("demo.war");

        Map<String, byte[]> mainJarEntries = new LinkedHashMap<>();
        mainJarEntries.put("org/jd/gui/util/container/ContainerEntryUtil.class", resourceBytes(org.jd.gui.util.container.ContainerEntryUtil.class));
        mainJarEntries.put("pkg/Outer$Inner.class", "dummy-inner".getBytes(StandardCharsets.UTF_8));
        mainJarEntries.put("config/main.properties", "main=1\n".getBytes(StandardCharsets.UTF_8));
        byte[] mainJar = createZip(mainJarEntries);

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(war))) {
            put(zos, "index.jsp", "<%= 1 %>".getBytes(StandardCharsets.UTF_8));
            put(zos, "js/app.js", "console.log(1);".getBytes(StandardCharsets.UTF_8));
            put(zos, "stats/a.txt", "stats".getBytes(StandardCharsets.UTF_8));
            put(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
            put(zos, "WEB-INF/web.xml", "<web-app/>".getBytes(StandardCharsets.UTF_8));
            put(zos, "WEB-INF/classes/org/jd/gui/util/matcher/DescriptorMatcher.class", resourceBytes(org.jd.gui.util.matcher.DescriptorMatcher.class));
            put(zos, "WEB-INF/classes/org/jd/gui/util/matcher/DescriptorMatcher$Inner.class", "dummy-inner".getBytes(StandardCharsets.UTF_8));
            put(zos, "WEB-INF/classes/msg/messages.properties", "hello=world\n".getBytes(StandardCharsets.UTF_8));
            put(zos, "WEB-INF/lib/demo-1.0.jar", mainJar);
            put(zos, "WEB-INF/lib/other-lib-2.1.jar", OTHER_JAR_BYTES);
            put(zos, "WEB-INF/lib/demsdk.jar", SDK_JAR_BYTES);
            put(zos, "jdbcdriver/driver.jar", DRIVER_JAR_BYTES);
        }
        return war;
    }

    private static Path createPlainWar(Path dir) throws IOException {
        Path war = dir.resolve("plain.war");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(war))) {
            put(zos, "WEB-INF/web.xml", "<web-app/>".getBytes(StandardCharsets.UTF_8));
            put(zos, "WEB-INF/classes/org/jd/gui/util/matcher/DescriptorMatcher.class", resourceBytes(org.jd.gui.util.matcher.DescriptorMatcher.class));
            put(zos, "WEB-INF/lib/x-1.0.jar", "fake-x-jar".getBytes(StandardCharsets.UTF_8));
        }
        return war;
    }

    private static WarContainer openWar(Path war) throws Exception {
        URI fileUri = war.toUri();
        URI uri = new URI("jar:" + fileUri.getScheme(), fileUri.getHost(), fileUri.getPath() + "!/", null);
        FileSystem fs = FileSystems.newFileSystem(uri, Collections.emptyMap());
        Path rootPath = fs.getRootDirectories().iterator().next();
        return new WarContainer(new TestApi(), new TopEntry(war.toFile()), rootPath);
    }

    private static JarContainer openJar(Path jar) throws Exception {
        URI fileUri = jar.toUri();
        URI uri = new URI("jar:" + fileUri.getScheme(), fileUri.getHost(), fileUri.getPath() + "!/", null);
        FileSystem fs = FileSystems.newFileSystem(uri, Collections.emptyMap());
        Path rootPath = fs.getRootDirectories().iterator().next();
        return new JarContainer(new TestApi(), new TopEntry(jar.toFile()), rootPath);
    }

    private static void deleteRecursively(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignore) {
                }
            });
        } catch (Exception ignore) {
        }
    }

    private static String readText(Path path) throws IOException {
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static void assertCleanSource(String source) {
        assertFalse("exported source must not start with a line-number comment", source.startsWith("/*"));
        for (String line : source.split("\n")) {
            assertFalse("unexpected line-number comment: " + line, line.matches("^/\\*\\s*(\\d+)?\\s*\\*/.*"));
        }
    }

    private static Map<String, String> preferences() {
        Map<String, String> prefs = new HashMap<>();
        // 故意打开 realign/行号偏好，验证导出源码仍不产生行号注释与对齐空行
        prefs.put("ClassFileDecompilerPreferences.realignLineNumbers", "true");
        prefs.put("ClassFileDecompilerPreferences.escapeUnicodeCharacters", "false");
        prefs.put("ClassFileSaverPreferences.writeLineNumbers", "true");
        prefs.put("ClassFileSaverPreferences.writeMetadata", "true");
        prefs.put("JdGuiPreferences.jdCoreVersion", "1.1.3");
        return prefs;
    }

    @Test
    public void exportsMavenWarProjectKeepingLibJarsUntouched() throws Exception {
        Path dir = Files.createTempDirectory("jd-gui-export-project-");
        WarContainer container = null;
        try {
            Path war = createDemoWar(dir);
            Path out = dir.resolve("project");
            container = openWar(war);

            RecordingMonitor monitor = new RecordingMonitor();
            JavaProjectExporter.Result result = new JavaProjectExporter(preferences()).export(container, out, monitor);

            assertFalse("export should not be cancelled", result.cancelled);
            assertEquals("demo", result.projectName);
            assertEquals("no export errors: " + result.errors, 0, result.errorCount);
            assertEquals(2, result.javaFileCount);
            assertEquals(2, result.resourceFileCount);
            assertEquals(2, result.copiedJarCount);
            assertEquals(6, result.webFileCount);
            assertTrue("monitor total should be set", monitor.total.get() > 0);
            assertEquals(monitor.total.get(), monitor.lastProgress.get());

            // --- 源码 ---
            Path matcherJava = out.resolve("src/main/java/org/jd/gui/util/matcher/DescriptorMatcher.java");
            assertTrue("WAR classes class should be decompiled", Files.exists(matcherJava));
            String matcherSource = readText(matcherJava);
            assertTrue(matcherSource.contains("package org.jd.gui.util.matcher;"));
            assertCleanSource(matcherSource);
            assertTrue(matcherSource.contains("/* Location:"));
            assertFalse(matcherSource.startsWith("// INTERNAL ERROR"));

            Path mainJava = out.resolve("src/main/java/org/jd/gui/util/container/ContainerEntryUtil.java");
            assertTrue("main jar class should be decompiled", Files.exists(mainJava));
            String mainSource = readText(mainJava);
            assertTrue(mainSource.contains("package org.jd.gui.util.container;"));
            assertCleanSource(mainSource);

            assertFalse("inner class from WAR classes must be skipped",
                    Files.exists(out.resolve("src/main/java/org/jd/gui/util/matcher/DescriptorMatcher$Inner.java")));
            assertFalse("inner class from main jar must be skipped",
                    Files.exists(out.resolve("src/main/java/pkg/Outer$Inner.java")));

            // --- 资源 ---
            assertEquals("hello=world\n", readText(out.resolve("src/main/resources/msg/messages.properties")));
            assertEquals("main=1\n", readText(out.resolve("src/main/resources/config/main.properties")));

            // --- webapp：lib jar 原样保留、主 jar 展开为源码 ---
            assertArrayEquals(OTHER_JAR_BYTES, Files.readAllBytes(out.resolve("src/main/webapp/WEB-INF/lib/other-lib-2.1.jar")));
            assertArrayEquals(SDK_JAR_BYTES, Files.readAllBytes(out.resolve("src/main/webapp/WEB-INF/lib/demsdk.jar")));
            assertArrayEquals(DRIVER_JAR_BYTES, Files.readAllBytes(out.resolve("src/main/webapp/jdbcdriver/driver.jar")));
            assertFalse("main jar must not be copied as jar", Files.exists(out.resolve("src/main/webapp/WEB-INF/lib/demo-1.0.jar")));
            assertFalse("WEB-INF/classes must not be copied to webapp", Files.exists(out.resolve("src/main/webapp/WEB-INF/classes")));
            assertEquals("<web-app/>", readText(out.resolve("src/main/webapp/WEB-INF/web.xml")));
            assertEquals("console.log(1);", readText(out.resolve("src/main/webapp/js/app.js")));
            assertEquals("<%= 1 %>", readText(out.resolve("src/main/webapp/index.jsp")));
            assertEquals("stats", readText(out.resolve("src/main/webapp/stats/a.txt")));
            assertEquals("Manifest-Version: 1.0\n", readText(out.resolve("src/main/webapp/META-INF/MANIFEST.MF")));

            // --- pom.xml ---
            Path pom = out.resolve("pom.xml");
            assertTrue("pom.xml should exist", Files.exists(pom));
            // 必须是格式良好的 XML
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pom.toFile());

            String pomText = readText(pom);
            assertTrue(pomText.contains("<artifactId>demo</artifactId>"));
            assertTrue(pomText.contains("<packaging>war</packaging>"));
            assertTrue(pomText.contains("<maven.compiler.release>"));
            assertTrue(pomText.contains("<artifactId>other-lib</artifactId>"));
            assertTrue(pomText.contains("<version>2.1</version>"));
            assertTrue(pomText.contains("<artifactId>demsdk</artifactId>"));
            assertTrue(pomText.contains("<scope>system</scope>"));
            assertTrue(pomText.contains("${project.basedir}/src/main/webapp/WEB-INF/lib/other-lib-2.1.jar"));
            assertTrue(pomText.contains("${project.basedir}/src/main/webapp/WEB-INF/lib/demsdk.jar"));
            assertFalse("main jar must not be declared as dependency", pomText.contains("demo-1.0.jar"));
        } finally {
            if (container != null) {
                container.dispose();
            }
            deleteRecursively(dir);
        }
    }

    @Test
    public void keepsAllLibJarsWhenWarHasNoMainJar() throws Exception {
        Path dir = Files.createTempDirectory("jd-gui-export-project-");
        WarContainer container = null;
        try {
            Path war = createPlainWar(dir);
            Path out = dir.resolve("project");
            container = openWar(war);

            JavaProjectExporter.Result result = new JavaProjectExporter(preferences()).export(container, out, null);

            assertEquals(0, result.errorCount);
            assertEquals("plain", result.projectName);
            assertEquals(1, result.javaFileCount);
            assertEquals(1, result.copiedJarCount);
            assertTrue(Files.exists(out.resolve("src/main/java/org/jd/gui/util/matcher/DescriptorMatcher.java")));
            assertArrayEquals("fake-x-jar".getBytes(StandardCharsets.UTF_8),
                    Files.readAllBytes(out.resolve("src/main/webapp/WEB-INF/lib/x-1.0.jar")));
            String pomText = readText(out.resolve("pom.xml"));
            assertTrue(pomText.contains("${project.basedir}/src/main/webapp/WEB-INF/lib/x-1.0.jar"));
        } finally {
            if (container != null) {
                container.dispose();
            }
            deleteRecursively(dir);
        }
    }

    @Test
    public void cancelsBeforeWritingPom() throws Exception {
        Path dir = Files.createTempDirectory("jd-gui-export-project-");
        WarContainer container = null;
        try {
            Path war = createPlainWar(dir);
            Path out = dir.resolve("project");
            container = openWar(war);

            RecordingMonitor monitor = new RecordingMonitor();
            monitor.cancelled = true;
            JavaProjectExporter.Result result = new JavaProjectExporter(preferences()).export(container, out, monitor);

            assertTrue(result.cancelled);
            assertFalse("pom.xml must not be written when cancelled", Files.exists(out.resolve("pom.xml")));
        } finally {
            if (container != null) {
                container.dispose();
            }
            deleteRecursively(dir);
        }
    }

    @Test
    public void exportsMavenJarProject() throws Exception {
        Path dir = Files.createTempDirectory("jd-gui-export-project-");
        JarContainer container = null;
        try {
            Path jarPath = dir.resolve("my-lib-1.2.jar");
            try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarPath))) {
                put(zos, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n".getBytes(StandardCharsets.UTF_8));
                put(zos, "META-INF/MY.SF", "signature".getBytes(StandardCharsets.UTF_8));
                put(zos, "org/jd/gui/util/matcher/DescriptorMatcher.class", resourceBytes(org.jd.gui.util.matcher.DescriptorMatcher.class));
                put(zos, "org/jd/gui/util/matcher/DescriptorMatcher$Inner.class", "dummy-inner".getBytes(StandardCharsets.UTF_8));
                put(zos, "config/app.properties", "app=1\n".getBytes(StandardCharsets.UTF_8));
            }
            Path out = dir.resolve("project");
            container = openJar(jarPath);

            JavaProjectExporter.Result result = new JavaProjectExporter(preferences()).export(container, out, null);

            assertFalse(result.cancelled);
            assertEquals("my-lib-1.2", result.projectName);
            assertEquals("no export errors: " + result.errors, 0, result.errorCount);
            assertEquals(1, result.javaFileCount);
            assertEquals(1, result.resourceFileCount);
            assertEquals(0, result.copiedJarCount);
            assertEquals(0, result.webFileCount);

            Path javaFile = out.resolve("src/main/java/org/jd/gui/util/matcher/DescriptorMatcher.java");
            assertTrue("JAR class should be decompiled", Files.exists(javaFile));
            String jarSource = readText(javaFile);
            assertTrue(jarSource.contains("package org.jd.gui.util.matcher;"));
            assertCleanSource(jarSource);
            assertFalse("inner class must be skipped",
                    Files.exists(out.resolve("src/main/java/org/jd/gui/util/matcher/DescriptorMatcher$Inner.java")));
            assertEquals("app=1\n", readText(out.resolve("src/main/resources/config/app.properties")));
            assertFalse("MANIFEST.MF should not be copied to resources",
                    Files.exists(out.resolve("src/main/resources/META-INF/MANIFEST.MF")));
            assertFalse("signature files should not be copied to resources",
                    Files.exists(out.resolve("src/main/resources/META-INF/MY.SF")));
            assertFalse("jar export should not create webapp directory", Files.exists(out.resolve("src/main/webapp")));

            Path pom = out.resolve("pom.xml");
            assertTrue(Files.exists(pom));
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pom.toFile());
            String pomText = readText(pom);
            assertTrue(pomText.contains("<artifactId>my-lib-1.2</artifactId>"));
            assertTrue(pomText.contains("<packaging>jar</packaging>"));
            assertFalse(pomText.contains("<dependencies>"));
            assertFalse(pomText.contains("maven-war-plugin"));
        } finally {
            if (container != null) {
                container.dispose();
            }
            deleteRecursively(dir);
        }
    }

    @Test
    public void parsesJarFileNameIntoArtifactAndVersion() {
        assertArrayEquals(new String[] { "aircompressor", "2.0.3" }, JavaProjectExporter.parseJarFileName("aircompressor-2.0.3.jar"));
        assertArrayEquals(new String[] { "bcprov-jdk15to18", "1.84" }, JavaProjectExporter.parseJarFileName("bcprov-jdk15to18-1.84.jar"));
        assertArrayEquals(new String[] { "log4j-api", "2.24.3" }, JavaProjectExporter.parseJarFileName("log4j-api-2.24.3.jar"));
        assertArrayEquals(new String[] { "some-lib", "1.0-SNAPSHOT" }, JavaProjectExporter.parseJarFileName("some-lib-1.0-SNAPSHOT.jar"));
        assertArrayEquals(new String[] { "gson", "1.0" }, JavaProjectExporter.parseJarFileName("gson.jar"));
    }

    @Test
    public void detectsMainJarByName() {
        assertTrue(JavaProjectExporter.isMainJar("demo.jar", "demo"));
        assertTrue(JavaProjectExporter.isMainJar("demo-1.0.jar", "demo"));
        assertFalse(JavaProjectExporter.isMainJar("demsdk.jar", "demo"));
        assertFalse(JavaProjectExporter.isMainJar("other-lib-2.1.jar", "demo"));
    }
}
