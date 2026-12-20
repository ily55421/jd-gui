/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 单次后台任务上下文：记录归属、类型、提交时间与协作式取消标记。
 */
public final class TaskContext {
    private static final AtomicLong TASK_SEQUENCE = new AtomicLong();

    private final long taskId = TASK_SEQUENCE.incrementAndGet();
    private final String owner;
    private final String key;
    private final TaskType type;
    private final long submitNanos;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private volatile long startNanos = -1L;

    TaskContext(String owner, String key, TaskType type, long submitNanos) {
        this.owner = owner;
        this.key = key;
        this.type = type;
        this.submitNanos = submitNanos;
    }

    public long getTaskId() {
        return taskId;
    }

    public String getOwner() {
        return owner;
    }

    public String getKey() {
        return key;
    }

    public TaskType getType() {
        return type;
    }

    public long getSubmitNanos() {
        return submitNanos;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    /**
     * 同时考虑协作式取消标记与当前线程已有的中断状态；任务代码不应主动中断线程。
     */
    public boolean isCancellationRequested() {
        return cancelled.get() || Thread.currentThread().isInterrupted();
    }

    public void cancel() {
        cancelled.set(true);
    }

    void markStarted(long nanoTime) {
        this.startNanos = nanoTime;
    }

    long getStartNanos() {
        return startNanos;
    }
}
