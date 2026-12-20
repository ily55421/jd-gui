/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.controller;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.service.export.JavaProjectExporter;
import org.jd.gui.util.concurrent.TaskContext;
import org.jd.gui.util.concurrent.TaskGroup;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskType;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.view.ExportJavaProjectView;

import javax.swing.*;
import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;

public class ExportJavaProjectController implements JavaProjectExporter.Monitor {
    protected API api;
    protected ExportJavaProjectView exportJavaProjectView;
    protected final AtomicBoolean cancel = new AtomicBoolean(false);
    protected volatile boolean active = false;
    /** 当前导出任务上下文：来源容器关闭时由作用域取消，导出据此协作式退出。 */
    protected volatile TaskContext taskContext;
    /** 每次导出的代次：只有当前代次的任务完成才复位控制器状态，避免旧任务回调误伤新任务。 */
    protected final AtomicLong generation = new AtomicLong();
    protected BiConsumer<String, Boolean> statusConsumer;

    public ExportJavaProjectController(API api, JFrame mainFrame, BiConsumer<String, Boolean> statusConsumer) {
        this.api = api;
        this.statusConsumer = (statusConsumer != null) ? statusConsumer : (message, error) -> {};
        // Create UI
        this.exportJavaProjectView = new ExportJavaProjectView(mainFrame, this::onCanceled);
    }

    /**
     * 在来源容器的任务作用域内提交导出任务：关闭来源标签页时 disposeScope 会取消任务并等待其结束，
     * 容器只在导出停止后才释放，避免读到半关闭的归档。
     */
    public void show(TaskGroup containerScope, Container container, File directory) {
        final long token = generation.incrementAndGet();
        cancel.set(false);
        active = true;
        // Show
        this.exportJavaProjectView.show(directory);
        // Execute background task
        TaskHandle<Void> handle = TaskManager.getInstance().submit(containerScope, "export:" + System.nanoTime(), TaskType.EXPORT, ctx -> {
            taskContext = ctx;
            JavaProjectExporter.Result result = null;
            try {
                if (!ctx.isCancellationRequested()) {
                    JavaProjectExporter exporter = new JavaProjectExporter(api.getPreferences());
                    result = exporter.export(container, directory.toPath(), this);

                    if (result.cancelled) {
                        statusConsumer.accept("Java project export canceled", false);
                    } else if (result.errorCount > 0) {
                        statusConsumer.accept("Java project exported to " + directory.getAbsolutePath()
                                + " with " + result.errorCount + " error(s)", true);
                    } else {
                        statusConsumer.accept("Java project exported to " + directory.getAbsolutePath(), false);
                    }
                }
            } catch (Throwable t) {
                assert ExceptionUtil.printStackTrace(t);
                exportJavaProjectView.showActionFailedDialog();
                statusConsumer.accept("Java project export failed: " + t.getMessage(), true);
            } finally {
                taskContext = null;
                active = false;
                exportJavaProjectView.hide();
                if ((result != null) && !result.cancelled && (result.errorCount > 0)) {
                    exportJavaProjectView.showErrorsDialog(result.errorCount, result.errors, result.allErrors);
                }
            }
            return null;
        });
        // 任务未执行即被取消（如排队中关闭来源容器）或提交被拒绝时，任务体不会运行；
        // 这里统一复位控制器状态并关闭进度窗，保证导出仍可再次启动。
        handle.whenComplete(() -> {
            if (generation.get() == token) {
                active = false;
                taskContext = null;
                exportJavaProjectView.hide();
            }
        });
        if (handle.isRejected()) {
            active = false;
            exportJavaProjectView.hide();
            statusConsumer.accept("Export queue busy; please retry.", true);
        }
    }

    public boolean isActivated() { return active || exportJavaProjectView.isVisible(); }

    protected void onCanceled() {
        cancel.set(true);
        exportJavaProjectView.showCancelling();
    }

    // --- JavaProjectExporter.Monitor --- //
    @Override public boolean isCancelled() {
        TaskContext context = taskContext;
        return cancel.get() || ((context != null) && context.isCancellationRequested());
    }
    @Override public void onTotal(int total) { exportJavaProjectView.setMaxValue(total); }
    @Override public void onProgress(int done) { exportJavaProjectView.updateProgressBar(done); }
    @Override public void onStage(String stage) { exportJavaProjectView.setStage(stage); }
}
