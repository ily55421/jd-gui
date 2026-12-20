/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 任务归属域（页面、容器、对话框等）：统一取消、跟踪活动任务并在全部任务自然结束后回调。
 */
public final class TaskGroup {
    private final String name;
    private final Object lock = new Object();
    private final Set<TaskHandle<?>> activeHandles = new LinkedHashSet<>();
    private final List<Runnable> quiescenceCallbacks = new ArrayList<>();
    private boolean disposed;

    TaskGroup(String name) {
        this.name = (name == null) ? "default" : name;
    }

    public String getName() {
        return name;
    }

    boolean register(TaskHandle<?> handle) {
        synchronized (lock) {
            if (disposed) {
                return false;
            }
            activeHandles.add(handle);
            return true;
        }
    }

    void unregister(TaskHandle<?> handle) {
        List<Runnable> callbacks = null;
        synchronized (lock) {
            activeHandles.remove(handle);
            if (disposed && activeHandles.isEmpty() && !quiescenceCallbacks.isEmpty()) {
                callbacks = new ArrayList<>(quiescenceCallbacks);
                quiescenceCallbacks.clear();
            }
        }
        runCallbacks(callbacks);
    }

    /**
     * 协作式取消全部任务；正在运行的任务需自然到达取消检查点后才会从归属域移除。
     */
    public void cancelAll() {
        List<TaskHandle<?>> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(activeHandles);
        }
        for (TaskHandle<?> handle : snapshot) {
            handle.cancel(false);
        }
    }

    public void dispose() {
        dispose(null);
    }

    /**
     * 标记归属域关闭：取消全部任务；当最后一个运行中的任务自然结束后，在非 EDT 线程执行 onQuiescent。
     */
    public void dispose(Runnable onQuiescent) {
        List<TaskHandle<?>> snapshot;
        boolean runNow = false;
        synchronized (lock) {
            disposed = true;
            if (onQuiescent != null) {
                quiescenceCallbacks.add(onQuiescent);
            }
            snapshot = new ArrayList<>(activeHandles);
            if (activeHandles.isEmpty() && !quiescenceCallbacks.isEmpty()) {
                // 无活动任务时由调用方决定如何执行回调；这里仅标记在锁外执行
                runNow = true;
            }
        }
        for (TaskHandle<?> handle : snapshot) {
            handle.cancel(false);
        }
        if (runNow) {
            List<Runnable> callbacks;
            synchronized (lock) {
                callbacks = new ArrayList<>(quiescenceCallbacks);
                quiescenceCallbacks.clear();
            }
            runCallbacks(callbacks);
        }
    }

    public boolean isDisposed() {
        synchronized (lock) {
            return disposed;
        }
    }

    public boolean isQuiescent() {
        synchronized (lock) {
            return activeHandles.isEmpty();
        }
    }

    public int activeCount() {
        synchronized (lock) {
            return activeHandles.size();
        }
    }

    private static void runCallbacks(List<Runnable> callbacks) {
        if (callbacks == null) {
            return;
        }
        for (Runnable callback : callbacks) {
            try {
                callback.run();
            } catch (Throwable ignore) {
                // 单个清理回调失败不影响其他回调
            }
        }
    }
}
