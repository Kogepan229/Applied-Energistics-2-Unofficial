package appeng.me.storage;

import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.FuzzyMode;
import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.networking.storage.IStorageAmountWatcher;
import appeng.api.networking.storage.IStorageAmountWatcherHost;
import appeng.api.stacks.AEKey;
import appeng.util.AEStackTypeFilter;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

@NullMarked
final class WatchRegistry {

    private final Map<AEKey, SubscriberList> interests = new HashMap<>();
    private final SubscriberList watchAll = new SubscriberList();
    private final Map<StorageAmountQuery, QueryGroup> queryGroups = new HashMap<>();
    private final AmountQueryIndex queryIndex;
    private final Runnable watcherAdded;
    private boolean closed;

    WatchRegistry(AmountQueryIndex queryIndex, Runnable watcherAdded) {
        this.queryIndex = queryIndex;
        this.watcherAdded = watcherAdded;
    }

    IStackWatcher createStackWatcher(IStackWatcherHost host) {
        if (closed) throw new IllegalStateException("Watcher registry is closed");
        return new StackWatcher(host);
    }

    void close() {
        ReferenceOpenHashSet<StackWatcher> stacks = new ReferenceOpenHashSet<>();
        for (SubscriberList list : interests.values()) list.copyTo(stacks);
        watchAll.copyTo(stacks);
        for (StackWatcher watcher : stacks) watcher.destroy();
        // Destruction removes members and empty groups, so snapshot before traversing them.
        List<AmountWatcher> amounts = new java.util.ArrayList<>();
        for (QueryGroup group : queryGroups.values()) {
            amounts.addAll(group.regular);
            for (var subscribers : group.thresholds.values()) amounts.addAll(subscribers);
        }
        for (AmountWatcher watcher : amounts) watcher.destroy();
        closed = true;
    }

    void destroyStackWatcher(IStackWatcher watcher) {
        if (watcher instanceof StackWatcher stackWatcher) {
            stackWatcher.destroy();
        } else {
            watcher.clear();
        }
    }

    IStorageAmountWatcher createAmountWatcher(IStorageAmountWatcherHost host) {
        if (closed) throw new IllegalStateException("Watcher registry is closed");
        return new AmountWatcher(host);
    }

    void destroyAmountWatcher(IStorageAmountWatcher watcher) {
        if (watcher instanceof AmountWatcher amountWatcher) {
            amountWatcher.destroy();
        } else {
            watcher.clear();
        }
    }

    void collectStackNotifications(AEKey key, long amount, List<Runnable> callbacks) {
        SubscriberList keyed = this.interests.get(key);
        if (keyed != null) keyed.collectNotifications(key, amount, callbacks);
        this.watchAll.collectNotifications(key, amount, callbacks);
    }

    void collectAmountNotifications(List<Runnable> callbacks) {
        for (AmountQueryIndex.Aggregate aggregate : queryIndex.drainChangedAggregates()) {
            QueryGroup group = queryGroups.get(aggregate.query);
            if (group == null) continue;
            long amount = group.aggregate.amount();
            for (AmountWatcher watcher : group.regular) collectAmount(watcher, amount, callbacks);
            if (amount != group.lastAmount) {
                long lower = Math.min(amount, group.lastAmount);
                long upper = Math.max(amount, group.lastAmount);
                for (var subscribers : group.thresholds.subMap(lower, false, upper, true).values()) {
                    for (AmountWatcher watcher : subscribers) collectAmount(watcher, amount, callbacks);
                }
                group.lastAmount = amount;
            }
        }
    }

    private void collectAmount(AmountWatcher watcher, long amount, List<Runnable> callbacks) {
        if (watcher.destroyed || amount == watcher.lastAmount) return;
        if (watcher.threshold != null && (watcher.lastAmount >= watcher.threshold) == (amount >= watcher.threshold))
            return;
        watcher.lastAmount = amount;
        long generation = watcher.generation;
        callbacks.add(
                () -> {
                    if (!watcher.destroyed && watcher.generation == generation) watcher.host.onAmountChange(amount);
                });
    }

    private final class QueryGroup {

        final StorageAmountQuery query;
        final AmountQueryIndex.Aggregate aggregate;
        final ReferenceOpenHashSet<AmountWatcher> regular = new ReferenceOpenHashSet<>();
        final NavigableMap<Long, ReferenceOpenHashSet<AmountWatcher>> thresholds = new TreeMap<>();
        long lastAmount;

        QueryGroup(StorageAmountQuery query) {
            this.query = query;
            aggregate = queryIndex.acquire(query);
            lastAmount = aggregate.amount();
        }

        void remove(AmountWatcher watcher) {
            if (watcher.threshold == null) regular.remove(watcher);
            else {
                var subscribers = thresholds.get(watcher.threshold);
                if (subscribers != null) {
                    subscribers.remove(watcher);
                    if (subscribers.isEmpty()) thresholds.remove(watcher.threshold);
                }
            }
            if (regular.isEmpty() && thresholds.isEmpty()) {
                queryGroups.remove(query);
                queryIndex.release(aggregate);
            }
        }
    }

    boolean hasAmountWatchers() {
        return !this.queryGroups.isEmpty();
    }

    boolean requiresCompleteIndex() {
        for (StorageAmountQuery query : this.queryGroups.keySet()) {
            if (query.requiresCompleteIndex()) {
                return true;
            }
        }
        return false;
    }

    boolean hasWatchAllWatchers() {
        return !this.watchAll.isEmpty();
    }

    int getKeyedWatcherCount() {
        int count = 0;
        for (SubscriberList subscribers : this.interests.values()) {
            count += subscribers.size();
        }
        return count;
    }

    int getWatchAllWatcherCount() {
        return this.watchAll.size();
    }

    int getWatchedKeyCount() {
        int count = this.interests.size();
        for (StorageAmountQuery query : this.queryGroups.keySet()) {
            AEKey key = query.exactKey();
            if (key != null && !this.interests.containsKey(key)) {
                count++;
            }
        }
        return count;
    }

    int copyWatchedKeysTo(AEKey[] keys) {
        int index = 0;
        for (AEKey key : this.interests.keySet()) {
            keys[index++] = key;
        }
        for (StorageAmountQuery query : this.queryGroups.keySet()) {
            AEKey key = query.exactKey();
            if (key != null && !this.interests.containsKey(key)) {
                keys[index++] = key;
            }
        }
        return index;
    }

    private void addInterest(AEKey key, StackWatcher watcher) {
        this.interests.computeIfAbsent(key, ignored -> new SubscriberList()).add(watcher);
    }

    private void removeInterest(AEKey key, StackWatcher watcher) {
        SubscriberList watchers = this.interests.get(key);
        if (watchers != null) {
            watchers.remove(watcher);
            if (watchers.isEmpty()) {
                this.interests.remove(key);
            }
        }
    }

    private final class StackWatcher implements IStackWatcher {

        private final IStackWatcherHost host;
        private final Map<AEKey, Long> generations = new HashMap<>();
        private long nextGeneration;
        private long allGeneration;
        private boolean destroyed;

        private StackWatcher(IStackWatcherHost host) {
            this.host = host;
        }

        @Override
        public void watchAll(boolean enabled) {
            if (this.destroyed || closed) {
                return;
            }
            if (enabled) {
                if (WatchRegistry.this.watchAll.contains(this)) return;
                this.allGeneration = ++this.nextGeneration;
                WatchRegistry.this.watchAll.add(this);
                WatchRegistry.this.watcherAdded.run();
            } else {
                this.allGeneration = 0;
                WatchRegistry.this.watchAll.remove(this);
            }
        }

        @Override
        public void watch(AEKey key) {
            if (this.destroyed || closed || this.generations.containsKey(key)) {
                return;
            }
            this.generations.put(key, ++this.nextGeneration);
            WatchRegistry.this.addInterest(key, this);
            WatchRegistry.this.watcherAdded.run();
        }

        @Override
        public void unwatch(AEKey key) {
            if (this.destroyed || this.generations.remove(key) == null) {
                return;
            }
            WatchRegistry.this.removeInterest(key, this);
        }

        @Override
        public void clear() {
            this.watchAll(false);
            Iterator<AEKey> iterator = this.generations.keySet().iterator();
            while (iterator.hasNext()) {
                AEKey key = iterator.next();
                iterator.remove();
                WatchRegistry.this.removeInterest(key, this);
            }
        }

        private void destroy() {
            this.clear();
            this.destroyed = true;
        }

        private void notifyHost(AEKey what, long amount) {
            if (!this.destroyed) {
                this.host.onStackChange(what, amount);
            }
        }
    }

    private final class AmountWatcher implements IStorageAmountWatcher {

        private final IStorageAmountWatcherHost host;
        private long lastAmount;
        private long generation;
        private @Nullable QueryGroup group;
        private @Nullable Long threshold;
        private boolean destroyed;

        private AmountWatcher(IStorageAmountWatcherHost host) {
            this.host = host;
        }

        @Override
        public void watchExactAmount(AEKey key) {
            this.watchAmount(new StorageAmountQuery.Exact(key));
        }

        @Override
        public void watchFuzzyAmount(AEKey key, FuzzyMode mode, long stopAfter) {
            this.watchAmount(new StorageAmountQuery.Fuzzy(key, mode));
        }

        @Override
        public void watchTypeAmount(AEStackTypeFilter types, long stopAfter) {
            this.watchAmount(new StorageAmountQuery.Types(new AEStackTypeFilter(types)));
        }

        @Override
        public void clear() {
            if (this.destroyed) {
                return;
            }
            if (group != null) group.remove(this);
            group = null;
            threshold = null;
            generation++;
        }

        @Override
        public void watchThreshold(long threshold) {
            if (group == null || destroyed || closed) return;
            if (this.threshold != null) {
                var previous = group.thresholds.get(this.threshold);
                previous.remove(this);
                if (previous.isEmpty()) group.thresholds.remove(this.threshold);
            } else group.regular.remove(this);
            this.threshold = threshold;
            generation++;
            group.thresholds.computeIfAbsent(threshold, ignored -> new ReferenceOpenHashSet<>()).add(this);
        }

        private void watchAmount(StorageAmountQuery query) {
            if (this.destroyed || closed) {
                return;
            }
            clear();
            group = queryGroups.computeIfAbsent(query, QueryGroup::new);
            group.regular.add(this);
            this.lastAmount = group.aggregate.amount();
            WatchRegistry.this.watcherAdded.run();
        }

        private void destroy() {
            this.clear();
            this.destroyed = true;
        }

    }

    private final class SubscriberList {

        private @Nullable StackWatcher[] watchers = new StackWatcher[0];
        private int size;
        private int used;
        private int tombstones;

        void copyTo(ReferenceOpenHashSet<StackWatcher> target) {
            for (int i = 0; i < used; i++) if (watchers[i] != null) target.add(watchers[i]);
        }

        private void add(StackWatcher watcher) {
            for (int i = 0; i < this.used; i++) {
                StackWatcher current = this.watchers[i];
                if (current == watcher) {
                    return;
                }
                if (current == null) {
                    this.watchers[i] = watcher;
                    this.size++;
                    this.tombstones--;
                    return;
                }
            }

            if (this.used == this.watchers.length) {
                int newLength = this.watchers.length == 0 ? 1 : this.watchers.length * 2;
                StackWatcher[] newWatchers = new StackWatcher[newLength];
                System.arraycopy(this.watchers, 0, newWatchers, 0, this.used);
                this.watchers = newWatchers;
            }
            this.watchers[this.used++] = watcher;
            this.size++;
        }

        private void remove(StackWatcher watcher) {
            for (int i = 0; i < this.used; i++) {
                if (this.watchers[i] == watcher) {
                    this.watchers[i] = null;
                    this.size--;
                    this.tombstones++;
                    if (this.tombstones > this.used / 2) {
                        compact();
                    }
                    return;
                }
            }
        }

        private boolean isEmpty() {
            return this.size == 0;
        }

        private int size() {
            return this.size;
        }

        private void collectNotifications(AEKey key, long amount, List<Runnable> callbacks) {
            for (int i = 0; i < this.used; i++) {
                StackWatcher watcher = this.watchers[i];
                if (watcher != null) {
                    boolean all = this == WatchRegistry.this.watchAll;
                    long generation = all ? watcher.allGeneration : watcher.generations.getOrDefault(key, 0L);
                    callbacks.add(() -> {
                        long current = all ? watcher.allGeneration : watcher.generations.getOrDefault(key, 0L);
                        if (!watcher.destroyed && generation != 0 && generation == current)
                            watcher.notifyHost(key, amount);
                    });
                }
            }
        }

        private boolean contains(StackWatcher watcher) {
            for (int i = 0; i < this.used; i++) if (this.watchers[i] == watcher) return true;
            return false;
        }

        private void compact() {
            if (this.tombstones == 0) {
                return;
            }
            StackWatcher[] compacted = new StackWatcher[this.size];
            int next = 0;
            for (StackWatcher watcher : this.watchers) {
                if (watcher != null) {
                    compacted[next++] = watcher;
                }
            }
            this.watchers = compacted;
            this.used = this.size;
            this.tombstones = 0;
        }
    }

}
