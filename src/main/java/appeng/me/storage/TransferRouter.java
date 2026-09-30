package appeng.me.storage;

import java.util.Objects;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEStackType;
import appeng.me.storage.NetworkStorage.MountedStorage;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

/** Priority, sticky and security routing is independent of inventory reachability and quantity aggregation. */
@NullMarked
final class TransferRouter {

    private final NetworkStorage network;
    private final LocalRoutingIndex routingIndex = new LocalRoutingIndex();
    private final LocalRoutingIndex.PreferredCursor preferredCursor = new LocalRoutingIndex.PreferredCursor();
    private final ReferenceLinkedOpenHashSet<MEStorage> craftingOutputInterceptors = new ReferenceLinkedOpenHashSet<>();
    private final ReferenceLinkedOpenHashSet<MEStorage> craftingOutputInterceptorAddQueue = new ReferenceLinkedOpenHashSet<>();
    private final ReferenceOpenHashSet<MEStorage> craftingOutputInterceptorRemoveQueue = new ReferenceOpenHashSet<>();
    private boolean active;
    private long attemptSequence;
    private final ReferenceOpenHashSet<AEKeyType> reshuffleLockedTypes = new ReferenceOpenHashSet<>();
    private int stickyMounts;
    @Nullable
    private MEStorage craftingOutputInterceptor;

    TransferRouter(NetworkStorage network) {
        this.network = network;
    }

    void mount(MountedStorage mount) {
        routingIndex.mount(mount);
        if (mount.sticky()) stickyMounts++;
    }

    void unmount(MountedStorage mount) {
        routingIndex.unmount(mount);
        if (mount.sticky()) stickyMounts--;
    }

    void changed(MountedStorage mount, AEKey key) {
        routingIndex.changed(mount, key);
    }

    void changed(MountedStorage mount) {
        routingIndex.changed(mount);
    }

    boolean hasQueuedOperations() {
        return !this.craftingOutputInterceptorAddQueue.isEmpty()
                || !this.craftingOutputInterceptorRemoveQueue.isEmpty();
    }

    public void setCraftingOutputInterceptor(@Nullable MEStorage craftingOutputInterceptor) {
        this.craftingOutputInterceptor = craftingOutputInterceptor;
    }

    public void addCraftingOutputInterceptor(MEStorage craftingOutputInterceptor) {
        Objects.requireNonNull(craftingOutputInterceptor, "craftingOutputInterceptor");
        if (this.network.isInUse()) {
            if (!this.craftingOutputInterceptorRemoveQueue.remove(craftingOutputInterceptor)) {
                this.craftingOutputInterceptorAddQueue.add(craftingOutputInterceptor);
            }
        } else {
            this.craftingOutputInterceptors.add(craftingOutputInterceptor);
        }
    }

    public void removeCraftingOutputInterceptor(MEStorage craftingOutputInterceptor) {
        Objects.requireNonNull(craftingOutputInterceptor, "craftingOutputInterceptor");
        if (this.network.isInUse()) {
            if (!this.craftingOutputInterceptorAddQueue.remove(craftingOutputInterceptor)
                    && this.craftingOutputInterceptors.contains(craftingOutputInterceptor)) {
                this.craftingOutputInterceptorRemoveQueue.add(craftingOutputInterceptor);
            }
        } else {
            this.craftingOutputInterceptors.remove(craftingOutputInterceptor);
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

    long insert(AEKey what, long amount, BaseActionSource source, TransferAttempt context) {
        if (active) return 0;
        active = true;
        try {
            return insertRouted(what, amount, source, context);
        } finally {
            preferredCursor.clear();
            active = false;
        }
    }

    private long insertRouted(AEKey what, long amount, BaseActionSource source, TransferAttempt context) {
        MEStorage.checkPreconditions(what, amount, source);
        if (this.isPermissionDenied(source, SecurityPermissions.INJECT)) {
            return 0;
        }
        if (this.isReshuffleLocked(what, source) || this.network.isInUse() || amount == 0) {
            return 0;
        }

        long inserted = 0;
        boolean wasInUse = this.network.enterMountedStorageUse();
        try {
            for (MEStorage interceptor : this.craftingOutputInterceptors) {
                if (this.craftingOutputInterceptorRemoveQueue.contains(interceptor)) {
                    continue;
                }
                long accepted = context.transfer(interceptor, amount - inserted);
                inserted += accepted;
                if (inserted >= amount) {
                    break;
                }
            }

            MEStorage interceptor = this.craftingOutputInterceptor;
            if (interceptor != null && inserted < amount) {
                long accepted = context.transfer(interceptor, amount - inserted);
                inserted += accepted;
            }

            long remaining = amount - inserted;
            boolean stickyAccepted = false;
            if (remaining > 0) {
                this.routingIndex.resolve();
                if (stickyMounts > 0) {
                    StickyInsertResult sticky = insertIntoStickyStorage(what, remaining, source, context);
                    inserted += sticky.inserted;
                    stickyAccepted = sticky.accepted;
                }
            }

            remaining = amount - inserted;
            if (remaining > 0 && !stickyAccepted) {
                inserted += insertIntoNormalStorage(what, remaining, source, context);
            }
        } finally {
            this.network.exitMountedStorageUse(wasInUse);
        }

        return inserted;
    }

    private StickyInsertResult insertIntoStickyStorage(AEKey what, long amount, BaseActionSource source,
            TransferAttempt context) {
        long inserted = 0;
        boolean stickyAccepted = false;

        for (var priorityGroup : this.network.getMountOrder().priorityGroups()) {
            this.routingIndex.preferredCandidates(what, priorityGroup.priority(), context, preferredCursor);
            MountedStorage preferred;
            while ((preferred = preferredCursor.next()) != null) {
                MountedStorage mount = preferred;
                if (!mount.sticky() || this.network.isQueuedForRemoval(mount.storage())
                        || !context.isPreferred(mount.storage())) {
                    continue;
                }
                stickyAccepted = true;
                long accepted = insertIntoStorage(mount.storage(), what, amount - inserted, source, context);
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

    private long insertIntoNormalStorage(AEKey what, long amount, BaseActionSource source, TransferAttempt context) {
        long inserted = 0;
        long attempt = ++attemptSequence;
        if (attempt == 0) {
            for (MountedStorage mount : network.getMountedStorages()) mount.preferredAttempt = 0;
            attempt = ++attemptSequence;
        }

        for (var priorityGroup : this.network.getMountOrder().priorityGroups()) {

            this.routingIndex.preferredCandidates(what, priorityGroup.priority(), context, preferredCursor);
            MountedStorage preferred;
            while ((preferred = preferredCursor.next()) != null) {
                MountedStorage mount = preferred;
                if (inserted >= amount) {
                    return inserted;
                }
                if (mount.sticky() || this.network.isQueuedForRemoval(mount.storage())) {
                    continue;
                }
                if (context.isPreferred(mount.storage())) {
                    mount.preferredAttempt = attempt;
                    inserted += insertIntoStorage(mount.storage(), what, amount - inserted, source, context);
                }
            }

            for (MountedStorage mount : priorityGroup.mounts()) {
                if (inserted >= amount) {
                    return inserted;
                }
                if (mount.sticky() || mount.preferredAttempt == attempt
                        || this.network.isQueuedForRemoval(mount.storage())) {
                    continue;
                }
                inserted += insertIntoStorage(mount.storage(), what, amount - inserted, source, context);
            }
        }

        return inserted;
    }

    private long insertIntoStorage(MEStorage storage, AEKey what, long amount, BaseActionSource source,
            TransferAttempt context) {
        return context.transfer(storage, amount);
    }

    long extract(AEKey what, long amount, BaseActionSource source, TransferAttempt context) {
        if (active) return 0;
        active = true;
        try {
            return extractRouted(what, amount, source, context);
        } finally {
            active = false;
        }
    }

    private long extractRouted(AEKey what, long amount, BaseActionSource source, TransferAttempt context) {
        MEStorage.checkPreconditions(what, amount, source);
        if (this.isPermissionDenied(source, SecurityPermissions.EXTRACT)) {
            return 0;
        }
        if (this.isReshuffleLocked(what, source) || this.network.isInUse() || amount == 0) {
            return 0;
        }

        this.routingIndex.resolve();
        long extracted = 0;
        boolean wasInUse = this.network.enterMountedStorageUse();
        try {
            for (MountedStorage mount : this.routingIndex.extractionCandidates(what, context)) {
                if (extracted >= amount) break;
                if (!this.network.isQueuedForRemoval(mount.storage())) {
                    extracted += extractFromStorage(mount.storage(), what, amount - extracted, source, context);
                }
            }
        } finally {
            this.network.exitMountedStorageUse(wasInUse);
        }

        return extracted;
    }

    private long extractFromStorage(MEStorage storage, AEKey what, long amount, BaseActionSource source,
            TransferAttempt context) {
        return context.transfer(storage, amount);
    }

    boolean canExtract(AEKey key, BaseActionSource source, @Nullable TransferAttempt simulation) {
        MEStorage.checkPreconditions(key, 1, Actionable.SIMULATE, source);
        if (active) return false;
        active = true;
        try {
            if (isPermissionDenied(source, SecurityPermissions.EXTRACT) || isReshuffleLocked(key, source)
                    || network.isInUse())
                return false;
            routingIndex.resolve();
            boolean previous = network.enterMountedStorageUse();
            try {
                return routingIndex.canExtract(key, source, simulation, network);
            } finally {
                network.exitMountedStorageUse(previous);
            }
        } finally {
            active = false;
        }
    }

    private boolean isReshuffleLocked(AEKey what, BaseActionSource source) {
        return !(source instanceof ReshuffleActionSource) && this.reshuffleLockedTypes.contains(what.getType());
    }

    private boolean isPermissionDenied(BaseActionSource source, SecurityPermissions permission) {
        ISecurityGrid security = this.network.getGrid().getCache(ISecurityGrid.class);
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
            if (sourceGrid != this.network.getGrid()) {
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

    void flushQueuedOperations() {
        if (!this.craftingOutputInterceptorRemoveQueue.isEmpty()) {
            for (MEStorage interceptor : this.craftingOutputInterceptorRemoveQueue) {
                this.craftingOutputInterceptors.remove(interceptor);
            }
            this.craftingOutputInterceptorRemoveQueue.clear();
        }

        if (!this.craftingOutputInterceptorAddQueue.isEmpty()) {
            for (MEStorage interceptor : this.craftingOutputInterceptorAddQueue) {
                this.craftingOutputInterceptors.add(interceptor);
            }
            this.craftingOutputInterceptorAddQueue.clear();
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

}
