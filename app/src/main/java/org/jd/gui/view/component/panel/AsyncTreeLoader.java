/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.view.component.panel;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.TreeNodeExpandable;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskGroup;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskType;

import javax.swing.*;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * 树节点的统一异步加载器：
 * <ul>
 * <li>状态：UNLOADED / LOADING / LOADED / FAILED，重复展开复用同一 LOADING 任务；</li>
 * <li>后台只计算子节点模型列表，不修改 DefaultTreeModel；EDT 分批挂载（默认每批 300 个）；</li>
 * <li>每个任务带 requestId，过期结果/关闭后的回调直接丢弃；</li>
 * <li>失败保留可重试状态；dispose 后不再挂载任何结果。</li>
 * </ul>
 */
public class AsyncTreeLoader {
    public static final int DEFAULT_BATCH_SIZE = 300;

    public enum State { UNLOADED, LOADING, LOADED, FAILED }

    public static final class NodeState {
        public final State state;
        public final long requestId;
        public final String error;

        NodeState(State state, long requestId, String error) {
            this.state = state;
            this.requestId = requestId;
            this.error = error;
        }
    }

    protected final API api;
    protected final ExecutorService executor;
    protected final TaskGroup taskGroup;
    protected final int batchSize;
    protected final Map<DefaultMutableTreeNode, NodeState> states = new ConcurrentHashMap<>();
    protected final Map<DefaultMutableTreeNode, List<Runnable>> waiters = new ConcurrentHashMap<>();
    protected final AtomicLong requestSequence = new AtomicLong();
    protected volatile boolean disposed = false;

    public AsyncTreeLoader(API api) {
        this(api, (ExecutorService) TaskManager.getInstance().ioExecutor(), DEFAULT_BATCH_SIZE);
    }

    public AsyncTreeLoader(API api, TaskGroup taskGroup) {
        this(api, taskGroup, DEFAULT_BATCH_SIZE);
    }

    public AsyncTreeLoader(API api, TaskGroup taskGroup, int batchSize) {
        this.api = api;
        this.executor = null;
        this.taskGroup = taskGroup;
        this.batchSize = Math.max(1, batchSize);
    }

    public AsyncTreeLoader(API api, ExecutorService executor, int batchSize) {
        this.api = api;
        this.executor = executor;
        this.taskGroup = null;
        this.batchSize = Math.max(1, batchSize);
    }

    public State getState(DefaultMutableTreeNode node) {
        NodeState state = (node == null) ? null : states.get(node);
        if (state != null) {
            return state.state;
        }
        if ((node instanceof TreeNodeExpandable) && ((TreeNodeExpandable) node).isPopulated()) {
            return State.LOADED;
        }
        return State.UNLOADED;
    }

    public NodeState getNodeState(DefaultMutableTreeNode node) {
        return (node == null) ? null : states.get(node);
    }

    /**
     * 加载节点（若已加载/加载中则直接复用；失败节点不自动重试，需调用 retry/loadOrRetry）。
     */
    public void loadIfNeeded(final DefaultMutableTreeNode node, final DefaultTreeModel model, final Runnable onLoaded) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> loadIfNeeded(node, model, onLoaded));
            return;
        }
        if (disposed || node == null || model == null || !(node instanceof TreeNodeExpandable)) {
            return;
        }
        NodeState current = states.get(node);
        if (current != null) {
            if (current.state == State.LOADING) {
                addWaiter(node, onLoaded);
                return;
            }
            if (current.state == State.LOADED) {
                if (onLoaded != null) {
                    onLoaded.run();
                }
                return;
            }
            if (current.state == State.FAILED) {
                return;
            }
        }
        if (((TreeNodeExpandable) node).isPopulated()) {
            states.put(node, new NodeState(State.LOADED, 0L, null));
            if (onLoaded != null) {
                onLoaded.run();
            }
            return;
        }
        startLoad(node, model, (TreeNodeExpandable) node, onLoaded);
    }

    /**
     * 展开触发加载：失败时允许重试（重置为 UNLOADED 后重新提交）。
     */
    public void loadOrRetry(final DefaultMutableTreeNode node, final DefaultTreeModel model, final Runnable onLoaded) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> loadOrRetry(node, model, onLoaded));
            return;
        }
        if (disposed || node == null || model == null) {
            return;
        }
        NodeState current = states.get(node);
        if ((current != null) && (current.state == State.FAILED)) {
            states.remove(node);
        }
        loadIfNeeded(node, model, onLoaded);
    }

    public void retry(final DefaultMutableTreeNode node, final DefaultTreeModel model, final Runnable onLoaded) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> retry(node, model, onLoaded));
            return;
        }
        if (disposed || node == null || model == null) {
            return;
        }
        states.remove(node);
        loadIfNeeded(node, model, onLoaded);
    }

    /**
     * 非 TreeNodeExpandable 根节点的通用异步加载（如容器根节点）。
     */
    public void loadCustom(final DefaultMutableTreeNode node, final DefaultTreeModel model,
                           final Supplier<List<DefaultMutableTreeNode>> supplier, final Runnable onLoaded) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> loadCustom(node, model, supplier, onLoaded));
            return;
        }
        if (disposed || node == null || model == null || supplier == null) {
            return;
        }
        NodeState current = states.get(node);
        if (current != null) {
            if (current.state == State.LOADING) {
                addWaiter(node, onLoaded);
                return;
            }
            if (current.state == State.LOADED) {
                if (onLoaded != null) {
                    onLoaded.run();
                }
                return;
            }
            if (current.state == State.FAILED) {
                states.remove(node);
            }
        }
        startCustomLoad(node, model, supplier, onLoaded);
    }

    protected void startLoad(final DefaultMutableTreeNode node, final DefaultTreeModel model,
                             final TreeNodeExpandable expandable, final Runnable onLoaded) {
        startCustomLoad(node, model, () -> expandable.computeChildNodes(api), onLoaded);
    }

    protected void startCustomLoad(final DefaultMutableTreeNode node, final DefaultTreeModel model,
                                   final Supplier<List<DefaultMutableTreeNode>> supplier, final Runnable onLoaded) {
        final long requestId = requestSequence.incrementAndGet();
        states.put(node, new NodeState(State.LOADING, requestId, null));
        showPlaceholder(node, model, "Loading...");

        if (taskGroup != null) {
            TaskHandle<Void> handle = TaskManager.getInstance().submit(taskGroup,
                    "tree:" + node.hashCode() + ":" + requestId, TaskType.TREE_LOAD,
                    ctx -> {
                        computeAndDeliver(node, model, requestId, supplier, onLoaded, ctx);
                        return null;
                    });
            if (handle.isRejected()) {
                fail(node, model, requestId, new IllegalStateException("Tree loading queue is busy"));
            }
            return;
        }

        executor.execute(() -> computeAndDeliver(node, model, requestId, supplier, onLoaded, null));
    }

    protected void computeAndDeliver(final DefaultMutableTreeNode node, final DefaultTreeModel model,
                                     final long requestId,
                                     final Supplier<List<DefaultMutableTreeNode>> supplier,
                                     final Runnable onLoaded,
                                     final org.jd.gui.util.concurrent.TaskContext context) {
        List<DefaultMutableTreeNode> computed = null;
        Throwable error = null;
        try {
            if (!disposed && isCurrent(node, requestId, State.LOADING)
                    && (context == null || !context.isCancellationRequested())) {
                computed = supplier.get();
            }
        } catch (Throwable t) {
            error = t;
        }
        final List<DefaultMutableTreeNode> children = computed;
        final Throwable failure = error;
        SwingUtilities.invokeLater(() -> {
            if (disposed || !isCurrent(node, requestId, State.LOADING)) {
                return;
            }
            if (failure != null) {
                fail(node, model, requestId, failure);
                return;
            }
            if (children == null) {
                // 兼容未实现 computeChildNodes 的扩展节点：退化到同步 populateTreeNode（仅此一次）
                try {
                    if (node instanceof TreeNodeExpandable) {
                        ((TreeNodeExpandable) node).populateTreeNode(api);
                    }
                    states.put(node, new NodeState(State.LOADED, requestId, null));
                    model.nodeChanged(node);
                    notifyLoaded(node, onLoaded);
                } catch (Throwable t) {
                    fail(node, model, requestId, t);
                }
                return;
            }
            mountBatches(node, model, requestId, children, 0, () -> {
                if (disposed || !isCurrent(node, requestId, State.LOADING)) {
                    return;
                }
                if (node instanceof TreeNodeExpandable) {
                    ((TreeNodeExpandable) node).markPopulated();
                }
                states.put(node, new NodeState(State.LOADED, requestId, null));
                model.nodeChanged(node);
                notifyLoaded(node, onLoaded);
            });
        });
    }

    protected void mountBatches(final DefaultMutableTreeNode node, final DefaultTreeModel model,
                                final long requestId, final List<DefaultMutableTreeNode> children,
                                final int start, final Runnable afterMounted) {
        if (disposed || !isCurrent(node, requestId, State.LOADING)) {
            return;
        }
        int oldCount = (start == 0) ? node.getChildCount() : 0;
        // 先插入首批真实节点，再移除占位：不能让已展开的父节点瞬间变成叶子，
        // 否则 JTree 会清除展开状态，隐藏根节点时整个目录树将一直空白。
        int end = Math.min(children.size(), start + batchSize);
        if (end > start) {
            int base = node.getChildCount();
            int[] addedIndices = new int[end - start];
            for (int i = start; i < end; i++) {
                DefaultMutableTreeNode child = children.get(i);
                node.add(child);
                addedIndices[i - start] = base + (i - start);
            }
            model.nodesWereInserted(node, addedIndices);
        }

        if (oldCount > 0) {
            int[] removedIndices = new int[oldCount];
            Object[] removedChildren = new Object[oldCount];
            for (int i = oldCount - 1; i >= 0; i--) {
                removedIndices[i] = i;
                removedChildren[i] = node.getChildAt(i);
                node.remove(i);
            }
            model.nodesWereRemoved(node, removedIndices, removedChildren);
        }

        if (end < children.size()) {
            SwingUtilities.invokeLater(() -> mountBatches(node, model, requestId, children, end, afterMounted));
        } else {
            afterMounted.run();
        }
    }

    protected void showPlaceholder(DefaultMutableTreeNode node, DefaultTreeModel model, String text) {
        if (node.getChildCount() > 0) {
            DefaultMutableTreeNode placeholder = (DefaultMutableTreeNode) node.getChildAt(0);
            placeholder.setUserObject(text);
            model.nodeChanged(placeholder);
        } else {
            DefaultMutableTreeNode placeholder = new DefaultMutableTreeNode(text);
            model.insertNodeInto(placeholder, node, 0);
        }
    }

    protected void fail(DefaultMutableTreeNode node, DefaultTreeModel model, long requestId, Throwable failure) {
        String message = String.valueOf(failure.getMessage());
        if (message.length() > 80) {
            message = message.substring(0, 80) + "...";
        }
        states.put(node, new NodeState(State.FAILED, requestId, message));
        waiters.remove(node);
        showPlaceholder(node, model, "Load failed: " + message);
    }

    /**
     * 节点正在加载时注册完成回调；已加载则立即执行；失败/未加载不执行。
     */
    public void whenLoaded(final DefaultMutableTreeNode node, final Runnable callback) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> whenLoaded(node, callback));
            return;
        }
        if (disposed || node == null) {
            return;
        }
        State state = getState(node);
        if (state == State.LOADED) {
            if (callback != null) {
                callback.run();
            }
        } else if (state == State.LOADING) {
            addWaiter(node, callback);
        }
    }

    protected void addWaiter(DefaultMutableTreeNode node, Runnable callback) {
        if (callback == null) {
            return;
        }
        List<Runnable> list = waiters.computeIfAbsent(node, k -> new CopyOnWriteArrayList<>());
        list.add(callback);
    }

    protected void notifyLoaded(DefaultMutableTreeNode node, Runnable extraCallback) {
        List<Runnable> callbacks = waiters.remove(node);
        if (callbacks != null) {
            for (Runnable callback : callbacks) {
                try {
                    callback.run();
                } catch (Throwable t) {
                    // 单个回调失败不影响其他等待者
                }
            }
        }
        if (extraCallback != null) {
            extraCallback.run();
        }
    }

    protected boolean isCurrent(DefaultMutableTreeNode node, long requestId, State state) {
        NodeState current = states.get(node);
        return (current != null) && (current.requestId == requestId) && (current.state == state);
    }

    public void dispose() {
        disposed = true;
        requestSequence.incrementAndGet();
        states.clear();
        waiters.clear();
    }

    public boolean isDisposed() {
        return disposed;
    }
}
