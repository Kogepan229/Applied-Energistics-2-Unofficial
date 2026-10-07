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
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

/**
 * Maintains network quantity indexes and publishes changes to watchers. Transfers belong to NetworkStorage.
 * <p>
 * Exact changes arrive already coalesced per storage commit and are applied to the index immediately; only keys that
 * must be reread and complete invalidations are deferred until the next read or publication.
 */
@NullMarked
public class StorageMonitor implements StorageChangeListener {

    /** Server ticks without a complete-index use before an index no watcher needs is released. */
    static final int RELEASE_AFTER_IDLE_TICKS = 1200;

    private final NetworkStorage storage;
    private final AmountIndex amountIndex = new AmountIndex();
    private final WatchRegistry watchRegistry = new WatchRegistry(
            this.amountIndex.getQueryIndex(),
            this::markWatchedKeysDirty);
    private final StorageMonitorStats stats = new StorageMonitorStats();
    private final Object2LongLinkedOpenHashMap<AEKey> pendingAmounts = new Object2LongLinkedOpenHashMap<>();
    // Keys whose index amount must be reread. A dirty key supersedes exact changes until it is reread.
    private final ObjectOpenHashSet<AEKey> dirtyKeys = new ObjectOpenHashSet<>();
    private List<Runnable> publication = Collections.emptyList();
    private AEKey[] keyBuffer = new AEKey[0];
    /** The index is not complete; only watched keys may hold valid amounts. */
    private boolean fullDirty = true;
    /** Watched keys may be stale while the index is not complete. */
    private boolean watchedKeysDirty = true;
    private boolean rebuilding;
    private boolean flushingPendingChanges;
    private int idleTicks;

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
        // Consume existing changes before rebuilding; changes reported during the rebuild are reread afterwards.
        this.fullDirty = false;
        this.watchedKeysDirty = false;
        this.dirtyKeys.clear();
        this.rebuilding = true;
        try {
            this.amountIndex.rebuildFrom(this.storage, this::postWatcherUpdate, this.stats);
        } finally {
            this.rebuilding = false;
        }
    }

    /**
     * Whether this monitor holds a complete index, which stays valid only while the network view reports every changed
     * key.
     */
    boolean needsCompleteView() {
        return !this.fullDirty;
    }

    /** Releases the complete index once nothing has used it for a while and no watcher depends on it. */
    public void tick() {
        if (this.fullDirty || requiresCompleteIndex()
                || this.watchRegistry.getWatchedKeyCount() >= InventoryView.MAX_TRACKED_KEYS) {
            this.idleTicks = 0;
            return;
        }
        if (++this.idleTicks < RELEASE_AFTER_IDLE_TICKS) return;
        this.idleTicks = 0;
        int count = copyWatchedKeys();
        this.amountIndex.retainOnly(this.keyBuffer, count);
        java.util.Arrays.fill(this.keyBuffer, 0, count, null);
        // Watched keys are reread so that the network view tracks them again before it is released.
        this.fullDirty = true;
        this.watchedKeysDirty = true;
        this.dirtyKeys.clear();
        StorageUpdateCoordinator.schedulePublication(this);
    }

    private boolean requiresCompleteIndex() {
        return this.watchRegistry.requiresCompleteIndex() || this.watchRegistry.hasWatchAllWatchers();
    }

    private void flushPendingChanges(boolean requireCompleteList) {
        StorageUpdateCoordinator.flush();
        if (requireCompleteList) this.idleTicks = 0;
        if (this.flushingPendingChanges) {
            return;
        }
        this.flushingPendingChanges = true;
        try {
            if (!this.fullDirty && !this.dirtyKeys.isEmpty()) {
                flushDirtyKeys();
            }
            // Reading dirty keys may invalidate the complete index.
            if (this.fullDirty) {
                flushFullDirty(requireCompleteList);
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
        if (!this.watchedKeysDirty) {
            return true;
        }
        if (requiresCompleteIndex()) {
            return false;
        }

        int watchedKeyCount = copyWatchedKeys();
        this.stats.startDirtyKeyFlush(watchedKeyCount);
        for (int i = 0; i < watchedKeyCount; i++) {
            if (updateKeyFromStorage(this.keyBuffer[i])) {
                this.stats.recordDirtyKeyChanged();
            }
            this.keyBuffer[i] = null;
        }

        // Refreshing watched keys does not make the complete index valid.
        this.watchedKeysDirty = false;
        return true;
    }

    private int copyWatchedKeys() {
        int watchedKeyCount = this.watchRegistry.getWatchedKeyCount();
        ensureKeyBufferCapacity(watchedKeyCount);
        return this.watchRegistry.copyWatchedKeysTo(this.keyBuffer);
    }

    private void ensureKeyBufferCapacity(int keyCount) {
        if (this.keyBuffer.length < keyCount) {
            this.keyBuffer = new AEKey[keyCount];
        }
    }

    private void flushDirtyKeys() {
        int count = this.dirtyKeys.size();
        ensureKeyBufferCapacity(count);
        this.dirtyKeys.toArray(this.keyBuffer);
        this.stats.startDirtyKeyFlush(count);
        // Keys stay dirty while they are reread, so exact changes reported by the read do not apply twice.
        for (int i = 0; i < count; i++) {
            AEKey key = this.keyBuffer[i];
            this.keyBuffer[i] = null;
            // A full invalidation during a read supersedes the remaining keys.
            if (this.fullDirty) continue;
            if (updateKeyFromStorage(key)) {
                this.stats.recordDirtyKeyChanged();
            }
            this.dirtyKeys.remove(key);
        }
    }

    private void flushPendingKeyChanges(AEKey key) {
        StorageUpdateCoordinator.flush();
        if (this.flushingPendingChanges) {
            return;
        }

        this.flushingPendingChanges = true;
        try {
            if (this.fullDirty || this.dirtyKeys.contains(key)) {
                updateKeyFromStorage(key);
                this.dirtyKeys.remove(key);
            }
        } finally {
            this.flushingPendingChanges = false;
        }
    }

    private boolean updateKeyFromStorage(AEKey key) {
        // Read first: the read may deliver exact changes, and the read amount is authoritative.
        long amount = this.storage.readAmount(key);
        return updateIndexedAmount(key, this.amountIndex.getAmount(key), amount);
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
        if (delta == 0) return;
        if (this.fullDirty) {
            markWatchedKeysDirty();
        } else if (this.rebuilding) {
            // The rebuild's scan may or may not include this change; reread the key afterwards.
            recordDirtyKey(key);
        } else if (!this.dirtyKeys.contains(key)) {
            long oldAmount = this.amountIndex.getAmount(key);
            if (updateIndexedAmount(key, oldAmount, oldAmount + delta)) {
                this.stats.recordExactChange();
            }
        }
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

    private void recordDirtyKey(AEKey key) {
        StorageUpdateCoordinator.schedulePublication(this);
        if (this.fullDirty) {
            markWatchedKeysDirty();
            return;
        }
        this.dirtyKeys.add(key);
    }

    private void markWatchedKeysDirty() {
        StorageUpdateCoordinator.schedulePublication(this);
        this.watchedKeysDirty = true;
    }

    private void recordFullDirty(StorageFullChangeReason reason, String source) {
        StorageUpdateCoordinator.schedulePublication(this);
        this.stats.recordFullDirty(reason, source);
        this.fullDirty = true;
        this.watchedKeysDirty = true;
        // Rereading every key supersedes per-key work. A flush in progress iterates a copy and stops early.
        this.dirtyKeys.clear();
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

    /** Exact changes that altered the index. Each is one key's coalesced change from one storage commit. */
    public long getExactChangeCount() {
        return this.stats.exactChangeCount;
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

    public int getPendingDirtyKeyCount() {
        return this.dirtyKeys.size();
    }

    public int getLastFullRebuildKeyCount() {
        return this.stats.lastFullRebuildKeyCount;
    }

    public int getLastDirtyKeyFlushChangedKeyCount() {
        return this.stats.lastDirtyKeyFlushChangedKeyCount;
    }

    public int getLastDirtyKeyFlushPendingKeyCount() {
        return this.stats.lastDirtyKeyFlushPendingKeyCount;
    }

}
