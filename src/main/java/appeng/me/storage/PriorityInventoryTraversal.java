package appeng.me.storage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountConsumer;
import appeng.api.storage.StorageConnection;
import appeng.me.storage.NetworkStorage.MountedStorage;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

/** Captures visible local quantities by priority, then delivers them in nested priority order. */
@NullMarked
final class PriorityInventoryTraversal {

    private final boolean ascendingPriority;
    private final ReferenceOpenHashSet<NetworkStorage> activeNetworks = new ReferenceOpenHashSet<>();
    private final IdentityHashMap<NetworkStorage, Int2ObjectOpenHashMap<LocalGroup>> localGroups = new IdentityHashMap<>();
    private final List<PriorityEntry> entries = new ArrayList<>();

    private PriorityInventoryTraversal(boolean ascendingPriority) {
        this.ascendingPriority = ascendingPriority;
    }

    static void visit(NetworkStorage root, boolean ascendingPriority, AmountConsumer consumer) {
        PriorityInventoryTraversal traversal = new PriorityInventoryTraversal(ascendingPriority);
        traversal.collect(root, new int[0], null);
        traversal.entries.sort((left, right) -> comparePaths(left.path, right.path, ascendingPriority));
        // Finish collection and release all mount guards before invoking callbacks that may transfer or remount.
        for (PriorityEntry entry : traversal.entries) consumer.accept(entry.key, entry.amount);
    }

    private void collect(NetworkStorage network, int[] path, @Nullable Predicate<AEKey> filter) {
        // Only the current path blocks cycles. A sibling path may expose different keys in the same network.
        if (!activeNetworks.add(network)) return;
        boolean wasInUse = network.enterMountedStorageUse();
        try {
            for (StorageMountOrder.PriorityGroup group : network.getMountOrder().priorityGroups(ascendingPriority)) {
                MountedStorage[] mounts = group.mounts();
                for (int i = 0; i < mounts.length; i++) {
                    MountedStorage mount = mounts[i];
                    if (network.isQueuedForRemoval(mount.storage())) continue;
                    StorageConnection connection = mount.connection();
                    NetworkStorage linked = mount.linkedNetwork();
                    if (connection == null || linked == null
                            || activeNetworks.contains(linked)
                            || !connection.canListAvailableContents())
                        continue;
                    @Nullable
                    Predicate<AEKey> childFilter = filter;
                    if (connection.hasVisibilityFilter()) {
                        childFilter = filter == null ? connection::isVisible : filter.and(connection::isVisible);
                    }
                    collect(linked, appendPath(path, group.priority(), group.mountOrder(i)), childFilter);
                }
                collectLocalEntries(network, group, path, filter);
            }
        } finally {
            activeNetworks.remove(network);
            network.exitMountedStorageUse(wasInUse);
        }
    }

    private void collectLocalEntries(NetworkStorage network, StorageMountOrder.PriorityGroup group, int[] path,
            @Nullable Predicate<AEKey> filter) {
        LocalGroup local = getLocalGroup(network, group);
        int[] localPath = appendPath(path, group.priority(), 0);
        for (var entry : local.amounts) {
            AEKey key = entry.getKey();
            // Mark only visible keys: another path may admit a key rejected on this one.
            if ((filter == null || filter.test(key)) && local.emittedKeys.add(key)) {
                entries.add(new PriorityEntry(key, entry.getLongValue(), localPath));
            }
        }
    }

    private LocalGroup getLocalGroup(NetworkStorage network, StorageMountOrder.PriorityGroup group) {
        var byPriority = localGroups.computeIfAbsent(network, ignored -> new Int2ObjectOpenHashMap<>());
        LocalGroup cached = byPriority.get(group.priority());
        if (cached != null) return cached;
        LocalGroup local = new LocalGroup();
        for (MountedStorage mount : group.mounts()) {
            if (!network.isQueuedForRemoval(mount.storage()) && mount.linkedNetwork() == null) {
                mount.storage().visitAmounts(local::add);
            }
        }
        // Keep unfiltered quantities so all paths can reuse the same storage scan.
        byPriority.put(group.priority(), local);
        return local;
    }

    private static int[] appendPath(int[] parent, int priority, int mountOrder) {
        int[] path = Arrays.copyOf(parent, parent.length + 2);
        path[parent.length] = priority;
        path[parent.length + 1] = mountOrder;
        return path;
    }

    private static int comparePaths(int[] left, int[] right, boolean ascending) {
        int length = Math.min(left.length, right.length);
        for (int i = 0; i < length; i += 2) {
            int priority = Integer.compare(left[i], right[i]);
            if (priority != 0) return ascending ? priority : -priority;
            int order = Integer.compare(left[i + 1], right[i + 1]);
            if (order != 0) return order;
        }
        return Integer.compare(left.length, right.length);
    }

    private static final class LocalGroup {

        private final KeyCounter amounts = new KeyCounter();
        private final ObjectOpenHashSet<AEKey> emittedKeys = new ObjectOpenHashSet<>();

        private void add(AEKey key, long amount) {
            long previous = amounts.get(key);
            // This is an append-only capture; saturating here cannot lose a subsequent negative delta.
            amounts.set(key, previous > Long.MAX_VALUE - amount ? Long.MAX_VALUE : previous + amount);
        }
    }

    @com.github.bsideup.jabel.Desugar
    private record PriorityEntry(AEKey key, long amount, int[] path) {}
}
