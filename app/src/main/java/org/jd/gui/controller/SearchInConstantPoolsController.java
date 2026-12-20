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
import org.jd.gui.model.container.DelegatingFilterContainer;
import org.jd.gui.service.type.TypeFactoryService;
import org.jd.gui.spi.TypeFactory;
import org.jd.gui.util.concurrent.BoundedCache;
import org.jd.gui.util.exception.ExceptionUtil;
import org.jd.gui.util.function.TriConsumer;
import org.jd.gui.util.concurrent.TaskGroup;
import org.jd.gui.util.concurrent.TaskHandle;
import org.jd.gui.util.concurrent.TaskManager;
import org.jd.gui.util.concurrent.TaskType;
import org.jd.gui.view.SearchInConstantPoolsView;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public class SearchInConstantPoolsController implements IndexesChangeListener {
    protected static final int CACHE_MAX_ENTRIES = 5*20*9;
    protected static final long CACHE_MAX_WEIGHT = 200_000L;
    protected static final int SEARCH_DEBOUNCE_MS = 250;

    protected API api;
    protected ScheduledExecutorService executor;

    protected JFrame mainFrame;
    protected SearchInConstantPoolsView searchInConstantPoolsView;
    protected final BoundedCache<String, Map<String, Collection>> cache;
    protected volatile List<DelegatingFilterContainer> delegatingFilterContainers = Collections.emptyList();
    protected volatile Collection<Future<Indexes>> collectionOfFutureIndexes = Collections.emptyList();
    protected volatile Consumer<URI> openCallback;
    protected long indexesVersion = 0L;

    protected final javax.swing.Timer debounceTimer;
    protected final TaskGroup taskGroup = TaskManager.getInstance().scope("constant-pool-search-controller");
    protected TaskHandle<Void> currentFuture;
    protected volatile long requestId = 0L;
    protected volatile boolean disposed = false;

    @SuppressWarnings("unchecked")
    public SearchInConstantPoolsController(API api, ScheduledExecutorService executor, JFrame mainFrame) {
        this.api = api;
        this.executor = executor;
        this.mainFrame = mainFrame;
        // Create UI
        this.searchInConstantPoolsView = new SearchInConstantPoolsView(
            api, mainFrame,
            new BiConsumer<String, Integer>() {
                @Override public void accept(String pattern, Integer flags) { onCriteriaChanged(pattern, flags); }
            },
            new TriConsumer<URI, String, Integer>() {
                @Override public void accept(URI uri, String pattern, Integer flags) { onTypeSelected(uri, pattern, flags); }
            }
        );
        this.searchInConstantPoolsView.setHiddenCallback(this::cancelSearch);
        // Create result cache (线程安全、按条目数与估算权重双上限)
        this.cache = new BoundedCache<>(CACHE_MAX_ENTRIES, CACHE_MAX_WEIGHT, SearchInConstantPoolsController::estimateWeight);
        this.debounceTimer = new javax.swing.Timer(SEARCH_DEBOUNCE_MS, e -> {
            ((javax.swing.Timer)e.getSource()).stop();
            updateTree(searchInConstantPoolsView.getPattern(), searchInConstantPoolsView.getFlags());
        });
        this.debounceTimer.setRepeats(false);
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
        updateTree(searchInConstantPoolsView.getPattern(), searchInConstantPoolsView.getFlags());
        // Show
        searchInConstantPoolsView.show();
    }

    protected static Collection<Future<Indexes>> snapshot(Collection<Future<Indexes>> collection) {
        return (collection == null) ? Collections.emptyList() : new ArrayList<>(collection);
    }

    /**
     * 搜索条件变化（EDT）：250ms 防抖，避免每次按键都提交后台任务。
     */
    protected void onCriteriaChanged(String pattern, Integer flags) {
        if (disposed) {
            return;
        }
        if (debounceTimer.isRunning()) {
            debounceTimer.stop();
        }
        if ((pattern == null) || pattern.isEmpty()) {
            cancelSearch();
            delegatingFilterContainers = Collections.emptyList();
            searchInConstantPoolsView.updateTree(Collections.emptyList(), 0);
            return;
        }
        debounceTimer.restart();
    }

    protected void cancelSearch() {
        requestId++;
        if (debounceTimer.isRunning()) {
            debounceTimer.stop();
        }
        TaskHandle<Void> future = currentFuture;
        currentFuture = null;
        if (future != null) {
            future.cancel(false);
        }
        if (!disposed) {
            searchInConstantPoolsView.hideWaitCursor();
        }
    }

    public void dispose() {
        disposed = true;
        cancelSearch();
        taskGroup.dispose();
        cache.clear();
        delegatingFilterContainers = Collections.emptyList();
    }

    protected boolean isStale(long request) {
        return disposed || (request != requestId) || Thread.currentThread().isInterrupted();
    }

    public static String buildCacheKey(long indexVersion, String indexName, String pattern) {
        return indexVersion + "***" + indexName + "***" + pattern;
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
    protected void updateTree(String pattern, int flags) {
        final long req = ++requestId;
        if (debounceTimer.isRunning()) {
            debounceTimer.stop();
        }
        TaskHandle<Void> previous = currentFuture;
        currentFuture = null;
        if (previous != null) {
            previous.cancel(false);
        }
        if (disposed) {
            return;
        }

        if ((pattern == null) || pattern.isEmpty()) {
            delegatingFilterContainers = Collections.emptyList();
            searchInConstantPoolsView.hideWaitCursor();
            searchInConstantPoolsView.updateTree(Collections.emptyList(), 0);
            return;
        }

        final String query = pattern;
        final int currentFlags = flags;
        final Collection<Future<Indexes>> futuresSnapshot = collectionOfFutureIndexes;
        final BooleanSupplier cancelledSnapshot = () -> isStale(req);

        searchInConstantPoolsView.showWaitCursor();
        currentFuture = TaskManager.getInstance().submit(taskGroup, "constant-pool-tree", TaskType.SEARCH, ctx -> {
            final BooleanSupplier cancelled = () -> ctx.isCancellationRequested() || cancelledSnapshot.getAsBoolean();
            int matchingTypeCount = 0;
            ArrayList<DelegatingFilterContainer> containers = new ArrayList<>();

            try {
                for (Future<Indexes> futureIndexes : futuresSnapshot) {
                    if (cancelled.getAsBoolean()) {
                        return null;
                    }
                    if (futureIndexes.isDone() && !futureIndexes.isCancelled()) {
                        Indexes indexes = futureIndexes.get();
                        HashSet<Container.Entry> matchingEntries = new HashSet<>();
                        // Find matched entries
                        filter(indexes, query, currentFlags, matchingEntries, cancelled);

                        if (cancelled.getAsBoolean()) {
                            return null;
                        }

                        if (!matchingEntries.isEmpty()) {
                            // Search root container with first matching entry
                            Container.Entry parentEntry = matchingEntries.iterator().next();
                            Container container = null;

                            while (parentEntry.getContainer().getRoot() != null) {
                                container = parentEntry.getContainer();
                                parentEntry = container.getRoot().getParent();
                            }

                            if (container == null) {
                                continue;
                            }

                            // TODO In a future release, display matching strings, types, inner-types, fields and methods, not only matching files
                            matchingEntries = getOuterEntries(matchingEntries, cancelled);
                            if (cancelled.getAsBoolean()) {
                                return null;
                            }

                            matchingTypeCount += matchingEntries.size();

                            // Create a filtered container
                            containers.add(new DelegatingFilterContainer(container, matchingEntries));
                        }
                    }
                }
            } catch (Exception e) {
                assert ExceptionUtil.printStackTrace(e);
            }

            if (cancelled.getAsBoolean()) {
                return null;
            }

            final int count = matchingTypeCount;
            final List<DelegatingFilterContainer> snapshot = Collections.unmodifiableList(containers);

            SwingUtilities.invokeLater(() -> {
                if (isStale(req)) {
                    return;
                }
                delegatingFilterContainers = snapshot;
                searchInConstantPoolsView.hideWaitCursor();
                searchInConstantPoolsView.updateTree(snapshot, count);
            });
            return null;
        });
        if (currentFuture.isRejected()) {
            searchInConstantPoolsView.hideWaitCursor();
        }
    }

    protected HashSet<Container.Entry> getOuterEntries(Set<Container.Entry> matchingEntries, BooleanSupplier cancelled) {
        HashMap<Container.Entry, Container.Entry> innerTypeEntryToOuterTypeEntry = new HashMap<>();
        HashSet<Container.Entry> matchingOuterEntriesSet = new HashSet<>();

        for (Container.Entry entry : matchingEntries) {
            if (cancelled.getAsBoolean()) {
                return matchingOuterEntriesSet;
            }
            TypeFactory typeFactory = TypeFactoryService.getInstance().get(entry);

            if (typeFactory != null) {
                Type type = typeFactory.make(api, entry, null);

                if ((type != null) && (type.getOuterName() != null)) {
                    Container.Entry outerTypeEntry = innerTypeEntryToOuterTypeEntry.get(entry);

                    if (outerTypeEntry == null) {
                        HashMap<String, Container.Entry> typeNameToEntry = new HashMap<>();
                        HashMap<String, String> innerTypeNameToOuterTypeName = new HashMap<>();

                        // Populate "typeNameToEntry" and "innerTypeNameToOuterTypeName"
                        for (Container.Entry e : entry.getParent().getChildren()) {
                            if (cancelled.getAsBoolean()) {
                                return matchingOuterEntriesSet;
                            }
                            typeFactory = TypeFactoryService.getInstance().get(e);

                            if (typeFactory != null) {
                                type = typeFactory.make(api, e, null);

                                if (type != null) {
                                    typeNameToEntry.put(type.getName(), e);
                                    if (type.getOuterName() != null) {
                                        innerTypeNameToOuterTypeName.put(type.getName(), type.getOuterName());
                                    }
                                }
                            }
                        }

                        // Search outer type entries and populate "innerTypeEntryToOuterTypeEntry"
                        for (Map.Entry<String, String> e : innerTypeNameToOuterTypeName.entrySet()) {
                            if (cancelled.getAsBoolean()) {
                                return matchingOuterEntriesSet;
                            }
                            Container.Entry innerTypeEntry = typeNameToEntry.get(e.getKey());

                            if (innerTypeEntry != null) {
                                String outerTypeName = e.getValue();

                                for (;;) {
                                    String typeName = innerTypeNameToOuterTypeName.get(outerTypeName);
                                    if (typeName != null) {
                                        outerTypeName = typeName;
                                    } else {
                                        break;
                                    }
                                }

                                outerTypeEntry = typeNameToEntry.get(outerTypeName);

                                if (outerTypeEntry != null) {
                                    innerTypeEntryToOuterTypeEntry.put(innerTypeEntry, outerTypeEntry);
                                }
                            }
                        }

                        // Get outer type entry
                        outerTypeEntry = innerTypeEntryToOuterTypeEntry.get(entry);

                        if (outerTypeEntry == null) {
                            outerTypeEntry = entry;
                        }
                    }

                    matchingOuterEntriesSet.add(outerTypeEntry);
                } else {
                    matchingOuterEntriesSet.add(entry);
                }
            }
        }

        return matchingOuterEntriesSet;
    }

    protected void filter(Indexes indexes, String pattern, int flags, Set<Container.Entry> matchingEntries, BooleanSupplier cancelled) {
        boolean declarations = ((flags & SearchInConstantPoolsView.SEARCH_DECLARATION) != 0);
        boolean references = ((flags & SearchInConstantPoolsView.SEARCH_REFERENCE) != 0);

        BiFunction<Character, Map<String, Collection>, Map<String, Collection>> typeChar =
            (c, index) -> matchTypeEntriesWithChar(c, index, cancelled);
        BiFunction<String, Map<String, Collection>, Map<String, Collection>> typeString =
            (p, index) -> matchTypeEntriesWithString(p, index, cancelled);
        BiFunction<Character, Map<String, Collection>, Map<String, Collection>> valueChar =
            (c, index) -> matchWithChar(c, index, cancelled);
        BiFunction<String, Map<String, Collection>, Map<String, Collection>> valueString =
            (p, index) -> matchWithString(p, index, cancelled);

        if ((flags & SearchInConstantPoolsView.SEARCH_TYPE) != 0) {
            if (declarations)
                match(indexes, "typeDeclarations", pattern, typeChar, typeString, matchingEntries, cancelled);
            if (references)
                match(indexes, "typeReferences", pattern, typeChar, typeString, matchingEntries, cancelled);
        }

        if ((flags & SearchInConstantPoolsView.SEARCH_CONSTRUCTOR) != 0) {
            if (declarations)
                match(indexes, "constructorDeclarations", pattern, typeChar, typeString, matchingEntries, cancelled);
            if (references)
                match(indexes, "constructorReferences", pattern, typeChar, typeString, matchingEntries, cancelled);
        }

        if ((flags & SearchInConstantPoolsView.SEARCH_METHOD) != 0) {
            if (declarations)
                match(indexes, "methodDeclarations", pattern, valueChar, valueString, matchingEntries, cancelled);
            if (references)
                match(indexes, "methodReferences", pattern, valueChar, valueString, matchingEntries, cancelled);
        }

        if ((flags & SearchInConstantPoolsView.SEARCH_FIELD) != 0) {
            if (declarations)
                match(indexes, "fieldDeclarations", pattern, valueChar, valueString, matchingEntries, cancelled);
            if (references)
                match(indexes, "fieldReferences", pattern, valueChar, valueString, matchingEntries, cancelled);
        }

        if ((flags & SearchInConstantPoolsView.SEARCH_STRING) != 0) {
            if (declarations || references)
                match(indexes, "strings", pattern, valueChar, valueString, matchingEntries, cancelled);
        }

        if ((flags & SearchInConstantPoolsView.SEARCH_MODULE) != 0) {
            if (declarations)
                match(indexes, "javaModuleDeclarations", pattern, valueChar, valueString, matchingEntries, cancelled);
            if (references)
                match(indexes, "javaModuleReferences", pattern, valueChar, valueString, matchingEntries, cancelled);
        }
    }

    @SuppressWarnings("unchecked")
    protected void match(Indexes indexes, String indexName, String pattern,
                         BiFunction<Character, Map<String, Collection>, Map<String, Collection>> matchWithCharFunction,
                         BiFunction<String, Map<String, Collection>, Map<String, Collection>> matchWithStringFunction,
                         Set<Container.Entry> matchingEntries, BooleanSupplier cancelled) {
        int patternLength = pattern.length();

        if ((patternLength > 0) && !cancelled.getAsBoolean()) {
            String key = buildCacheKey(indexes.getVersion(), indexName, pattern);
            Map<String, Collection> matchedEntries = cache.get(key);

            if (matchedEntries == null) {
                Map<String, Collection> index = indexes.getIndex(indexName);

                if (index != null) {
                    if (patternLength == 1) {
                        matchedEntries = matchWithCharFunction.apply(pattern.charAt(0), index);
                    } else {
                        String lastKey = getPrefixCacheKey(key);
                        Map<String, Collection> lastMatchedTypes = cache.get(lastKey);
                        matchedEntries = matchWithStringFunction.apply(pattern, (lastMatchedTypes != null) ? lastMatchedTypes : index);
                    }

                    if (!cancelled.getAsBoolean() && matchedEntries != null) {
                        cache.put(key, matchedEntries);
                    }
                }
            }

            if ((matchedEntries != null) && !cancelled.getAsBoolean()) {
                for (Collection<Container.Entry> entries : matchedEntries.values()) {
                    if (cancelled.getAsBoolean()) {
                        return;
                    }
                    matchingEntries.addAll(entries);
                }
            }
        }
    }

    protected static Map<String, Collection> matchTypeEntriesWithChar(char c, Map<String, Collection> index) {
        return matchTypeEntriesWithChar(c, index, () -> false);
    }

    protected static Map<String, Collection> matchTypeEntriesWithChar(char c, Map<String, Collection> index, BooleanSupplier cancelled) {
        if ((c == '*') || (c == '?')) {
            return index;
        } else {
            Map<String, Collection> map = new HashMap<>();
            int counter = 0;

            for (String typeName : index.keySet()) {
                if (((++counter) & 0xFF) == 0 && cancelled.getAsBoolean()) {
                    return map;
                }
                // Search last package separator
                int lastPackageSeparatorIndex = typeName.lastIndexOf('/') + 1;
                int lastTypeNameSeparatorIndex = typeName.lastIndexOf('$') + 1;
                int lastIndex = Math.max(lastPackageSeparatorIndex, lastTypeNameSeparatorIndex);

                if ((lastIndex < typeName.length()) && (typeName.charAt(lastIndex) == c)) {
                    map.put(typeName, index.get(typeName));
                }
            }

            return map;
        }
    }

    protected static Map<String, Collection> matchTypeEntriesWithString(String pattern, Map<String, Collection> index) {
        return matchTypeEntriesWithString(pattern, index, () -> false);
    }

    protected static Map<String, Collection> matchTypeEntriesWithString(String pattern, Map<String, Collection> index, BooleanSupplier cancelled) {
        Pattern p = createPattern(pattern);
        Map<String, Collection> map = new HashMap<>();
        int counter = 0;

        for (String typeName : index.keySet()) {
            if (((++counter) & 0xFF) == 0 && cancelled.getAsBoolean()) {
                return map;
            }
            // Search last package separator
            int lastPackageSeparatorIndex = typeName.lastIndexOf('/') + 1;
            int lastTypeNameSeparatorIndex = typeName.lastIndexOf('$') + 1;
            int lastIndex = Math.max(lastPackageSeparatorIndex, lastTypeNameSeparatorIndex);

            if (p.matcher(typeName.substring(lastIndex)).matches()) {
                map.put(typeName, index.get(typeName));
            }
        }

        return map;
    }

    protected static Map<String, Collection> matchWithChar(char c, Map<String, Collection> index) {
        return matchWithChar(c, index, () -> false);
    }

    protected static Map<String, Collection> matchWithChar(char c, Map<String, Collection> index, BooleanSupplier cancelled) {
        if ((c == '*') || (c == '?')) {
            return index;
        } else {
            Map<String, Collection> map = new HashMap<>();
            int counter = 0;

            for (String key : index.keySet()) {
                if (((++counter) & 0xFF) == 0 && cancelled.getAsBoolean()) {
                    return map;
                }
                if (!key.isEmpty() && (key.charAt(0) == c)) {
                    map.put(key, index.get(key));
                }
            }

            return map;
        }
    }

    protected static Map<String, Collection> matchWithString(String pattern, Map<String, Collection> index) {
        return matchWithString(pattern, index, () -> false);
    }

    protected static Map<String, Collection> matchWithString(String pattern, Map<String, Collection> index, BooleanSupplier cancelled) {
        Pattern p = createPattern(pattern);
        Map<String, Collection> map = new HashMap<>();
        int counter = 0;

        for (String key : index.keySet()) {
            if (((++counter) & 0xFF) == 0 && cancelled.getAsBoolean()) {
                return map;
            }
            if (p.matcher(key).matches()) {
                map.put(key, index.get(key));
            }
        }

        return map;
    }

    /**
     * Create a simple regular expression
     *
     * Rules:
     *  '*'        matchTypeEntries 0 ou N characters
     *  '?'        matchTypeEntries 1 character
     */
    protected static Pattern createPattern(String pattern) {
        int patternLength = pattern.length();
        StringBuilder sbPattern = new StringBuilder(patternLength * 2);

        for (int i = 0; i < patternLength; i++) {
            char c = pattern.charAt(i);

            if (c == '*') {
                sbPattern.append(".*");
            } else if (c == '?') {
                sbPattern.append('.');
            } else if (c == '.') {
                sbPattern.append("\\.");
            } else {
                sbPattern.append(c);
            }
        }

        sbPattern.append(".*");

        return Pattern.compile(sbPattern.toString());
    }

    protected void onTypeSelected(URI uri, String pattern, int flags) {
        // Open the single entry uri
        Container.Entry entry = null;

        for (DelegatingFilterContainer container : delegatingFilterContainers) {
            entry = container.getEntry(uri);
            if (entry != null)
                break;
        }

        if (entry != null) {
            StringBuilder sbPattern = new StringBuilder(200 + pattern.length());

            sbPattern.append("highlightPattern=");
            sbPattern.append(pattern);
            sbPattern.append("&highlightFlags=");

            if ((flags & SearchInConstantPoolsView.SEARCH_DECLARATION) != 0)
                sbPattern.append('d');
            if ((flags & SearchInConstantPoolsView.SEARCH_REFERENCE) != 0)
                sbPattern.append('r');
            if ((flags & SearchInConstantPoolsView.SEARCH_TYPE) != 0)
                sbPattern.append('t');
            if ((flags & SearchInConstantPoolsView.SEARCH_CONSTRUCTOR) != 0)
                sbPattern.append('c');
            if ((flags & SearchInConstantPoolsView.SEARCH_METHOD) != 0)
                sbPattern.append('m');
            if ((flags & SearchInConstantPoolsView.SEARCH_FIELD) != 0)
                sbPattern.append('f');
            if ((flags & SearchInConstantPoolsView.SEARCH_STRING) != 0)
                sbPattern.append('s');
            if ((flags & SearchInConstantPoolsView.SEARCH_MODULE) != 0)
                sbPattern.append('M');

            // TODO In a future release, add 'highlightScope' to display search results in correct type and inner-type
            String query = sbPattern.toString();
            URI u = entry.getUri();

            try {
                openCallback.accept(new URI(u.getScheme(), u.getHost(), u.getPath(), query, null));
            } catch (URISyntaxException e) {
                assert ExceptionUtil.printStackTrace(e);
            }
        }
    }

    // --- IndexesChangeListener --- //
    public void indexesChanged(Collection<Future<Indexes>> collectionOfFutureIndexes) {
        if (searchInConstantPoolsView.isVisible()) {
            // Update the list of containers
            this.collectionOfFutureIndexes = snapshot(collectionOfFutureIndexes);
            long version = Indexes.collectionVersion(this.collectionOfFutureIndexes);
            if (version != indexesVersion) {
                cache.clear();
                indexesVersion = version;
            }
            // And refresh
            updateTree(searchInConstantPoolsView.getPattern(), searchInConstantPoolsView.getFlags());
        }
    }
}
