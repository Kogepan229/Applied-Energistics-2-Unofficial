package appeng.me.storage;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.storage.DelegatingMEStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeListener;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.Subscription;
import appeng.api.storage.TickingMEStorage;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

/** Server-thread storage commit coordinator. Internal invalidation never invokes watcher callbacks. */
@NullMarked
public final class StorageUpdateCoordinator {

    private static final Map<MountableStorage, Entry> entries = new IdentityHashMap<>();
    private static final ArrayDeque<Entry> pending = new ArrayDeque<>();
    private static final ReferenceOpenHashSet<LocalInventory> locals = new ReferenceOpenHashSet<>();
    private static final ReferenceOpenHashSet<StorageMonitor> monitors = new ReferenceOpenHashSet<>();
    private static boolean flushing;
    private static boolean publishing;
    private static long routingRevision;

    private StorageUpdateCoordinator() {}

    public static long routingRevision() {
        return routingRevision;
    }

    static void routingChanged() {
        routingRevision++;
    }

    public static void matchingRulesChanged() {
        routingChanged();
        for (Entry entry : entries.values()) entry.recordFullDirty();
    }

    public static void refreshExternal(MEStorage storage) {
        refreshExternal(storage, new ReferenceOpenHashSet<>());
        flush();
    }

    private static void refreshExternal(MEStorage storage, ReferenceOpenHashSet<MEStorage> visited) {
        if (!visited.add(storage)) return;
        // A hook observes this endpoint only. The coordinator owns traversal and deduplicates every endpoint.
        pollExternal(storage);
        if (storage instanceof NetworkStorage network) {
            for (NetworkStorage.MountedStorage mount : network.getMountedStorages()) {
                refreshExternal(mount.storage(), visited);
            }
        } else if (storage instanceof StorageConnection connection) {
            MEStorage target = connection.getConnectedStorage();
            if (target == null) target = NetworkStorage.resolve(connection.getLinkedNetwork());
            if (target != null) refreshExternal(target, visited);
        } else if (storage instanceof DelegatingMEStorage delegate) {
            refreshExternal(delegate.getDelegate(), visited);
        }
    }

    /**
     * Poll one external source, preserving its subscription and adaptive scheduling result. Does not publish watchers.
     */
    public static appeng.api.networking.ticking.TickRateModulation pollExternal(MEStorage storage) {
        if (!(storage instanceof TickingMEStorage ticking))
            return appeng.api.networking.ticking.TickRateModulation.SLEEP;
        Entry entry = entries.get(storage);
        return ticking.onTick(entry == null ? DISCARD_CHANGES : entry);
    }

    private static final StorageChangeSink DISCARD_CHANGES = new StorageChangeSink() {

        @Override
        public void recordExactDelta(AEKey key, long delta) {}

        @Override
        public void recordDirtyKey(AEKey key) {}

        @Override
        public void recordFullDirty() {}
    };

    public static Subscription subscribe(MountableStorage source, StorageChangeSink consumer) {
        return subscribe(source, consumer, true);
    }

    public static Subscription subscribeSource(MountableStorage source, StorageChangeSink consumer) {
        return subscribe(source, consumer, false);
    }

    private static Subscription subscribe(MountableStorage source, StorageChangeSink consumer, boolean contents) {
        Entry entry = entries.get(source);
        if (entry == null) {
            entry = new Entry(source);
            entries.put(source, entry);
            source.setChangeSink(entry);
        }
        Registration registration = new Registration(entry, consumer, contents);
        entry.consumers.add(registration);
        entry.recordFullDirty();
        return registration;
    }

    static void changed(LocalInventory local) {
        locals.add(local);
    }

    public static void schedulePublication(StorageMonitor monitor) {
        monitors.add(monitor);
    }

    public static void cancelPublication(StorageMonitor monitor) {
        monitors.remove(monitor);
    }

    /** Resolve all local sources before applying any local batch to a view. */
    public static void flush() {
        if (flushing || (pending.isEmpty() && locals.isEmpty())) return;
        flushing = true;
        try {
            List<LocalInventory.Batch> batches = new ArrayList<>();
            do {
                while (!pending.isEmpty()) pending.remove().drain();
                LocalInventory[] changed = locals.toArray(new LocalInventory[0]);
                locals.clear();
                for (LocalInventory local : changed) batches.add(local.resolve());
            } while (!pending.isEmpty() || !locals.isEmpty());
            for (LocalInventory.Batch batch : batches) batch.publish();
        } finally {
            flushing = false;
        }
    }

    public static void publish() {
        if (publishing) return;
        publishing = true;
        try {
            flush();
            StorageMonitor[] ready = monitors.toArray(new StorageMonitor[0]);
            monitors.clear();
            // Every outward batch is frozen before the first callback can mutate another storage.
            for (StorageMonitor monitor : ready) monitor.preparePublication();
            // Keep reservations made during preparation: another monitor may have changed one already prepared.
            for (StorageMonitor monitor : ready) monitor.publishChanges();
        } finally {
            publishing = false;
        }
    }

    public static void shutdown() {
        for (Entry entry : new ArrayList<>(entries.values())) {
            entry.source.setChangeSink(null);
            entry.consumers.clear();
            entry.updateLinkedSubscription();
        }
        entries.clear();
        pending.clear();
        locals.clear();
        monitors.clear();
        flushing = false;
        publishing = false;
    }

    private static final class Registration implements Subscription {

        private final Entry entry;
        private final StorageChangeSink consumer;
        private boolean active = true;
        private final boolean contents;

        private Registration(Entry entry, StorageChangeSink consumer, boolean contents) {
            this.entry = entry;
            this.consumer = consumer;
            this.contents = contents;
        }

        @Override
        public void close() {
            if (!active) return;
            active = false;
            entry.consumers.remove(this);
            entry.updateLinkedSubscription();
            if (entry.consumers.isEmpty() && entries.get(entry.source) == entry) {
                entries.remove(entry.source);
                entry.source.setChangeSink(null);
                entry.keys.clear();
                // A queued old entry can no longer deliver to a newly registered generation.
            }
        }
    }

    private static final class Entry implements StorageChangeSink, StorageChangeListener {

        private final MountableStorage source;
        private final List<Registration> consumers = new ArrayList<>();
        private ObjectOpenHashSet<AEKey> keys = new ObjectOpenHashSet<>();
        private boolean full;
        private boolean queued;
        private boolean linkedFull;
        private @Nullable NetworkStorage observedNetwork;
        private @Nullable Subscription networkSubscription;
        private @Nullable ObjectOpenHashSet<AEKey> linkedKeys;

        @Override
        public void onExactChange(AEKey key, long delta) {
            if (delta != 0) onDirtyKey(key);
        }

        @Override
        public void onDirtyKey(AEKey key) {
            StorageConnection connection = (StorageConnection) source;
            if (connection.canListAvailableContents()
                    && (!connection.hasVisibilityFilter() || connection.isVisible(key))) {
                if (!linkedFull) {
                    if (linkedKeys == null) linkedKeys = new ObjectOpenHashSet<>();
                    linkedKeys.add(key);
                }
                enqueue();
            }
        }

        @Override
        public void onFullChange() {
            // A linked inventory changed, not this connection's topology. Network mounts already observe the
            // graph; sending a topology invalidation back into it would loop across cyclic connections.
            linkedFull = true;
            linkedKeys = null;
            enqueue();
        }

        // Source subscriptions propagate endpoint policy/local changes. Contents subscriptions additionally observe
        // the declared graph without activating an inventory view or feeding changes back into topology.
        private void updateLinkedSubscription() {
            NetworkStorage next = null;
            if (source instanceof StorageConnection connection) {
                for (Registration consumer : consumers) {
                    if (consumer.contents) {
                        next = NetworkStorage.resolve(connection.getLinkedNetwork());
                        break;
                    }
                }
            }
            if (next == observedNetwork) return;
            if (networkSubscription != null) networkSubscription.close();
            networkSubscription = null;
            observedNetwork = next;
            if (next != null) networkSubscription = new NetworkObservation(next, this);
        }

        private Entry(MountableStorage source) {
            this.source = source;
        }

        @Override
        public void recordExactDelta(AEKey key, long delta) {
            if (delta != 0) recordDirtyKey(key);
        }

        @Override
        public void recordDirtyKey(AEKey key) {
            if (!full) keys.add(key);
            enqueue();
        }

        @Override
        public void recordFullDirty() {
            updateLinkedSubscription();
            full = true;
            keys.clear();
            enqueue();
        }

        private void enqueue() {
            if (!queued && !consumers.isEmpty()) {
                queued = true;
                pending.add(this);
            }
        }

        private void drain() {
            if (consumers.isEmpty()) {
                queued = false;
                return;
            }
            if (source instanceof AbstractMountableStorage managed) managed.prepareObserved();
            queued = false;
            boolean all = full;
            boolean observers = linkedFull;
            full = false;
            linkedFull = false;
            ObjectOpenHashSet<AEKey> changed = keys;
            keys = new ObjectOpenHashSet<>();
            ObjectOpenHashSet<AEKey> remote = linkedKeys;
            linkedKeys = null;
            for (Registration registration : new ArrayList<>(consumers)) {
                if (!registration.active) continue;
                if (all || observers && registration.contents) registration.consumer.recordFullDirty();
                else {
                    for (AEKey key : changed) registration.consumer.recordDirtyKey(key);
                    if (registration.contents && remote != null) {
                        for (AEKey key : remote) {
                            if (!changed.contains(key)) registration.consumer.recordDirtyKey(key);
                        }
                    }
                }
            }
        }
    }
}
