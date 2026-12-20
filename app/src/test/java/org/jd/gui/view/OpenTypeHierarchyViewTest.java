package org.jd.gui.view;

import org.jd.gui.api.model.Container;
import org.jd.gui.controller.StubApi;
import org.junit.Test;

import java.io.InputStream;
import java.net.URI;
import java.util.Collection;
import java.util.Collections;

import static org.junit.Assert.*;

public class OpenTypeHierarchyViewTest {

    static class FakeEntry implements Container.Entry {
        @Override public Container getContainer() { return null; }
        @Override public Container.Entry getParent() { return null; }
        @Override public URI getUri() { return URI.create("file:///test!/A.class"); }
        @Override public String getPath() { return "A.class"; }
        @Override public boolean isDirectory() { return false; }
        @Override public long length() { return 0; }
        @Override public InputStream getInputStream() { return null; }
        @Override public Collection<Container.Entry> getChildren() { return Collections.emptyList(); }
    }

    @Test
    public void buildHierarchyReturnsNullWhenCancelled() {
        OpenTypeHierarchyView.HierarchyModel model = OpenTypeHierarchyView.buildHierarchy(
            new StubApi(), Collections.emptyList(), new FakeEntry(), "pkg/A", () -> true);
        assertNull(model);
    }

    @Test
    public void buildHierarchyHandlesMissingTypeFactoryWithoutThrowing() {
        OpenTypeHierarchyView.HierarchyModel model = OpenTypeHierarchyView.buildHierarchy(
            new StubApi(), Collections.emptyList(), new FakeEntry(), "pkg/A", () -> false);
        assertNull(model);
    }

    @Test
    public void hierarchyHasNodeAndDepthLimits() {
        assertTrue(OpenTypeHierarchyView.MAX_HIERARCHY_NODES > 0);
        assertTrue(OpenTypeHierarchyView.MAX_HIERARCHY_DEPTH > 0);
        assertTrue(OpenTypeHierarchyView.MAX_HIERARCHY_NODES <= 1000);
        assertTrue(OpenTypeHierarchyView.MAX_HIERARCHY_DEPTH <= 64);
    }
}
