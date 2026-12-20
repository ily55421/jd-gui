/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.controller;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.IndexesChangeListener;
import org.jd.gui.util.concurrent.TaskGroup;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskType;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.util.net.UriUtil;
import org.jd.gui.view.OpenTypeHierarchyView;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.*;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

public class OpenTypeHierarchyController implements IndexesChangeListener {
    protected API api;
    private ScheduledExecutorService executor;

    protected JFrame mainFrame;
    protected OpenTypeHierarchyView openTypeHierarchyView;
    protected SelectLocationController selectLocationController;

    protected volatile Collection<Future<Indexes>> collectionOfFutureIndexes = Collections.emptyList();
    protected volatile Consumer<URI> openCallback;
    protected volatile Container.Entry lastEntry;
    protected volatile String lastTypeName;
    protected volatile long requestId = 0L;
    protected final TaskGroup taskGroup = TaskManager.getInstance().scope("open-type-hierarchy-controller");
    protected volatile TaskHandle<Void> currentFuture;
    protected volatile boolean disposed = false;

    public OpenTypeHierarchyController(API api, ScheduledExecutorService executor, JFrame mainFrame) {
        this.api = api;
        this.executor = executor;
        this.mainFrame = mainFrame;
        // Create UI
        openTypeHierarchyView = new OpenTypeHierarchyView(api, mainFrame, this::onTypeSelected);
        openTypeHierarchyView.setReloadCallback((entry, typeName) -> refresh(entry, typeName));
        selectLocationController = new SelectLocationController(api, mainFrame);
    }

    public void show(Collection<Future<Indexes>> collectionOfFutureIndexes, Container.Entry entry, String typeName, Consumer<URI> openCallback) {
        // Init attributes
        this.collectionOfFutureIndexes = snapshot(collectionOfFutureIndexes);
        this.openCallback = openCallback;
        refresh(entry, typeName);
    }

    protected static Collection<Future<Indexes>> snapshot(Collection<Future<Indexes>> collection) {
        return (collection == null) ? Collections.emptyList() : new ArrayList<>(collection);
    }

    /**
     * 后台构建不可变层级 DTO，EDT 仅接收并创建树节点。
     */
    protected void refresh(Container.Entry entry, String typeName) {
        if (disposed || entry == null || typeName == null) {
            return;
        }
        this.lastEntry = entry;
        this.lastTypeName = typeName;

        final long req = ++requestId;
        TaskHandle<Void> previous = currentFuture;
        currentFuture = null;
        if (previous != null) {
            previous.cancel(false);
        }

        final Collection<Future<Indexes>> futuresSnapshot = this.collectionOfFutureIndexes;

        openTypeHierarchyView.showLoading(entry, typeName);

        currentFuture = TaskManager.getInstance().submit(taskGroup, "hierarchy", TaskType.ANALYSIS, ctx -> {
            final BooleanSupplier cancelled = () -> ctx.isCancellationRequested() || disposed
                    || (req != requestId) || Thread.currentThread().isInterrupted();
            OpenTypeHierarchyView.HierarchyModel model =
                    OpenTypeHierarchyView.buildHierarchy(api, futuresSnapshot, entry, typeName, cancelled);
            if (model == null || cancelled.getAsBoolean()) {
                return null;
            }
            SwingUtilities.invokeLater(() -> {
                if (disposed || (req != requestId)) {
                    return;
                }
                openTypeHierarchyView.showModel(model);
            });
            return null;
        });
        if (currentFuture.isRejected()) {
            openTypeHierarchyView.showLoading(entry, typeName);
        }
    }

    public void dispose() {
        disposed = true;
        requestId++;
        TaskHandle<Void> future = currentFuture;
        currentFuture = null;
        if (future != null) {
            future.cancel(false);
        }
        taskGroup.dispose();
    }

    protected void onTypeSelected(Point leftBottom, Collection<Container.Entry> entries, String typeName) {
        if ((entries == null) || entries.isEmpty()) {
            return;
        }
        if (entries.size() == 1) {
            // Open the single entry uri
            openCallback.accept(UriUtil.createURI(api, collectionOfFutureIndexes, entries.iterator().next(), null, typeName));
        } else {
            // Multiple entries -> Open a "Select location" popup
            selectLocationController.show(
                new Point(leftBottom.x+(16+2), leftBottom.y+2),
                entries,
                (entry) -> openCallback.accept(UriUtil.createURI(api, collectionOfFutureIndexes, entry, null, typeName)), // entry selected
                () -> openTypeHierarchyView.focus());                                                               // popup closeClosure
        }
    }

    // --- IndexesChangeListener --- //
    public void indexesChanged(Collection<Future<Indexes>> collectionOfFutureIndexes) {
        if (openTypeHierarchyView.isVisible()) {
            // Update the list of containers
            this.collectionOfFutureIndexes = snapshot(collectionOfFutureIndexes);
            Container.Entry entry = lastEntry;
            String typeName = lastTypeName;
            if (entry == null) {
                entry = openTypeHierarchyView.getCurrentEntry();
            }
            if (typeName == null) {
                typeName = openTypeHierarchyView.getCurrentTypeName();
            }
            if ((entry != null) && (typeName != null)) {
                refresh(entry, typeName);
            }
        }
    }
}
