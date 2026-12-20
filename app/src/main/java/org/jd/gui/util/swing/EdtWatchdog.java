/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.util.swing;

import javax.swing.SwingUtilities;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 调试用 EDT watchdog：启用 -Djdgui.debug.edtWatchdog=true 后，
 * 当 EDT 单次调度延迟超过阈值时向 stderr 输出诊断信息。
 */
public final class EdtWatchdog {
    public static final String ENABLED_PROPERTY = "jdgui.debug.edtWatchdog";
    public static final long WARN_THRESHOLD_MS = 200L;
    private static final long SAMPLE_INTERVAL_MS = 100L;
    private static final AtomicBoolean STARTED = new AtomicBoolean();

    private EdtWatchdog() {
    }

    public static void startIfEnabled() {
        if (!Boolean.getBoolean(ENABLED_PROPERTY)) {
            return;
        }
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }
        Thread watchdog = new Thread(EdtWatchdog::runLoop, "jd-gui-edt-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private static void runLoop() {
        final AtomicBoolean pending = new AtomicBoolean();
        final AtomicLong submittedNanos = new AtomicLong();
        final AtomicBoolean reported = new AtomicBoolean();

        while (!Thread.currentThread().isInterrupted()) {
            if (pending.compareAndSet(false, true)) {
                submittedNanos.set(System.nanoTime());
                reported.set(false);
                SwingUtilities.invokeLater(() -> {
                    long elapsedMs = (System.nanoTime() - submittedNanos.get()) / 1_000_000L;
                    if (elapsedMs >= WARN_THRESHOLD_MS) {
                        System.err.println("[EdtWatchdog] EDT dispatch delay " + elapsedMs + " ms");
                    }
                    pending.set(false);
                });
            } else if (!reported.get()) {
                long elapsedMs = (System.nanoTime() - submittedNanos.get()) / 1_000_000L;
                if (elapsedMs >= WARN_THRESHOLD_MS && reported.compareAndSet(false, true)) {
                    System.err.println("[EdtWatchdog] EDT appears blocked for >= " + elapsedMs + " ms");
                }
            }
            try {
                Thread.sleep(SAMPLE_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
