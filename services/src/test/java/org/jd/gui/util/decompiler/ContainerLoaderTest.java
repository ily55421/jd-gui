package org.jd.gui.util.decompiler;

import org.jd.gui.api.model.Container;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * ContainerLoader 同包索引等价性与“children 只扫描一次”验证（覆盖 WAR WEB-INF/classes 与内部类）。
 */
public class ContainerLoaderTest {

    static class FakeContainer implements Container {
        final String type;
        final Entry root;
        FakeContainer(String type) { this.type = type; this.root = null; }
        @Override public String getType() { return type; }
        @Override public Entry getRoot() { return root; }
    }

    static class FakeEntry implements Container.Entry {
        final Container container;
        Container.Entry parent;
        final String path;
        final URI uri;
        final boolean directory;
        final byte[] bytes;
        List<Container.Entry> children = new ArrayList<>();
        final AtomicInteger childQueries = new AtomicInteger();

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
            return (bytes == null) ? null : new ByteArrayInputStream(bytes);
        }
        @Override public Collection<Container.Entry> getChildren() {
            childQueries.incrementAndGet();
            return children;
        }
    }

    @Test
    public void warClassesInternalNamesAndSiblingIndexAreEquivalent() throws Exception {
        FakeContainer container = new FakeContainer("war");
        URI rootUri = URI.create("file:///tmp/demo.war!/");
        FakeEntry root = new FakeEntry(container, null, "", rootUri, true, null);
        FakeEntry parent = new FakeEntry(container, root, "WEB-INF/classes/pkg",
                URI.create("file:///tmp/demo.war!/WEB-INF/classes/pkg"), true, null);
        parent.parent = root;
        root.children.add(parent);

        FakeEntry outer = new FakeEntry(container, parent, "WEB-INF/classes/pkg/Outer.class",
                URI.create("file:///tmp/demo.war!/WEB-INF/classes/pkg/Outer.class"), false, "outer".getBytes(StandardCharsets.UTF_8));
        FakeEntry inner = new FakeEntry(container, parent, "WEB-INF/classes/pkg/Outer$Inner.class",
                URI.create("file:///tmp/demo.war!/WEB-INF/classes/pkg/Outer$Inner.class"), false, "inner".getBytes(StandardCharsets.UTF_8));
        FakeEntry other = new FakeEntry(container, parent, "WEB-INF/classes/pkg/Other.class",
                URI.create("file:///tmp/demo.war!/WEB-INF/classes/pkg/Other.class"), false, "other".getBytes(StandardCharsets.UTF_8));
        parent.children.add(outer);
        parent.children.add(inner);
        parent.children.add(other);

        ContainerLoader loader = new ContainerLoader(outer);
        assertTrue(loader.canLoad("pkg/Outer"));
        assertTrue(loader.canLoad("pkg/Outer$Inner"));
        assertTrue(loader.canLoad("pkg/Other"));
        assertFalse(loader.canLoad("pkg/Missing"));

        assertArrayEquals("inner".getBytes(StandardCharsets.UTF_8), loader.load("pkg/Outer$Inner"));
        assertArrayEquals("other".getBytes(StandardCharsets.UTF_8), loader.load("pkg/Other"));
        assertNull(loader.load("pkg/Missing"));

        // 多次查询（含 miss）不应重复扫描父节点 children
        for (int i = 0; i < 200; i++) {
            assertTrue(loader.canLoad("pkg/Outer$Inner"));
            assertFalse(loader.canLoad("pkg/Missing" + i));
        }
        assertEquals("getChildren() should be scanned once per loader", 1, parent.childQueries.get());
    }

    @Test
    public void jmodClassesPrefixAndParentNullAreHandled() throws Exception {
        FakeContainer container = new FakeContainer("jmod");
        FakeEntry parent = new FakeEntry(container, null, "classes/pkg",
                URI.create("file:///tmp/x.jmod!/classes/pkg"), true, null);
        FakeEntry entry = new FakeEntry(container, parent, "classes/pkg/A.class",
                URI.create("file:///tmp/x.jmod!/classes/pkg/A.class"), false, "a".getBytes(StandardCharsets.UTF_8));
        parent.children.add(entry);

        ContainerLoader loader = new ContainerLoader(entry);
        assertTrue(loader.canLoad("pkg/A"));
        assertArrayEquals("a".getBytes(StandardCharsets.UTF_8), loader.load("pkg/A"));

        // 无父节点的独立 entry 不应抛异常
        ContainerLoader lonelyLoader = new ContainerLoader(new FakeEntry(container, null, "pkg/Alone.class",
                URI.create("file:///tmp/Alone.class"), false, "x".getBytes(StandardCharsets.UTF_8)));
        assertFalse(lonelyLoader.canLoad("pkg/Other"));
    }
}
