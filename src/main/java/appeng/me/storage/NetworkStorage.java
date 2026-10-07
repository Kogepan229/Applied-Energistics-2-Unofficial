package appeng.me.storage;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import com.google.common.base.Preconditions;

import appeng.api.networking.IGrid;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.AbstractRoutedStorage;
import appeng.api.storage.AmountConsumer;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeListener;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.StorageFullChangeReason;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.Subscription;
import appeng.api.storage.TransferContext;
import it.unimi.dsi.fastutil.objects.Object2LongLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

@NullMarked
public class NetworkStorage extends AbstractRoutedStorage implements appeng.api.storage.StorageNetwork {

    private static final Comparator<Integer> PRIORITY_SORTER = (left, right) -> Integer.compare(right, left);
    private static final NotificationDispatcher NOTIFICATION_DISPATCHER = new NotificationDispatcher();

    private final NavigableMap<Integer, List<MountedStorage>> priorityInventory = new TreeMap<>(PRIORITY_SORTER);
    private final List<QueuedOperation> queuedOperations = new ArrayList<>();
    private final IGrid grid;
    private final LocalInventory localInventory = new LocalInventory(this);
    private final InventoryView inventoryView = new InventoryView(this);
    private final ReferenceOpenHashSet<StorageMonitor> readMonitors = new ReferenceOpenHashSet<>();
    private boolean mountsInUse;
    private long nextMountOrder;
    @Nullable
    private StorageMountOrder mountOrder;

    private final ListenerList<StorageChangeListener> changeListeners = new ListenerList<>();
    private @Nullable ListenerList<StorageChangeListener> sourceListeners;
    private @Nullable StorageConnection storageAccess;

    public StorageConnection getStorageAccess() {
        if (storageAccess == null) storageAccess = new NetworkStorageEndpoint(this);
        return storageAccess;
    }

    void addSourceListener(StorageChangeListener listener) {
        if (sourceListeners == null) sourceListeners = new ListenerList<>();
        sourceListeners.add(listener);
    }

    void removeSourceListener(StorageChangeListener listener) {
        if (sourceListeners == null) return;
        sourceListeners.remove(listener);
        if (sourceListeners.isEmpty()) sourceListeners = null;
    }

    private void sourceKeyChanged(AEKey key) {
        if (sourceListeners != null) sourceListeners.notifyEach(listener -> listener.onDirtyKey(key));
    }

    private void sourceTopologyChanged() {
        if (sourceListeners != null) sourceListeners.notifyEach(StorageChangeListener::onFullChange);
    }

    private final TransferRouter router = new TransferRouter(this);

    /** Resolve only identities issued by AE2; addon implementations are not supported. */
    public static @Nullable NetworkStorage resolve(appeng.api.storage.@Nullable StorageNetwork identity) {
        if (identity == null) return null;
        if (identity instanceof NetworkStorage network) return network;
        throw new IllegalArgumentException("Storage network identities must be obtained from AE2");
    }

    public NetworkStorage(IGrid grid) {
        this.grid = Objects.requireNonNull(grid, "grid");
    }

    LocalInventory localInventory() {
        return this.localInventory;
    }

    boolean isInUse() {
        return this.mountsInUse;
    }

    void viewAmountChanged(AEKey key, long delta) {
        NOTIFICATION_DISPATCHER.enqueueExact(this, key, delta);
    }

    void viewFullChanged(StorageFullChangeReason reason, String source) {
        notifyFullChanged(reason, source);
    }

    /** Coalesces change notifications until the matching release. Pair every call with releaseNotifications. */
    static void holdNotifications() {
        NOTIFICATION_DISPATCHER.hold();
    }

    /** Delivers the notifications coalesced since the outermost hold. */
    static void releaseNotifications() {
        NOTIFICATION_DISPATCHER.release();
    }

    public IGrid getGrid() {
        return this.grid;
    }

    void attachReadMonitor(StorageMonitor monitor) {
        readMonitors.add(monitor);
    }

    void detachReadMonitor(StorageMonitor monitor) {
        readMonitors.remove(monitor);
    }

    /** Server tick: releases complete quantities that no reader has used for a while. */
    public void tick() {
        boolean releasable = true;
        for (StorageMonitor monitor : readMonitors) {
            if (monitor.needsCompleteView()) {
                releasable = false;
                break;
            }
        }
        this.inventoryView.tickIdle(releasable);
    }

    public void close() {
        for (var monitor : new ArrayList<>(readMonitors)) monitor.close();
        this.inventoryView.close();
        for (MountedStorage mount : mountedStorages()) unmount(mount.storage());
    }

    public void addChangeListener(StorageChangeListener listener) {
        this.changeListeners.add(listener);
    }

    public void removeChangeListener(StorageChangeListener listener) {
        this.changeListeners.remove(listener);
    }

    public void notifyDirtyKeyChanged(AEKey key) {
        Objects.requireNonNull(key, "key");
        ReferenceOpenHashSet<NetworkStorage> visited = new ReferenceOpenHashSet<>();
        ArrayDeque<NetworkStorage> pending = new ArrayDeque<>();
        pending.add(this);
        while (!pending.isEmpty()) {
            NetworkStorage network = pending.remove();
            if (!visited.add(network)) continue;
            network.localInventory.invalidateKey(key);
            network.sourceKeyChanged(key);
            for (MountedStorage mount : network.mountedStorages()) {
                NetworkStorage linked = mount.linkedNetwork();
                if (linked != null) pending.add(linked);
            }
        }
        NOTIFICATION_DISPATCHER.enqueueDirtyKey(this, key);
    }

    public void setCraftingOutputInterceptor(@Nullable MEStorage storage) {
        this.router.setCraftingOutputInterceptor(storage);
    }

    public void addCraftingOutputInterceptor(MEStorage storage) {
        this.router.addCraftingOutputInterceptor(storage);
    }

    public void removeCraftingOutputInterceptor(MEStorage storage) {
        this.router.removeCraftingOutputInterceptor(storage);
    }

    public void setReshuffleLocked(AEKeyType type, boolean locked) {
        this.router.setReshuffleLocked(type, locked);
    }

    public void mount(MountableStorage storage, StorageMountOptions options) {
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(options, "options");
        if (this.mountsInUse) {
            this.queuedOperations.add(new MountOperation(storage, options));
        } else {
            StorageConnection connection = storage instanceof StorageConnection linked ? linked : null;
            MountedStorage mount = new MountedStorage(
                    storage,
                    options.sticky(),
                    connection,
                    options.priority(),
                    this.nextMountOrder++);
            this.priorityInventory.computeIfAbsent(options.priority(), ignored -> new ArrayList<>()).add(mount);
            invalidateMountOrder();
            mount.attachChangeSink();
            sourceTopologyChanged();
            // Local contents are published as quantity changes by the inventory view.
            if (mount.linkedNetwork() != null) {
                notifyFullChanged(StorageFullChangeReason.MOUNT_CHANGED, sourceName(storage));
            }
        }
    }

    public void unmount(MEStorage storage) {
        Objects.requireNonNull(storage, "storage");
        if (this.mountsInUse) {
            this.queuedOperations.add(new UnmountOperation(storage));
        } else {
            boolean linked = unmountNow(storage);
            sourceTopologyChanged();
            if (linked) notifyFullChanged(StorageFullChangeReason.UNMOUNT_CHANGED, sourceName(storage));
        }
    }

    /** Mounts highest priority first, excluding queued removals. */
    public List<MountedStorage> getMountedStorages() {
        return Collections.unmodifiableList(Arrays.asList(mountedStorages()));
    }

    /**
     * Mounts highest priority first, excluding queued removals. The array is a snapshot shared until the mounts change;
     * never modify it.
     */
    MountedStorage[] mountedStorages() {
        MountedStorage[] mounts = getMountOrder().mounts();
        if (this.queuedOperations.isEmpty()) return mounts;
        List<MountedStorage> result = new ArrayList<>(mounts.length);
        for (MountedStorage mount : mounts) {
            if (!isQueuedForRemoval(mount.storage)) result.add(mount);
        }
        return result.toArray(new MountedStorage[0]);
    }

    /** Rechecks reachable external sources without publishing watcher callbacks. */
    public void refresh() {
        StorageUpdateCoordinator.refreshExternal(this);
    }

    @Override
    public long readAmount(AEKey key) {
        return inventoryView.amount(key);
    }

    @Override
    public void visitAmounts(AmountVisitor sink) {
        inventoryView.visitAmounts(sink);
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source, @Nullable TransferContext simulation) {
        return router.canExtract(key, source, TransferAttempt.from(simulation));
    }

    @Override
    public long routeInsert(AEKey key, long amount, BaseActionSource source, TransferContext context) {
        return this.router.insert(key, amount, source, TransferAttempt.from(context));
    }

    @Override
    public long routeExtract(AEKey key, long amount, BaseActionSource source, TransferContext context) {
        return this.router.extract(key, amount, source, TransferAttempt.from(context));
    }

    /**
     * Captures quantities in nested priority order before invoking the consumer. A key may occur once per local
     * priority group. Captured amounts do not reserve stock; callbacks may perform transfers.
     */
    public void forEachAvailableStacksByPriority(boolean ascendingPriority, AmountConsumer consumer) {
        StorageUpdateCoordinator.flush();
        PriorityInventoryTraversal.visit(this, ascendingPriority, consumer);
    }

    StorageMountOrder getMountOrder() {
        StorageMountOrder order = this.mountOrder;
        if (order == null) this.mountOrder = order = new StorageMountOrder(this.priorityInventory);
        return order;
    }

    private void invalidateMountOrder() {
        StorageUpdateCoordinator.routingChanged();
        this.mountOrder = null;
    }

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("ME Network Storage");
    }

    /** Returns whether a removed mount was a network link; local removals are published as quantity changes. */
    private boolean unmountNow(MEStorage storage) {
        boolean linked = false;
        Iterator<Map.Entry<Integer, List<MountedStorage>>> priorityIterator = this.priorityInventory.entrySet()
                .iterator();
        while (priorityIterator.hasNext()) {
            Map.Entry<Integer, List<MountedStorage>> entry = priorityIterator.next();
            Iterator<MountedStorage> mountIterator = entry.getValue().iterator();
            while (mountIterator.hasNext()) {
                MountedStorage mount = mountIterator.next();
                if (mount.storage == storage) {
                    linked |= mount.linkedNetwork != null;
                    mount.detachChangeSink();
                    mountIterator.remove();
                    invalidateMountOrder();
                }
            }
            if (entry.getValue().isEmpty()) {
                priorityIterator.remove();
            }
        }
        return linked;
    }

    /** Whether a transfer may use the mount: it is still mounted and not queued for removal. */
    boolean isRoutable(MountedStorage mount) {
        return mount.active && !isQueuedForRemoval(mount.storage);
    }

    boolean isQueuedForRemoval(MEStorage storage) {
        for (QueuedOperation queuedOperation : this.queuedOperations) {
            if (queuedOperation instanceof UnmountOperation unmountOperation && unmountOperation.storage == storage) {
                return true;
            }
        }
        return false;
    }

    boolean enterMountedStorageUse() {
        boolean wasInUse = this.mountsInUse;
        if (!wasInUse) {
            this.mountsInUse = true;
        }
        return wasInUse;
    }

    void exitMountedStorageUse(boolean wasInUse) {
        if (!wasInUse) {
            this.mountsInUse = false;
            flushQueuedOperations();
        }
    }

    private void flushQueuedOperations() {
        Preconditions.checkState(!this.mountsInUse);
        if (this.queuedOperations.isEmpty() && !this.router.hasQueuedOperations()) {
            return;
        }

        this.router.flushQueuedOperations();

        List<QueuedOperation> operations = new ArrayList<>(this.queuedOperations);
        this.queuedOperations.clear();
        for (QueuedOperation operation : operations) {
            if (operation instanceof MountOperation mount) {
                mount(mount.storage, mount.options);
            } else if (operation instanceof UnmountOperation unmount) {
                boolean linked = unmountNow(unmount.storage);
                sourceTopologyChanged();
                if (linked) notifyFullChanged(StorageFullChangeReason.UNMOUNT_CHANGED, sourceName(unmount.storage));
            }
        }
    }

    private static String sourceName(MEStorage storage) {
        return storage.getClass().getName();
    }

    private void notifyFullChanged(StorageFullChangeReason reason, String source) {
        NOTIFICATION_DISPATCHER.enqueueFull(this, reason, source);
    }

    private void dispatchExactChanged(AEKey key, long delta) {
        this.changeListeners.notifyEach(listener -> listener.onExactChange(key, delta));
    }

    private void dispatchFullChanged(StorageFullChangeReason reason, String source) {
        this.changeListeners.notifyEach(listener -> listener.onFullChange(reason, source));
    }

    private void dispatchDirtyKeyChanged(AEKey key) {
        this.changeListeners.notifyEach(listener -> listener.onDirtyKey(key));
    }

    public final class MountedStorage implements StorageChangeSink {

        private final MountableStorage storage;
        private final boolean sticky;
        long preferredAttempt;
        private final int priority;
        private final long order;
        private final @Nullable StorageConnection connection;
        private boolean active = true;
        private @Nullable NetworkStorage linkedNetwork;
        private @Nullable Subscription subscription;

        private MountedStorage(MountableStorage storage, boolean sticky, @Nullable StorageConnection connection,
                int priority, long order) {
            this.priority = priority;
            this.order = order;
            this.storage = storage;
            this.sticky = sticky;
            this.connection = connection;
            this.linkedNetwork = resolveLinkedNetwork();
        }

        private @Nullable NetworkStorage resolveLinkedNetwork() {
            return this.connection == null ? null : resolve(this.connection.getLinkedNetwork());
        }

        int priority() {
            return this.priority;
        }

        long order() {
            return this.order;
        }

        boolean sticky() {
            return this.sticky;
        }

        public MountableStorage storage() {
            return this.storage;
        }

        public @Nullable StorageConnection connection() {
            return this.connection;
        }

        @Nullable
        NetworkStorage linkedNetwork() {
            return this.linkedNetwork;
        }

        private void attachChangeSink() {
            NetworkStorage.this.router.mount(this);
            NetworkStorage.this.localInventory.mount(this);
            this.subscription = StorageUpdateCoordinator.subscribeSource(this.storage, this);
        }

        private void detachChangeSink() {
            this.active = false;
            if (this.subscription != null) this.subscription.close();
            NetworkStorage.this.router.unmount(this);
            NetworkStorage.this.localInventory.unmount(this);
        }

        @Override
        public void recordDirtyKey(AEKey key) {
            if (!this.active) {
                return;
            }
            NetworkStorage.this.localInventory.changed(this, key);
            if (this.linkedNetwork == null) NetworkStorage.this.sourceKeyChanged(key);
        }

        @Override
        public void recordFullDirty() {
            recordFullDirty(StorageFullChangeReason.MOUNTED_STORAGE_FULL_DIRTY, sourceName(this.storage));
        }

        @Override
        public void recordFullDirty(StorageFullChangeReason reason, String source) {
            if (!this.active) {
                return;
            }
            NetworkStorage previous = this.linkedNetwork;
            this.linkedNetwork = resolveLinkedNetwork();
            NetworkStorage.this.invalidateMountOrder();
            // Only a link's destination or visibility changes view reachability; local contents are rediffed.
            boolean topologyChanged = previous != null || this.linkedNetwork != null;
            NetworkStorage.this.localInventory.changed(this, reason, source, topologyChanged);
            NetworkStorage.this.sourceTopologyChanged();
        }
    }

    /**
     * Delivers network change notifications. Changes recorded while held are coalesced per network and delivered once
     * on release. Change records and delivered-key sets are reused between dispatches; this is server-thread state.
     */
    private static final class NotificationDispatcher {

        /** Pooled collections keep at most this capacity, so clearing them stays cheap after a large dispatch. */
        private static final int RETAINED_CAPACITY = 64;

        private final ArrayDeque<NetworkStorage> queue = new ArrayDeque<>();
        private final Map<NetworkStorage, PendingStorageChange> pending = new IdentityHashMap<>();
        private final Set<NetworkStorage> deliveredFull = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<NetworkStorage, ObjectOpenHashSet<AEKey>> deliveredKeys = new IdentityHashMap<>();
        private final ArrayDeque<PendingStorageChange> freeChanges = new ArrayDeque<>();
        private final ArrayDeque<ObjectOpenHashSet<AEKey>> freeKeySets = new ArrayDeque<>();
        private boolean dispatching;
        private int holds;

        private void hold() {
            this.holds++;
        }

        private void release() {
            Preconditions.checkState(this.holds > 0, "Notification hold was not acquired");
            if (--this.holds == 0) {
                dispatch();
            }
        }

        private void enqueueExact(NetworkStorage network, AEKey key, long delta) {
            if (delta == 0 || hasDeliveredKey(network, key)) {
                return;
            }
            PendingStorageChange change = pendingFor(network);
            change.recordExact(key, delta);
            dispatch();
        }

        private void enqueueDirtyKey(NetworkStorage network, AEKey key) {
            if (hasDeliveredKey(network, key)) {
                return;
            }
            PendingStorageChange change = pendingFor(network);
            change.recordDirtyKey(key);
            dispatch();
        }

        private void enqueueFull(NetworkStorage network, StorageFullChangeReason reason, String source) {
            if (this.deliveredFull.contains(network)) {
                return;
            }
            PendingStorageChange change = pendingFor(network);
            change.recordFull(reason, source);
            dispatch();
        }

        private PendingStorageChange pendingFor(NetworkStorage network) {
            PendingStorageChange change = this.pending.get(network);
            if (change == null) {
                change = this.freeChanges.poll();
                if (change == null) change = new PendingStorageChange();
                this.pending.put(network, change);
                this.queue.add(network);
            }
            return change;
        }

        private boolean hasDeliveredKey(NetworkStorage network, AEKey key) {
            if (this.deliveredFull.contains(network)) {
                return true;
            }
            ObjectOpenHashSet<AEKey> keys = this.deliveredKeys.get(network);
            return keys != null && keys.contains(key);
        }

        private void markKeyDelivered(NetworkStorage network, AEKey key) {
            ObjectOpenHashSet<AEKey> keys = this.deliveredKeys.get(network);
            if (keys == null) {
                keys = this.freeKeySets.poll();
                if (keys == null) keys = new ObjectOpenHashSet<>();
                this.deliveredKeys.put(network, keys);
            }
            keys.add(key);
        }

        private void dispatch() {
            if (this.dispatching || this.holds > 0) {
                return;
            }
            this.dispatching = true;
            try {
                while (!this.queue.isEmpty()) {
                    NetworkStorage network = this.queue.remove();
                    PendingStorageChange change = this.pending.remove(network);
                    if (change != null) {
                        try {
                            dispatch(network, change);
                        } finally {
                            recycle(change);
                        }
                    }
                }
            } finally {
                this.dispatching = false;
                // Normally empty; after a listener failure, undelivered changes are dropped as before.
                for (PendingStorageChange change : this.pending.values()) recycle(change);
                for (ObjectOpenHashSet<AEKey> keys : this.deliveredKeys.values()) recycle(keys);
                this.queue.clear();
                this.pending.clear();
                this.deliveredFull.clear();
                this.deliveredKeys.clear();
            }
        }

        private void dispatch(NetworkStorage network, PendingStorageChange change) {
            if (change.full) {
                this.deliveredFull.add(network);
                network.dispatchFullChanged(change.fullReason, change.fullSource);
                return;
            }

            var exactDeltas = change.exactDeltas.object2LongEntrySet().fastIterator();
            while (exactDeltas.hasNext()) {
                Object2LongMap.Entry<AEKey> exactDelta = exactDeltas.next();
                long delta = exactDelta.getLongValue();
                // Coalesced deltas from several local batches may cancel out.
                if (delta == 0) continue;
                AEKey key = exactDelta.getKey();
                if (!hasDeliveredKey(network, key)) {
                    markKeyDelivered(network, key);
                    network.dispatchExactChanged(key, delta);
                }
            }
            for (AEKey key : change.dirtyKeys) {
                if (!hasDeliveredKey(network, key)) {
                    markKeyDelivered(network, key);
                    network.dispatchDirtyKeyChanged(key);
                }
            }
        }

        private void recycle(PendingStorageChange change) {
            change.reset();
            this.freeChanges.push(change);
        }

        private void recycle(ObjectOpenHashSet<AEKey> keys) {
            int size = keys.size();
            keys.clear();
            if (size > RETAINED_CAPACITY) keys.trim(RETAINED_CAPACITY);
            this.freeKeySets.push(keys);
        }
    }

    /** Reusable pending change for one network. Only the dispatcher creates and recycles instances. */
    private static final class PendingStorageChange {

        private final Object2LongLinkedOpenHashMap<AEKey> exactDeltas = new Object2LongLinkedOpenHashMap<>();
        private final ObjectLinkedOpenHashSet<AEKey> dirtyKeys = new ObjectLinkedOpenHashSet<>();
        private StorageFullChangeReason fullReason = StorageFullChangeReason.UNSPECIFIED;
        private String fullSource = "";
        private boolean full;

        private void recordExact(AEKey key, long delta) {
            if (this.full || this.dirtyKeys.contains(key)) {
                return;
            }
            this.exactDeltas.addTo(key, delta);
        }

        private void recordDirtyKey(AEKey key) {
            if (this.full) {
                return;
            }
            this.exactDeltas.removeLong(key);
            this.dirtyKeys.add(key);
        }

        private void recordFull(StorageFullChangeReason reason, String source) {
            if (!this.full) {
                this.fullReason = reason == null ? StorageFullChangeReason.UNSPECIFIED : reason;
                this.fullSource = source == null ? "" : source;
            }
            this.full = true;
            clearKeys();
        }

        private void reset() {
            this.full = false;
            this.fullReason = StorageFullChangeReason.UNSPECIFIED;
            this.fullSource = "";
            clearKeys();
        }

        private void clearKeys() {
            int exactSize = this.exactDeltas.size();
            this.exactDeltas.clear();
            if (exactSize > NotificationDispatcher.RETAINED_CAPACITY) {
                this.exactDeltas.trim(NotificationDispatcher.RETAINED_CAPACITY);
            }
            int dirtySize = this.dirtyKeys.size();
            this.dirtyKeys.clear();
            if (dirtySize > NotificationDispatcher.RETAINED_CAPACITY) {
                this.dirtyKeys.trim(NotificationDispatcher.RETAINED_CAPACITY);
            }
        }
    }

    private interface QueuedOperation {
    }

    private static final class MountOperation implements QueuedOperation {

        private final MountableStorage storage;
        private final StorageMountOptions options;

        private MountOperation(MountableStorage storage, StorageMountOptions options) {
            this.storage = storage;
            this.options = options;
        }
    }

    private static final class UnmountOperation implements QueuedOperation {

        private final MEStorage storage;

        private UnmountOperation(MEStorage storage) {
            this.storage = storage;
        }
    }
}
