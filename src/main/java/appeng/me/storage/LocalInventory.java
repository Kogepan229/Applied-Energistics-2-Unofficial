package appeng.me.storage;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

/** Quantities of local mounts only. Network links never contribute a local quantity. */
@NullMarked
final class LocalInventory {

    final NetworkStorage network;
    final ExactAmounts amounts = new ExactAmounts();
    final ReferenceOpenHashSet<InventoryView> views = new ReferenceOpenHashSet<>();
    private final Map<NetworkStorage.MountedStorage, Mount> mounts = new IdentityHashMap<>();
    private final ReferenceOpenHashSet<Mount> dirty = new ReferenceOpenHashSet<>();
    private long revision;
    private int completeDemands;
    private final it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap<AEKey> keyDemands = new it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap<>();
    // Exact quantities before the batch being resolved, for its first change of each key.
    private static final long UNRECORDED = -1;
    private final Object2LongOpenHashMap<AEKey> before = new Object2LongOpenHashMap<>();
    private final Object2ObjectOpenHashMap<AEKey, BigInteger> largeBefore = new Object2ObjectOpenHashMap<>();
    private final SpareKeySet spareKeys = new SpareKeySet();

    LocalInventory(NetworkStorage network) {
        this.network = network;
        before.defaultReturnValue(UNRECORDED);
    }

    long revision() {
        return revision;
    }

    private void schedule() {
        if (completeDemands > 0 || !keyDemands.isEmpty()) StorageUpdateCoordinator.changed(this);
    }

    void subscribe(InventoryView view, boolean complete, java.util.Set<AEKey> keys) {
        views.add(view);
        if (complete) {
            if (completeDemands++ == 0) {
                for (Mount mount : mounts.values()) {
                    mount.full = true;
                    dirty.add(mount);
                }
            }
        } else for (AEKey key : keys) watchKey(key);
        schedule();
    }

    void unsubscribe(InventoryView view, boolean complete, java.util.Set<AEKey> keys) {
        views.remove(view);
        if (complete) completeDemands--;
        else for (AEKey key : keys) {
            int count = keyDemands.getInt(key);
            if (count <= 1) keyDemands.removeInt(key);
            else keyDemands.put(key, count - 1);
        }
        if (completeDemands > 0) return;
        if (keyDemands.isEmpty()) {
            // No remaining reader needs quantities or removed mount history.
            amounts.clear();
            dirty.clear();
            for (Mount mount : mounts.values()) {
                mount.amounts.clear();
                mount.keys.clear();
                mount.full = true;
            }
            revision++;
            return;
        }
        for (Mount mount : mounts.values()) {
            mount.full = true;
            dirty.add(mount);
        }
        schedule();
    }

    void watchKey(AEKey key) {
        if (keyDemands.addTo(key, 1) == 0) {
            for (Mount mount : mounts.values()) {
                if (!mount.full) mount.keys.add(key);
                dirty.add(mount);
            }
            schedule();
        }
    }

    void invalidateKey(AEKey key) {
        for (Mount mount : mounts.values()) changed(mount.storage, key);
    }

    void mount(NetworkStorage.MountedStorage storage) {
        Mount mount = new Mount(storage);
        mounts.put(storage, mount);
        dirty.add(mount);
        schedule();
        // A local mount's contents reach views as an ordinary batch. Only a link adds a reachability edge.
        if (storage.linkedNetwork() != null) invalidateViews();
    }

    void unmount(NetworkStorage.MountedStorage storage) {
        Mount mount = mounts.remove(storage);
        if (mount != null) {
            if (completeDemands == 0 && keyDemands.isEmpty()) dirty.remove(mount);
            else {
                mount.removed = true;
                mount.full = true;
                dirty.add(mount);
                schedule();
            }
        }
        // Removed local contents are published as zero quantities by the next batch.
        if (storage.linkedNetwork() != null) invalidateViews();
    }

    void changed(NetworkStorage.MountedStorage storage, AEKey key) {
        Mount mount = mounts.get(storage);
        if (mount == null || storage.linkedNetwork() != null) return;
        if (completeDemands == 0 && !keyDemands.containsKey(key)) return;
        if (!mount.full) mount.keys.add(key);
        dirty.add(mount);
        schedule();
    }

    /**
     * Rereads a whole mount. Its local contents reach views as a diff batch. Pass {@code topologyChanged} when the
     * mount is or was a link, because its destination or visibility shapes view reachability.
     */
    void changed(NetworkStorage.MountedStorage storage, appeng.api.storage.StorageFullChangeReason reason,
            String source, boolean topologyChanged) {
        Mount mount = mounts.get(storage);
        if (mount == null) return;
        mount.full = true;
        mount.keys.clear();
        dirty.add(mount);
        schedule();
        if (topologyChanged) {
            for (InventoryView view : new ArrayList<>(views)) view.invalidate(reason, source);
        }
    }

    private void invalidateViews() {
        for (InventoryView view : new ArrayList<>(views)) view.invalidate();
    }

    Batch resolve() {
        Mount[] changes = dirty.toArray(new Mount[0]);
        dirty.clear();
        boolean inUse = network.enterMountedStorageUse();
        try {
            for (Mount mount : changes) {
                boolean full = mount.full;
                mount.full = false;
                ObjectOpenHashSet<AEKey> keys = mount.keys;
                mount.keys = spareKeys.take();
                if (full) {
                    Object2LongOpenHashMap<AEKey> snapshot = new Object2LongOpenHashMap<>();
                    if (!mount.removed && mount.storage.linkedNetwork() == null) {
                        if (completeDemands > 0)
                            mount.storage.storage().visitAmounts((key, amount) -> { snapshot.addTo(key, amount); });
                        else for (AEKey key : keyDemands.keySet()) {
                            snapshot.put(key, mount.storage.storage().readAmount(key));
                        }
                    }
                    replaceAll(mount, snapshot);
                } else {
                    for (AEKey key : keys) {
                        replace(
                                mount,
                                key,
                                mount.removed || mount.storage.linkedNetwork() != null ? 0
                                        : mount.storage.storage().readAmount(key));
                    }
                }
                spareKeys.recycle(keys);
            }
            return collectChanges();
        } finally {
            network.exitMountedStorageUse(inUse);
            int size = before.size();
            before.clear();
            before.trim(SpareKeySet.retainedKeys(size));
            largeBefore.clear();
        }
    }

    private Batch collectChanges() {
        long from = revision;
        int capacity = before.size();
        AEKey[] keys = new AEKey[capacity];
        long[] olds = new long[capacity];
        long[] values = new long[capacity];
        @Nullable
        BigInteger @Nullable [] largeOlds = null;
        @Nullable
        BigInteger @Nullable [] largeValues = null;
        int size = 0;
        var entries = before.object2LongEntrySet().fastIterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            AEKey key = entry.getKey();
            long old = entry.getLongValue();
            long value = amounts.small(key);
            BigInteger largeOld = largeBefore.isEmpty() ? null : largeBefore.get(key);
            BigInteger largeValue = amounts.large(key);
            if (old == value && Objects.equals(largeOld, largeValue)) continue;
            if (largeOlds == null && (largeOld != null || largeValue != null)) {
                largeOlds = new BigInteger[capacity];
                largeValues = new BigInteger[capacity];
            }
            keys[size] = key;
            olds[size] = old;
            values[size] = value;
            if (largeOlds != null) {
                largeOlds[size] = largeOld;
                largeValues[size] = largeValue;
            }
            size++;
        }
        if (size > 0) revision++;
        return new Batch(this, from, revision, keys, olds, values, largeOlds, largeValues, size);
    }

    private void replace(Mount mount, AEKey key, long value) {
        long old = mount.amounts.getLong(key);
        updateAmount(key, old, value);
        if (old == value) return;
        if (value == 0) mount.amounts.removeLong(key);
        else mount.amounts.put(key, value);
    }

    private void replaceAll(Mount mount, Object2LongOpenHashMap<AEKey> snapshot) {
        var previous = mount.amounts.object2LongEntrySet().fastIterator();
        while (previous.hasNext()) {
            var entry = previous.next();
            if (!snapshot.containsKey(entry.getKey())) {
                updateAmount(entry.getKey(), entry.getLongValue(), 0);
            }
        }
        var current = snapshot.object2LongEntrySet().fastIterator();
        while (current.hasNext()) {
            var entry = current.next();
            AEKey key = entry.getKey();
            long value = entry.getLongValue();
            updateAmount(key, mount.amounts.getLong(key), value);
            if (value == 0) current.remove();
        }
        mount.amounts = snapshot;
    }

    private void updateAmount(AEKey key, long old, long value) {
        if (value < 0) throw new IllegalStateException("Negative observed storage quantity");
        if (old == value) return;
        // The first change of a key in this batch records its exact quantity before the batch.
        if (before.putIfAbsent(key, amounts.small(key)) == UNRECORDED) {
            BigInteger large = amounts.large(key);
            if (large != null) largeBefore.put(key, large);
        }
        amounts.add(key, value - old);
    }

    /** Changed keys with exact quantities before and after. Quantities above a long are in the large arrays. */
    static final class Batch {

        private final LocalInventory source;
        private final long from;
        private final long to;
        private final AEKey[] keys;
        private final long[] before;
        private final long[] after;
        private final @Nullable BigInteger @Nullable [] largeBefore;
        private final @Nullable BigInteger @Nullable [] largeAfter;
        private final int size;

        private Batch(LocalInventory source, long from, long to, AEKey[] keys, long[] before, long[] after,
                @Nullable BigInteger @Nullable [] largeBefore, @Nullable BigInteger @Nullable [] largeAfter, int size) {
            this.source = source;
            this.from = from;
            this.to = to;
            this.keys = keys;
            this.before = before;
            this.after = after;
            this.largeBefore = largeBefore;
            this.largeAfter = largeAfter;
            this.size = size;
        }

        LocalInventory source() {
            return source;
        }

        long from() {
            return from;
        }

        long to() {
            return to;
        }

        int size() {
            return size;
        }

        AEKey key(int index) {
            return keys[index];
        }

        /** The change of the quantity the long API exposes, which saturates at {@link Long#MAX_VALUE}. */
        long exposedDelta(int index) {
            long next = largeAfter != null && largeAfter[index] != null ? Long.MAX_VALUE : after[index];
            long previous = largeBefore != null && largeBefore[index] != null ? Long.MAX_VALUE : before[index];
            return next - previous;
        }

        /** Adds this change's exact difference to the key's quantity in {@code target}. */
        void applyTo(ExactAmounts target, int index) {
            BigInteger previous = largeBefore == null ? null : largeBefore[index];
            BigInteger next = largeAfter == null ? null : largeAfter[index];
            if (previous == null && next == null) {
                target.add(keys[index], after[index] - before[index]);
            } else {
                if (previous == null) previous = BigInteger.valueOf(before[index]);
                if (next == null) next = BigInteger.valueOf(after[index]);
                target.add(keys[index], next.subtract(previous));
            }
        }

        void publish() {
            if (from == to) return;
            for (InventoryView view : new ArrayList<>(source.views)) view.apply(this);
        }
    }

    private static final class Mount {

        final NetworkStorage.MountedStorage storage;
        Object2LongOpenHashMap<AEKey> amounts = new Object2LongOpenHashMap<>();
        ObjectOpenHashSet<AEKey> keys = new ObjectOpenHashSet<>();
        boolean full = true;
        boolean removed;

        Mount(NetworkStorage.MountedStorage storage) {
            this.storage = storage;
        }
    }
}
