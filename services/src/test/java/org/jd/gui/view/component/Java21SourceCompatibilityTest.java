package org.jd.gui.view.component;

import org.jd.gui.api.model.Container;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.Assert.*;
/**
 * 记录 JDK 21 / ANTLR 4.5 (Java 1.7 grammar) 源码解析兼容范围：
 * - Java 8 常见语法继续正常解析；
 * - Java 21 的 record / sealed / switch pattern 语法超出当前 grammar 支持范围，验证不会抛出未捕获异常。
 */
public class Java21SourceCompatibilityTest {

    static class FakeEntry implements Container.Entry {
        final String path;
        final byte[] bytes;
        final Container container;
        final Container.Entry parent;

        FakeEntry(final String path, String source, final Container container) {
            this.path = path;
            this.bytes = source.getBytes(StandardCharsets.UTF_8);
            this.container = container;
            final FakeEntry self = this;
            this.parent = new Container.Entry() {
                @Override public Container getContainer() { return container; }
                @Override public Container.Entry getParent() { return null; }
                @Override public URI getUri() { return URI.create("file:///test!/"); }
                @Override public String getPath() { return ""; }
                @Override public boolean isDirectory() { return true; }
                @Override public long length() { return 0; }
                @Override public InputStream getInputStream() { return null; }
                @Override public Collection<Container.Entry> getChildren() { return Collections.singletonList(self); }
            };
        }

        @Override public Container getContainer() { return container; }
        @Override public Container.Entry getParent() { return parent; }
        @Override public URI getUri() { return URI.create("file:///test!/" + path); }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return bytes.length; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(bytes); }
        @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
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

    @Test
    public void java8SyntaxStillAnalyzesWithDeclarationsAndReferences() {
        String source = "package demo;\n"
                + "import java.util.*;\n"
                + "public class Java8Sample {\n"
                + "    interface Mapper<T, R> { R map(T value); }\n"
                + "    private final List<String> names = new ArrayList<>();\n"
                + "    public List<String> filtered() {\n"
                + "        Map<String, Integer> counts = new HashMap<>();\n"
                + "        for (String name : names) { counts.put(name, name.length()); }\n"
                + "        return names;\n"
                + "    }\n"
                + "}\n";
        TypePageData data = JavaFilePage.analyzeSource(new FakeEntry("demo/Java8Sample.java", source, new FakeContainer()));
        assertEquals(source, data.text);
        assertTrue(data.declarations.containsKey("demo/Java8Sample"));
        assertTrue(data.declarations.keySet().stream().anyMatch(k -> k.startsWith("demo/Java8Sample-filtered-")));
        assertFalse(data.references.isEmpty());
    }

    @Test
    public void java21SyntaxProducesOnlyPartialDeclarationsWithJava7Grammar() {
        String source = "package demo;\n"
                + "public class Java21Sample {\n"
                + "    record Point(int x, int y) {}\n"
                + "    sealed interface Shape permits Circle {}\n"
                + "    record Circle(double r) implements Shape {}\n"
                + "    static double area(Shape shape) {\n"
                + "        return switch (shape) {\n"
                + "            case Circle c -> Math.PI * c.r() * c.r();\n"
                + "        };\n"
                + "    }\n"
                + "}\n";
        FakeEntry entry = new FakeEntry("demo/Java21Sample.java", source, new FakeContainer());
        TypePageData data = JavaFilePage.analyzeSource(entry);
        assertNotNull(data);
        assertEquals(source, data.text);
        assertTrue("outer class and method can still be partially recognized",
                data.declarations.containsKey("demo/Java21Sample"));
        assertTrue(data.declarations.keySet().stream().anyMatch(k -> k.startsWith("demo/Java21Sample-area-")));
        // Java 1.7 grammar 不支持 record/sealed/switch pattern，当前会将其误解析为方法描述
        assertFalse(data.declarations.containsKey("demo/Java21Sample$Point"));
        assertFalse(data.declarations.containsKey("demo/Java21Sample$Circle"));
        System.out.println("[java21] ANTLR Java 1.7 grammar declarations keys=" + data.declarations.keySet());
    }
}
