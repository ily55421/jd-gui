package org.jd.gui.service;

import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.api.model.Type;
import org.jd.gui.service.indexer.ClassFileIndexerProvider;
import org.jd.gui.service.type.ClassFileTypeFactoryProvider;
import org.jd.gui.view.component.ClassFilePage;
import org.jd.gui.view.component.TypePageData;
import org.junit.Assume;
import org.junit.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/**
 * JDK 21 阶段语料验证：
 * - 使用 JDK 21 javac 编译 records / sealed / switch pattern matching，确认 class major 为 65；
 * - ASM 9.7.1 索引与类型模型能读取 Java 21 class；
 * - 记录 JD-Core 1.1.3 对 Java 21 class 的实际支持情况。
 */
public class Java21ClassCompatibilityTest {

    private static final String SOURCE = "package corpus;\n"
            + "public class Java21Features {\n"
            + "    sealed interface Shape permits Circle, Rectangle {}\n"
            + "    record Circle(double radius) implements Shape {}\n"
            + "    record Rectangle(double width, double height) implements Shape {}\n"
            + "    static double area(Shape shape) {\n"
            + "        return switch (shape) {\n"
            + "            case Circle c -> Math.PI * c.radius() * c.radius();\n"
            + "            case Rectangle r -> r.width() * r.height();\n"
            + "        };\n"
            + "    }\n"
            + "}\n";

    static class CompiledCorpus {
        final Path tempDir;
        final Map<String, byte[]> classes = new TreeMap<>();

        CompiledCorpus(Path tempDir, Map<String, byte[]> classes) {
            this.tempDir = tempDir;
            this.classes.putAll(classes);
        }
    }

    static class FakeEntry implements Container.Entry {
        final String path;
        final byte[] bytes;
        final TestContainer container;
        final FakeDirectoryEntry parent;

        FakeEntry(String path, byte[] bytes, TestContainer container, FakeDirectoryEntry parent) {
            this.path = path;
            this.bytes = bytes;
            this.container = container;
            this.parent = parent;
        }

        @Override public Container getContainer() { return container; }
        @Override public Container.Entry getParent() { return parent; }
        @Override public URI getUri() { return URI.create("file:///corpus!/" + path); }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return bytes.length; }
        @Override public InputStream getInputStream() { return new java.io.ByteArrayInputStream(bytes); }
        @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
    }

    static class FakeDirectoryEntry implements Container.Entry {
        final TestContainer container;
        final String path;
        Collection<Container.Entry> children = new ArrayList<>();

        FakeDirectoryEntry(TestContainer container, String path) {
            this.container = container;
            this.path = path;
        }

        @Override public Container getContainer() { return container; }
        @Override public Container.Entry getParent() { return container.root(); }
        @Override public URI getUri() { return URI.create("file:///corpus!/" + path); }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return true; }
        @Override public long length() { return 0; }
        @Override public InputStream getInputStream() { return null; }
        @Override public Collection<Container.Entry> getChildren() { return children; }
    }

    static class TestContainer implements Container {
        final Map<String, FakeEntry> entries = new LinkedHashMap<>();
        final FakeDirectoryEntry root;

        TestContainer(Map<String, byte[]> classBytes) {
            root = new FakeDirectoryEntry(this, "");
            for (Map.Entry<String, byte[]> e : classBytes.entrySet()) {
                FakeEntry entry = new FakeEntry(e.getKey(), e.getValue(), this, root);
                entries.put(e.getKey(), entry);
                root.children.add(entry);
            }
        }

        @Override public String getType() { return "generic"; }
        @Override public Entry getRoot() { return root; }
        FakeDirectoryEntry root() { return root; }
        FakeEntry entry(String path) { return entries.get(path); }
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

        @Override
        public Map<String, Collection> getIndex(String name) {
            Map<String, Collection> index = map.get(name);
            if (index == null) {
                index = new IndexedMap();
                map.put(name, index);
            }
            return index;
        }

        @Override public long getVersion() { return 21L; }
    }

    private static CompiledCorpus compileJava21Source() throws Exception {
        Assume.assumeTrue("requires JDK 21+ runtime", Runtime.version().feature() >= 21);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        Assume.assumeNotNull("JDK compiler is required", compiler);

        Path tempDir = Files.createTempDirectory("jd-gui-java21-");
        Path sourceDir = tempDir.resolve("src/corpus");
        Path classesDir = tempDir.resolve("classes");
        Files.createDirectories(sourceDir);
        Files.createDirectories(classesDir);
        Path sourceFile = sourceDir.resolve("Java21Features.java");
        Files.write(sourceFile, SOURCE.getBytes(StandardCharsets.UTF_8));

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int rc = compiler.run(null, null, err,
                "--release", "21",
                "-d", classesDir.toString(),
                sourceFile.toString());
        String compilerOutput = err.toString("UTF-8");
        assertEquals("javac failed: " + compilerOutput, 0, rc);

        Map<String, byte[]> classes = new TreeMap<>();
        try (Stream<Path> walk = Files.walk(classesDir)) {
            walk.filter(p -> p.toString().endsWith(".class")).forEach(p -> {
                try {
                    String rel = classesDir.relativize(p).toString().replace('\\', '/');
                    classes.put(rel, Files.readAllBytes(p));
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
        }
        return new CompiledCorpus(tempDir, classes);
    }

    private static void deleteRecursively(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (Exception ignore) {}
            });
        } catch (Exception ignore) {
        }
    }

    @Test
    public void asmIndexesJava21ClassMajor65() throws Exception {
        CompiledCorpus corpus = compileJava21Source();
        try {
            String outerPath = "corpus/Java21Features.class";
            assertTrue("compiled outer class missing", corpus.classes.containsKey(outerPath));
            byte[] bytes = corpus.classes.get(outerPath);
            int major = ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
            assertEquals("expected Java 21 class major 65", 65, major);

            TestContainer container = new TestContainer(corpus.classes);
            ClassFileIndexerProvider indexer = new ClassFileIndexerProvider();
            TestIndexes indexes = new TestIndexes();
            for (FakeEntry entry : container.entries.values()) {
                indexer.index(null, entry, indexes);
            }

            Map<String, Collection> typeDeclarations = indexes.getIndex("typeDeclarations");
            assertTrue(typeDeclarations.containsKey("corpus/Java21Features"));
            assertTrue(typeDeclarations.containsKey("corpus/Java21Features$Circle"));
            assertTrue(typeDeclarations.containsKey("corpus/Java21Features$Rectangle"));

            TestIndexes outerIndexes = new TestIndexes();
            indexer.index(null, container.entry(outerPath), outerIndexes);
            assertTrue(outerIndexes.getIndex("methodDeclarations").containsKey("area"));
            assertTrue(outerIndexes.getIndex("typeReferences").containsKey("corpus/Java21Features$Shape"));
        } finally {
            deleteRecursively(corpus.tempDir);
        }
    }

    @Test
    public void typeFactoryReadsJava21RecordTypes() throws Exception {
        CompiledCorpus corpus = compileJava21Source();
        try {
            TestContainer container = new TestContainer(corpus.classes);
            ClassFileTypeFactoryProvider provider = new ClassFileTypeFactoryProvider();

            Type outer = provider.make(null, container.entry("corpus/Java21Features.class"), null);
            assertNotNull("type factory should read Java 21 outer class", outer);
            assertEquals("corpus/Java21Features", outer.getName());
            assertNotNull(outer.getMethods());
            assertTrue(outer.getMethods().stream().anyMatch(m -> "area".equals(m.getName())));

            Type circle = provider.make(null, container.entry("corpus/Java21Features$Circle.class"), null);
            assertNotNull("type factory should read Java 21 record class", circle);
            assertEquals("corpus/Java21Features$Circle", circle.getName());
            assertTrue(circle.getMethods().stream().anyMatch(m -> "radius".equals(m.getName())));
        } finally {
            deleteRecursively(corpus.tempDir);
        }
    }

    @Test
    public void jdCoreJava21DecompileResultIsRecorded() throws Exception {
        CompiledCorpus corpus = compileJava21Source();
        try {
            TestContainer container = new TestContainer(corpus.classes);
            Map<String, String> preferences = new HashMap<>();
            preferences.put("ClassFileDecompilerPreferences.realignLineNumbers", "false");
            preferences.put("ClassFileDecompilerPreferences.escapeUnicodeCharacters", "false");

            TypePageData data = ClassFilePage.decompileToData(
                    container.entry("corpus/Java21Features.class"), preferences);
            assertNotNull("decompile pipeline should always return a data object", data);
            assertFalse("decompile pipeline should return non-empty text", data.text.isEmpty());

            String firstLine = data.text.substring(0, Math.min(120, data.text.length())).replace('\n', ' ');
            System.out.println("[java21] JD-Core 1.1.3 result: startsWithError="
                    + data.text.startsWith("// INTERNAL ERROR") + " prefix=" + firstLine);
        } finally {
            deleteRecursively(corpus.tempDir);
        }
    }
}
