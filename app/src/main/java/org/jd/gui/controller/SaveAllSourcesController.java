/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.controller;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.SourcesSavable;
import org.jd.gui.util.concurrent.TaskContext;
import org.jd.gui.util.concurrent.TaskGroup;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskType;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.view.SaveAllSourcesView;

import javax.swing.*;
import javax.swing.JFrame;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public class SaveAllSourcesController implements SourcesSavable.Controller, SourcesSavable.Listener {
    protected API api;
    protected JFrame mainFrame;
    protected SaveAllSourcesView saveAllSourcesView;
    protected final AtomicBoolean cancel = new AtomicBoolean(false);
    protected volatile boolean active = false;
    /** 当前批量保存任务上下文：来源容器关闭时由作用域取消，保存据此协作式退出。 */
    protected volatile TaskContext taskContext;
    /** 每次批量保存的代次：只有当前代次的任务完成才复位控制器状态，避免旧任务回调误伤新任务。 */
    protected final AtomicLong generation = new AtomicLong();
    protected int counter;
    protected int mask;

    public SaveAllSourcesController(API api, JFrame mainFrame) {
        this.api = api;
        this.mainFrame = mainFrame;
        // Create UI
        this.saveAllSourcesView = new SaveAllSourcesView(mainFrame, this::onCanceled);
    }

    /**
     * 在来源容器的任务作用域内提交批量保存任务：关闭来源标签页时 disposeScope 会取消任务并等待其结束，
     * 容器只在保存停止后才释放。
     */
    public void show(TaskGroup containerScope, SourcesSavable savable, File file) {
        final long token = generation.incrementAndGet();
        cancel.set(false);
        active = true;
        // Show
        this.saveAllSourcesView.show(file);
        // Execute background task
        TaskHandle<Void> handle = TaskManager.getInstance().submit(containerScope, "save-all:" + System.nanoTime(), TaskType.SAVE, ctx -> {
            taskContext = ctx;
            try {
                int fileCount = savable.getFileCount();

                saveAllSourcesView.updateProgressBar(0);
                saveAllSourcesView.setMaxValue(fileCount);

                counter = 0;
                mask = 2;
                while (fileCount > 64) {
                    fileCount >>= 1;
                    mask <<= 1;
                }
                mask--;

                Path path = Paths.get(file.toURI());
                Files.deleteIfExists(path);

                try {
                    savable.save(api, this, this, path);
                } catch (Exception e) {
                    assert ExceptionUtil.printStackTrace(e);
                    saveAllSourcesView.showActionFailedDialog();
                    cancel.set(true);
                }

                if (isCancelled()) {
                    Files.deleteIfExists(path);
                }
            } catch (Throwable t) {
                assert ExceptionUtil.printStackTrace(t);
            } finally {
                active = false;
                saveAllSourcesView.hide();
                taskContext = null;
            }
            return null;
        });
        // 任务未执行即被取消（如排队中关闭来源容器）或提交被拒绝时，任务体不会运行；
        // 这里统一复位控制器状态并关闭进度窗，保证批量保存仍可再次启动。
        handle.whenComplete(() -> {
            if (generation.get() == token) {
                active = false;
                taskContext = null;
                saveAllSourcesView.hide();
            }
        });
        if (handle.isRejected()) {
            active = false;
            saveAllSourcesView.hide();
            JOptionPane.showMessageDialog(mainFrame, "Save queue busy; please retry.", "Save All Sources", JOptionPane.WARNING_MESSAGE);
        }
    }

    public boolean isActivated() { return active || saveAllSourcesView.isVisible(); }

    protected void onCanceled() { cancel.set(true); }

    // --- SourcesSavable.Controller --- //
    @Override public boolean isCancelled() {
        TaskContext context = taskContext;
        return cancel.get() || ((context != null) && context.isCancellationRequested());
    }

    // --- SourcesSavable.Listener --- //
    @Override
    public void pathSaved(Path path) {
        if (((counter++) & mask) == 0) {
            saveAllSourcesView.updateProgressBar(counter);
        }
    }
}
