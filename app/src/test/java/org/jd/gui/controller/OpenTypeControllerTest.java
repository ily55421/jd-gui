package org.jd.gui.controller;

import org.jd.gui.api.model.Container;
import org.jd.gui.view.bean.OpenTypeListCellBean;
import org.junit.Test;

import java.io.InputStream;
import java.net.URI;
import java.util.*;

import static org.junit.Assert.*;

public class OpenTypeControllerTest {

    static class FakeEntry implements Container.Entry {
        final String path;
        FakeEntry(String path) { this.path = path; }
        @Override public Container getContainer() { return null; }
        @Override public Container.Entry getParent() { return null; }
        @Override public URI getUri() { return URI.create("file:///test!/" + path); }
        @Override public String getPath() { return path; }
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return 0; }
        @Override public InputStream getInputStream() { return null; }
        @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
    }

    @Test
    public void cacheKeyKeepsIndexVersionAndPrefixDropsOnlyLastPatternChar() {
        String key = OpenTypeController.buildCacheKey(42L, "Ser");
        assertEquals("42***Ser", key);
        assertEquals("42***Se", OpenTypeController.getPrefixCacheKey(key));
        assertEquals("42***Ser", OpenTypeController.getPrefixCacheKey(OpenTypeController.buildCacheKey(42L, "Sere")));
        assertNotEquals(OpenTypeController.buildCacheKey(1L, "Foo"), OpenTypeController.buildCacheKey(2L, "Foo"));

        // 通配符/大小写模式只裁剪最后一个查询字符，不破坏 index version 与分隔符
        assertEquals("7***A*?", OpenTypeController.getPrefixCacheKey(OpenTypeController.buildCacheKey(7L, "A*?z")));
        assertEquals("7***A*?z", OpenTypeController.getPrefixCacheKey(OpenTypeController.buildCacheKey(7L, "A*?zZ")));
    }

    @Test
    public void buildUpdateCapsCellsAt80AndReportsTotalCount() {
        Map<String, Collection<Container.Entry>> result = new LinkedHashMap<>();
        for (int i = 0; i < 120; i++) {
            String name = "pkg/Type" + String.format("%03d", i);
            result.put(name, Collections.<Container.Entry>singletonList(new FakeEntry(name + ".class")));
        }

        OpenTypeController.Update update = OpenTypeController.buildUpdate(new StubApi(), result, () -> false);

        assertNotNull(update);
        assertEquals(80, update.cells.size());
        assertEquals(120, update.totalCount);
        assertTrue(update.hasMore);
        for (OpenTypeListCellBean cell : update.cells) {
            assertNotNull(cell);
            assertNotNull(cell.typeName);
        }
    }

    @Test
    public void buildUpdateShowsNoPlaceholderWhenExactly80() {
        Map<String, Collection<Container.Entry>> result = new LinkedHashMap<>();
        for (int i = 0; i < 80; i++) {
            String name = "pkg/Type" + String.format("%03d", i);
            result.put(name, Collections.<Container.Entry>singletonList(new FakeEntry(name + ".class")));
        }
        OpenTypeController.Update update = OpenTypeController.buildUpdate(new StubApi(), result, () -> false);
        assertNotNull(update);
        assertEquals(80, update.cells.size());
        assertEquals(80, update.totalCount);
        assertFalse(update.hasMore);
    }

    @Test
    public void buildUpdateDiscardsCancelledWork() {
        Map<String, Collection<Container.Entry>> result = new HashMap<>();
        result.put("pkg/A", Collections.<Container.Entry>singletonList(new FakeEntry("pkg/A.class")));
        assertNull(OpenTypeController.buildUpdate(new StubApi(), result, () -> true));
    }

    @Test
    public void wildcardMatchingRespectsPackageAndCase() {
        Map<String, Collection> index = new HashMap<>();
        index.put("java/util/List", Collections.emptyList());
        index.put("java/lang/String", Collections.emptyList());
        index.put("com/demo/StringHelper", Collections.emptyList());

        Map<String, Collection> result = new HashMap<>();
        OpenTypeController.match(OpenTypeController.createRegExpPattern("Str"), index, result);
        assertTrue(result.containsKey("java/lang/String"));
        assertTrue(result.containsKey("com/demo/StringHelper"));
        assertFalse(result.containsKey("java/util/List"));

        result.clear();
        OpenTypeController.match(OpenTypeController.createRegExpPattern("str"), index, result);
        assertTrue(result.containsKey("java/lang/String"));

        result.clear();
        OpenTypeController.match(OpenTypeController.createRegExpPattern("L?st"), index, result);
        assertTrue(result.containsKey("java/util/List"));
    }
}
