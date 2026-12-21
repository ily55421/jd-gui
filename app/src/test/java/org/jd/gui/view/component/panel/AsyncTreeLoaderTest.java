package org.jd.gui.view.component.panel;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.TreeNodeExpandable;
import org.jd.gui.controller.StubApi;
import org.junit.Test;

import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * 异步树加载器：重复展开只加载一次、失败可重试、旧请求/关闭结果不挂载、分批挂载不阻塞 EDT。
 */
public class AsyncTreeLoaderTest {

    static class TestNode extends DefaultMutableTreeNode implements TreeNodeExpandable {
        final AtomicInteger computeCalls = new AtomicInteger();
        final AtomicInteger populateCalls = new AtomicInteger();
        volatile boolean populated = false;
        volatile RuntimeException failure;
        volatile long delayMs;
        volatile int childCount;
        volatile int overrideChildrenOnSecondCall = -1;

        TestNode(int childCount) {
            super("node");
            this.childCount = childCount;
        }

        @Override public void populateTreeNode(API api) {
            populateCalls.incrementAndGet();
            removeAllChildren();
            for (int i = 0; i < childCount; i++) {
                add(new DefaultMutableTreeNode("child-" + i));
            }
            populated = true;
        }

        @Override public List<DefaultMutableTreeNode> computeChildNodes(API api) {
            int call = computeCalls.incrementAndGet();
            if (delayMs > 0) {
                try {
                    Thread.sleep(call == 1 ? delayMs : Math.min(delayMs, 20));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failure != null) {
                throw failure;
            }
            int count = (call >= 2 && overrideChildrenOnSecondCall >= 0) ? overrideChildrenOnSecondCall : childCount;
            List<DefaultMutableTreeNode> children = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                children.add(new DefaultMutableTreeNode("child-" + call + "-" + i));
            }
            return children;
        }

        @Override public void markPopulated() { populated = true; }
        @Override public boolean isPopulated() { return populated; }
    }

    private static void onEdt(Runnable runnable) throws Exception {
        SwingUtilities.invokeAndWait(runnable);
    }

    private static void waitForState(AsyncTreeLoader loader, TestNode node, AsyncTreeLoader.State expected, long timeoutMs)
            throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            final AsyncTreeLoader.State[] holder = new AsyncTreeLoader.State[1];
            onEdt(() -> holder[0] = loader.getState(node));
            if (holder[0] == expected) {
                return;
            }
            Thread.sleep(10);
        }
        fail("state did not become " + expected + " within " + timeoutMs + "ms");
    }

    @Test
    public void repeatedExpandLoadsOnlyOnceAndMountsChildren() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            AsyncTreeLoader loader = new AsyncTreeLoader(new StubApi(), pool, 2);
            TestNode node = new TestNode(5);
            DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
            root.add(node);
            DefaultTreeModel model = new DefaultTreeModel(root);
            CountDownLatch done = new CountDownLatch(1);

            onEdt(() -> {
                loader.loadIfNeeded(node, model, done::countDown);
                loader.loadIfNeeded(node, model, done::countDown);
            });
            assertTrue(done.await(5, TimeUnit.SECONDS));
            waitForState(loader, node, AsyncTreeLoader.State.LOADED, 5000);

            assertEquals("duplicate expand must reuse the single load task", 1, node.computeCalls.get());
            assertEquals(0, node.populateCalls.get());
            assertTrue(node.isPopulated());
            final int[] childCount = new int[1];
            onEdt(() -> childCount[0] = node.getChildCount());
            assertEquals(5, childCount[0]);
            assertEquals("child-1-4", node.getChildAt(4).toString());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void failedLoadCanBeRetried() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            AsyncTreeLoader loader = new AsyncTreeLoader(new StubApi(), pool, 2);
            TestNode node = new TestNode(3);
            node.failure = new RuntimeException("disk error");
            DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
            root.add(node);
            DefaultTreeModel model = new DefaultTreeModel(root);

            onEdt(() -> loader.loadIfNeeded(node, model, null));
            waitForState(loader, node, AsyncTreeLoader.State.FAILED, 5000);
            final String[] placeholder = new String[1];
            onEdt(() -> placeholder[0] = String.valueOf(node.getChildAt(0)));
            assertTrue("failure should be visible in placeholder: " + placeholder[0],
                    placeholder[0].contains("Load failed"));

            node.failure = null;
            CountDownLatch done = new CountDownLatch(1);
            onEdt(() -> loader.retry(node, model, done::countDown));
            assertTrue(done.await(5, TimeUnit.SECONDS));
            waitForState(loader, node, AsyncTreeLoader.State.LOADED, 5000);
            assertEquals(2, node.computeCalls.get());
            final int[] childCount = new int[1];
            onEdt(() -> childCount[0] = node.getChildCount());
            assertEquals(3, childCount[0]);
            assertTrue(node.isPopulated());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void staleRequestDoesNotOverwriteNewerResultAndDisposeDiscardsCallbacks() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            AsyncTreeLoader loader = new AsyncTreeLoader(new StubApi(), pool, 2);
            TestNode node = new TestNode(1);
            node.overrideChildrenOnSecondCall = 3;
            node.delayMs = 200;
            DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
            root.add(node);
            DefaultTreeModel model = new DefaultTreeModel(root);

            CountDownLatch done = new CountDownLatch(1);
            onEdt(() -> loader.loadIfNeeded(node, model, null));
            waitForState(loader, node, AsyncTreeLoader.State.LOADING, 2000);
            // 在第一个请求仍在运行时重新发起请求：旧 requestId 完成后不得覆盖新结果
            onEdt(() -> loader.retry(node, model, done::countDown));
            assertTrue(done.await(5, TimeUnit.SECONDS));
            Thread.sleep(260);
            final int[] childCount = new int[1];
            onEdt(() -> childCount[0] = node.getChildCount());
            assertEquals("newer result must win", 3, childCount[0]);
            assertEquals(2, node.computeCalls.get());

            // dispose 后旧回调不得挂载
            AsyncTreeLoader disposableLoader = new AsyncTreeLoader(new StubApi(), pool, 2);
            TestNode slowNode = new TestNode(7);
            slowNode.delayMs = 200;
            DefaultMutableTreeNode root2 = new DefaultMutableTreeNode("root2");
            root2.add(slowNode);
            DefaultTreeModel model2 = new DefaultTreeModel(root2);
            onEdt(() -> disposableLoader.loadIfNeeded(slowNode, model2, null));
            waitForState(disposableLoader, slowNode, AsyncTreeLoader.State.LOADING, 2000);
            onEdt(disposableLoader::dispose);
            Thread.sleep(260);
            final int[] childCount2 = new int[1];
            onEdt(() -> childCount2[0] = slowNode.getChildCount());
            assertEquals("disposed loader must not mount children", 1, childCount2[0]);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void largeChildListIsMountedInBatchesWithoutBlockingEdt() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            AsyncTreeLoader loader = new AsyncTreeLoader(new StubApi(), pool, 100);
            TestNode node = new TestNode(1500);
            node.delayMs = 120;
            DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
            root.add(node);
            DefaultTreeModel model = new DefaultTreeModel(root);
            CountDownLatch done = new CountDownLatch(1);

            final long[] callElapsed = new long[1];
            onEdt(() -> {
                long start = System.nanoTime();
                loader.loadIfNeeded(node, model, done::countDown);
                callElapsed[0] = (System.nanoTime() - start) / 1_000_000L;
            });
            assertTrue("loadIfNeeded must return quickly on EDT, elapsed=" + callElapsed[0] + "ms",
                    callElapsed[0] < 80);
            waitForState(loader, node, AsyncTreeLoader.State.LOADING, 2000);
            final String[] placeholder = new String[1];
            onEdt(() -> placeholder[0] = String.valueOf(node.getChildAt(0)));
            assertEquals("Loading...", placeholder[0]);

            // 后台挂载期间测量 EDT 心跳延迟
            List<Long> latencies = new ArrayList<>();
            long deadline = System.currentTimeMillis() + 8000;
            while (done.getCount() > 0 && System.currentTimeMillis() < deadline) {
                long start = System.nanoTime();
                SwingUtilities.invokeAndWait(() -> {});
                latencies.add((System.nanoTime() - start) / 1_000_000L);
                Thread.sleep(2);
            }
            assertTrue("batched mount should complete", done.await(5, TimeUnit.SECONDS));
            waitForState(loader, node, AsyncTreeLoader.State.LOADED, 5000);
            java.util.Collections.sort(latencies);
            long p95 = latencies.isEmpty() ? 0 : latencies.get((int) Math.floor((latencies.size() - 1) * 0.95));
            assertTrue("EDT heartbeat P95 too high during batch mount: " + p95 + "ms", p95 < 200L);
            final int[] childCount = new int[1];
            onEdt(() -> childCount[0] = node.getChildCount());
            assertEquals(1500, childCount[0]);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void replacingLoadingRowsPreservesExpansionAndRespectsUserCollapse() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        AsyncTreeLoader loader = new AsyncTreeLoader(new StubApi(), pool, 2);
        try {
            TestNode expanded = new TestNode(5);
            TestNode collapsed = new TestNode(3);
            DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
            root.add(expanded);
            root.add(collapsed);
            DefaultTreeModel model = new DefaultTreeModel(root);
            JTree[] tree = new JTree[1];
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(2);
            java.util.function.Supplier<List<DefaultMutableTreeNode>> supplier = () -> {
                try {
                    assertTrue("test must release the loader", release.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
                return expanded.computeChildNodes(new StubApi());
            };
            try {
                onEdt(() -> {
                    tree[0] = new JTree(model);
                    tree[0].setRootVisible(false);
                    loader.loadCustom(expanded, model, supplier, done::countDown);
                    loader.loadCustom(collapsed, model, supplier, done::countDown);
                    tree[0].expandPath(new TreePath(expanded.getPath()));
                    TreePath collapsePath = new TreePath(collapsed.getPath());
                    tree[0].expandPath(collapsePath);
                    tree[0].collapsePath(collapsePath);
                });
            } finally {
                release.countDown();
            }
            assertTrue(done.await(5, TimeUnit.SECONDS));
            onEdt(() -> {
                TreePath expandedPath = new TreePath(expanded.getPath());
                assertTrue("loading must not collapse expanded directories", tree[0].isExpanded(expandedPath));
                assertTrue(tree[0].getRowForPath(expandedPath.pathByAddingChild(expanded.getChildAt(0))) >= 0);
                assertFalse("loading must not undo the user's collapse", tree[0].isExpanded(new TreePath(collapsed.getPath())));
            });
        } finally {
            onEdt(loader::dispose);
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }
}
