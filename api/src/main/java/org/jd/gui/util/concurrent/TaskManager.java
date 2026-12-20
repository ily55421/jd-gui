/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import org.jd.gui.api.model.Container;

import java.net.URI;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * 轻量任务调度器：
 * <ul>
 * <li>搜索、CPU 计算、文件/网络 I/O、索引、保存、导出、清理分别隔离到独立有界线程池；</li>
 * <li>相同 TaskGroup + key 的提交执行 latest-only 合并：取消旧任务，同一 key 最多保留一个等待任务；</li>
 * <li>取消一律协作式非中断，避免中断共享 JDK ZipFS 读取线程；</li>
 * <li>提供活动数、队列长度、等待/执行耗时、取消/拒绝/跳过计数快照。</li>
 * </ul>
 */
public final class TaskManager {
    public static final int DEFAULT_QUEUE_CAPACITY = 64;

    private static final TaskManager INSTANCE = new TaskManager();

    private final EnumMap<TaskType.Pool, PoolRuntime> pools = new EnumMap<>(TaskType.Pool.class);
    private final ConcurrentHashMap<SubmissionKey, TaskHandle<?>> latestByKey = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TaskGroup> scopes = new ConcurrentHashMap<>();
    private final BoundedScheduledExecutor scheduler;

    private TaskManager() {
        this(Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)), 2, DEFAULT_QUEUE_CAPACITY);
    }

    /**
     * 供测试或独立调度器实例使用；生产环境使用 {@link #getInstance()}。
     */
    public TaskManager(int cpuThreads, int ioThreads, int queueCapacity) {
        int cpu = Math.max(1, cpuThreads);
        int io = Math.max(1, ioThreads);
        int capacity = Math.max(1, queueCapacity);

        pools.put(TaskType.Pool.SEARCH, new PoolRuntime(TaskType.Pool.SEARCH,
                Math.max(1, Math.min(2, cpu)), capacity));
        pools.put(TaskType.Pool.CPU, new PoolRuntime(TaskType.Pool.CPU, cpu, capacity));
        pools.put(TaskType.Pool.IO, new PoolRuntime(TaskType.Pool.IO, io, capacity));
        pools.put(TaskType.Pool.INDEX, new PoolRuntime(TaskType.Pool.INDEX,
                Math.max(1, Math.min(2, cpu)), Math.max(1, capacity / 2)));
        pools.put(TaskType.Pool.SAVE, new PoolRuntime(TaskType.Pool.SAVE, 1, Math.max(1, capacity / 4)));
        pools.put(TaskType.Pool.EXPORT, new PoolRuntime(TaskType.Pool.EXPORT, 1, Math.max(1, capacity / 4)));
        pools.put(TaskType.Pool.NETWORK, new PoolRuntime(TaskType.Pool.NETWORK,
                Math.max(1, Math.min(2, io)), Math.max(1, capacity / 2)));
        pools.put(TaskType.Pool.CLEANUP, new PoolRuntime(TaskType.Pool.CLEANUP, 1, capacity));

        scheduler = new BoundedScheduledExecutor(
                Math.max(1, Math.min(2, cpu)), capacity,
                daemonThreadFactory("jd-gui-scheduler-"));
    }

    public static TaskManager getInstance() {
        return INSTANCE;
    }

    public ScheduledExecutorService searchExecutor() {
        return scheduler;
    }

    public ExecutorService cpuExecutor() {
        return pools.get(TaskType.Pool.CPU).executor;
    }

    public ExecutorService ioExecutor() {
        return pools.get(TaskType.Pool.IO).executor;
    }

    public ExecutorService indexExecutor() {
        return pools.get(TaskType.Pool.INDEX).executor;
    }

    public ExecutorService exportExecutor() {
        return pools.get(TaskType.Pool.EXPORT).executor;
    }

    public ExecutorService saveExecutor() {
        return pools.get(TaskType.Pool.SAVE).executor;
    }

    public ExecutorService networkExecutor() {
        return pools.get(TaskType.Pool.NETWORK).executor;
    }

    /**
     * 提交可协作取消的任务；同一 group + key 的新提交会取消旧任务并覆盖其调度位置。
     * 队列满或归属域已关闭时返回被拒绝的句柄（isRejected() == true），不在调用线程执行任务。
     */
    public <T> TaskHandle<T> submit(TaskGroup group, String key, TaskType type, TaskBody<T> body) {
        if (group == null) {
            throw new NullPointerException("group");
        }
        if (type == null) {
            throw new NullPointerException("type");
        }
        if (body == null) {
            throw new NullPointerException("body");
        }
        String normalizedKey = ((key == null) || key.isEmpty()) ? "default" : key;
        TaskContext context = new TaskContext(group.getName(), normalizedKey, type, System.nanoTime());
        TaskHandle<T> handle = new TaskHandle<>(this, group, context, body);

        if (!group.register(handle)) {
            handle.reject();
            return handle;
        }

        SubmissionKey submissionKey = new SubmissionKey(group, normalizedKey);
        TaskHandle<?> previous = latestByKey.put(submissionKey, handle);
        if ((previous != null) && (previous != handle)) {
            previous.cancel(false);
        }

        PoolRuntime runtime = pools.get(type.getPool());
        try {
            runtime.executor.execute(handle);
        } catch (RejectedExecutionException rejected) {
            handle.reject();
        }
        return handle;
    }

    public TaskHandle<Void> execute(TaskGroup group, String key, TaskType type, Runnable body) {
        if (body == null) {
            throw new NullPointerException("body");
        }
        return submit(group, key, type, context -> {
            body.run();
            return null;
        });
    }

    boolean removeQueued(TaskHandle<?> handle) {
        PoolRuntime runtime = pools.get(handle.getContext().getType().getPool());
        return (runtime != null) && runtime.executor.remove(handle);
    }

    void onHandleCompleted(TaskHandle<?> handle) {
        TaskContext context = handle.getContext();
        latestByKey.remove(new SubmissionKey(handle.getGroup(), context.getKey()), handle);
    }

    void recordStarted(TaskContext context) {
        PoolRuntime runtime = pools.get(context.getType().getPool());
        if (runtime != null) {
            long waitNanos = context.getStartNanos() - context.getSubmitNanos();
            if (waitNanos > 0L) {
                runtime.totalWaitNanos.add(waitNanos);
            }
        }
    }

    void recordFinished(TaskContext context, long runNanos, boolean cancelled) {
        PoolRuntime runtime = pools.get(context.getType().getPool());
        if (runtime != null) {
            if (runNanos > 0L) {
                runtime.totalRunNanos.add(runNanos);
            }
            if (cancelled) {
                runtime.cancelled.increment();
            } else {
                runtime.completed.increment();
            }
        }
    }

    void recordSkipped(TaskContext context) {
        PoolRuntime runtime = pools.get(context.getType().getPool());
        if (runtime != null) {
            runtime.skipped.increment();
            runtime.cancelled.increment();
        }
    }

    void recordCancelledBeforeStart(TaskContext context) {
        recordSkipped(context);
    }

    void recordRejected(TaskContext context) {
        PoolRuntime runtime = pools.get(context.getType().getPool());
        if (runtime != null) {
            runtime.rejected.increment();
        }
    }

    /**
     * 获取或创建容器/页面共享的任务作用域。
     */
    public TaskGroup scope(String scopeId) {
        String id = ((scopeId == null) || scopeId.isEmpty()) ? "default" : scopeId;
        return scopes.computeIfAbsent(id, TaskGroup::new);
    }

    /**
     * 查找已存在的任务作用域（不创建）：用于把面板发起的任务绑定到已注册的容器作用域。
     */
    public TaskGroup findScope(String scopeId) {
        String id = ((scopeId == null) || scopeId.isEmpty()) ? "default" : scopeId;
        return scopes.get(id);
    }

    /**
     * 关闭作用域：取消未开始与运行中的任务；最后一个运行任务自然结束后，在清理线程执行 onQuiescent。
     */
    public void disposeScope(String scopeId, Runnable onQuiescent) {
        TaskGroup group = scopes.remove(scopeId);
        if (group == null) {
            runCleanup(onQuiescent);
            return;
        }
        group.dispose(() -> runCleanup(onQuiescent));
    }

    private void runCleanup(Runnable task) {
        if (task == null) {
            return;
        }
        Runnable safeTask = () -> {
            try {
                task.run();
            } catch (Throwable ignore) {
                // 清理任务异常不应终止清理线程
            }
        };
        PoolRuntime cleanup = pools.get(TaskType.Pool.CLEANUP);
        try {
            cleanup.executor.execute(safeTask);
        } catch (RejectedExecutionException rejected) {
            cleanup.rejected.increment();
            Thread fallback = new Thread(safeTask, "jd-gui-cleanup-fallback");
            fallback.setDaemon(true);
            fallback.start();
        }
    }

    public TaskStats snapshot() {
        List<TaskStats.PoolSnapshot> snapshots = new ArrayList<>(pools.size());
        for (PoolRuntime runtime : pools.values()) {
            snapshots.add(runtime.snapshot());
        }
        return new TaskStats(System.currentTimeMillis(), snapshots);
    }

    /**
     * 测试/退出时优雅关闭；不会调用 shutdownNow 中断线程。
     */
    public void shutdown() {
        for (PoolRuntime runtime : pools.values()) {
            runtime.executor.shutdown();
        }
        scheduler.shutdown();
    }

    /**
     * 顶层容器作用域 key：同一 WAR/JAR 内的嵌套容器归入同一个作用域，便于关闭时统一等待任务静止。
     */
    public static String containerScopeKey(Container.Entry entry) {
        if (entry == null) {
            return "scope:unknown";
        }
        Container container = entry.getContainer();
        if (container != null) {
            Container.Entry root = container.getRoot();
            if ((root != null) && (root.getUri() != null)) {
                return containerScopeKey(root.getUri());
            }
        }
        URI uri = entry.getUri();
        return (uri == null) ? "scope:unknown" : containerScopeKey(uri);
    }

    public static String containerScopeKey(URI uri) {
        if (uri == null) {
            return "scope:unknown";
        }
        String value = uri.toString();
        int nestedStart = value.indexOf("!/");
        if (nestedStart >= 0) {
            return value.substring(0, nestedStart + 2);
        }
        return value + "!/";
    }

    private static ThreadFactory daemonThreadFactory(final String prefix) {
        final AtomicInteger counter = new AtomicInteger(1);
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
    }

    private static final class SubmissionKey {
        final TaskGroup group;
        final String key;

        SubmissionKey(TaskGroup group, String key) {
            this.group = group;
            this.key = key;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof SubmissionKey)) {
                return false;
            }
            SubmissionKey other = (SubmissionKey) obj;
            return (group == other.group) && key.equals(other.key);
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(group) + key.hashCode();
        }
    }

    private static final class PoolRuntime {
        final TaskType.Pool pool;
        final int threads;
        final int queueCapacity;
        final ThreadPoolExecutor executor;
        final LongAdder completed = new LongAdder();
        final LongAdder cancelled = new LongAdder();
        final LongAdder rejected = new LongAdder();
        final LongAdder skipped = new LongAdder();
        final LongAdder totalWaitNanos = new LongAdder();
        final LongAdder totalRunNanos = new LongAdder();

        PoolRuntime(TaskType.Pool pool, int threads, int capacity) {
            this.pool = pool;
            this.threads = threads;
            this.queueCapacity = capacity;
            this.executor = new ThreadPoolExecutor(
                    threads, threads, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(capacity),
                    daemonThreadFactory("jd-gui-" + pool.name().toLowerCase() + "-"),
                    new ThreadPoolExecutor.AbortPolicy());
        }

        TaskStats.PoolSnapshot snapshot() {
            return new TaskStats.PoolSnapshot(
                    pool.name(),
                    threads,
                    queueCapacity,
                    executor.getQueue().size(),
                    executor.getActiveCount(),
                    completed.sum(),
                    cancelled.sum(),
                    rejected.sum(),
                    skipped.sum(),
                    TimeUnit.NANOSECONDS.toMillis(totalWaitNanos.sum()),
                    TimeUnit.NANOSECONDS.toMillis(totalRunNanos.sum()));
        }
    }

    /**
     * 有界延迟调度器：仅用于应用启动延迟等少量调度任务，提交数受信号量限制。
     */
    private static final class BoundedScheduledExecutor extends ScheduledThreadPoolExecutor {
        private final Semaphore permits;

        BoundedScheduledExecutor(int threads, int capacity, ThreadFactory threadFactory) {
            super(threads, threadFactory);
            this.permits = new Semaphore(Math.max(1, capacity));
            setRemoveOnCancelPolicy(true);
        }

        private void acquirePermit() {
            if (!permits.tryAcquire()) {
                throw new RejectedExecutionException("Scheduled task queue is full");
            }
        }

        private Runnable wrap(final Runnable command) {
            return () -> {
                try {
                    command.run();
                } finally {
                    permits.release();
                }
            };
        }

        private <T> java.util.concurrent.Callable<T> wrap(final java.util.concurrent.Callable<T> command) {
            return () -> {
                try {
                    return command.call();
                } finally {
                    permits.release();
                }
            };
        }

        @Override
        public void execute(Runnable command) {
            acquirePermit();
            try {
                super.schedule(wrap(command), 0L, TimeUnit.NANOSECONDS);
            } catch (RuntimeException e) {
                permits.release();
                throw e;
            }
        }

        @Override
        public ScheduledFuture<?> schedule(Runnable command, long delay, TimeUnit unit) {
            acquirePermit();
            try {
                return super.schedule(wrap(command), delay, unit);
            } catch (RuntimeException e) {
                permits.release();
                throw e;
            }
        }

        @Override
        public <V> ScheduledFuture<V> schedule(java.util.concurrent.Callable<V> callable, long delay, TimeUnit unit) {
            acquirePermit();
            try {
                return super.schedule(wrap(callable), delay, unit);
            } catch (RuntimeException e) {
                permits.release();
                throw e;
            }
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(Runnable command, long initialDelay, long period, TimeUnit unit) {
            throw new UnsupportedOperationException("Periodic scheduled tasks are not supported");
        }

        @Override
        public ScheduledFuture<?> scheduleWithFixedDelay(Runnable command, long initialDelay, long delay, TimeUnit unit) {
            throw new UnsupportedOperationException("Periodic scheduled tasks are not supported");
        }
    }
}
