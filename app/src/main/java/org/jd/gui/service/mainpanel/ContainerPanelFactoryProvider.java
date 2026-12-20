/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.service.mainpanel;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.ContentIndexable;
import org.jd.gui.api.feature.SourcesSavable;
import org.jd.gui.api.feature.JavaProjectExportable;
import org.jd.gui.api.feature.UriGettable;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.spi.Indexer;
import org.jd.gui.spi.PanelFactory;
import org.jd.gui.spi.SourceSaver;
import org.jd.gui.spi.TreeNodeFactory;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.view.component.panel.TreeTabbedPanel;
import org.jd.gui.util.concurrent.TaskManager;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

public class ContainerPanelFactoryProvider implements PanelFactory {
    protected static final AtomicLong INDEX_VERSION = new AtomicLong();
    protected static final String[] TYPES = { "default" };

    @Override public String[] getTypes() { return TYPES; }

    @Override
    @SuppressWarnings("unchecked")
    public <T extends JComponent & UriGettable> T make(API api, Container container) {
        return (T)new ContainerPanel(api, container);
    }

    protected class ContainerPanel extends TreeTabbedPanel implements ContentIndexable, SourcesSavable, JavaProjectExportable, org.jd.gui.api.feature.Disposable {
        protected Container container;
        protected Container.Entry entry;

        public ContainerPanel(API api, Container container) {
            super(api, container.getRoot().getParent().getUri());

            this.container = container;
            this.entry = container.getRoot().getParent();

            // EDT 只创建根节点与加载占位；根 children 的读取和节点创建放到后台，EDT 分批挂载
            DefaultMutableTreeNode root = new DefaultMutableTreeNode();
            DefaultTreeModel model = new DefaultTreeModel(root);
            tree.setModel(model);
            loadCustomNode(root, () -> {
                ArrayList<DefaultMutableTreeNode> children = new ArrayList<>();
                for (Container.Entry childEntry : container.getRoot().getChildren()) {
                    TreeNodeFactory factory = api.getTreeNodeFactory(childEntry);
                    if (factory != null) {
                        DefaultMutableTreeNode child = factory.make(api, childEntry);
                        if (child != null) {
                            children.add(child);
                        }
                    }
                }
                return children;
            }, null);
        }

        @Override
        public void dispose() {
            Object future = getClientProperty("indexes");
            if (future instanceof java.util.concurrent.Future) {
                ((java.util.concurrent.Future<?>) future).cancel(false);
            }
            putClientProperty("disposed", Boolean.TRUE);
            super.dispose();
            // 取消该容器作用域的未开始任务，等待运行中的任务自然结束后再释放 ZipFS/临时文件
            String scopeKey = TaskManager.containerScopeKey(container.getRoot().getUri());
            TaskManager.getInstance().disposeScope(scopeKey, () -> {
                org.jd.gui.service.sourceloader.SourceLoaderService.getInstance().dispose(container);
                container.dispose();
            });
        }

        // --- ContentIndexable --- //
        @Override
        public Indexes index(API api) {
            HashMap<String, Map<String, Collection>> map = new HashMap<>();
            DelegatedMapMapWithDefault mapWithDefault = new DelegatedMapMapWithDefault(map);

            // Index populating value automatically
            Indexes indexesWithDefault = name -> mapWithDefault.get(name);

            // Index entry
            Indexer indexer = api.getIndexer(entry);

            if (indexer != null) {
                indexer.index(api, entry, indexesWithDefault);
            }

            // To prevent memory leaks, return an index without the 'populate' behaviour
            final long version = INDEX_VERSION.incrementAndGet();
            return new Indexes() {
                @Override
                public Map<String, Collection> getIndex(String name) {
                    return map.get(name);
                }

                @Override
                public long getVersion() {
                    return version;
                }
            };
        }

        // --- JavaProjectExportable --- //
        @Override
        public Container getContainer() { return container; }

        // --- SourcesSavable --- //
        @Override
        public String getSourceFileName() {
            SourceSaver saver = api.getSourceSaver(entry);

            if (saver != null) {
                String path = saver.getSourcePath(entry);
                int index = path.lastIndexOf('/');
                return path.substring(index+1);
            } else {
                return null;
            }
        }

        @Override
        public int getFileCount() {
            SourceSaver saver = api.getSourceSaver(entry);
            return (saver != null) ? saver.getFileCount(api, entry) : 0;
        }

        @Override
        public void save(API api, Controller controller, Listener listener, Path path) {
            try {
                Path parentPath = path.getParent();

                if ((parentPath != null) && !Files.exists(parentPath)) {
                    Files.createDirectories(parentPath);
                }

                URI uri = path.toUri();
                URI archiveUri = new URI("jar:" + uri.getScheme(), uri.getHost(), uri.getPath() + "!/", null);

                try (FileSystem archiveFs = FileSystems.newFileSystem(archiveUri, Collections.singletonMap("create", "true"))) {
                    Path archiveRootPath = archiveFs.getPath("/");
                    SourceSaver saver = api.getSourceSaver(entry);

                    if (saver != null) {
                        saver.saveContent(
                            api,
                            () -> controller.isCancelled(),
                            (p) -> listener. pathSaved(p),
                            archiveRootPath, archiveRootPath, entry);
                    }
                }
            } catch (URISyntaxException|IOException e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        }
    }

    protected static class DelegatedMap<K, V> implements Map<K, V> {
        protected Map<K, V> map;

        public DelegatedMap(Map<K, V> map) { this.map = map; }

        @Override public int size() { return map.size(); }
        @Override public boolean isEmpty() { return map.isEmpty(); }
        @Override public boolean containsKey(Object o) { return map.containsKey(o); }
        @Override public boolean containsValue(Object o) { return map.containsValue(o); }
        @Override public V get(Object o) { return map.get(o); }
        @Override public V put(K k, V v) { return map.put(k, v); }
        @Override public V remove(Object o) { return map.remove(o); }
        @Override public void putAll(Map<? extends K, ? extends V> map) { this.map.putAll(map); }
        @Override public void clear() { map.clear(); }
        @Override public Set<K> keySet() { return map.keySet(); }
        @Override public Collection<V> values() { return map.values(); }
        @Override public Set<Entry<K, V>> entrySet() { return map.entrySet(); }
        @Override public boolean equals(Object o) { return map.equals(o); }
        @Override public int hashCode() { return map.hashCode(); }
    }

    protected static class DelegatedMapWithDefault extends DelegatedMap<String, Collection> {
        public DelegatedMapWithDefault(Map<String, Collection> map) { super(map); }

        @Override public Collection get(Object o) {
            Collection value = map.get(o);
            if (value == null) {
                String key = o.toString();
                map.put(key, value=new ArrayList());
            }
            return value;
        }
    }

    protected static class DelegatedMapMapWithDefault extends DelegatedMap<String, Map<String, Collection>> {
	    protected HashMap<String, Map<String, Collection>> wrappers = new HashMap<>();

        public DelegatedMapMapWithDefault(Map<String, Map<String, Collection>> map) { super(map); }

        @Override public Map<String, Collection> get(Object o) {
            Map<String, Collection> value = wrappers.get(o);

            if (value == null) {
                String key = o.toString();
                HashMap<String, Collection> m = new HashMap<>();
                map.put(key, m);
                wrappers.put(key, value=new DelegatedMapWithDefault(m));
            }

            return value;
        }
    }
}
