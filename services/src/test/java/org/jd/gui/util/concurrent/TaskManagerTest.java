package org.jd.gui.util.concurrent;

import org.junit.Test;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * 验证 TaskManager 的有界队列、latest-only 合并、非中断取消、设备作用域静止回调与指标。
 */
public class TaskManagerTest {

    @Test
    public void boundedQueueRejectsInsteadOfRunningOnCaller() throws Exception {
        TaskManager manager = new TaskManager(1, 1, 1);
        TaskGroup group = manager.scope("bounded");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            TaskHandle<Void> running = manager.submit(group, "running", TaskType.ANALYSIS, ctx -> {
                started.countDown();
                release.await(5, TimeUnit.SECONDS);
                return null;
            });
            assertTrue("running task should start", started.await(2, TimeUnit.SECONDS));

            TaskHandle<Void> queued = manager.submit(group, "queued", TaskType.ANALYSIS, ctx -> null);
            TaskHandle<Void> rejected = manager.submit(group, "rejected", TaskType.ANALYSIS, ctx -> null);

            assertTrue("queue is full, third task must be rejected", rejected.isRejected());
            assertTrue(rejected.isCancelled());
            assertFalse("rejected task must not run on caller thread", rejected.isStarted());

            TaskStats.PoolSnapshot cpu = manager.snapshot().pool("CPU");
            assertNotNull(cpu);
            assertEquals(1, cpu.queueCapacity);
            assertTrue(cpu.queueSize <= 1);
            assertTrue(cpu.rejected >= 1);

            release.countDown();
            assertNull(running.get(3, TimeUnit.SECONDS));
            assertNull(queued.get(3, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            manager.shutdown();
        }
    }

    @Test
    public void latestOnlyCoalescesSameGroupAndKey() throws Exception {
        TaskManager manager = new TaskManager(1, 1, 4);
        TaskGroup group = manager.scope("latest");
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        AtomicInteger secondRuns = new AtomicInteger();
        AtomicInteger thirdRuns = new AtomicInteger();
        try {
            TaskHandle<Void> first = manager.submit(group, "same", TaskType.ANALYSIS, ctx -> {
                firstStarted.countDown();
                releaseFirst.await(5, TimeUnit.SECONDS);
                return null;
            });
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS));

            TaskHandle<Void> second = manager.submit(group, "same", TaskType.ANALYSIS, ctx -> {
                secondRuns.incrementAndGet();
                return null;
            });
            TaskHandle<Void> third = manager.submit(group, "same", TaskType.ANALYSIS, ctx -> {
                thirdRuns.incrementAndGet();
                return null;
            });

            assertTrue("superseded queued task should be cancelled", second.isCancelled());
            releaseFirst.countDown();
            assertNull(third.get(3, TimeUnit.SECONDS));
            assertEquals("superseded queued task must not execute", 0, secondRuns.get());
            assertEquals(1, thirdRuns.get());
            assertTrue(first.isCancelled());
        } finally {
            releaseFirst.countDown();
            manager.shutdown();
        }
    }

    @Test
    public void cancelTrueNeverInterruptsWorkerThread() throws Exception {
        TaskManager manager = new TaskManager(1, 1, 2);
        TaskGroup group = manager.scope("cooperative-cancel");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        AtomicBoolean interrupted = new AtomicBoolean(false);
        try {
            TaskHandle<Void> handle = manager.submit(group, "decompile", TaskType.ANALYSIS, ctx -> {
                started.countDown();
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    interrupted.set(true);
                    Thread.currentThread().interrupt();
                }
                return null;
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));
            handle.cancel(true);
            release.countDown();
            handle.whenComplete(completed::countDown);
            assertTrue("cancelled running task should complete naturally", completed.await(3, TimeUnit.SECONDS));
            assertFalse("cancel(true) must not interrupt ZipFS-safe worker", interrupted.get());
            assertTrue(handle.isCancelled());
            try {
                handle.get(1, TimeUnit.SECONDS);
                fail("cancelled task should not return a result");
            } catch (CancellationException expected) {
                // expected
            }
        } finally {
            release.countDown();
            manager.shutdown();
        }
    }

    @Test
    public void groupDisposeDefersCleanupUntilRunningTaskFinishes() throws Exception {
        TaskManager manager = new TaskManager(1, 1, 2);
        TaskGroup group = manager.scope("lifecycle");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch cleaned = new CountDownLatch(1);
        AtomicBoolean callbackSawActive = new AtomicBoolean(true);
        try {
            manager.submit(group, "work", TaskType.ANALYSIS, ctx -> {
                started.countDown();
                release.await(5, TimeUnit.SECONDS);
                return null;
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));

            group.dispose(() -> {
                callbackSawActive.set(group.activeCount() > 0);
                cleaned.countDown();
            });
            Thread.sleep(120L);
            assertEquals("cleanup must wait for running task", 1L, cleaned.getCount());

            release.countDown();
            assertTrue("cleanup should run after task ends", cleaned.await(3, TimeUnit.SECONDS));
            assertFalse(callbackSawActive.get());
            assertTrue(group.isDisposed());
            assertTrue(group.isQuiescent());
        } finally {
            release.countDown();
            manager.shutdown();
        }
    }

    @Test
    public void scopeDisposeRunsCleanupOffCallerThread() throws Exception {
        TaskManager manager = new TaskManager(1, 1, 2);
        TaskGroup group = manager.scope("cleanup-scope");
        manager.submit(group, "done", TaskType.ANALYSIS, ctx -> null).get(2, TimeUnit.SECONDS);
        CountDownLatch cleaned = new CountDownLatch(1);
        AtomicBoolean ranOnCleanupThread = new AtomicBoolean(false);
        try {
            manager.disposeScope("cleanup-scope", () -> {
                ranOnCleanupThread.set(Thread.currentThread().getName().startsWith("jd-gui-cleanup-"));
                cleaned.countDown();
            });
            assertTrue(cleaned.await(2, TimeUnit.SECONDS));
            // 清理任务通过 CLEANUP 池线程执行，不阻塞 EDT/调用线程
            assertTrue(ranOnCleanupThread.get());
        } finally {
            manager.shutdown();
        }
    }

    @Test
    public void cancelQueuedTaskRunsWhenCompleteWithoutExecutingBody() throws Exception {
        TaskManager manager = new TaskManager(1, 1, 2);
        TaskGroup group = manager.scope("cancel-queued");
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch completed = new CountDownLatch(1);
        AtomicInteger ran = new AtomicInteger();
        try {
            manager.submit(group, "blocker", TaskType.SAVE, ctx -> {
                started.countDown();
                release.await(5, TimeUnit.SECONDS);
                return null;
            });
            assertTrue(started.await(2, TimeUnit.SECONDS));
            TaskHandle<Void> queued = manager.submit(group, "queued-save", TaskType.SAVE, ctx -> {
                ran.incrementAndGet();
                return null;
            });
            queued.whenComplete(completed::countDown);
            queued.cancel(false);
            assertTrue("取消排队任务必须触发完成回调", completed.await(2, TimeUnit.SECONDS));
            assertEquals("被取消的排队任务不得执行任务体", 0, ran.get());
            assertTrue(queued.isCancelled());
            release.countDown();
        } finally {
            release.countDown();
            manager.shutdown();
        }
    }

    @Test
    public void findScopeReturnsOnlyExistingScopes() {
        TaskManager manager = new TaskManager(1, 1, 2);
        try {
            assertNull(manager.findScope("missing-scope"));
            TaskGroup group = manager.scope("existing-scope");
            assertSame(group, manager.findScope("existing-scope"));
            manager.disposeScope("existing-scope", null);
            assertNull("作用域关闭后不应再被找到", manager.findScope("existing-scope"));
        } finally {
            manager.shutdown();
        }
    }
}
