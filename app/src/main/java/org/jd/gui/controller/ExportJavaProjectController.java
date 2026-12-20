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
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.view.ExportJavaProjectView;

import javax.swing.*;
import java.io.File;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;

public class ExportJavaProjectController implements JavaProjectExporter.Monitor {
    protected API api;
    protected ExportJavaProjectView exportJavaProjectView;
    protected final AtomicBoolean cancel = new AtomicBoolean(false);
    protected volatile boolean active = false;
    protected BiConsumer<String, Boolean> statusConsumer;

    public ExportJavaProjectController(API api, JFrame mainFrame, BiConsumer<String, Boolean> statusConsumer) {
        this.api = api;
        this.statusConsumer = (statusConsumer != null) ? statusConsumer : (message, error) -> {};
        // Create UI
        this.exportJavaProjectView = new ExportJavaProjectView(mainFrame, this::onCanceled);
    }

    public void show(Executor executor, Container container, File directory) {
        cancel.set(false);
        active = true;
        // Show
        this.exportJavaProjectView.show(directory);
        // Execute background task
        executor.execute(() -> {
            try {
                JavaProjectExporter exporter = new JavaProjectExporter(api.getPreferences());
                JavaProjectExporter.Result result = exporter.export(container, directory.toPath(), this);

                if (result.cancelled) {
                    statusConsumer.accept("Java project export canceled", false);
                } else if (result.errorCount > 0) {
                    statusConsumer.accept("Java project exported to " + directory.getAbsolutePath()
                            + " with " + result.errorCount + " error(s)", true);
                } else {
                    statusConsumer.accept("Java project exported to " + directory.getAbsolutePath(), false);
                }
            } catch (Throwable t) {
                assert ExceptionUtil.printStackTrace(t);
                exportJavaProjectView.showActionFailedDialog();
                statusConsumer.accept("Java project export failed: " + t.getMessage(), true);
            } finally {
                active = false;
                exportJavaProjectView.hide();
            }
        });
    }

    public boolean isActivated() { return active || exportJavaProjectView.isVisible(); }

    protected void onCanceled() { cancel.set(true); }

    // --- JavaProjectExporter.Monitor --- //
    @Override public boolean isCancelled() { return cancel.get(); }
    @Override public void onTotal(int total) { exportJavaProjectView.setMaxValue(total); }
    @Override public void onProgress(int done) { exportJavaProjectView.updateProgressBar(done); }
}
