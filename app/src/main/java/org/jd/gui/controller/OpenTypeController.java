/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.controller;

import org.jd.gui.api.API;
import org.jd.gui.api.feature.IndexesChangeListener;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.api.model.Type;
import org.jd.gui.spi.TypeFactory;
import org.jd.gui.util.concurrent.BoundedCache;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.net.UriUtil;
import org.jd.gui.view.OpenTypeView;
import org.jd.gui.view.bean.OpenTypeListCellBean;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.*;
import java.net.URI;
import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public class OpenTypeController implements IndexesChangeListener {
    protected static final int CACHE_MAX_ENTRIES = 5*20;
    protected static final long CACHE_MAX_WEIGHT = 200_000L;
    protected static final int SEARCH_DEBOUNCE_MS = 250;

    protected API api;
    protected ScheduledExecutorService executor;
    protected volatile Collection<Future<Indexes>> collectionOfFutureIndexes = Collections.emptyList();
    protected volatile Consumer<URI> openCallback;

    protected JFrame mainFrame;
    protected OpenTypeView openTypeView;
    protected SelectLocationController selectLocationController;

    protected long indexesVersion = 0L;
    protected final BoundedCache<String, Map<String, Collection>> cache;
    protected final javax.swing.Timer debounceTimer;
    protected Future<?> currentFuture;
    protected volatile long requestId = 0L;
    protected volatile boolean disposed = false;

    public OpenTypeController(API api, ScheduledExecutorService executor, JFrame mainFrame) {
        this.api = api;
        this.executor = executor;
        this.mainFrame = mainFrame;
        // Create UI
        openTypeView = new OpenTypeView(api, mainFrame, this::onPatternChanged, this::onTypeSelected);
        openTypeView.setHiddenCallback(this::cancelSearch);
        selectLocationController = new SelectLocationController(api, mainFrame);
        // Create result cache (线程安全、按条目数与估算权重双上限)
        cache = new BoundedCache<>(CACHE_MAX_ENTRIES, CACHE_MAX_WEIGHT, OpenTypeController::estimateWeight);
        debounceTimer = new javax.swing.Timer(SEARCH_DEBOUNCE_MS, e -> {
            ((javax.swing.Timer)e.getSource()).stop();
            updateList(openTypeView.getPattern());
        });
        debounceTimer.setRepeats(false);
    }

    public void show(Collection<Future<Indexes>> collectionOfFutureIndexes, Consumer<URI> openCallback) {
        // Init attributes
        this.collectionOfFutureIndexes = snapshot(collectionOfFutureIndexes);
        this.openCallback = openCallback;
        // Refresh view
        long version = Indexes.collectionVersion(this.collectionOfFutureIndexes);
        if (version != indexesVersion) {
            cache.clear();
            indexesVersion = version;
        }
        updateList(openTypeView.getPattern());
        // Show
        openTypeView.show();
    }

    protected static Collection<Future<Indexes>> snapshot(Collection<Future<Indexes>> collection) {
        return (collection == null) ? Collections.emptyList() : new ArrayList<>(collection);
    }

    /**
     * 文档内容变化回调（EDT）：仅重启防抖定时器，避免每次按键立即扫描索引。
     */
    protected void onPatternChanged(String pattern) {
        if (disposed) {
            return;
        }
        if (debounceTimer.isRunning()) {
            debounceTimer.stop();
        }
        if ((pattern == null) || pattern.isEmpty()) {
            cancelSearch();
            final long req = requestId;
            openTypeView.updateList(Collections.emptyList(), 0, false);
            return;
        }
        debounceTimer.restart();
    }

    protected void cancelSearch() {
        requestId++;
        if (debounceTimer.isRunning()) {
            debounceTimer.stop();
        }
        Future<?> future = currentFuture;
        currentFuture = null;
        if (future != null) {
            future.cancel(false);
        }
        if (!disposed) {
            openTypeView.hideWaitCursor();
        }
    }

    public void dispose() {
        disposed = true;
        cancelSearch();
        cache.clear();
    }

    protected boolean isStale(long request) {
        return disposed || (request != requestId) || Thread.currentThread().isInterrupted();
    }

    public static String buildCacheKey(long indexVersion, String pattern) {
        return indexVersion + "***" + pattern;
    }

    public static String getPrefixCacheKey(String key) {
        return key.substring(0, key.length() - 1);
    }

    protected static long estimateWeight(Map<String, Collection> map) {
        long weight = 1L;
        if (map != null) {
            for (Map.Entry<String, Collection> entry : map.entrySet()) {
                weight += 1L;
                Collection collection = entry.getValue();
                if (collection != null) {
                    weight += collection.size();
                }
            }
        }
        return weight;
    }

    @SuppressWarnings("unchecked")
    protected void updateList(String pattern) {
        final long req = ++requestId;
        if (debounceTimer.isRunning()) {
            debounceTimer.stop();
        }
        Future<?> previous = currentFuture;
        currentFuture = null;
        if (previous != null) {
            previous.cancel(false);
        }
        if (disposed) {
            return;
        }

        if ((pattern == null) || pattern.isEmpty()) {
            openTypeView.hideWaitCursor();
            openTypeView.updateList(Collections.emptyList(), 0, false);
            return;
        }

        final String query = pattern;
        final Collection<Future<Indexes>> futuresSnapshot = collectionOfFutureIndexes;
        final Pattern regExpPattern = createRegExpPattern(query);
        final BooleanSupplier cancelled = () -> isStale(req);

        openTypeView.showWaitCursor();
        currentFuture = executor.submit(() -> {
            Map<String, Collection<Container.Entry>> result = new HashMap<>();

            try {
                for (Future<Indexes> futureIndexes : futuresSnapshot) {
                    if (cancelled.getAsBoolean()) {
                        return;
                    }
                    if (futureIndexes.isDone() && !futureIndexes.isCancelled()) {
                        Indexes indexes = futureIndexes.get();
                        String key = buildCacheKey(indexes.getVersion(), query);
                        Map<String, Collection> matchingEntries = cache.get(key);

                        if (matchingEntries != null) {
                            merge(result, matchingEntries);
                        } else {
                            Map<String, Collection> index = indexes.getIndex("typeDeclarations");

                            if ((index != null) && !index.isEmpty()) {
                                matchingEntries = new HashMap<>();
                                int patternLength = query.length();

                                if (patternLength == 1) {
                                    match(query.charAt(0), index, matchingEntries, cancelled);
                                } else {
                                    String lastKey = getPrefixCacheKey(key);
                                    Map<String, Collection> lastResult = cache.get(lastKey);
                                    match(regExpPattern, (lastResult != null) ? lastResult : index, matchingEntries, cancelled);
                                }

                                if (cancelled.getAsBoolean()) {
                                    return;
                                }
                                cache.put(key, matchingEntries);
                                merge(result, matchingEntries);
                            }
                        }
                    }
                }
            } catch (Exception e) {
                assert ExceptionUtil.printStackTrace(e);
            }

            if (cancelled.getAsBoolean()) {
                return;
            }

            // 后台构建轻量展示模型：只解析前 80 条，且不在 EDT 执行类型解析
            final Update update = buildUpdate(api, result, cancelled);
            if (update == null || cancelled.getAsBoolean()) {
                return;
            }

            SwingUtilities.invokeLater(() -> {
                if (isStale(req)) {
                    return;
                }
                openTypeView.hideWaitCursor();
                openTypeView.updateList(update.cells, update.totalCount, update.hasMore);
            });
        });
    }

    @SuppressWarnings("unchecked")
    protected static void merge(Map<String, Collection<Container.Entry>> result, Map<String, Collection> matchingEntries) {
        for (Map.Entry<String, Collection> mapEntry : matchingEntries.entrySet()) {
            Collection<Container.Entry> collection = result.get(mapEntry.getKey());
            if (collection == null) {
                result.put(mapEntry.getKey(), collection = new HashSet<>());
            }
            collection.addAll(mapEntry.getValue());
        }
    }

    /**
     * 后台线程调用：排序并只为前 MAX_LINE_COUNT 个类型解析图标/显示名，返回轻量展示模型。
     */
    public static Update buildUpdate(API api, Map<String, Collection<Container.Entry>> result, BooleanSupplier cancelled) {
        ArrayList<String> typeNames = new ArrayList<>(result.keySet());
        typeNames.sort(OpenTypeView.TYPE_COMPARATOR);
        int totalCount = typeNames.size();
        int limit = Math.min(totalCount, OpenTypeView.MAX_LINE_COUNT);
        ArrayList<OpenTypeListCellBean> cells = new ArrayList<>(limit);

        for (int i = 0; i < limit; i++) {
            if ((i & 7) == 0 && cancelled.getAsBoolean()) {
                return null;
            }
            String typeName = typeNames.get(i);
            Collection<Container.Entry> entries = result.get(typeName);
            OpenTypeListCellBean bean = null;

            if (entries != null && !entries.isEmpty()) {
                try {
                    Container.Entry firstEntry = entries.iterator().next();
                    TypeFactory typeFactory = api.getTypeFactory(firstEntry);
                    Type type = (typeFactory == null) ? null : typeFactory.make(api, firstEntry, typeName);

                    if (type != null) {
                        bean = new OpenTypeListCellBean(type.getDisplayTypeName(), type.getDisplayPackageName(), type.getIcon(), entries, typeName);
                    }
                } catch (Exception e) {
                    assert ExceptionUtil.printStackTrace(e);
                }
            }

            if (bean == null) {
                bean = new OpenTypeListCellBean(typeName, (entries == null) ? Collections.emptyList() : entries, typeName);
            }
            cells.add(bean);
        }

        if (cancelled.getAsBoolean()) {
            return null;
        }

        return new Update(cells, totalCount, totalCount > OpenTypeView.MAX_LINE_COUNT);
    }

    public static class Update {
        public final java.util.List<OpenTypeListCellBean> cells;
        public final int totalCount;
        public final boolean hasMore;

        public Update(java.util.List<OpenTypeListCellBean> cells, int totalCount, boolean hasMore) {
            this.cells = cells;
            this.totalCount = totalCount;
            this.hasMore = hasMore;
        }
    }

    protected static void match(char c, Map<String, Collection> index, Map<String, Collection> result) {
        match(c, index, result, () -> false);
    }

    protected static void match(char c, Map<String, Collection> index, Map<String, Collection> result, BooleanSupplier cancelled) {
        // Filter
        if (Character.isLowerCase(c)) {
            char upperCase = Character.toUpperCase(c);
            int counter = 0;

            for (Map.Entry<String, Collection> mapEntry : index.entrySet()) {
                if (((++counter) & 0xFF) == 0 && cancelled.getAsBoolean()) {
                    return;
                }
                String typeName = mapEntry.getKey();
                Collection<Container.Entry> entries = mapEntry.getValue();
                // Search last package separator
                int lastPackageSeparatorIndex = typeName.lastIndexOf('/') + 1;
                int lastTypeNameSeparatorIndex = typeName.lastIndexOf('$') + 1;
                int lastIndex = Math.max(lastPackageSeparatorIndex, lastTypeNameSeparatorIndex);

                if (lastIndex < typeName.length()) {
                    char first = typeName.charAt(lastIndex);

                    if ((first == c) || (first == upperCase)) {
                        add(result, typeName, entries);
                    }
                }
            }
        } else {
            int counter = 0;

            for (Map.Entry<String, Collection> mapEntry : index.entrySet()) {
                if (((++counter) & 0xFF) == 0 && cancelled.getAsBoolean()) {
                    return;
                }
                String typeName = mapEntry.getKey();
                Collection<Container.Entry> entries = mapEntry.getValue();
                // Search last package separator
                int lastPackageSeparatorIndex = typeName.lastIndexOf('/') + 1;
                int lastTypeNameSeparatorIndex = typeName.lastIndexOf('$') + 1;
                int lastIndex = Math.max(lastPackageSeparatorIndex, lastTypeNameSeparatorIndex);

                if ((lastIndex < typeName.length()) && (typeName.charAt(lastIndex) == c)) {
                    add(result, typeName, entries);
                }
            }
        }
    }

    /**
     * Create a regular expression to match package, type and inner type name.
     *
     * Rules:
     *  '*'        matches 0 ou N characters
     *  '?'        matches 1 character
     *  lower case matches insensitive case
     *  upper case matches upper case
     */
    protected static Pattern createRegExpPattern(String pattern) {
        // Create regular expression
        int patternLength = pattern.length();
        StringBuilder sbPattern = new StringBuilder(patternLength * 4);

        for (int i=0; i<patternLength; i++) {
            char c = pattern.charAt(i);

            if (Character.isUpperCase(c)) {
                if (i > 1) {
                    sbPattern.append(".*");
                }
                sbPattern.append(c);
            } else if (Character.isLowerCase(c)) {
                sbPattern.append('[').append(c).append(Character.toUpperCase(c)).append(']');
            } else if (c == '*') {
                sbPattern.append(".*");
            } else if (c == '?') {
                sbPattern.append(".");
            } else {
                sbPattern.append(c);
            }
        }

        sbPattern.append(".*");

        return Pattern.compile(sbPattern.toString());
    }

    protected static void match(Pattern regExpPattern, Map<String, Collection> index, Map<String, Collection> result) {
        match(regExpPattern, index, result, () -> false);
    }

    protected static void match(Pattern regExpPattern, Map<String, Collection> index, Map<String, Collection> result, BooleanSupplier cancelled) {
        int counter = 0;

        for (Map.Entry<String, Collection> mapEntry : index.entrySet()) {
            if (((++counter) & 0xFF) == 0 && cancelled.getAsBoolean()) {
                return;
            }
            String typeName = mapEntry.getKey();
            Collection<Container.Entry> entries = mapEntry.getValue();
            // Search last package separator
            int lastPackageSeparatorIndex = typeName.lastIndexOf('/') + 1;
            int lastTypeNameSeparatorIndex = typeName.lastIndexOf('$') + 1;
            int lastIndex = Math.max(lastPackageSeparatorIndex, lastTypeNameSeparatorIndex);

            if (regExpPattern.matcher(typeName.substring(lastIndex)).matches()) {
                add(result, typeName, entries);
            }
        }
    }

    @SuppressWarnings("unchecked")
    protected static void add(Map<String, Collection> map, String key, Collection value) {
        Collection<Container.Entry> collection = map.get(key);

        if (collection == null) {
            map.put(key, collection = new HashSet<>());
        }

        collection.addAll(value);
    }

    protected void onTypeSelected(Point leftBottom, Collection<Container.Entry> entries, String typeName) {
        if (entries.size() == 1) {
            // Open the single entry uri
            openCallback.accept(UriUtil.createURI(api, collectionOfFutureIndexes, entries.iterator().next(), null, typeName));
        } else {
            // Multiple entries -> Open a "Select location" popup
            selectLocationController.show(
                new Point(leftBottom.x+(16+2), leftBottom.y+2),
                entries,
                (entry) -> openCallback.accept(UriUtil.createURI(api, collectionOfFutureIndexes, entry, null, typeName)), // entry selected callback
                () -> openTypeView.focus());                                                                              // popup close callback
        }
    }

    // --- IndexesChangeListener --- //
    public void indexesChanged(Collection<Future<Indexes>> collectionOfFutureIndexes) {
        if (openTypeView.isVisible()) {
            // Update the list of containers
            this.collectionOfFutureIndexes = snapshot(collectionOfFutureIndexes);
            long version = Indexes.collectionVersion(this.collectionOfFutureIndexes);
            if (version != indexesVersion) {
                cache.clear();
                indexesVersion = version;
            }
            // And refresh
            updateList(openTypeView.getPattern());
        }
    }
}
