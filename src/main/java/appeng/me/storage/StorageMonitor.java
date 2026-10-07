package appeng.me.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.NullMarked;

import appeng.api.config.FuzzyMode;
import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.networking.storage.IStorageAmountWatcher;
import appeng.api.networking.storage.IStorageAmountWatcherHost;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyTypeFilter;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.StorageCandidateQuery;
import appeng.api.storage.StorageChangeListener;
import appeng.api.storage.StorageFullChangeReason;
import appeng.core.AELog;
import it.unimi.dsi.fastutil.objects.Object2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;

/** Maintains network quantity indexes and publishes changes to watchers. Transfers belong to NetworkStorage. */
@NullMarked
public class StorageMonitor implements StorageChangeListener {

    private final NetworkStorage storage;
    private final AmountIndex amountIndex = new AmountIndex();
    private final DirtyAccumulator dirty = new DirtyAccumulator();
    private final WatchRegistry watchRegistry = new WatchRegistry(
            this.amountIndex.getQueryIndex(),
            this::markWatchedKeysDirty);
    private final StorageMonitorStats stats = new StorageMonitorStats();
    private final Object2LongLinkedOpenHashMap<AEKey> pendingAmounts = new Object2LongLinkedOpenHashMap<>();
    private List<Runnable> publication = Collections.emptyList();
    private AEKey[] watchedKeyBuffer = new AEKey[0];
    private boolean flushingPendingChanges;

    public StorageMonitor(NetworkStorage storage) {
        this.storage = Objects.requireNonNull(storage, "storage");
        storage.attachReadMonitor(this);
        storage.addChangeListener(this);
        recordFullDirty(StorageFullChangeReason.INITIAL_CACHE, storage.getClass().getName());
    }

    public void close() {
        this.watchRegistry.close();
        this.publication = Collections.emptyList();
        this.pendingAmounts.clear();
        storage.detachReadMonitor(this);
        storage.removeChangeListener(this);
        StorageUpdateCoordinator.cancelPublication(this);
    }

    public IStackWatcher createStackWatcher(IStackWatcherHost host) {
        return this.watchRegistry.createStackWatcher(host);
    }

    public void destroyStackWatcher(IStackWatcher watcher) {
        this.watchRegistry.destroyStackWatcher(watcher);
    }

    public IStorageAmountWatcher createAmountWatcher(IStorageAmountWatcherHost host) {
        return this.watchRegistry.createAmountWatcher(host);
    }

    public void destroyAmountWatcher(IStorageAmountWatcher watcher) {
        this.watchRegistry.destroyAmountWatcher(watcher);
    }

    public long readAmount(AEKey key) {
        flushPendingKeyChanges(key);
        return this.amountIndex.getAmount(key);
    }

    public long getFuzzyStoredAmount(AEKey key, FuzzyMode mode, long stopAfter) {
        flushPendingChanges(true);
        return this.amountIndex.getFuzzyAmount(key, mode, stopAfter);
    }

    public long getTypeStoredAmount(AEKeyTypeFilter types, long stopAfter) {
        flushPendingChanges(true);
        return this.amountIndex.getTypeAmount(types, stopAfter);
    }

    public void forEachStoredCandidate(StorageCandidateQuery query, AmountVisitor sink) {
        flushPendingChanges(true);
        this.amountIndex.forEachCandidate(query, sink);
    }

    public void invalidateCache() {
        onFullChange(StorageFullChangeReason.EXPLICIT_INVALIDATION, "StorageMonitor.invalidateCache");
    }

    public void updateCachedStacks() {
        this.dirty.beginFullRebuild();
        this.amountIndex.rebuildFrom(this.storage, this::postWatcherUpdate, this.stats);
    }

    private void flushPendingChanges(boolean requireCompleteList) {
        StorageUpdateCoordinator.flush();
        if (this.flushingPendingChanges) {
            return;
        }
        this.flushingPendingChanges = true;
        try {
            if (this.dirty.isFullDirty()) {
                flushFullDirty(requireCompleteList);
                return;
            }
            if (this.dirty.hasDirtyKeys()) {
                flushDirtyKeys();
            }
            // Reading dirty keys may invalidate the complete index.
            if (this.dirty.isFullDirty()) {
                flushFullDirty(requireCompleteList);
            } else if (this.dirty.hasExactDeltas()) {
                flushExactDeltas();
            }
        } finally {
            this.flushingPendingChanges = false;
        }
    }

    private void flushFullDirty(boolean requireCompleteList) {
        if (!requireCompleteList && flushWatchedKeysIfPossible()) {
            return;
        }
        updateCachedStacks();
    }

    private boolean flushWatchedKeysIfPossible() {
        if (!this.dirty.areWatchedKeysDirty()) {
            return true;
        }
        if (this.watchRegistry.requiresCompleteIndex() || this.watchRegistry.hasWatchAllWatchers()) {
            return false;
        }

        int watchedKeyCount = this.watchRegistry.getWatchedKeyCount();
        if (watchedKeyCount == 0) {
            this.dirty.finishWatchedKeyRefresh();
            return true;
        }

        ensureWatchedKeyBufferCapacity(watchedKeyCount);
        int copiedKeyCount = this.watchRegistry.copyWatchedKeysTo(this.watchedKeyBuffer);
        this.stats.startDirtyKeyFlush(copiedKeyCount);
        for (int i = 0; i < copiedKeyCount; i++) {
            AEKey key = this.watchedKeyBuffer[i];
            if (updateKeyFromStorage(key)) {
                this.stats.recordDirtyKeyChanged();
            }
            this.watchedKeyBuffer[i] = null;
        }

        this.dirty.finishWatchedKeyRefresh();
        return true;
    }

    private void ensureWatchedKeyBufferCapacity(int watchedKeyCount) {
        if (this.watchedKeyBuffer.length < watchedKeyCount) {
            this.watchedKeyBuffer = new AEKey[watchedKeyCount];
        }
    }

    private void flushDirtyKeys() {
        this.stats.startDirtyKeyFlush(this.dirty.pendingDirtyKeyCount());
        for (AEKey key : this.dirty.pendingDirtyKeys()) {
            if (updateKeyFromStorage(key)) {
                this.stats.recordDirtyKeyChanged();
            }
        }
        this.dirty.finishDirtyKeyFlush();
    }

    private void flushExactDeltas() {
        Object2LongMap<AEKey> exactDeltas = this.dirty.drainExactDeltas();
        int pendingKeyCount = exactDeltas.size();
        int changedKeyCount = 0;
        try {
            var iterator = Object2LongMaps.fastIterator(exactDeltas);
            while (iterator.hasNext()) {
                Object2LongMap.Entry<AEKey> entry = iterator.next();
                long delta = entry.getLongValue();
                if (delta == 0) {
                    continue;
                }
                AEKey key = entry.getKey();
                long oldAmount = this.amountIndex.getAmount(key);
                if (updateIndexedAmount(key, oldAmount, oldAmount + delta)) {
                    changedKeyCount++;
                }
            }
        } finally {
            this.dirty.finishDrainedExactDeltas();
        }
        this.stats.recordExactFlush(pendingKeyCount, changedKeyCount);
    }

    private void flushPendingKeyChanges(AEKey key) {
        StorageUpdateCoordinator.flush();
        if (this.flushingPendingChanges) {
            return;
        }

        this.flushingPendingChanges = true;
        try {
            if (this.dirty.isFullDirty()) {
                updateKeyFromStorage(key);
            } else if (this.dirty.removeDirtyKey(key)) {
                updateKeyFromStorage(key);
            }

            long delta = this.dirty.removeExactDelta(key);
            if (delta != 0) {
                long oldAmount = this.amountIndex.getAmount(key);
                updateIndexedAmount(key, oldAmount, oldAmount + delta);
            }
        } finally {
            this.flushingPendingChanges = false;
        }
    }

    private boolean updateKeyFromStorage(AEKey key) {
        long oldAmount = this.amountIndex.getAmount(key);
        return updateIndexedAmount(key, oldAmount, this.storage.readAmount(key));
    }

    private boolean updateIndexedAmount(AEKey key, long oldAmount, long amount) {
        long newAmount = this.amountIndex.updateAmount(key, amount);
        if (oldAmount == newAmount) {
            return false;
        }
        postWatcherUpdate(key, newAmount);
        return true;
    }

    private void postWatcherUpdate(AEKey what, long newAmount) {
        this.pendingAmounts.put(what, newAmount);
        StorageUpdateCoordinator.schedulePublication(this);
    }

    public void preparePublication() {
        flushPendingChanges(false);
        List<Runnable> callbacks = new ArrayList<>();
        // Collection only freezes callbacks; it must not invoke subscribers while this map is being traversed.
        var updates = this.pendingAmounts.object2LongEntrySet().fastIterator();
        while (updates.hasNext()) {
            var update = updates.next();
            this.watchRegistry.collectStackNotifications(update.getKey(), update.getLongValue(), callbacks);
        }
        this.pendingAmounts.clear();
        if (this.watchRegistry.hasAmountWatchers()) {
            this.watchRegistry.collectAmountNotifications(callbacks);
        }
        this.publication = callbacks;
    }

    public void publishChanges() {
        List<Runnable> callbacks = this.publication;
        this.publication = Collections.emptyList();
        for (Runnable callback : callbacks) callback.run();
    }

    @Override
    public void onExactChange(AEKey key, long delta) {
        recordExactChange(key, delta);
    }

    @Override
    public void onDirtyKey(AEKey key) {
        recordDirtyKey(key);
    }

    @Override
    public void onFullChange() {
        onFullChange(StorageFullChangeReason.UNSPECIFIED, "StorageChangeListener.onFullChange");
    }

    @Override
    public void onFullChange(StorageFullChangeReason reason, String source) {
        recordFullDirty(reason, source);
    }

    private void recordExactChange(AEKey key, long delta) {
        StorageUpdateCoordinator.schedulePublication(this);
        this.dirty.recordExactChange(key, delta);
    }

    private void recordDirtyKey(AEKey key) {
        StorageUpdateCoordinator.schedulePublication(this);
        this.dirty.recordDirtyKey(key);
    }

    private void markWatchedKeysDirty() {
        StorageUpdateCoordinator.schedulePublication(this);
        this.dirty.markWatchedKeysDirty();
    }

    private void recordFullDirty(StorageFullChangeReason reason, String source) {
        StorageUpdateCoordinator.schedulePublication(this);
        this.stats.recordFullDirty(reason, source);
        this.dirty.recordFullDirty();
        if (AELog.isDebugLogEnabled()) {
            AELog.info("StorageMonitor full dirty: reason=%s source=%s", reason, source);
        }
    }

    public long getFullRebuildCount() {
        return this.stats.fullRebuildCount;
    }

    public long getFullDirtyCount(StorageFullChangeReason reason) {
        return this.stats.getFullDirtyCount(reason);
    }

    public StorageFullChangeReason getLastFullDirtyReason() {
        return this.stats.lastFullDirtyReason;
    }

    public String getLastFullDirtySource() {
        return this.stats.lastFullDirtySource;
    }

    public long getExactFlushCount() {
        return this.stats.exactFlushCount;
    }

    public int getKeyedWatcherCount() {
        return this.watchRegistry.getKeyedWatcherCount();
    }

    public int getWatchAllWatcherCount() {
        return this.watchRegistry.getWatchAllWatcherCount();
    }

    public int getWatchedKeyCount() {
        return this.watchRegistry.getWatchedKeyCount();
    }

    public int getPendingExactDeltaKeyCount() {
        return this.dirty.pendingExactDeltaCount();
    }

    public int getPendingDirtyKeyCount() {
        return this.dirty.pendingDirtyKeyCount();
    }

    public int getLastFullRebuildKeyCount() {
        return this.stats.lastFullRebuildKeyCount;
    }

    public int getLastExactFlushChangedKeyCount() {
        return this.stats.lastExactFlushChangedKeyCount;
    }

    public int getLastExactFlushPendingKeyCount() {
        return this.stats.lastExactFlushPendingKeyCount;
    }

    public int getLastDirtyKeyFlushChangedKeyCount() {
        return this.stats.lastDirtyKeyFlushChangedKeyCount;
    }

    public int getLastDirtyKeyFlushPendingKeyCount() {
        return this.stats.lastDirtyKeyFlushPendingKeyCount;
    }

}
