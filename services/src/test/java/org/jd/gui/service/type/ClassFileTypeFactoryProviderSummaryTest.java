package org.jd.gui.service.type;

import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Type;
import org.jd.gui.api.model.TypeSummary;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.junit.Assert.*;

/**
 * 轻量 TypeSummary 与完整 JavaType 的等价性：显示名、包名、outerName、flags、icon，
 * 覆盖内部类、fragment 跳转与 WAR WEB-INF/classes 路径。
 */
public class ClassFileTypeFactoryProviderSummaryTest {

    static class FakeContainer implements Container {
        final String type;
        final Entry root;
        FakeContainer(String type) { this.type = type; this.root = null; }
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
            return (bytes == null) ? null : new ByteArrayInputStream(bytes);
        }
        @Override public Collection<Container.Entry> getChildren() { return children; }
    }

    static byte[] resourceBytes(Class<?> clazz) throws IOException {
        String path = clazz.getName().replace('.', '/') + ".class";
        try (InputStream is = clazz.getClassLoader().getResourceAsStream(path);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            assertNotNull("resource not found: " + path, is);
            byte[] buffer = new byte[4096];
            int read;
            while ((read = is.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static void assertEquivalent(Type full, TypeSummary summary) {
        assertNotNull(full);
        assertNotNull(summary);
        assertEquals(full.getFlags(), summary.getFlags());
        assertEquals(full.getName(), summary.getName());
        assertEquals(full.getSuperName(), summary.getSuperName());
        assertEquals(full.getOuterName(), summary.getOuterName());
        assertEquals(full.getDisplayTypeName(), summary.getDisplayTypeName());
        assertEquals(full.getDisplayInnerTypeName(), summary.getDisplayInnerTypeName());
        assertEquals(full.getDisplayPackageName(), summary.getDisplayPackageName());
        assertSame(full.getIcon(), summary.getIcon());
    }

    @Test
    public void summaryMatchesFullTypeForTopLevelInnerAndWarClassesPath() throws Exception {
        Class<?> outerClass = ClassFileTypeFactoryProvider.class;
        Class<?> innerClass = ClassFileTypeFactoryProvider.InnerClassVisitor.class;
        FakeContainer container = new FakeContainer("war");
        URI rootUri = URI.create("file:///tmp/demo.war!/");
        FakeEntry root = new FakeEntry(container, null, "", rootUri, true, null);
        String dir = "WEB-INF/classes/org/jd/gui/service/type";
        FakeEntry parent = new FakeEntry(container, root, dir,
                URI.create("file:///tmp/demo.war!/" + dir), true, null);
        root.children.add(parent);
        FakeEntry outer = new FakeEntry(container, parent,
                dir + "/" + outerClass.getSimpleName() + ".class",
                URI.create("file:///tmp/demo.war!/" + dir + "/" + outerClass.getSimpleName() + ".class"),
                false, resourceBytes(outerClass));
        FakeEntry inner = new FakeEntry(container, parent,
                dir + "/" + outerClass.getSimpleName() + "$" + innerClass.getSimpleName() + ".class",
                URI.create("file:///tmp/demo.war!/" + dir + "/" + outerClass.getSimpleName() + "$" + innerClass.getSimpleName() + ".class"),
                false, resourceBytes(innerClass));
        parent.children.add(outer);
        parent.children.add(inner);

        ClassFileTypeFactoryProvider factory = new ClassFileTypeFactoryProvider();

        Type fullOuter = factory.make(null, outer, null);
        TypeSummary outerSummary = factory.summarize(null, outer, null);
        assertEquivalent(fullOuter, outerSummary);
        assertEquals("ClassFileTypeFactoryProvider", outerSummary.getDisplayTypeName());
        assertEquals("org.jd.gui.service.type", outerSummary.getDisplayPackageName());
        assertNull(outerSummary.getOuterName());

        Type fullInner = factory.make(null, inner, null);
        TypeSummary innerSummary = factory.summarize(null, inner, null);
        assertEquivalent(fullInner, innerSummary);
        assertEquals("ClassFileTypeFactoryProvider.InnerClassVisitor", innerSummary.getDisplayTypeName());
        assertEquals("org.jd.gui.service.type", innerSummary.getDisplayPackageName());
        assertEquals(outerSummary.getName(), innerSummary.getOuterName());
        assertNotNull(innerSummary.getDisplayInnerTypeName());

        // fragment 指向内部类：与 make() 走同一路径解析规则
        String fragment = outerSummary.getName() + "$" + innerSummary.getDisplayInnerTypeName();
        ClassFileTypeFactoryProvider fragmentFactory = new ClassFileTypeFactoryProvider();
        Type fullFragment = fragmentFactory.make(null, outer, fragment);
        TypeSummary summaryFragment = fragmentFactory.summarize(null, outer, fragment);
        assertEquivalent(fullFragment, summaryFragment);
        assertEquals(innerSummary.getName(), summaryFragment.getName());
    }
}
