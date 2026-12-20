/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 可观测的 Future 任务句柄。
 * <p>取消严格采用协作式非中断语义：cancel(true) 也不会中断工作线程；对 ZipFS 读取安全。</p>
 */
public final class TaskHandle<T> implements Future<T>, Runnable {
    private static final int NEW = 0;
    private static final int RUNNING = 1;
    private static final int CANCELLED_BEFORE_START = 2;
    private static final int COMPLETED = 3;

    private final TaskManager manager;
    private final TaskGroup group;
    private final TaskContext context;
    private final TaskBody<T> body;
    private final Object stateLock = new Object();
    private final CountDownLatch doneLatch = new CountDownLatch(1);
    private final AtomicBoolean published = new AtomicBoolean();
    private final List<Runnable> completionCallbacks = new ArrayList<>();

    private int state = NEW;
    private boolean rejected;
    private volatile boolean cancelledAtCompletion;
    private volatile T result;
    private volatile Throwable failure;

    TaskHandle(TaskManager manager, TaskGroup group, TaskContext context, TaskBody<T> body) {
        this.manager = manager;
        this.group = group;
        this.context = context;
        this.body = body;
    }

    public TaskContext getContext() {
        return context;
    }

    public boolean isRejected() {
        synchronized (stateLock) {
            return rejected;
        }
    }

    public boolean isStarted() {
        synchronized (stateLock) {
            return state == RUNNING || state == COMPLETED;
        }
    }

    TaskGroup getGroup() {
        return group;
    }

    /**
     * 实际执行是否已结束（排队前取消也算结束）。
     */
    public boolean isFinished() {
        synchronized (stateLock) {
            return state == COMPLETED || state == CANCELLED_BEFORE_START;
        }
    }

    @Override
    public void run() {
        boolean skip = false;
        synchronized (stateLock) {
            if (state != NEW) {
                return;
            }
            if (context.isCancellationRequested()) {
                state = CANCELLED_BEFORE_START;
                cancelledAtCompletion = true;
                skip = true;
            } else {
                state = RUNNING;
                context.markStarted(System.nanoTime());
            }
        }
        if (skip) {
            manager.recordSkipped(context);
            publishCompletion();
            return;
        }

        manager.recordStarted(context);
        long startNanos = System.nanoTime();
        T value = null;
        Throwable error = null;
        boolean cancelled = false;
        try {
            if (context.isCancellationRequested()) {
                cancelled = true;
            } else {
                value = body.call(context);
                if (context.isCancellationRequested()) {
                    cancelled = true;
                    value = null;
                }
            }
        } catch (CancellationException ce) {
            cancelled = true;
        } catch (Throwable t) {
            if (context.isCancellationRequested()) {
                cancelled = true;
            } else {
                error = t;
            }
        } finally {
            manager.recordFinished(context, System.nanoTime() - startNanos, cancelled);
        }

        synchronized (stateLock) {
            state = COMPLETED;
            cancelledAtCompletion = cancelled;
            result = value;
            failure = error;
        }
        publishCompletion();
    }

    private void publishCompletion() {
        if (!published.compareAndSet(false, true)) {
            return;
        }
        manager.onHandleCompleted(this);
        doneLatch.countDown();

        List<Runnable> callbacks;
        synchronized (stateLock) {
            callbacks = new ArrayList<>(completionCallbacks);
            completionCallbacks.clear();
        }
        for (Runnable callback : callbacks) {
            try {
                callback.run();
            } catch (Throwable ignore) {
                // 单个完成回调失败不影响其他回调
            }
        }
        group.unregister(this);
    }

    void reject() {
        synchronized (stateLock) {
            if (state != NEW) {
                return;
            }
            state = CANCELLED_BEFORE_START;
            rejected = true;
            cancelledAtCompletion = true;
        }
        manager.recordRejected(context);
        publishCompletion();
    }

    /**
     * 注册实际执行完成回调（无论成功、失败、取消还是被拒绝）。
     */
    public void whenComplete(Runnable callback) {
        if (callback == null) {
            return;
        }
        boolean runNow = false;
        synchronized (stateLock) {
            if (published.get()) {
                runNow = true;
            } else {
                completionCallbacks.add(callback);
            }
        }
        if (runNow) {
            try {
                callback.run();
            } catch (Throwable ignore) {
                // 忽略回调异常
            }
        }
    }

    /**
     * 始终使用协作式取消，忽略 mayInterruptIfRunning，避免中断共享 ZipFS 读取线程。
     */
    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        int currentState;
        synchronized (stateLock) {
            currentState = state;
        }
        if (currentState == COMPLETED || currentState == CANCELLED_BEFORE_START) {
            return false;
        }
        context.cancel();
        if (currentState == NEW) {
            boolean removed = manager.removeQueued(this);
            if (removed) {
                boolean won = false;
                synchronized (stateLock) {
                    if (state == NEW) {
                        state = CANCELLED_BEFORE_START;
                        cancelledAtCompletion = true;
                        won = true;
                    }
                }
                if (won) {
                    manager.recordCancelledBeforeStart(context);
                    publishCompletion();
                    return true;
                }
            }
        }
        // 已开始运行或正在被工作线程取出：仅设置协作式取消标记，等待任务自然到达检查点
        return true;
    }

    @Override
    public boolean isCancelled() {
        return cancelledAtCompletion || context.isCancelled();
    }

    @Override
    public boolean isDone() {
        return published.get();
    }

    @Override
    public T get() throws InterruptedException, ExecutionException {
        doneLatch.await();
        return getCompletedResult();
    }

    @Override
    public T get(long timeout, TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
        if (!doneLatch.await(timeout, unit)) {
            throw new TimeoutException("Task " + context.getTaskId() + " did not complete in time");
        }
        return getCompletedResult();
    }

    private T getCompletedResult() throws ExecutionException {
        if (cancelledAtCompletion) {
            throw new CancellationException("Task " + context.getTaskId() + " was cancelled");
        }
        Throwable error = failure;
        if (error != null) {
            throw new ExecutionException(error);
        }
        return result;
    }
}
