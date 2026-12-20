package org.jd.gui.controller;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.spi.*;

import javax.swing.*;
import java.io.File;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Future;

/** 测试用最小 API 桩，可在子类中覆盖需要的方法。 */
public class StubApi implements API {
    public final Map<String, String> preferences = new HashMap<>();
    public final List<JComponent> panels = new ArrayList<>();

    @Override public boolean openURI(URI uri) { return false; }
    @Override public boolean openURI(int x, int y, Collection<Container.Entry> entries, String query, String fragment) { return false; }
    @Override public void addURI(URI uri) {}
    @Override public <T extends JComponent & UriGettable> void addPanel(String title, Icon icon, String tip, T component) { panels.add(component); }
    @Override public Collection<Action> getContextualActions(Container.Entry entry, String fragment) { return null; }
    @Override public UriLoader getUriLoader(URI uri) { return null; }
    @Override public FileLoader getFileLoader(File file) { return null; }
    @Override public ContainerFactory getContainerFactory(Path rootPath) { return null; }
    @Override public PanelFactory getMainPanelFactory(Container container) { return null; }
    @Override public TreeNodeFactory getTreeNodeFactory(Container.Entry entry) { return null; }
    @Override public TypeFactory getTypeFactory(Container.Entry entry) { return null; }
    @Override public Indexer getIndexer(Container.Entry entry) { return null; }
    @Override public SourceSaver getSourceSaver(Container.Entry entry) { return null; }
    @Override public Map<String, String> getPreferences() { return preferences; }
    @Override public Collection<Future<Indexes>> getCollectionOfFutureIndexes() { return Collections.emptyList(); }
    @Override public String getSource(Container.Entry entry) { return null; }
    @Override public void loadSource(Container.Entry entry, LoadSourceListener listener) {}
    @Override public File loadSourceFile(Container.Entry entry) { return null; }
}
