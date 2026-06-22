package appeng.api.storage;

import java.util.ArrayDeque;
import java.util.Objects;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.networking.storage.IStorageAmountWatcher;
import appeng.api.networking.storage.IStorageAmountWatcherHost;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.core.AELog;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageAmountQueryContext;
import appeng.util.AEStackTypeFilter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;

@NullMarked
public class StorageMonitor implements MEStorage, StorageChangeListener {

    private final AmountIndexedStorage storage;
    private final AmountIndex amountIndex = new AmountIndex();
    private final DirtyAccumulator dirty = new DirtyAccumulator();
    private final StorageAmountQueryContext amountQueryContext = new StorageAmountQueryContext();
    private final WatchRegistry watchRegistry = new WatchRegistry(
            this.amountIndex,
            this::markWatchedKeyDirty,
            this::markWatchedKeysDirty);
    private final StorageMonitorStats stats = new StorageMonitorStats();
    private final ArrayDeque<WatcherUpdate> pendingWatcherUpdates = new ArrayDeque<>();
    private AEKey[] watchedKeyBuffer = new AEKey[0];
    private int storageMutationDepth;
    private boolean receivedChangeDuringMutation;
    private boolean flushingPendingChanges;
    private boolean deliveringWatcherUpdates;
    private boolean evaluatingAmountWatchers;
    private boolean amountWatchersDirty;

    public StorageMonitor(AmountIndexedStorage storage) {
        this.storage = Objects.requireNonNull(storage, "storage");
        recordFullDirty(StorageFullChangeReason.INITIAL_CACHE, sourceName(storage));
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

    public KeyCounter getCachedStacks() {
        flushPendingChanges(true);
        return this.amountIndex.getCachedStacks();
    }

    public long getStoredAmount(AEKey key) {
        flushPendingKeyChanges(key);
        return this.amountIndex.getAmount(key);
    }

    public long getFuzzyStoredAmount(AEKey key, FuzzyMode mode, long stopAfter) {
        flushPendingChanges(true);
        return this.amountIndex.getFuzzyAmount(key, mode, stopAfter);
    }

    public long getTypeStoredAmount(AEStackTypeFilter types, long stopAfter) {
        flushPendingChanges(true);
        return this.amountIndex.getTypeAmount(types, stopAfter);
    }

    public void forEachStoredCandidate(StorageCandidateQuery query, StoredCandidateSink sink) {
        flushPendingChanges(true);
        this.amountIndex.forEachCandidate(query, sink);
    }

    public void onTick() {
        if (!this.hasWatchers()) {
            return;
        }
        flushPendingChanges(false);
    }

    public void invalidateCache() {
        onFullChange(StorageFullChangeReason.EXPLICIT_INVALIDATION, "StorageMonitor.invalidateCache");
    }

    public void updateCachedStacks() {
        this.dirty.setFullDirty(false);
        this.dirty.setWatchedKeysDirty(false);
        this.dirty.clearPendingKeyChanges();
        this.amountIndex.rebuildFrom(this.storage, this::postWatcherUpdate, this.stats);
        this.amountWatchersDirty = true;
        if (!this.flushingPendingChanges) {
            deliverWatcherUpdates();
            evaluateAmountWatchers();
        }
    }

    private void flushPendingChanges(boolean requireCompleteList) {
        if (this.flushingPendingChanges || this.deliveringWatcherUpdates || this.evaluatingAmountWatchers) {
            return;
        }
        this.flushingPendingChanges = true;
        try {
            if (this.dirty.isFullDirty()) {
                flushFullDirty(requireCompleteList);
            } else if (this.dirty.hasDirtyKeys()) {
                flushDirtyKeys();
                if (this.dirty.isFullDirty()) {
                    flushFullDirty(requireCompleteList);
                } else if (this.dirty.hasExactDeltas()) {
                    flushExactDeltas();
                }
            } else if (this.dirty.hasExactDeltas()) {
                flushExactDeltas();
            }
        } finally {
            this.flushingPendingChanges = false;
        }
        deliverWatcherUpdates();
        evaluateAmountWatchers();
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
            this.dirty.setWatchedKeysDirty(false);
            return true;
        }

        ensureWatchedKeyBufferCapacity(watchedKeyCount);
        int copiedKeyCount = this.watchRegistry.copyWatchedKeysTo(this.watchedKeyBuffer);
        this.stats.startDirtyKeyFlush(copiedKeyCount);
        for (int i = 0; i < copiedKeyCount; i++) {
            AEKey key = this.watchedKeyBuffer[i];
            long oldAmount = this.amountIndex.getAmount(key);
            long newAmount = this.amountIndex.updateAmount(key, resolveStoredAmount(key));
            if (oldAmount != newAmount) {
                this.stats.recordDirtyKeyChanged();
                this.amountWatchersDirty = true;
                postWatcherUpdate(key, newAmount);
            }
            this.watchedKeyBuffer[i] = null;
        }

        this.dirty.setWatchedKeysDirty(false);
        return true;
    }

    private void ensureWatchedKeyBufferCapacity(int watchedKeyCount) {
        if (this.watchedKeyBuffer.length < watchedKeyCount) {
            this.watchedKeyBuffer = new AEKey[watchedKeyCount];
        }
    }

    private void flushDirtyKeys() {
        this.stats.startDirtyKeyFlush(this.dirty.dirtyKeys().size());
        for (AEKey key : this.dirty.dirtyKeys()) {
            long oldAmount = this.amountIndex.getAmount(key);
            long newAmount = this.amountIndex.updateAmount(key, resolveStoredAmount(key));
            if (oldAmount != newAmount) {
                this.stats.recordDirtyKeyChanged();
                this.amountWatchersDirty = true;
                postWatcherUpdate(key, newAmount);
            }
        }
        this.dirty.dirtyKeys().clear();
    }

    private void flushExactDeltas() {
        Object2LongMap<AEKey> exactDeltas = this.dirty.drainExactDeltas();
        int pendingKeyCount = exactDeltas.size();
        int changedKeyCount = 0;
        try {
            var iterator = Object2LongMaps.fastIterator(exactDeltas);
            while (iterator.hasNext()) {
                Object2LongMap.Entry<AEKey> entry = iterator.next();
                AEKey key = entry.getKey();
                long oldAmount = this.amountIndex.getAmount(key);
                long newAmount = this.amountIndex.updateAmount(key, oldAmount + entry.getLongValue());
                if (oldAmount != newAmount) {
                    changedKeyCount++;
                    this.amountWatchersDirty = true;
                    postWatcherUpdate(key, newAmount);
                }
            }
        } finally {
            this.dirty.finishDrainedExactDeltas(exactDeltas);
        }
        this.stats.recordExactFlush(pendingKeyCount, changedKeyCount);
    }

    private void flushPendingKeyChanges(AEKey key) {
        if (this.flushingPendingChanges || this.deliveringWatcherUpdates || this.evaluatingAmountWatchers) {
            return;
        }

        boolean keyChanged = false;
        this.flushingPendingChanges = true;
        try {
            if (this.dirty.isFullDirty()) {
                keyChanged |= updateKeyFromStorage(key);
            } else if (this.dirty.removeDirtyKey(key)) {
                keyChanged |= updateKeyFromStorage(key);
            }

            long delta = this.dirty.removeExactDelta(key);
            if (delta != 0) {
                long oldAmount = this.amountIndex.getAmount(key);
                long newAmount = this.amountIndex.updateAmount(key, oldAmount + delta);
                if (oldAmount != newAmount) {
                    keyChanged = true;
                    postWatcherUpdate(key, newAmount);
                }
            }
        } finally {
            this.flushingPendingChanges = false;
        }

        deliverWatcherUpdates();
        if (keyChanged && this.watchRegistry.hasAmountWatchers()) {
            if (this.dirty.isFullDirty() && this.watchRegistry.requiresCompleteIndex()) {
                this.evaluatingAmountWatchers = true;
                try {
                    this.watchRegistry.evaluateExactAmountWatchers(key, this.amountIndex);
                } finally {
                    this.evaluatingAmountWatchers = false;
                }
            } else {
                this.amountWatchersDirty = true;
                evaluateAmountWatchers();
            }
        }
    }

    private boolean updateKeyFromStorage(AEKey key) {
        long oldAmount = this.amountIndex.getAmount(key);
        long newAmount = this.amountIndex.updateAmount(key, resolveStoredAmount(key));
        if (oldAmount == newAmount) {
            return false;
        }
        postWatcherUpdate(key, newAmount);
        return true;
    }

    private long resolveStoredAmount(AEKey key) {
        if (this.storage instanceof NetworkStorage networkStorage) {
            this.amountQueryContext.reset();
            return networkStorage.getStoredAmount(key, this.amountQueryContext);
        }
        return this.storage.getStoredAmount(key);
    }

    private void postWatcherUpdate(AEKey what, long newAmount) {
        this.pendingWatcherUpdates.add(new WatcherUpdate(what, newAmount));
    }

    private void deliverWatcherUpdates() {
        if (this.deliveringWatcherUpdates) {
            return;
        }
        this.deliveringWatcherUpdates = true;
        try {
            WatcherUpdate update;
            while ((update = this.pendingWatcherUpdates.poll()) != null) {
                this.watchRegistry.notifyStackWatchers(update.what, update.amount);
            }
        } finally {
            this.deliveringWatcherUpdates = false;
        }
    }

    private void evaluateAmountWatchers() {
        if (this.evaluatingAmountWatchers || !this.amountWatchersDirty || !this.watchRegistry.hasAmountWatchers()) {
            return;
        }
        this.evaluatingAmountWatchers = true;
        try {
            this.amountWatchersDirty = false;
            this.watchRegistry.evaluateAmountWatchers(this.amountIndex);
        } finally {
            this.evaluatingAmountWatchers = false;
        }
    }

    private boolean hasWatchers() {
        return this.watchRegistry.hasWatchers();
    }

    public boolean hasActiveStoragePollConsumers() {
        return hasWatchers();
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        boolean previousReceivedChange = this.receivedChangeDuringMutation;
        this.receivedChangeDuringMutation = false;
        long before = getIndexedAmount(what, mode);
        this.storageMutationDepth++;
        long inserted;
        try {
            inserted = this.storage.insert(what, amount, mode, source);
        } finally {
            this.storageMutationDepth--;
        }
        if (inserted > 0 && mode == Actionable.MODULATE && !this.receivedChangeDuringMutation) {
            recordUnreportedMutation(what, before);
        }
        this.receivedChangeDuringMutation = previousReceivedChange || this.receivedChangeDuringMutation;
        return inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        boolean previousReceivedChange = this.receivedChangeDuringMutation;
        this.receivedChangeDuringMutation = false;
        long before = getIndexedAmount(what, mode);
        this.storageMutationDepth++;
        long extracted;
        try {
            extracted = this.storage.extract(what, amount, mode, source);
        } finally {
            this.storageMutationDepth--;
        }
        if (extracted > 0 && mode == Actionable.MODULATE && !this.receivedChangeDuringMutation) {
            recordUnreportedMutation(what, before);
        }
        this.receivedChangeDuringMutation = previousReceivedChange || this.receivedChangeDuringMutation;
        return extracted;
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        out.addAll(getCachedStacks());
    }

    @Override
    public IChatComponent getDescription() {
        return this.storage.getDescription();
    }

    @Override
    public void onExactChange(AEKey key, long delta) {
        if (this.storageMutationDepth > 0) {
            this.receivedChangeDuringMutation = true;
        }
        recordExactChange(key, delta);
    }

    @Override
    public void onDirtyKey(AEKey key) {
        if (this.storageMutationDepth > 0) {
            this.receivedChangeDuringMutation = true;
        }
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
        this.dirty.recordExactChange(key, delta);
    }

    private void recordDirtyKey(AEKey key) {
        this.dirty.recordDirtyKey(key);
    }

    private void markWatchedKeyDirty(AEKey key) {
        markWatchedKeysDirty();
    }

    private void markWatchedKeysDirty() {
        this.dirty.markWatchedKeyDirty();
    }

    private long getIndexedAmount(AEKey key, Actionable mode) {
        if (mode == Actionable.MODULATE) {
            return this.storage.getStoredAmount(key);
        }
        return 0;
    }

    private void recordUnreportedMutation(AEKey key, long before) {
        recordExactChange(key, this.storage.getStoredAmount(key) - before);
    }

    private void recordFullDirty(StorageFullChangeReason reason, String source) {
        this.stats.recordFullDirty(reason, source);
        this.dirty.recordFullDirty();
        if (AELog.isDebugLogEnabled()) {
            AELog.info("StorageMonitor full dirty: reason=%s source=%s", reason, source);
        }
    }

    private static String sourceName(Object source) {
        return source == null ? "" : source.getClass().getName();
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
        return this.dirty.exactDeltas().size();
    }

    public int getPendingDirtyKeyCount() {
        return this.dirty.dirtyKeys().size();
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

    private static final class WatcherUpdate {

        private final AEKey what;
        private final long amount;

        private WatcherUpdate(AEKey what, long amount) {
            this.what = what;
            this.amount = amount;
        }
    }
}
