package appeng.me.storage;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;

import org.jspecify.annotations.NullMarked;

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

    LocalInventory(NetworkStorage network) {
        this.network = network;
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
        Object2ObjectOpenHashMap<AEKey, Number> before = new Object2ObjectOpenHashMap<>();
        Mount[] changes = dirty.toArray(new Mount[0]);
        dirty.clear();
        boolean inUse = network.enterMountedStorageUse();
        try {
            for (Mount mount : changes) {
                boolean full = mount.full;
                mount.full = false;
                ObjectOpenHashSet<AEKey> keys = mount.keys;
                mount.keys = new ObjectOpenHashSet<>();
                if (full) {
                    Object2LongOpenHashMap<AEKey> snapshot = new Object2LongOpenHashMap<>();
                    if (!mount.removed && mount.storage.linkedNetwork() == null) {
                        if (completeDemands > 0)
                            mount.storage.storage().visitAmounts((key, amount) -> { snapshot.addTo(key, amount); });
                        else for (AEKey key : keyDemands.keySet()) {
                            snapshot.put(key, mount.storage.storage().readAmount(key));
                        }
                    }
                    replaceAll(mount, snapshot, before);
                } else {
                    for (AEKey key : keys) {
                        replace(
                                mount,
                                key,
                                mount.removed || mount.storage.linkedNetwork() != null ? 0
                                        : mount.storage.storage().readAmount(key),
                                before);
                    }
                }
            }
        } finally {
            network.exitMountedStorageUse(inUse);
        }
        Object2ObjectOpenHashMap<AEKey, Change> changesByKey = new Object2ObjectOpenHashMap<>();
        before.forEach((key, old) -> {
            Number value = amounts.exact(key);
            if (!old.equals(value)) changesByKey.put(key, new Change(old, value));
        });
        long from = revision;
        if (!changesByKey.isEmpty()) revision++;
        return new Batch(this, from, revision, changesByKey);
    }

    private void replace(Mount mount, AEKey key, long value, Map<AEKey, Number> before) {
        long old = mount.amounts.getLong(key);
        updateAmount(key, old, value, before);
        if (old == value) return;
        if (value == 0) mount.amounts.removeLong(key);
        else mount.amounts.put(key, value);
    }

    private void replaceAll(Mount mount, Object2LongOpenHashMap<AEKey> snapshot, Map<AEKey, Number> before) {
        var previous = mount.amounts.object2LongEntrySet().fastIterator();
        while (previous.hasNext()) {
            var entry = previous.next();
            if (!snapshot.containsKey(entry.getKey())) {
                updateAmount(entry.getKey(), entry.getLongValue(), 0, before);
            }
        }
        var current = snapshot.object2LongEntrySet().fastIterator();
        while (current.hasNext()) {
            var entry = current.next();
            AEKey key = entry.getKey();
            long value = entry.getLongValue();
            updateAmount(key, mount.amounts.getLong(key), value, before);
            if (value == 0) current.remove();
        }
        mount.amounts = snapshot;
    }

    private void updateAmount(AEKey key, long old, long value, Map<AEKey, Number> before) {
        if (value < 0) throw new IllegalStateException("Negative observed storage quantity");
        if (old == value) return;
        before.computeIfAbsent(key, amounts::exact);
        amounts.add(key, value - old);
    }

    @com.github.bsideup.jabel.Desugar
    record Change(Number before, Number after) {}

    @com.github.bsideup.jabel.Desugar
    record Batch(LocalInventory source, long from, long to, Map<AEKey, Change> changes) {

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
