package appeng.me.storage;

import java.util.ArrayList;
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
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.data.IAEStackType;

@NullMarked
public class NetworkStorage implements MEStorage {

    private static final Comparator<Integer> PRIORITY_SORTER = (left, right) -> Integer.compare(right, left);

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
    private int externalNetworkLinks;
    @Nullable
    private MEStorage craftingOutputInterceptor;

    public NetworkStorage(IGrid grid) {
        this.grid = Objects.requireNonNull(grid, "grid");
    }

    public IGrid getGrid() {
        return this.grid;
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

    public void mount(MEStorage storage, StorageMountOptions options) {
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(options, "options");
        if (this.mountsInUse) {
            this.queuedOperations.add(new MountOperation(storage, options));
        } else {
            NetworkBridge bridge = options.bridge();
            NetworkStorage linkedNetwork = bridge == null ? null : bridge.getLinkedNetwork();
            MountedStorage mount = new MountedStorage(
                    storage,
                    options.sticky(),
                    bridge,
                    linkedNetwork != null && linkedNetwork != this,
                    linkedNetwork == this);
            this.priorityInventory.computeIfAbsent(options.priority(), ignored -> new ArrayList<>()).add(mount);
            if (mount.externalNetworkLink) {
                this.externalNetworkLinks++;
            }
        }
    }

    public void unmount(MEStorage storage) {
        Objects.requireNonNull(storage, "storage");
        if (this.mountsInUse) {
            this.queuedOperations.add(new UnmountOperation(storage));
        } else {
            unmountNow(storage);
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
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (this.isPermissionDenied(source, SecurityPermissions.INJECT)) {
            return 0;
        }
        if (this.isReshuffleLocked(what, source) || this.mountsInUse || amount == 0) {
            return 0;
        }

        long inserted = 0;
        this.mountsInUse = true;
        try {
            for (MEStorage interceptor : new ArrayList<>(this.craftingOutputInterceptors)) {
                if (!this.craftingOutputInterceptorIdentities.contains(interceptor)) {
                    continue;
                }
                long accepted = interceptor.insert(what, amount - inserted, mode, source);
                inserted += accepted;
                if (inserted >= amount) {
                    break;
                }
            }

            MEStorage interceptor = this.craftingOutputInterceptor;
            if (interceptor != null && inserted < amount) {
                long accepted = interceptor.insert(what, amount - inserted, mode, source);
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
                long accepted = mount.storage.insert(what, amount - inserted, mode, source);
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
                    inserted += mount.storage.insert(what, amount - inserted, mode, source);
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
                inserted += mount.storage.insert(what, amount - inserted, mode, source);
            }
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
        this.mountsInUse = true;
        try {
            for (List<MountedStorage> priorityGroup : this.priorityInventory.descendingMap().values()) {
                for (MountedStorage mount : priorityGroup) {
                    if (extracted >= amount) {
                        break;
                    }
                    if (!isQueuedForRemoval(mount.storage)) {
                        extracted += mount.storage.extract(what, amount - extracted, mode, source);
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

        return extracted;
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
        if (this.externalNetworkLinks == 0) {
            this.getAvailableStacksDirect(out);
            return;
        }

        buildAvailableStacksTree(new StorageScanContext(), java.util.Optional.empty()).buildFinalList(out);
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
                    if (mount.selfNetworkLink) {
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

    public NetworkKeyCounter buildAvailableStacksTree(StorageScanContext context,
            java.util.Optional<java.util.function.Predicate<AEKey>> filter) {
        NetworkKeyCounter result = buildAvailableStacksTree(context);
        return filter.map(result::createFilteredView).orElse(result);
    }

    private NetworkKeyCounter buildAvailableStacksTree(StorageScanContext context) {
        NetworkKeyCounter inProgress = context.getInProgress(this);
        if (inProgress != null) {
            return inProgress;
        }

        NetworkKeyCounter completed = context.getCompleted(this);
        if (completed != null) {
            return completed;
        }

        NetworkKeyCounter result = new NetworkKeyCounter(this);
        boolean wasInUse = this.mountsInUse;
        if (!wasInUse) {
            this.mountsInUse = true;
        }
        context.push(this, result);
        try {
            KeyCounter local = new KeyCounter();
            for (List<MountedStorage> priorityGroup : this.priorityInventory.values()) {
                for (MountedStorage mount : priorityGroup) {
                    if (isQueuedForRemoval(mount.storage)) {
                        continue;
                    }
                    NetworkBridge bridge = mount.bridge;
                    if (bridge != null) {
                        NetworkStorage externalNetwork = bridge.getLinkedNetwork();
                        if (externalNetwork == null) {
                            mount.storage.getAvailableStacks(local);
                        } else if (externalNetwork != this) {
                            result.addNested(
                                    externalNetwork,
                                    bridge.getAvailableStacksTree(context, java.util.Optional.empty()));
                        }
                    } else {
                        mount.storage.getAvailableStacks(local);
                    }
                }
            }
            result.addNetworkStacks(this, local);
            context.complete(this, result);
            return result;
        } finally {
            context.pop(this);
            if (!wasInUse) {
                this.mountsInUse = false;
                flushQueuedOperations();
            }
        }
    }

    public PrioritizedNetworkKeyCounter buildAvailableStacksByPriority(StorageScanContext context) {
        PrioritizedNetworkKeyCounter inProgress = context.getPriorityInProgress(this);
        if (inProgress != null) {
            return inProgress;
        }

        PrioritizedNetworkKeyCounter completed = context.getPriorityCompleted(this);
        if (completed != null) {
            return completed;
        }

        PrioritizedNetworkKeyCounter result = new PrioritizedNetworkKeyCounter(this);
        boolean wasInUse = this.mountsInUse;
        if (!wasInUse) {
            this.mountsInUse = true;
        }
        context.pushPriority(this, result);
        try {
            for (Map.Entry<Integer, List<MountedStorage>> priorityGroup : this.priorityInventory.entrySet()) {
                KeyCounter local = new KeyCounter();
                for (MountedStorage mount : priorityGroup.getValue()) {
                    if (isQueuedForRemoval(mount.storage)) {
                        continue;
                    }
                    NetworkBridge bridge = mount.bridge;
                    if (bridge != null) {
                        NetworkStorage externalNetwork = bridge.getLinkedNetwork();
                        if (externalNetwork == null) {
                            mount.storage.getAvailableStacks(local);
                        } else if (externalNetwork != this) {
                            result.addNested(
                                    externalNetwork,
                                    priorityGroup.getKey(),
                                    bridge.getAvailableStacksByPriority(context));
                        }
                    } else {
                        mount.storage.getAvailableStacks(local);
                    }
                }
                result.addNetworkStacks(this, priorityGroup.getKey(), local);
            }
            context.completePriority(this, result);
            return result;
        } finally {
            context.popPriority(this);
            if (!wasInUse) {
                this.mountsInUse = false;
                flushQueuedOperations();
            }
        }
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
                    if (mount.externalNetworkLink) {
                        this.externalNetworkLinks--;
                    }
                    mountIterator.remove();
                }
            }
            if (entry.getValue().isEmpty()) {
                priorityIterator.remove();
            }
        }
    }

    private boolean isQueuedForRemoval(MEStorage storage) {
        for (QueuedOperation queuedOperation : this.queuedOperations) {
            if (queuedOperation instanceof UnmountOperation unmountOperation && unmountOperation.storage == storage) {
                return true;
            }
        }
        return false;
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
            }
        }
    }

    public static final class MountedStorage {

        private final MEStorage storage;
        private final boolean sticky;
        private final @Nullable NetworkBridge bridge;
        private final boolean externalNetworkLink;
        private final boolean selfNetworkLink;

        private MountedStorage(MEStorage storage, boolean sticky, @Nullable NetworkBridge bridge,
                boolean externalNetworkLink, boolean selfNetworkLink) {
            this.storage = storage;
            this.sticky = sticky;
            this.bridge = bridge;
            this.externalNetworkLink = externalNetworkLink;
            this.selfNetworkLink = selfNetworkLink;
        }

        public MEStorage storage() {
            return this.storage;
        }

        public @Nullable NetworkBridge bridge() {
            return this.bridge;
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

    private interface QueuedOperation {
    }

    private static final class MountOperation implements QueuedOperation {

        private final MEStorage storage;
        private final StorageMountOptions options;

        private MountOperation(MEStorage storage, StorageMountOptions options) {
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
