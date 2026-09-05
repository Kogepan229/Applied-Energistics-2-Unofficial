package appeng.api.storage;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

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
    private final ReferenceOpenHashSet<AmountWatcher> amountWatchers = new ReferenceOpenHashSet<>();
    private final AmountIndex amountIndex;
    private final Consumer<AEKey> watchedKeyAdded;
    private final Runnable aggregateWatcherAdded;

    WatchRegistry(AmountIndex amountIndex, Consumer<AEKey> watchedKeyAdded, Runnable aggregateWatcherAdded) {
        this.amountIndex = amountIndex;
        this.watchedKeyAdded = watchedKeyAdded;
        this.aggregateWatcherAdded = aggregateWatcherAdded;
    }

    IStackWatcher createStackWatcher(IStackWatcherHost host) {
        return new StackWatcher(host);
    }

    void destroyStackWatcher(IStackWatcher watcher) {
        if (watcher instanceof StackWatcher stackWatcher) {
            stackWatcher.destroy();
        } else {
            watcher.clear();
        }
    }

    IStorageAmountWatcher createAmountWatcher(IStorageAmountWatcherHost host) {
        return new AmountWatcher(host);
    }

    void destroyAmountWatcher(IStorageAmountWatcher watcher) {
        if (watcher instanceof AmountWatcher amountWatcher) {
            amountWatcher.destroy();
        } else {
            watcher.clear();
        }
    }

    void notifyStackWatchers(AEKey what, long amount) {
        SubscriberList watchers = this.interests.get(what);
        if (watchers != null) {
            watchers.notifyStackHosts(what, amount);
        }
        if (!this.watchAll.isEmpty()) {
            this.watchAll.notifyStackHosts(what, amount);
        }
    }

    boolean hasWatchers() {
        return !this.watchAll.isEmpty() || !this.interests.isEmpty() || !this.amountWatchers.isEmpty();
    }

    boolean hasAmountWatchers() {
        return !this.amountWatchers.isEmpty();
    }

    boolean requiresCompleteIndex() {
        for (AmountWatcher watcher : this.amountWatchers) {
            AmountQuery query = watcher.amountQuery;
            if (query != null && query.requiresCompleteIndex()) {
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
        for (AmountWatcher watcher : this.amountWatchers) {
            AmountQuery query = watcher.amountQuery;
            AEKey key = query == null ? null : query.exactKey();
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
        for (AmountWatcher watcher : this.amountWatchers) {
            AmountQuery query = watcher.amountQuery;
            AEKey key = query == null ? null : query.exactKey();
            if (key != null && !this.interests.containsKey(key)) {
                keys[index++] = key;
            }
        }
        return index;
    }

    void evaluateAmountWatchers(AmountIndex amountIndex) {
        if (this.amountWatchers.isEmpty()) {
            return;
        }

        for (AmountWatcher watcher : new java.util.ArrayList<>(this.amountWatchers)) {
            watcher.evaluateAmount(amountIndex);
        }
    }

    void evaluateExactAmountWatchers(AEKey key, AmountIndex amountIndex) {
        if (this.amountWatchers.isEmpty()) {
            return;
        }

        for (AmountWatcher watcher : new java.util.ArrayList<>(this.amountWatchers)) {
            AmountQuery query = watcher.amountQuery;
            if (query != null && key.equals(query.exactKey())) {
                watcher.evaluateAmount(amountIndex);
            }
        }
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
        private final Set<AEKey> watchedKeys = new HashSet<>();
        private boolean destroyed;

        private StackWatcher(IStackWatcherHost host) {
            this.host = host;
        }

        @Override
        public void watchAll(boolean enabled) {
            if (this.destroyed) {
                return;
            }
            if (enabled) {
                WatchRegistry.this.watchAll.add(this);
            } else {
                WatchRegistry.this.watchAll.remove(this);
            }
        }

        @Override
        public void watch(AEKey key) {
            if (this.destroyed || !this.watchedKeys.add(key)) {
                return;
            }
            WatchRegistry.this.addInterest(key, this);
            WatchRegistry.this.watchedKeyAdded.accept(key);
        }

        @Override
        public void unwatch(AEKey key) {
            if (this.destroyed || !this.watchedKeys.remove(key)) {
                return;
            }
            WatchRegistry.this.removeInterest(key, this);
        }

        @Override
        public void clear() {
            this.watchAll(false);
            Iterator<AEKey> iterator = this.watchedKeys.iterator();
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
        private @Nullable AmountQuery amountQuery;
        private long lastAmount;
        private boolean destroyed;

        private AmountWatcher(IStorageAmountWatcherHost host) {
            this.host = host;
        }

        @Override
        public void watchExactAmount(AEKey key) {
            this.watchAmount(new ExactQuery(key));
        }

        @Override
        public void watchFuzzyAmount(AEKey key, FuzzyMode mode, long stopAfter) {
            this.watchAmount(new FuzzyQuery(key, mode, stopAfter));
        }

        @Override
        public void watchTypeAmount(AEStackTypeFilter types, long stopAfter) {
            this.watchAmount(new TypeQuery(new AEStackTypeFilter(types), stopAfter));
        }

        @Override
        public void clear() {
            if (this.destroyed) {
                return;
            }
            this.amountQuery = null;
            WatchRegistry.this.amountWatchers.remove(this);
        }

        private void watchAmount(AmountQuery query) {
            if (this.destroyed) {
                return;
            }
            this.amountQuery = query;
            this.lastAmount = query.getAmount(WatchRegistry.this.amountIndex);
            WatchRegistry.this.amountWatchers.add(this);
            AEKey exactKey = query.exactKey();
            if (exactKey == null) {
                WatchRegistry.this.aggregateWatcherAdded.run();
            } else {
                WatchRegistry.this.watchedKeyAdded.accept(exactKey);
            }
        }

        private void destroy() {
            this.clear();
            this.destroyed = true;
        }

        private void evaluateAmount(AmountIndex amountIndex) {
            AmountQuery query = this.amountQuery;
            if (this.destroyed || query == null) {
                return;
            }

            long amount = query.getAmount(amountIndex);
            if (amount != this.lastAmount) {
                this.lastAmount = amount;
                this.host.onAmountChange(amount);
            }
        }
    }

    private final class SubscriberList {

        private @Nullable StackWatcher[] watchers = new StackWatcher[0];
        private int size;
        private int used;
        private int tombstones;
        private int notificationDepth;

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
                    if (this.notificationDepth == 0 && this.tombstones > this.used / 2) {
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

        private void notifyStackHosts(AEKey what, long amount) {
            this.notificationDepth++;
            try {
                int length = this.used;
                for (int i = 0; i < length; i++) {
                    StackWatcher watcher = this.watchers[i];
                    if (watcher != null) {
                        watcher.notifyHost(what, amount);
                    }
                }
            } finally {
                this.notificationDepth--;
                if (this.notificationDepth == 0 && this.tombstones > this.used / 2) {
                    compact();
                }
            }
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

    private interface AmountQuery {

        long getAmount(AmountIndex amountIndex);

        boolean requiresCompleteIndex();

        @Nullable
        AEKey exactKey();
    }

    private static final class ExactQuery implements AmountQuery {

        private final AEKey key;

        private ExactQuery(AEKey key) {
            this.key = key;
        }

        @Override
        public long getAmount(AmountIndex amountIndex) {
            return amountIndex.getAmount(this.key);
        }

        @Override
        public boolean requiresCompleteIndex() {
            return false;
        }

        @Override
        public AEKey exactKey() {
            return this.key;
        }
    }

    private static final class FuzzyQuery implements AmountQuery {

        private final AEKey key;
        private final FuzzyMode mode;
        private final long stopAfter;

        private FuzzyQuery(AEKey key, FuzzyMode mode, long stopAfter) {
            this.key = key;
            this.mode = mode;
            this.stopAfter = stopAfter;
        }

        @Override
        public long getAmount(AmountIndex amountIndex) {
            return amountIndex.getFuzzyAmount(this.key, this.mode, this.stopAfter);
        }

        @Override
        public boolean requiresCompleteIndex() {
            return true;
        }

        @Override
        public @Nullable AEKey exactKey() {
            return null;
        }
    }

    private static final class TypeQuery implements AmountQuery {

        private final AEStackTypeFilter types;
        private final long stopAfter;

        private TypeQuery(AEStackTypeFilter types, long stopAfter) {
            this.types = types;
            this.stopAfter = stopAfter;
        }

        @Override
        public long getAmount(AmountIndex amountIndex) {
            return amountIndex.getTypeAmount(this.types, this.stopAfter);
        }

        @Override
        public boolean requiresCompleteIndex() {
            return true;
        }

        @Override
        public @Nullable AEKey exactKey() {
            return null;
        }
    }
}
