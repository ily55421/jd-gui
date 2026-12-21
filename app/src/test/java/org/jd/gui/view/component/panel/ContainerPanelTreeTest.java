package org.jd.gui.view.component.panel;

import org.jd.gui.api.feature.ContainerEntryGettable;
import org.jd.gui.api.model.Container;
import org.jd.gui.controller.StubApi;
import org.jd.gui.service.container.ContainerFactoryService;
import org.jd.gui.service.fileloader.JarFileLoaderProvider;
import org.jd.gui.service.mainpanel.ContainerPanelFactoryProvider;
import org.jd.gui.service.treenode.TreeNodeFactoryService;
import org.jd.gui.spi.ContainerFactory;
import org.jd.gui.spi.PanelFactory;
import org.jd.gui.spi.TreeNodeFactory;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/** 验证真实 JAR 加载链路的可见行，而不只是树模型的子节点数。 */
public class ContainerPanelTreeTest {
    @Rule public TemporaryFolder temporaryFolder = new TemporaryFolder();

    static class TreeApi extends StubApi {
        @Override public ContainerFactory getContainerFactory(Path rootPath) {
            return ContainerFactoryService.getInstance().get(this, rootPath);
        }
        @Override public PanelFactory getMainPanelFactory(Container container) {
            return new ContainerPanelFactoryProvider();
        }
        @Override public TreeNodeFactory getTreeNodeFactory(Container.Entry entry) {
            return TreeNodeFactoryService.getInstance().get(entry);
        }
    }

    static class OpenedJar implements AutoCloseable {
        final TreeTabbedPanel<?> panel;
        final FileSystem fileSystem;
        final DefaultMutableTreeNode root;

        OpenedJar(TreeTabbedPanel<?> panel, File file) {
            this.panel = panel;
            this.fileSystem = FileSystems.getFileSystem(URI.create("jar:" + file.toURI() + "!/"));
            this.root = (DefaultMutableTreeNode) panel.tree.getModel().getRoot();
        }

        @Override public void close() throws Exception {
            SwingUtilities.invokeAndWait(panel::dispose);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (fileSystem.isOpen() && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertFalse("disposing the panel must release its ZIP file system", fileSystem.isOpen());
        }
    }

    private static OpenedJar open(File file) throws Exception {
        TreeApi api = new TreeApi();
        assertTrue("JAR file loader must succeed", new JarFileLoaderProvider().load(api, file));
        assertEquals(1, api.panels.size());
        TreeTabbedPanel<?> panel = (TreeTabbedPanel<?>) api.panels.get(0);
        OpenedJar[] opened = new OpenedJar[1];
        SwingUtilities.invokeAndWait(() -> opened[0] = new OpenedJar(panel, file));
        OpenedJar jar = opened[0];
        try {
            awaitLoaded(panel, jar.root);
            return jar;
        } catch (Exception | AssertionError failure) {
            jar.close();
            throw failure;
        }
    }

    private static void awaitLoaded(TreeTabbedPanel<?> panel, DefaultMutableTreeNode node) throws Exception {
        CountDownLatch loaded = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> panel.getAsyncTreeLoader().whenLoaded(node, loaded::countDown));
        boolean completed = loaded.await(10, TimeUnit.SECONDS);
        assertTrue("tree load must finish; state=" + panel.getAsyncTreeLoader().getState(node), completed);
    }

    private static void assertRootVisible(OpenedJar jar, int expectedChildren) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(jar.panel.tree.isRootVisible());
            assertEquals(expectedChildren, jar.root.getChildCount());
            assertEquals("loaded root children must actually be visible", expectedChildren, jar.panel.tree.getRowCount());
            if (expectedChildren > 0) {
                assertTrue("hidden root must remain expanded", jar.panel.tree.isExpanded(new TreePath(jar.root)));
            }
        });
    }

    private static void expandAndAssertVisible(OpenedJar jar, DefaultMutableTreeNode node) throws Exception {
        TreePath path = new TreePath(node.getPath());
        SwingUtilities.invokeAndWait(() -> jar.panel.tree.expandPath(path));
        awaitLoaded(jar.panel, node);
        SwingUtilities.invokeAndWait(() -> {
            assertTrue("expanded directory must contain children", node.getChildCount() > 0);
            assertTrue("replacing the loading row must not collapse its parent", jar.panel.tree.isExpanded(path));
            for (int i = 0; i < node.getChildCount(); i++) {
                assertTrue("loaded child must have a visible row",
                        jar.panel.tree.getRowForPath(path.pathByAddingChild(node.getChildAt(i))) >= 0);
            }
        });
    }

    private static void add(ZipOutputStream zip, String path, byte[] bytes) throws Exception {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(bytes);
        zip.closeEntry();
    }

    @Test
    public void jarRootAndExpandedPackageRemainVisible() throws Exception {
        File file = temporaryFolder.newFile("sample.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()));
             InputStream clazz = StubApi.class.getResourceAsStream("StubApi.class")) {
            assertNotNull(clazz);
            add(zip, "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n\n".getBytes(StandardCharsets.UTF_8));
            add(zip, "org/jd/gui/controller/StubApi.class", clazz.readAllBytes());
            add(zip, "config/application.properties", new byte[0]);
            add(zip, "root.properties", new byte[0]);
        }
        try (OpenedJar jar = open(file)) {
            assertRootVisible(jar, 4);
            DefaultMutableTreeNode[] packageNode = new DefaultMutableTreeNode[1];
            SwingUtilities.invokeAndWait(() -> {
                for (int i = 0; i < jar.root.getChildCount(); i++) {
                    DefaultMutableTreeNode node = (DefaultMutableTreeNode) jar.root.getChildAt(i);
                    if (node instanceof ContainerEntryGettable
                            && ((ContainerEntryGettable) node).getEntry().getPath().startsWith("org")) {
                        packageNode[0] = node;
                    }
                }
            });
            assertNotNull("real package factory must create a package node", packageNode[0]);
            expandAndAssertVisible(jar, packageNode[0]);
            SwingUtilities.invokeAndWait(() -> assertTrue(
                    ((ContainerEntryGettable) packageNode[0].getChildAt(0)).getEntry().getPath().endsWith("StubApi.class")));
        }
    }

    @Test
    public void largeJarShowsEveryBatch() throws Exception {
        File file = temporaryFolder.newFile("large-root.jar");
        int count = AsyncTreeLoader.DEFAULT_BATCH_SIZE * 2 + 17;
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            for (int i = 0; i < count; i++) {
                add(zip, "resource-" + i + ".properties", new byte[0]);
            }
        }
        try (OpenedJar jar = open(file)) {
            assertRootVisible(jar, count);
        }
    }

    @Test
    public void emptyJarLeavesNoLoadingRow() throws Exception {
        File file = temporaryFolder.newFile("empty.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            // 合法空归档：完成后不能残留 Loading... 占位行。
        }
        try (OpenedJar jar = open(file)) {
            assertRootVisible(jar, 0);
        }
    }

    @Test
    public void loadingRowIsVisibleAndSelectable() throws Exception {
        File file = temporaryFolder.newFile("loading.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file.toPath()))) {
            add(zip, "application.properties", new byte[0]);
        }
        CountDownLatch computing = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        TreeApi api = new TreeApi() {
            @Override public TreeNodeFactory getTreeNodeFactory(Container.Entry entry) {
                if (entry.getContainer().getRoot() != null) {
                    assertFalse("node computation must stay off EDT", SwingUtilities.isEventDispatchThread());
                    computing.countDown();
                    try {
                        assertTrue("test must release the loader", release.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(e);
                    }
                }
                return super.getTreeNodeFactory(entry);
            }
        };
        assertTrue(new JarFileLoaderProvider().load(api, file));
        TreeTabbedPanel<?> panel = (TreeTabbedPanel<?>) api.panels.get(0);
        OpenedJar[] opened = new OpenedJar[1];
        SwingUtilities.invokeAndWait(() -> opened[0] = new OpenedJar(panel, file));
        try (OpenedJar jar = opened[0]) {
            try {
                assertTrue(computing.await(5, TimeUnit.SECONDS));
                SwingUtilities.invokeAndWait(() -> {
                    assertEquals(1, panel.tree.getRowCount());
                    assertEquals("Loading...", panel.tree.getPathForRow(0).getLastPathComponent().toString());
                    panel.tree.setSelectionRow(0);
                    java.awt.Rectangle bounds = panel.tree.getRowBounds(0);
                    java.awt.event.MouseEvent click = new java.awt.event.MouseEvent(panel.tree,
                            java.awt.event.MouseEvent.MOUSE_CLICKED, 0, 0, bounds.x + 1, bounds.y + 1,
                            1, true, java.awt.event.MouseEvent.BUTTON3);
                    for (java.awt.event.MouseListener listener : panel.tree.getMouseListeners()) {
                        listener.mouseClicked(click);
                    }
                });
            } finally {
                release.countDown();
            }
            awaitLoaded(panel, jar.root);
            assertRootVisible(jar, 1);
        }
    }

    @Test
    public void configuredJarDisplaysRootAndExpandedDirectory() throws Exception {
        String path = System.getProperty("jdgui.test.jar");
        Assume.assumeTrue("optional real JAR not configured", path != null);
        File file = new File(path);
        assertTrue("configured JAR must exist", file.isFile());
        long start = System.nanoTime();
        try (OpenedJar jar = open(file)) {
            int[] count = new int[1];
            DefaultMutableTreeNode[] directory = new DefaultMutableTreeNode[1];
            SwingUtilities.invokeAndWait(() -> {
                count[0] = jar.root.getChildCount();
                for (int i = 0; i < count[0]; i++) {
                    DefaultMutableTreeNode node = (DefaultMutableTreeNode) jar.root.getChildAt(i);
                    if (node instanceof ContainerEntryGettable
                            && ((ContainerEntryGettable) node).getEntry().isDirectory()) {
                        directory[0] = node;
                        break;
                    }
                }
            });
            assertTrue("configured JAR must not be empty", count[0] > 0);
            assertRootVisible(jar, count[0]);
            long rootMs = (System.nanoTime() - start) / 1_000_000L;
            assertNotNull("configured JAR must contain a directory", directory[0]);
            expandAndAssertVisible(jar, directory[0]);
            System.out.println("[jar-tree] file=" + file.getName() + " rootRows=" + count[0]
                    + " rootVisibleMs=" + rootMs + " expandedVisibleMs=" + (System.nanoTime() - start) / 1_000_000L);
        }
    }
}
