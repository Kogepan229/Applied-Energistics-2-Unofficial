package appeng.me.storage;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

import appeng.api.config.Actionable;
import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.MachineSource;
import appeng.api.networking.security.PlayerSource;
import appeng.api.networking.security.ReshuffleActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypeRegistry;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.ExactDeltaStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageChangeListener;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageFullChangeReason;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.data.IAEStackType;

@NullMarked
public class NetworkStorage implements MEStorage, AmountIndexedStorage {

    private static final Comparator<Integer> PRIORITY_SORTER = (left, right) -> Integer.compare(right, left);
    private static final ThreadLocal<NotificationDispatcher> NOTIFICATION_DISPATCHER = ThreadLocal
            .withInitial(NotificationDispatcher::new);

    private final NavigableMap<Integer, List<MountedStorage>> priorityInventory = new TreeMap<>(PRIORITY_SORTER);
    private final List<QueuedOperation> queuedOperations = new ArrayList<>();
    private final List<MEStorage> craftingOutputInterceptors = new ArrayList<>();
    // Reused during insert to avoid allocating a temporary list per priority group.
    private final List<MountedStorage> secondPassStorages = new ArrayList<>();
    private final Set<AEKeyType> reshuffleLockedTypes = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<MEStorage> craftingOutputInterceptorIdentities = java.util.Collections
            .newSetFromMap(new IdentityHashMap<>());
    private final IGrid grid;
    private boolean mountsInUse;
    private int projectionPlanRevision;
    @Nullable
    private StorageProjectionPlan projectionPlan;
    @Nullable
    private MEStorage craftingOutputInterceptor;
    private final ListenerList<Runnable> legacyChangeListeners = new ListenerList<>();
    private final ListenerList<StorageChangeListener> changeListeners = new ListenerList<>();
    private boolean currentMutationExact;
    private boolean currentMutationFullDirty;
    private boolean receivedChangeDuringMountedMutation;
    private int mountedStorageMutationDepth;
    private long currentMutationVisibleDelta;

    public NetworkStorage(IGrid grid) {
        this.grid = Objects.requireNonNull(grid, "grid");
    }

    public IGrid getGrid() {
        return this.grid;
    }

    public void addChangeListener(Runnable listener) {
        this.legacyChangeListeners.add(listener);
    }

    public void removeChangeListener(Runnable listener) {
        this.legacyChangeListeners.remove(listener);
    }

    public void addChangeListener(StorageChangeListener listener) {
        this.changeListeners.add(listener);
    }

    public void removeChangeListener(StorageChangeListener listener) {
        this.changeListeners.remove(listener);
    }

    public void notifyDirtyKeyChanged(AEKey key) {
        notifyDirtyKeyChangedInternal(Objects.requireNonNull(key, "key"));
    }

    public void setCraftingOutputInterceptor(@Nullable MEStorage craftingOutputInterceptor) {
        this.craftingOutputInterceptor = craftingOutputInterceptor;
    }

    public void addCraftingOutputInterceptor(MEStorage craftingOutputInterceptor) {
        Objects.requireNonNull(craftingOutputInterceptor, "craftingOutputInterceptor");
        if (this.craftingOutputInterceptorIdentities.add(craftingOutputInterceptor)) {
            this.craftingOutputInterceptors.add(0, craftingOutputInterceptor);
        }
    }

    public void removeCraftingOutputInterceptor(MEStorage craftingOutputInterceptor) {
        Objects.requireNonNull(craftingOutputInterceptor, "craftingOutputInterceptor");
        if (this.craftingOutputInterceptorIdentities.remove(craftingOutputInterceptor)) {
            this.craftingOutputInterceptors.removeIf(interceptor -> interceptor == craftingOutputInterceptor);
        }
    }

    public void setReshuffleLocked(IAEStackType<?> type, boolean locked) {
        Objects.requireNonNull(type, "type");
        if (locked) {
            this.reshuffleLockedTypes.add(AEKeyTypeRegistry.get(type.getId()));
        } else {
            this.reshuffleLockedTypes.remove(AEKeyTypeRegistry.get(type.getId()));
        }
    }

    public void mount(AmountIndexedStorage storage, StorageMountOptions options) {
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(options, "options");
        if (this.mountsInUse) {
            this.queuedOperations.add(new MountOperation(storage, options));
        } else {
            NetworkBridge bridge = options.bridge();
            MountedStorage mount = new MountedStorage(storage, options.sticky(), bridge);
            this.priorityInventory.computeIfAbsent(options.priority(), ignored -> new ArrayList<>()).add(mount);
            invalidateProjectionPlan();
            mount.attachChangeSink();
            notifyFullChanged(StorageFullChangeReason.MOUNT_CHANGED, sourceName(storage));
        }
    }

    public void unmount(MEStorage storage) {
        Objects.requireNonNull(storage, "storage");
        if (this.mountsInUse) {
            this.queuedOperations.add(new UnmountOperation(storage));
        } else {
            unmountNow(storage);
            notifyFullChanged(StorageFullChangeReason.UNMOUNT_CHANGED, sourceName(storage));
        }
    }

    public List<MountedStorage> getMountedStorages() {
        List<MountedStorage> result = new ArrayList<>();
        for (List<MountedStorage> priorityGroup : this.priorityInventory.values()) {
            for (MountedStorage mount : priorityGroup) {
                if (!isQueuedForRemoval(mount.storage)) {
                    result.add(mount);
                }
            }
        }
        return result;
    }

    @Override
    public long getStoredAmount(AEKey key) {
        return getStoredAmount(key, new StorageAmountQueryContext());
    }

    long getStoredAmount(AEKey key, StorageAmountQueryContext context) {
        if (!context.enter(this)) {
            return 0;
        }

        long amount = 0;
        for (List<MountedStorage> priorityGroup : this.priorityInventory.values()) {
            for (MountedStorage mount : priorityGroup) {
                if (isQueuedForRemoval(mount.storage)) {
                    continue;
                }
                NetworkBridge bridge = mount.bridge;
                if (bridge != null) {
                    NetworkStorage linkedNetwork = mount.linkedNetwork();
                    if (linkedNetwork != null) {
                        if (linkedNetwork != this) {
                            amount += bridge.getStoredAmount(key, context);
                        }
                        continue;
                    }
                }
                if (mount.isSelfNetworkLink()) {
                    continue;
                }
                amount += mount.storage.getStoredAmount(key);
            }
        }
        return amount;
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (this.isPermissionDenied(source, SecurityPermissions.INJECT)) {
            return 0;
        }
        if (this.isReshuffleLocked(what, source) || this.mountsInUse || amount == 0) {
            return 0;
        }

        long inserted = 0;
        this.currentMutationExact = true;
        this.currentMutationFullDirty = false;
        this.currentMutationVisibleDelta = 0;
        this.receivedChangeDuringMountedMutation = false;
        this.mountsInUse = true;
        try {
            for (MEStorage interceptor : new ArrayList<>(this.craftingOutputInterceptors)) {
                if (!this.craftingOutputInterceptorIdentities.contains(interceptor)) {
                    continue;
                }
                long accepted = insertIntoStorage(interceptor, what, amount - inserted, mode, source);
                inserted += accepted;
                if (inserted >= amount) {
                    break;
                }
            }

            MEStorage interceptor = this.craftingOutputInterceptor;
            if (interceptor != null && inserted < amount) {
                long accepted = insertIntoStorage(interceptor, what, amount - inserted, mode, source);
                inserted += accepted;
            }

            long remaining = amount - inserted;
            boolean stickyAccepted = false;
            if (remaining > 0) {
                StickyInsertResult sticky = insertIntoStickyStorage(what, remaining, mode, source);
                inserted += sticky.inserted;
                stickyAccepted = sticky.accepted;
            }

            remaining = amount - inserted;
            if (remaining > 0 && !stickyAccepted) {
                inserted += insertIntoNormalStorage(what, remaining, mode, source);
            }
        } finally {
            this.mountsInUse = false;
            flushQueuedOperations();
        }

        if (inserted > 0 && mode == Actionable.MODULATE) {
            notifyStorageChanged(what);
        }
        return inserted;
    }

    private StickyInsertResult insertIntoStickyStorage(AEKey what, long amount, Actionable mode,
            BaseActionSource source) {
        long inserted = 0;
        boolean stickyAccepted = false;

        for (List<MountedStorage> priorityGroup : this.priorityInventory.values()) {
            for (MountedStorage mount : priorityGroup) {
                if (!mount.sticky || isQueuedForRemoval(mount.storage)
                        || !mount.storage.isPreferredStorageFor(what, source)) {
                    continue;
                }
                stickyAccepted = true;
                long accepted = insertIntoStorage(mount.storage, what, amount - inserted, mode, source);
                if (accepted > 0) {
                    inserted += accepted;
                    if (inserted >= amount) {
                        return new StickyInsertResult(inserted, true);
                    }
                }
            }
        }

        return new StickyInsertResult(inserted, stickyAccepted);
    }

    private long insertIntoNormalStorage(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        long inserted = 0;

        for (List<MountedStorage> priorityGroup : this.priorityInventory.values()) {
            this.secondPassStorages.clear();

            for (MountedStorage mount : priorityGroup) {
                if (inserted >= amount) {
                    return inserted;
                }
                if (mount.sticky || isQueuedForRemoval(mount.storage)) {
                    continue;
                }
                if (mount.storage.isPreferredStorageFor(what, source)) {
                    inserted += insertIntoStorage(mount.storage, what, amount - inserted, mode, source);
                } else {
                    this.secondPassStorages.add(mount);
                }
            }

            for (MountedStorage mount : this.secondPassStorages) {
                if (inserted >= amount) {
                    return inserted;
                }
                if (isQueuedForRemoval(mount.storage)) {
                    continue;
                }
                inserted += insertIntoStorage(mount.storage, what, amount - inserted, mode, source);
            }
        }

        return inserted;
    }

    private long insertIntoStorage(MEStorage storage, AEKey what, long amount, Actionable mode,
            BaseActionSource source) {
        long before = getIndexedAmount(storage, what, mode);
        boolean previousReceivedChange = this.receivedChangeDuringMountedMutation;
        this.receivedChangeDuringMountedMutation = false;
        this.mountedStorageMutationDepth++;
        long inserted;
        try {
            inserted = storage.insert(what, amount, mode, source);
        } finally {
            this.mountedStorageMutationDepth--;
        }
        boolean receivedChange = this.receivedChangeDuringMountedMutation;
        this.receivedChangeDuringMountedMutation = previousReceivedChange || receivedChange;
        if (!receivedChange) {
            recordVisibleMutation(storage, what, before, inserted, mode);
        }
        return inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (this.isPermissionDenied(source, SecurityPermissions.EXTRACT)) {
            return 0;
        }
        if (this.isReshuffleLocked(what, source) || this.mountsInUse || amount == 0) {
            return 0;
        }

        long extracted = 0;
        this.currentMutationExact = true;
        this.currentMutationFullDirty = false;
        this.currentMutationVisibleDelta = 0;
        this.receivedChangeDuringMountedMutation = false;
        this.mountsInUse = true;
        try {
            for (List<MountedStorage> priorityGroup : this.priorityInventory.descendingMap().values()) {
                for (MountedStorage mount : priorityGroup) {
                    if (extracted >= amount) {
                        break;
                    }
                    if (!isQueuedForRemoval(mount.storage)) {
                        extracted += extractFromStorage(mount.storage, what, amount - extracted, mode, source);
                    }
                }
                if (extracted >= amount) {
                    break;
                }
            }
        } finally {
            this.mountsInUse = false;
            flushQueuedOperations();
        }

        if (extracted > 0 && mode == Actionable.MODULATE) {
            notifyStorageChanged(what);
        }
        return extracted;
    }

    private long extractFromStorage(MEStorage storage, AEKey what, long amount, Actionable mode,
            BaseActionSource source) {
        long before = getIndexedAmount(storage, what, mode);
        boolean previousReceivedChange = this.receivedChangeDuringMountedMutation;
        this.receivedChangeDuringMountedMutation = false;
        this.mountedStorageMutationDepth++;
        long extracted;
        try {
            extracted = storage.extract(what, amount, mode, source);
        } finally {
            this.mountedStorageMutationDepth--;
        }
        boolean receivedChange = this.receivedChangeDuringMountedMutation;
        this.receivedChangeDuringMountedMutation = previousReceivedChange || receivedChange;
        if (!receivedChange) {
            recordVisibleMutation(storage, what, before, extracted, mode);
        }
        return extracted;
    }

    private long getIndexedAmount(MEStorage storage, AEKey what, Actionable mode) {
        if (mode == Actionable.MODULATE) {
            return ((AmountIndexedStorage) storage).getStoredAmount(what);
        }
        return 0;
    }

    private void recordVisibleMutation(MEStorage storage, AEKey what, long before, long changedAmount,
            Actionable mode) {
        if (changedAmount <= 0 || mode != Actionable.MODULATE) {
            return;
        }
        this.currentMutationVisibleDelta += ((AmountIndexedStorage) storage).getStoredAmount(what) - before;
    }

    private boolean isReshuffleLocked(AEKey what, BaseActionSource source) {
        return !(source instanceof ReshuffleActionSource) && this.reshuffleLockedTypes.contains(what.getType());
    }

    private boolean isPermissionDenied(BaseActionSource source, SecurityPermissions permission) {
        ISecurityGrid security = this.grid.getCache(ISecurityGrid.class);
        if (security == null) {
            return false;
        }

        if (source instanceof PlayerSource playerSource) {
            return !security.hasPermission(playerSource.player, permission);
        }

        if (source instanceof MachineSource machineSource && security.isAvailable()) {
            if (machineSource.via == null) {
                return true;
            }

            IGridNode node = machineSource.via.getActionableNode();
            if (node == null) {
                return true;
            }

            IGrid sourceGrid = node.getGrid();
            if (sourceGrid != this.grid) {
                if (sourceGrid == null) {
                    return true;
                }

                ISecurityGrid sourceSecurity = sourceGrid.getCache(ISecurityGrid.class);
                int playerId = sourceSecurity != null && sourceSecurity.isAvailable() ? sourceSecurity.getOwner()
                        : node.getPlayerID();
                return !security.hasPermission(playerId, permission);
            }
        }

        return false;
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        if (!hasExternalNetworkLinks()) {
            this.getAvailableStacksDirect(out);
            return;
        }

        StorageGraphProjection.projectAvailableStacks(this, out);
    }

    private boolean hasExternalNetworkLinks() {
        for (List<MountedStorage> priorityGroup : this.priorityInventory.values()) {
            for (MountedStorage mount : priorityGroup) {
                if (!isQueuedForRemoval(mount.storage) && mount.isExternalNetworkLink()) {
                    return true;
                }
            }
        }
        return false;
    }

    private void getAvailableStacksDirect(KeyCounter out) {
        boolean wasInUse = this.mountsInUse;
        if (!wasInUse) {
            this.mountsInUse = true;
        }
        try {
            for (List<MountedStorage> priorityGroup : this.priorityInventory.values()) {
                for (MountedStorage mount : priorityGroup) {
                    if (isQueuedForRemoval(mount.storage)) {
                        continue;
                    }
                    if (mount.isSelfNetworkLink()) {
                        continue;
                    }
                    mount.storage.getAvailableStacks(out);
                }
            }
        } finally {
            if (!wasInUse) {
                this.mountsInUse = false;
                flushQueuedOperations();
            }
        }
    }

    public void forEachAvailableStacksByPriority(boolean ascendingPriority,
            StorageGraphProjection.EntryConsumer consumer) {
        StorageGraphProjection.forEachAvailableStacksByPriority(this, ascendingPriority, consumer);
    }

    StorageProjectionPlan getProjectionPlan() {
        StorageProjectionPlan plan = this.projectionPlan;
        if (plan != null && plan.revision == this.projectionPlanRevision) {
            return plan;
        }

        List<StorageProjectionPlan.PriorityGroup> groups = new ArrayList<>(this.priorityInventory.size());
        int mountOrder = 0;
        for (Map.Entry<Integer, List<MountedStorage>> entry : this.priorityInventory.entrySet()) {
            List<MountedStorage> mounts = entry.getValue();
            MountedStorage[] mountArray = new MountedStorage[mounts.size()];
            int[] mountOrders = new int[mounts.size()];
            for (int i = 0; i < mounts.size(); i++) {
                mountArray[i] = mounts.get(i);
                mountOrders[i] = mountOrder++;
            }
            groups.add(new StorageProjectionPlan.PriorityGroup(entry.getKey(), mountArray, mountOrders));
        }
        plan = new StorageProjectionPlan(
                this.projectionPlanRevision,
                groups.toArray(new StorageProjectionPlan.PriorityGroup[0]));
        this.projectionPlan = plan;
        return plan;
    }

    private void invalidateProjectionPlan() {
        this.projectionPlanRevision++;
        this.projectionPlan = null;
    }

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("ME Network Storage");
    }

    private void unmountNow(MEStorage storage) {
        Iterator<Map.Entry<Integer, List<MountedStorage>>> priorityIterator = this.priorityInventory.entrySet()
                .iterator();
        while (priorityIterator.hasNext()) {
            Map.Entry<Integer, List<MountedStorage>> entry = priorityIterator.next();
            Iterator<MountedStorage> mountIterator = entry.getValue().iterator();
            while (mountIterator.hasNext()) {
                MountedStorage mount = mountIterator.next();
                if (mount.storage == storage) {
                    mount.detachChangeSink();
                    mountIterator.remove();
                    invalidateProjectionPlan();
                }
            }
            if (entry.getValue().isEmpty()) {
                priorityIterator.remove();
            }
        }
    }

    static final class StorageProjectionPlan {

        private final int revision;
        private final PriorityGroup[] priorityGroups;
        private final PriorityGroup[] ascendingPriorityGroups;

        private StorageProjectionPlan(int revision, PriorityGroup[] priorityGroups) {
            this.revision = revision;
            this.priorityGroups = priorityGroups;
            this.ascendingPriorityGroups = new PriorityGroup[priorityGroups.length];
            for (int i = 0; i < priorityGroups.length; i++) {
                this.ascendingPriorityGroups[i] = priorityGroups[priorityGroups.length - 1 - i];
            }
        }

        PriorityGroup[] priorityGroups(boolean ascendingPriority) {
            return ascendingPriority ? this.ascendingPriorityGroups : this.priorityGroups;
        }

        PriorityGroup[] priorityGroups() {
            return this.priorityGroups;
        }

        static final class PriorityGroup {

            private final int priority;
            private final MountedStorage[] mounts;
            private final int[] mountOrders;

            private PriorityGroup(int priority, MountedStorage[] mounts, int[] mountOrders) {
                this.priority = priority;
                this.mounts = mounts;
                this.mountOrders = mountOrders;
            }

            int priority() {
                return this.priority;
            }

            MountedStorage[] mounts() {
                return this.mounts;
            }

            int mountOrder(int index) {
                return this.mountOrders[index];
            }
        }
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

    void forEachPriorityGroup(boolean ascendingPriority, PriorityGroupConsumer consumer) {
        NavigableMap<Integer, List<MountedStorage>> priorityGroups = ascendingPriority
                ? this.priorityInventory.descendingMap()
                : this.priorityInventory;
        for (Map.Entry<Integer, List<MountedStorage>> priorityGroup : priorityGroups.entrySet()) {
            consumer.accept(priorityGroup.getKey(), priorityGroup.getValue());
        }
    }

    private void flushQueuedOperations() {
        Preconditions.checkState(!this.mountsInUse);
        if (this.queuedOperations.isEmpty()) {
            return;
        }

        List<QueuedOperation> operations = new ArrayList<>(this.queuedOperations);
        this.queuedOperations.clear();
        for (QueuedOperation operation : operations) {
            if (operation instanceof MountOperation mount) {
                mount(mount.storage, mount.options);
            } else if (operation instanceof UnmountOperation unmount) {
                unmountNow(unmount.storage);
                notifyFullChanged(StorageFullChangeReason.UNMOUNT_CHANGED, sourceName(unmount.storage));
            }
        }
    }

    private static String sourceName(MEStorage storage) {
        return storage instanceof StorageBusStorage storageBusStorage ? storageBusStorage.getDebugSource()
                : storage.getClass().getName();
    }

    private void notifyExactChanged(AEKey key, long delta) {
        NOTIFICATION_DISPATCHER.get().enqueueExact(this, key, delta);
    }

    private void notifyFullChanged(StorageFullChangeReason reason, String source) {
        NOTIFICATION_DISPATCHER.get().enqueueFull(this, reason, source);
    }

    private void notifyDirtyKeyChangedInternal(AEKey key) {
        NOTIFICATION_DISPATCHER.get().enqueueDirtyKey(this, key);
    }

    private void dispatchExactChanged(AEKey key, long delta) {
        this.changeListeners.notifyEach(listener -> listener.onExactChange(key, delta));
        notifyLegacyChanged();
    }

    private void dispatchFullChanged(StorageFullChangeReason reason, String source) {
        this.changeListeners.notifyEach(listener -> listener.onFullChange(reason, source));
        notifyLegacyChanged();
    }

    private void dispatchDirtyKeyChanged(AEKey key) {
        this.changeListeners.notifyEach(listener -> listener.onDirtyKey(key));
        notifyLegacyChanged();
    }

    private void notifyLegacyChanged() {
        this.legacyChangeListeners.notifyEach(Runnable::run);
    }

    private void notifyStorageChanged(AEKey key) {
        if (this.currentMutationFullDirty) {
            notifyFullChanged(StorageFullChangeReason.MOUNTED_STORAGE_FULL_DIRTY, "mutation:" + key);
        } else if (this.currentMutationExact) {
            notifyExactChanged(key, this.currentMutationVisibleDelta);
        } else {
            notifyDirtyKeyChangedInternal(key);
        }
    }

    public final class MountedStorage implements StorageChangeSink {

        private final AmountIndexedStorage storage;
        private final boolean sticky;
        private final @Nullable NetworkBridge bridge;
        private boolean active = true;

        private MountedStorage(AmountIndexedStorage storage, boolean sticky, @Nullable NetworkBridge bridge) {
            this.storage = storage;
            this.sticky = sticky;
            this.bridge = bridge;
        }

        public AmountIndexedStorage storage() {
            return this.storage;
        }

        public @Nullable NetworkBridge bridge() {
            return this.bridge;
        }

        @Nullable
        NetworkStorage linkedNetwork() {
            return this.bridge == null ? null : this.bridge.getLinkedNetwork();
        }

        boolean isExternalNetworkLink() {
            NetworkStorage linkedNetwork = linkedNetwork();
            return linkedNetwork != null && linkedNetwork != NetworkStorage.this;
        }

        boolean isSelfNetworkLink() {
            return linkedNetwork() == NetworkStorage.this;
        }

        private void attachChangeSink() {
            if (this.storage instanceof StorageBusStorage storageBusStorage) {
                storageBusStorage.setParentNetwork(NetworkStorage.this);
            }
            if (this.storage instanceof ExactDeltaStorage exactDeltaStorage) {
                exactDeltaStorage.setChangeSink(this);
            }
        }

        private void detachChangeSink() {
            this.active = false;
            if (this.storage instanceof ExactDeltaStorage exactDeltaStorage) {
                exactDeltaStorage.setChangeSink(null);
            }
            if (this.storage instanceof StorageBusStorage storageBusStorage) {
                storageBusStorage.setParentNetwork(null);
            }
        }

        @Override
        public void recordExactDelta(AEKey key, long delta) {
            if (!this.active || delta == 0) {
                return;
            }
            if (NetworkStorage.this.mountedStorageMutationDepth > 0) {
                NetworkStorage.this.receivedChangeDuringMountedMutation = true;
                NetworkStorage.this.currentMutationVisibleDelta += delta;
            } else {
                NetworkStorage.this.notifyExactChanged(key, delta);
            }
        }

        @Override
        public void recordDirtyKey(AEKey key) {
            if (!this.active) {
                return;
            }
            if (NetworkStorage.this.mountedStorageMutationDepth > 0) {
                NetworkStorage.this.receivedChangeDuringMountedMutation = true;
                NetworkStorage.this.currentMutationExact = false;
            } else {
                NetworkStorage.this.notifyDirtyKeyChangedInternal(key);
            }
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
            if (NetworkStorage.this.mountedStorageMutationDepth > 0) {
                NetworkStorage.this.receivedChangeDuringMountedMutation = true;
                NetworkStorage.this.currentMutationFullDirty = true;
            } else {
                NetworkStorage.this.notifyFullChanged(reason, source);
            }
        }
    }

    private static final class StickyInsertResult {

        private final long inserted;
        private final boolean accepted;

        private StickyInsertResult(long inserted, boolean accepted) {
            this.inserted = inserted;
            this.accepted = accepted;
        }
    }

    private static final class NotificationDispatcher {

        private final ArrayDeque<NetworkStorage> queue = new ArrayDeque<>();
        private final Map<NetworkStorage, PendingStorageChange> pending = new IdentityHashMap<>();
        private final Set<NetworkStorage> deliveredFull = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<NetworkStorage, Set<AEKey>> deliveredKeys = new IdentityHashMap<>();
        private boolean dispatching;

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
                change = new PendingStorageChange();
                this.pending.put(network, change);
                this.queue.add(network);
            }
            return change;
        }

        private boolean hasDeliveredKey(NetworkStorage network, AEKey key) {
            if (this.deliveredFull.contains(network)) {
                return true;
            }
            Set<AEKey> keys = this.deliveredKeys.get(network);
            return keys != null && keys.contains(key);
        }

        private void markKeyDelivered(NetworkStorage network, AEKey key) {
            this.deliveredKeys.computeIfAbsent(network, ignored -> new HashSet<>()).add(key);
        }

        private void dispatch() {
            if (this.dispatching) {
                return;
            }
            this.dispatching = true;
            try {
                while (!this.queue.isEmpty()) {
                    NetworkStorage network = this.queue.remove();
                    PendingStorageChange change = this.pending.remove(network);
                    if (change != null) {
                        dispatch(network, change);
                    }
                }
            } finally {
                this.dispatching = false;
                this.queue.clear();
                this.pending.clear();
                this.deliveredFull.clear();
                this.deliveredKeys.clear();
                NOTIFICATION_DISPATCHER.remove();
            }
        }

        private void dispatch(NetworkStorage network, PendingStorageChange change) {
            if (change.full) {
                this.deliveredFull.add(network);
                network.dispatchFullChanged(change.fullReason, change.fullSource);
                return;
            }

            for (Map.Entry<AEKey, Long> exactDelta : change.exactDeltas.entrySet()) {
                AEKey key = exactDelta.getKey();
                if (!hasDeliveredKey(network, key)) {
                    markKeyDelivered(network, key);
                    network.dispatchExactChanged(key, exactDelta.getValue());
                }
            }
            for (AEKey key : change.dirtyKeys) {
                if (!hasDeliveredKey(network, key)) {
                    markKeyDelivered(network, key);
                    network.dispatchDirtyKeyChanged(key);
                }
            }
        }
    }

    private static final class PendingStorageChange {

        private final Map<AEKey, Long> exactDeltas = new LinkedHashMap<>();
        private final Set<AEKey> dirtyKeys = new LinkedHashSet<>();
        private StorageFullChangeReason fullReason = StorageFullChangeReason.UNSPECIFIED;
        private String fullSource = "";
        private boolean full;

        private void recordExact(AEKey key, long delta) {
            if (this.full || this.dirtyKeys.contains(key)) {
                return;
            }
            this.exactDeltas.merge(key, delta, Long::sum);
        }

        private void recordDirtyKey(AEKey key) {
            if (this.full) {
                return;
            }
            this.exactDeltas.remove(key);
            this.dirtyKeys.add(key);
        }

        private void recordFull(StorageFullChangeReason reason, String source) {
            if (!this.full) {
                this.fullReason = reason == null ? StorageFullChangeReason.UNSPECIFIED : reason;
                this.fullSource = source == null ? "" : source;
            }
            this.full = true;
            this.exactDeltas.clear();
            this.dirtyKeys.clear();
        }
    }

    private interface QueuedOperation {
    }

    @FunctionalInterface
    interface PriorityGroupConsumer {

        void accept(int priority, List<MountedStorage> mounts);
    }

    private static final class MountOperation implements QueuedOperation {

        private final AmountIndexedStorage storage;
        private final StorageMountOptions options;

        private MountOperation(AmountIndexedStorage storage, StorageMountOptions options) {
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
