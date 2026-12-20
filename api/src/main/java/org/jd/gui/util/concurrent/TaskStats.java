/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.concurrent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * TaskManager 的只读快照，用于调试与回归验证：活动数、队列长度、排队/执行耗时、取消/拒绝计数。
 */
public final class TaskStats {
    public static final class PoolSnapshot {
        public final String pool;
        public final int threads;
        public final int queueCapacity;
        public final int queueSize;
        public final int active;
        public final long completed;
        public final long cancelled;
        public final long rejected;
        public final long skipped;
        public final long totalWaitMs;
        public final long totalRunMs;

        PoolSnapshot(String pool, int threads, int queueCapacity, int queueSize, int active,
                     long completed, long cancelled, long rejected, long skipped,
                     long totalWaitMs, long totalRunMs) {
            this.pool = pool;
            this.threads = threads;
            this.queueCapacity = queueCapacity;
            this.queueSize = queueSize;
            this.active = active;
            this.completed = completed;
            this.cancelled = cancelled;
            this.rejected = rejected;
            this.skipped = skipped;
            this.totalWaitMs = totalWaitMs;
            this.totalRunMs = totalRunMs;
        }

        public double averageWaitMs() {
            long finished = completed + cancelled;
            return (finished <= 0) ? 0.0d : ((double) totalWaitMs / finished);
        }

        public double averageRunMs() {
            long finished = completed + cancelled;
            return (finished <= 0) ? 0.0d : ((double) totalRunMs / finished);
        }
    }

    private final long timestampMillis;
    private final List<PoolSnapshot> pools;

    TaskStats(long timestampMillis, List<PoolSnapshot> pools) {
        this.timestampMillis = timestampMillis;
        this.pools = Collections.unmodifiableList(new ArrayList<>(pools));
    }

    public long getTimestampMillis() {
        return timestampMillis;
    }

    public List<PoolSnapshot> getPools() {
        return pools;
    }

    public PoolSnapshot pool(String poolName) {
        for (PoolSnapshot snapshot : pools) {
            if (snapshot.pool.equals(poolName)) {
                return snapshot;
            }
        }
        return null;
    }

    public int totalQueueSize() {
        int total = 0;
        for (PoolSnapshot snapshot : pools) {
            total += snapshot.queueSize;
        }
        return total;
    }
}
