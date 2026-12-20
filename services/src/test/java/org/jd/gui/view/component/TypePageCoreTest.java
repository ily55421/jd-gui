package org.jd.gui.view.component;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.spi.TypeFactory;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.Future;

import static org.junit.Assert.*;

public class TypePageCoreTest {

    static class FakeEntry implements Container.Entry {
        final String path;
        final byte[] bytes;
        final Container container;
        final Container.Entry parent;
        final Collection<Container.Entry> children = new ArrayList<>();

        FakeEntry(final String path, byte[] bytes, final Container container) {
            this.path = path;
            this.bytes = bytes;
            this.container = container;
            final FakeEntry self = this;
            this.parent = new Container.Entry() {
                @Override public Container getContainer() { return container; }
                @Override public Container.Entry getParent() { return null; }
                @Override public URI getUri() { return URI.create("file:///test!/"); }
                @Override public String getPath() {
                    int index = path.lastIndexOf('/');
                    return (index < 0) ? "" : path.substring(0, index);
                }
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

    static class StubApi implements API {
        final Map<String, String> preferences = new HashMap<>();

        @Override public boolean openURI(URI uri) { return false; }
        @Override public boolean openURI(int x, int y, Collection<Container.Entry> entries, String query, String fragment) { return false; }
        @Override public void addURI(URI uri) {}
        @Override public <T extends javax.swing.JComponent & org.jd.gui.api.feature.UriGettable> void addPanel(String title, javax.swing.Icon icon, String tip, T component) {}
        @Override public Collection<javax.swing.Action> getContextualActions(Container.Entry entry, String fragment) { return null; }
        @Override public org.jd.gui.spi.UriLoader getUriLoader(URI uri) { return null; }
        @Override public org.jd.gui.spi.FileLoader getFileLoader(File file) { return null; }
        @Override public org.jd.gui.spi.ContainerFactory getContainerFactory(java.nio.file.Path rootPath) { return null; }
        @Override public org.jd.gui.spi.PanelFactory getMainPanelFactory(Container container) { return null; }
        @Override public org.jd.gui.spi.TreeNodeFactory getTreeNodeFactory(Container.Entry entry) { return null; }
        @Override public TypeFactory getTypeFactory(Container.Entry entry) { return null; }
        @Override public org.jd.gui.spi.Indexer getIndexer(Container.Entry entry) { return null; }
        @Override public org.jd.gui.spi.SourceSaver getSourceSaver(Container.Entry entry) { return null; }
        @Override public Map<String, String> getPreferences() { return preferences; }
        @Override public Collection<Future<Indexes>> getCollectionOfFutureIndexes() { return Collections.emptyList(); }
        @Override public String getSource(Container.Entry entry) { return null; }
        @Override public void loadSource(Container.Entry entry, LoadSourceListener listener) {}
        @Override public File loadSourceFile(Container.Entry entry) { return null; }
    }

    private static FakeEntry classEntry(Class<?> clazz) throws Exception {
        String path = clazz.getName().replace('.', '/') + ".class";
        try (InputStream is = clazz.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(is);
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
    public void classFileDecompileProducesPureData() throws Exception {
        Map<String, String> preferences = new HashMap<>();
        preferences.put("ClassFileDecompilerPreferences.realignLineNumbers", "false");
        preferences.put("ClassFileDecompilerPreferences.escapeUnicodeCharacters", "false");

        TypePageData data = ClassFilePage.decompileToData(
                classEntry(org.jd.gui.util.matcher.DescriptorMatcher.class), preferences);

        assertNotNull(data);
        assertTrue("decompiled text should not be an error: " + data.text, data.text.length() > 200);
        assertFalse(data.text.startsWith("// INTERNAL ERROR"));
        assertTrue(data.text.contains("DescriptorMatcher"));
        assertTrue(data.declarations.containsKey("org/jd/gui/util/matcher/DescriptorMatcher"));
        assertFalse(data.references.isEmpty());
        assertNotNull(data.lineNumberMap);
        assertTrue(data.maxLineNumber > 0);
    }

    @Test
    public void javaFileAnalysisUsesSingleParseTreeAndBuildsDeclarations() {
        String source = "package demo;\n"
                + "import java.util.List;\n"
                + "public class Sample {\n"
                + "    private int value;\n"
                + "    private String name = \"hello\";\n"
                + "    public int get() { return value; }\n"
                + "    public void set(String s) { this.name = s; }\n"
                + "}\n";

        FakeContainer container = new FakeContainer();
        FakeEntry entry = new FakeEntry("demo/Sample.java", source.getBytes(StandardCharsets.UTF_8), container);

        TypePageData data = JavaFilePage.analyzeSource(entry);

        assertEquals(source, data.text);
        assertTrue(data.declarations.containsKey("demo/Sample"));
        assertTrue(data.declarations.containsKey("demo/Sample-value-I"));
        assertTrue(data.declarations.containsKey("demo/Sample-name-Ljava/lang/String;"));
        assertTrue(data.declarations.containsKey("demo/Sample-get-()I"));
        assertTrue(data.declarations.containsKey("demo/Sample-set-(Ljava/lang/String;)V"));
        assertFalse(data.references.isEmpty());
        assertFalse(data.hyperlinks.isEmpty());
        assertFalse(data.strings.isEmpty());
        assertEquals(8, data.maxLineNumber);
    }

    @Test
    public void typePageDataLineNumbersMatchExpected() {
        TypePageData data = new TypePageData();
        TypePageData.initLineNumbersFromText("a\nb\nc", data);
        assertEquals(3, data.maxLineNumber);
        assertNotNull(data.lineNumberMap);
        assertEquals(1, data.lineNumberMap[1]);
        assertEquals(3, data.lineNumberMap[3]);

        TypePageData empty = new TypePageData();
        TypePageData.initLineNumbersFromText("", empty);
        assertEquals(0, empty.maxLineNumber);
        assertNull(empty.lineNumberMap);
    }
}
