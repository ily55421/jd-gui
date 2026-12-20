package org.jd.gui.controller;

import org.junit.Test;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class SearchInConstantPoolsControllerTest {

    @Test
    public void cacheKeyAndPrefixKeepVersionAndIndexName() {
        String key = SearchInConstantPoolsController.buildCacheKey(9L, "strings", "Exception");
        assertEquals("9***strings***Exception", key);
        assertEquals("9***strings***Exceptio", SearchInConstantPoolsController.getPrefixCacheKey(key));
        assertNotEquals(
            SearchInConstantPoolsController.buildCacheKey(9L, "strings", "Exception"),
            SearchInConstantPoolsController.buildCacheKey(9L, "methodDeclarations", "Exception"));
        assertNotEquals(
            SearchInConstantPoolsController.buildCacheKey(1L, "strings", "Exception"),
            SearchInConstantPoolsController.buildCacheKey(2L, "strings", "Exception"));
    }

    @Test
    public void wildcardAndDotMatching() {
        Map<String, Collection> index = new HashMap<>();
        index.put("getValue", null);
        index.put("setValue", null);
        index.put("a.b", null);
        index.put("axb", null);

        Map<String, Collection> matched = SearchInConstantPoolsController.matchWithString("?et*", index);
        assertTrue(matched.containsKey("getValue"));
        assertTrue(matched.containsKey("setValue"));
        assertFalse(matched.containsKey("a.b"));

        matched = SearchInConstantPoolsController.matchWithString("a.b", index);
        assertTrue(matched.containsKey("a.b"));
        assertFalse(matched.containsKey("axb"));
    }

    @Test
    public void typeMatchingUsesSimpleTypeNameAndHonorsCancellation() {
        Map<String, Collection> index = new HashMap<>();
        index.put("java/util/List", null);
        index.put("java/lang/String", null);
        index.put("com/demo/StringHelper", null);

        Map<String, Collection> matched = SearchInConstantPoolsController.matchTypeEntriesWithString("Str*", index);
        assertTrue(matched.containsKey("java/lang/String"));
        assertTrue(matched.containsKey("com/demo/StringHelper"));
        assertFalse(matched.containsKey("java/util/List"));
        assertEquals(3, SearchInConstantPoolsController.matchTypeEntriesWithChar('*', index).size());

        Map<String, Collection> cancelled = SearchInConstantPoolsController.matchWithString(".*", index, () -> true);
        assertTrue(cancelled.isEmpty());
    }
}
