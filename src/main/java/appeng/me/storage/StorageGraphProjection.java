package appeng.me.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

@NullMarked
public final class StorageGraphProjection {

    private final @Nullable KeyCounter out;
    private final @Nullable EntryConsumer priorityConsumer;
    private final boolean ascendingPriority;
    private final IdentityHashMap<NetworkStorage, KeyCounter> completeLocalStacks = new IdentityHashMap<>();
    private final IdentityHashMap<NetworkStorage, Map<Integer, KeyCounter>> priorityLocalStacks = new IdentityHashMap<>();
    private final IdentityHashMap<NetworkStorage, SeenKeys> emittedKeys = new IdentityHashMap<>();
    private final IdentityHashMap<NetworkStorage, Map<Integer, SeenKeys>> emittedPriorityKeys = new IdentityHashMap<>();
    private final List<PriorityEntry> priorityEntries = new ArrayList<>();
    private static final ThreadLocal<ProjectionContext> ACTIVE_CONTEXT = new ThreadLocal<>();

    private StorageGraphProjection(KeyCounter out) {
        this.out = out;
        this.priorityConsumer = null;
        this.ascendingPriority = true;
    }

    private StorageGraphProjection(boolean ascendingPriority, EntryConsumer consumer) {
        this.out = null;
        this.priorityConsumer = consumer;
        this.ascendingPriority = ascendingPriority;
    }

    public static void projectAvailableStacks(NetworkStorage root, KeyCounter out) {
        new StorageGraphProjection(out).projectAvailableStacks(root, Branch.empty(), java.util.Optional.empty());
    }

    static void projectAvailableStacks(NetworkStorage root, KeyCounter out,
            java.util.Optional<Predicate<AEKey>> filter) {
        new StorageGraphProjection(out).projectAvailableStacks(root, Branch.empty(), filter);
    }

    static boolean projectAvailableStacksInCurrentBranch(NetworkStorage network, KeyCounter out) {
        ProjectionContext context = ACTIVE_CONTEXT.get();
        if (context == null) {
            return false;
        }

        new StorageGraphProjection(out).projectAvailableStacks(network, context.branch(), java.util.Optional.empty());
        return true;
    }

    public static void forEachAvailableStacksByPriority(NetworkStorage root, boolean ascendingPriority,
            EntryConsumer consumer) {
        StorageGraphProjection projection = new StorageGraphProjection(ascendingPriority, consumer);
        projection.projectAvailableStacksByPriority(root, Branch.empty(), java.util.Optional.empty());
        projection.emitPriorityEntries();
    }

    public void projectAvailableStacks(NetworkStorage network, Branch branch,
            java.util.Optional<Predicate<AEKey>> filter) {
        Branch entered = branch.enter(network);
        if (entered == null) {
            return;
        }

        boolean wasInUse = network.enterMountedStorageUse();
        ProjectionContext previousContext = ACTIVE_CONTEXT.get();
        ACTIVE_CONTEXT.set(new ProjectionContext(entered));
        try {
            for (NetworkStorage.StorageProjectionPlan.PriorityGroup group : network.getProjectionPlan()
                    .priorityGroups()) {
                for (NetworkStorage.MountedStorage mount : group.mounts()) {
                    if (network.isQueuedForRemoval(mount.storage())) {
                        continue;
                    }
                    NetworkBridge bridge = mount.bridge();
                    if (bridge != null) {
                        NetworkStorage linkedNetwork = mount.linkedNetwork();
                        if (linkedNetwork != null && linkedNetwork != network) {
                            bridge.projectAvailableStacks(this, entered, filter);
                        }
                    }
                }
            }
            emitLocalStacks(network, getCompleteLocalStacks(network), filter.orElse(null));
        } finally {
            if (previousContext == null) {
                ACTIVE_CONTEXT.remove();
            } else {
                ACTIVE_CONTEXT.set(previousContext);
            }
            network.exitMountedStorageUse(wasInUse);
        }
    }

    private KeyCounter getCompleteLocalStacks(NetworkStorage network) {
        KeyCounter cached = this.completeLocalStacks.get(network);
        if (cached != null) {
            return cached;
        }

        KeyCounter localStacks = new KeyCounter();
        for (NetworkStorage.StorageProjectionPlan.PriorityGroup group : network.getProjectionPlan().priorityGroups()) {
            collectLocalStacks(network, group.mounts(), localStacks);
        }
        this.completeLocalStacks.put(network, localStacks);
        return localStacks;
    }

    private void collectLocalStacks(NetworkStorage network, NetworkStorage.MountedStorage[] mounts,
            KeyCounter localStacks) {
        for (NetworkStorage.MountedStorage mount : mounts) {
            if (network.isQueuedForRemoval(mount.storage())) {
                continue;
            }
            NetworkBridge bridge = mount.bridge();
            if (bridge != null) {
                NetworkStorage linkedNetwork = mount.linkedNetwork();
                if (linkedNetwork == null) {
                    mount.storage().getAvailableStacks(localStacks);
                }
            } else if (!mount.isSelfNetworkLink()) {
                mount.storage().getAvailableStacks(localStacks);
            }
        }
    }

    public void projectAvailableStacksByPriority(NetworkStorage network, Branch branch,
            java.util.Optional<Predicate<AEKey>> filter) {
        Branch entered = branch.enter(network);
        if (entered == null) {
            return;
        }

        boolean wasInUse = network.enterMountedStorageUse();
        ProjectionContext previousContext = ACTIVE_CONTEXT.get();
        ACTIVE_CONTEXT.set(new ProjectionContext(entered));
        try {
            for (NetworkStorage.StorageProjectionPlan.PriorityGroup group : network.getProjectionPlan()
                    .priorityGroups(this.ascendingPriority)) {
                int priority = group.priority();
                NetworkStorage.MountedStorage[] mounts = group.mounts();
                for (int i = 0; i < mounts.length; i++) {
                    NetworkStorage.MountedStorage mount = mounts[i];
                    if (network.isQueuedForRemoval(mount.storage())) {
                        continue;
                    }
                    NetworkBridge bridge = mount.bridge();
                    if (bridge != null) {
                        NetworkStorage linkedNetwork = mount.linkedNetwork();
                        if (linkedNetwork != null && linkedNetwork != network) {
                            bridge.projectAvailableStacksByPriority(
                                    this,
                                    network,
                                    entered.withPriority(network, priority, group.mountOrder(i)),
                                    priority,
                                    filter);
                        }
                    }
                }
                emitPriorityLocalStacks(
                        network,
                        priority,
                        getPriorityLocalStacks(network, priority, mounts),
                        filter.orElse(null),
                        entered,
                        group);
            }
        } finally {
            if (previousContext == null) {
                ACTIVE_CONTEXT.remove();
            } else {
                ACTIVE_CONTEXT.set(previousContext);
            }
            network.exitMountedStorageUse(wasInUse);
        }
    }

    private KeyCounter getPriorityLocalStacks(NetworkStorage network, int priority,
            NetworkStorage.MountedStorage[] mounts) {
        Map<Integer, KeyCounter> stacksByPriority = this.priorityLocalStacks
                .computeIfAbsent(network, ignored -> new HashMap<>());
        KeyCounter cached = stacksByPriority.get(priority);
        if (cached != null) {
            return cached;
        }

        KeyCounter localStacks = new KeyCounter();
        collectLocalStacks(network, mounts, localStacks);
        stacksByPriority.put(priority, localStacks);
        return localStacks;
    }

    private void emitLocalStacks(NetworkStorage network, KeyCounter stacks, @Nullable Predicate<AEKey> filter) {
        KeyCounter out = this.out;
        if (out == null) {
            throw new IllegalStateException("Projection was not created for complete-list output");
        }

        SeenKeys emittedForNetwork = this.emittedKeys.computeIfAbsent(network, ignored -> new SeenKeys());
        stacks.forEachEntry((key, amount) -> {
            if ((filter == null || filter.test(key)) && emittedForNetwork.mark(key)) {
                out.add(key, amount);
            }
        });
    }

    private void emitPriorityLocalStacks(NetworkStorage network, int priority, KeyCounter stacks,
            @Nullable Predicate<AEKey> filter, Branch branch,
            NetworkStorage.StorageProjectionPlan.PriorityGroup group) {
        Map<Integer, SeenKeys> emittedForNetwork = this.emittedPriorityKeys
                .computeIfAbsent(network, ignored -> new HashMap<>());
        SeenKeys emittedForPriority = emittedForNetwork.computeIfAbsent(priority, ignored -> new SeenKeys());
        for (Object2LongMap.Entry<AEKey> entry : stacks) {
            AEKey key = entry.getKey();
            if ((filter == null || filter.test(key)) && emittedForPriority.mark(key)) {
                Branch localBranch = branch.withPriority(network, priority, 0);
                this.priorityEntries.add(new PriorityEntry(key, entry.getLongValue(), localBranch.priorityPath()));
            }
        }
    }

    private void emitPriorityEntries() {
        EntryConsumer consumer = this.priorityConsumer;
        if (consumer == null) {
            throw new IllegalStateException("Projection was not created for priority output");
        }

        this.priorityEntries
                .sort((left, right) -> comparePriorityPaths(left.priorityPath, right.priorityPath, ascendingPriority));
        for (PriorityEntry entry : this.priorityEntries) {
            consumer.add(entry.key, entry.amount);
        }
    }

    @FunctionalInterface
    public interface EntryConsumer {

        void add(AEKey key, long amount);
    }

    private static final class SeenKeys {

        private final Object2IntOpenHashMap<AEKey> seenEpochs = new Object2IntOpenHashMap<>();
        private int epoch = 1;

        private SeenKeys() {
            this.seenEpochs.defaultReturnValue(0);
        }

        private boolean mark(AEKey key) {
            if (this.seenEpochs.getInt(key) == this.epoch) {
                return false;
            }
            this.seenEpochs.put(key, this.epoch);
            return true;
        }
    }

    private static int comparePriorityPaths(int[] left, int[] right, boolean ascendingPriority) {
        int length = Math.min(left.length, right.length);
        for (int i = 0; i < length; i += 2) {
            int priorityResult = Integer.compare(left[i], right[i]);
            if (priorityResult != 0) {
                return ascendingPriority ? priorityResult : -priorityResult;
            }
            int orderResult = Integer.compare(left[i + 1], right[i + 1]);
            if (orderResult != 0) {
                return orderResult;
            }
        }
        return Integer.compare(left.length, right.length);
    }

    public static final class Branch {

        private final Set<NetworkStorage> visitedNetworks;
        private final int[] priorityPath;

        private Branch(Set<NetworkStorage> visitedNetworks, int[] priorityPath) {
            this.visitedNetworks = visitedNetworks;
            this.priorityPath = priorityPath;
        }

        private static Branch empty() {
            return new Branch(Collections.newSetFromMap(new IdentityHashMap<>()), new int[0]);
        }

        private @Nullable Branch enter(NetworkStorage network) {
            if (this.visitedNetworks.contains(network)) {
                return null;
            }
            Set<NetworkStorage> visitedCopy = Collections.newSetFromMap(new IdentityHashMap<>());
            visitedCopy.addAll(this.visitedNetworks);
            visitedCopy.add(network);
            return new Branch(visitedCopy, this.priorityPath);
        }

        public Branch withPriority(NetworkStorage network, int priority) {
            return withPriority(network, priority, 0);
        }

        public Branch withPriority(NetworkStorage network, int priority, int mountOrder) {
            Set<NetworkStorage> visitedCopy = Collections.newSetFromMap(new IdentityHashMap<>());
            visitedCopy.addAll(this.visitedNetworks);
            int[] priorityPath = new int[this.priorityPath.length + 2];
            System.arraycopy(this.priorityPath, 0, priorityPath, 0, this.priorityPath.length);
            priorityPath[this.priorityPath.length] = priority;
            priorityPath[this.priorityPath.length + 1] = mountOrder;
            return new Branch(visitedCopy, priorityPath);
        }

        private int[] priorityPath() {
            return this.priorityPath;
        }
    }

    private static final class PriorityEntry {

        private final AEKey key;
        private final long amount;
        private final int[] priorityPath;

        private PriorityEntry(AEKey key, long amount, int[] priorityPath) {
            this.key = key;
            this.amount = amount;
            this.priorityPath = priorityPath;
        }
    }

    private static final class ProjectionContext {

        private final Branch branch;

        private ProjectionContext(Branch branch) {
            this.branch = branch;
        }

        private Branch branch() {
            return this.branch;
        }
    }
}
