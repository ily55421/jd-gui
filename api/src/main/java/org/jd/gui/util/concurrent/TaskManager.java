/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 轻量任务调度器：将搜索、CPU 计算、文件/网络 I/O、索引与导出隔离开，避免慢任务占满公共线程池。
 */
public final class TaskManager {
    private static final TaskManager INSTANCE = new TaskManager();

    private final ScheduledExecutorService searchExecutor;
    private final ExecutorService cpuExecutor;
    private final ExecutorService ioExecutor;
    private final ExecutorService indexExecutor;
    private final ExecutorService exportExecutor;

    private TaskManager() {
        int processors = Runtime.getRuntime().availableProcessors();
        int cpuThreads = Math.max(2, Math.min(4, processors / 2));

        searchExecutor = Executors.newScheduledThreadPool(2, daemonThreadFactory("jd-gui-search-"));
        cpuExecutor = Executors.newFixedThreadPool(cpuThreads, daemonThreadFactory("jd-gui-cpu-"));
        ioExecutor = Executors.newFixedThreadPool(2, daemonThreadFactory("jd-gui-io-"));
        indexExecutor = Executors.newFixedThreadPool(2, daemonThreadFactory("jd-gui-index-"));
        exportExecutor = Executors.newSingleThreadExecutor(daemonThreadFactory("jd-gui-export-"));
    }

    public static TaskManager getInstance() {
        return INSTANCE;
    }

    public ScheduledExecutorService searchExecutor() {
        return searchExecutor;
    }

    public ExecutorService cpuExecutor() {
        return cpuExecutor;
    }

    public ExecutorService ioExecutor() {
        return ioExecutor;
    }

    public ExecutorService indexExecutor() {
        return indexExecutor;
    }

    public ExecutorService exportExecutor() {
        return exportExecutor;
    }

    private static ThreadFactory daemonThreadFactory(final String prefix) {
        final AtomicInteger counter = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }
}
