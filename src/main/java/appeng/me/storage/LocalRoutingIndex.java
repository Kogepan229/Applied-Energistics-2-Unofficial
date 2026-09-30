package appeng.me.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.TreeSet;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.StorageCell;
import appeng.api.storage.StorageCellRouting;
import appeng.api.storage.Subscription;
import appeng.me.storage.NetworkStorage.MountedStorage;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

/** Local cell presence only. Opaque ports and network links always remain eligible for a live transfer. */
@NullMarked
final class LocalRoutingIndex {

    private static final Comparator<MountedStorage> ORDER = Comparator.comparingInt(MountedStorage::priority)
            .thenComparingLong(MountedStorage::order);
    private final Map<MountedStorage, State> cells = new IdentityHashMap<>();
    private final Map<StorageCell, List<MountedStorage>> cellMounts = new IdentityHashMap<>();
    private final NavigableSet<MountedStorage> dynamic = new IndexedMountSet();
    private final Object2ObjectOpenHashMap<AEKey, NavigableSet<MountedStorage>> present = new Object2ObjectOpenHashMap<>();
    private final Object2ObjectOpenHashMap<AEKey, Int2ObjectOpenHashMap<NavigableSet<MountedStorage>>> preferredPresent = new Object2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<NavigableSet<MountedStorage>> preferredDynamic = new Int2ObjectOpenHashMap<>();
    private int deferredCells;
    private @Nullable State pendingHead;
    private @Nullable State pendingTail;

    void mount(MountedStorage mount) {
        if (mount.storage() instanceof StorageCell cell) {
            State state = new State(mount);
            cells.put(mount, state);
            if (cell instanceof StorageCellRouting routing)
                state.presenceSubscription = routing.subscribePresence(state);
            else deferredCells++;
            cellMounts.computeIfAbsent(cell, ignored -> new ArrayList<>(1)).add(mount);
            enqueue(state);
        } else dynamic.add(mount);
        if (!preferenceRequiresContents(mount)) {
            preferredDynamic.computeIfAbsent(mount.priority(), ignored -> new IndexedMountSet()).add(mount);
        }
    }

    private static boolean preferenceRequiresContents(MountedStorage mount) {
        // Partitioned, special and opaque storage may prefer even a currently absent key.
        return mount.storage() instanceof StorageCellRouting routing && routing.isPreferredOnlyWhenPresent();
    }

    void unmount(MountedStorage mount) {
        dynamic.remove(mount);
        NavigableSet<MountedStorage> group = preferredDynamic.get(mount.priority());
        if (group != null) {
            group.remove(mount);
            if (group.isEmpty()) preferredDynamic.remove(mount.priority());
        }
        State state = cells.remove(mount);
        if (state == null) return;
        state.active = false;
        if (state.presenceSubscription != null) state.presenceSubscription.close();
        else deferredCells--;
        removePending(state);
        List<MountedStorage> mounts = cellMounts.get((StorageCell) mount.storage());
        mounts.remove(mount);
        if (mounts.isEmpty()) cellMounts.remove((StorageCell) mount.storage());
        for (AEKey key : state.keys) remove(key, mount);
    }

    void changed(MountedStorage mount, AEKey key) {
        State state = cells.get(mount);
        if (state != null && state.presenceSubscription == null) {
            if (!state.full) {
                if (state.dirty == null) state.dirty = new ObjectOpenHashSet<>();
                state.dirty.add(key);
            }
            enqueue(state);
        }
    }

    void changed(MountedStorage mount) {
        State state = cells.get(mount);
        if (state != null && state.presenceSubscription == null) {
            state.full = true;
            state.dirty = null;
            enqueue(state);
        }
    }

    private void enqueue(State state) {
        if (state.queued) return;
        state.queued = true;
        state.previousPending = pendingTail;
        if (pendingTail == null) pendingHead = state;
        else pendingTail.nextPending = state;
        pendingTail = state;
    }

    /** Intrusive links allow O(1) removal when a dirty cell is unmounted before its next transfer. */
    private void removePending(State state) {
        if (!state.queued) return;
        if (state.previousPending == null) pendingHead = state.nextPending;
        else state.previousPending.nextPending = state.nextPending;
        if (state.nextPending == null) pendingTail = state.previousPending;
        else state.nextPending.previousPending = state.previousPending;
        state.previousPending = state.nextPending = null;
        state.queued = false;
    }

    void resolve() {
        if (cells.isEmpty()) return;
        // Opt-in cells synchronously maintain presence, independently of quantity publication.
        // Other cell implementations still use the deferred MountableStorage contract.
        if (deferredCells > 0) StorageUpdateCoordinator.flush();
        while (pendingHead != null) {
            State state = pendingHead;
            removePending(state);
            if (!state.active) continue;
            boolean full = state.full;
            var dirty = state.dirty;
            state.full = false;
            state.dirty = null;
            // Detach this batch before querying storage: reentrant changes enqueue a new batch.
            if (full) {
                KeyCounter amounts = new KeyCounter();
                state.mount.storage().visitAmounts(amounts::add);
                ObjectOpenHashSet<AEKey> keys = new ObjectOpenHashSet<>(state.keys);
                keys.addAll(amounts.keySet());
                for (AEKey key : keys) update(state, key, amounts.get(key) > 0);
            } else if (dirty != null) {
                for (AEKey key : dirty) update(state, key, state.mount.storage().readAmount(key) > 0);
                dirty.clear();
                if (state.dirty == null) state.dirty = dirty;
            }
        }
    }

    private void update(State state, AEKey key, boolean available) {
        if (!state.active) return;
        if (available) {
            if (state.keys.add(key)) {
                present.computeIfAbsent(key, ignored -> new IndexedMountSet()).add(state.mount);
                if (preferenceRequiresContents(state.mount)) {
                    preferredPresent.computeIfAbsent(key, ignored -> new Int2ObjectOpenHashMap<>())
                            .computeIfAbsent(state.mount.priority(), ignored -> new IndexedMountSet()).add(state.mount);
                }
            }
        } else if (state.keys.remove(key)) remove(key, state.mount);
    }

    private void remove(AEKey key, MountedStorage mount) {
        NavigableSet<MountedStorage> mounts = present.get(key);
        if (mounts != null) {
            mounts.remove(mount);
            if (mounts.isEmpty()) present.remove(key);
        }
        var priorities = preferredPresent.get(key);
        if (priorities != null) {
            NavigableSet<MountedStorage> group = priorities.get(mount.priority());
            if (group != null) {
                group.remove(mount);
                if (group.isEmpty()) priorities.remove(mount.priority());
            }
            if (priorities.isEmpty()) preferredPresent.remove(key);
        }
    }

    Iterable<MountedStorage> extractionCandidates(AEKey key, @Nullable TransferAttempt context) {
        Iterable<MountedStorage> candidates = merge(present.get(key), dynamic);
        if (context == null) return candidates;
        NavigableSet<MountedStorage> added = null;
        for (StorageCell cell : context.insertedCells()) {
            List<MountedStorage> mounts = cellMounts.get(cell);
            if (mounts == null) continue;
            for (MountedStorage mount : mounts) {
                if (cells.get(mount).keys.contains(key)) continue;
                if (added == null) added = new IndexedMountSet();
                added.add(mount);
            }
        }
        return added == null ? candidates : merge(candidates, added);
    }

    void preferredCandidates(AEKey key, int priority, @Nullable TransferAttempt simulation, PreferredCursor cursor) {
        var priorities = preferredPresent.get(key);
        var known = priorities == null ? null : priorities.get(priority);
        var opaque = preferredDynamic.get(priority);
        IndexedMountSet added = null;
        if (simulation != null) {
            for (StorageCell cell : simulation.insertedCells()) {
                List<MountedStorage> mounts = cellMounts.get(cell);
                if (mounts == null) continue;
                for (int i = 0; i < mounts.size(); i++) {
                    MountedStorage mount = mounts.get(i);
                    if (mount.priority() != priority || cells.get(mount).keys.contains(key)) continue;
                    if (added == null) added = new IndexedMountSet();
                    added.add(mount);
                }
            }
        }
        cursor.reset(array(known), array(opaque), array(added));
    }

    private static MountedStorage[] array(@Nullable NavigableSet<MountedStorage> mounts) {
        return mounts == null ? IndexedMountSet.EMPTY : ((IndexedMountSet) mounts).array();
    }

    /** One cursor per guarded router, retaining no candidates between operations. */
    static final class PreferredCursor {

        private MountedStorage[] known = IndexedMountSet.EMPTY;
        private MountedStorage[] dynamic = IndexedMountSet.EMPTY;
        private MountedStorage[] added = IndexedMountSet.EMPTY;
        private int k;
        private int d;
        private int a;

        void reset(MountedStorage[] known, MountedStorage[] dynamic, MountedStorage[] added) {
            this.known = known;
            this.dynamic = dynamic;
            this.added = added;
            k = d = a = 0;
        }

        void clear() {
            reset(IndexedMountSet.EMPTY, IndexedMountSet.EMPTY, IndexedMountSet.EMPTY);
        }

        @Nullable
        MountedStorage next() {
            MountedStorage result = k < known.length ? known[k] : null;
            if (d < dynamic.length && (result == null || ORDER.compare(dynamic[d], result) < 0)) result = dynamic[d];
            if (a < added.length && (result == null || ORDER.compare(added[a], result) < 0)) result = added[a];
            if (result == null) return null;
            if (k < known.length && known[k] == result) k++;
            if (d < dynamic.length && dynamic[d] == result) d++;
            if (a < added.length && added[a] == result) a++;
            return result;
        }
    }

    boolean canExtract(AEKey key, appeng.api.networking.security.BaseActionSource source,
            @Nullable TransferAttempt simulation, NetworkStorage network) {
        var known = present.get(key);
        if (known != null && canExtract(((IndexedMountSet) known).array(), key, source, simulation, network))
            return true;
        if (canExtract(((IndexedMountSet) dynamic).array(), key, source, simulation, network)) return true;
        if (simulation != null) {
            for (StorageCell cell : simulation.insertedCells()) {
                List<MountedStorage> mounts = cellMounts.get(cell);
                if (mounts == null) continue;
                for (int i = 0; i < mounts.size(); i++) {
                    MountedStorage mount = mounts.get(i);
                    if (!cells.get(mount).keys.contains(key) && !network.isQueuedForRemoval(mount.storage())
                            && (simulation == null ? mount.storage().canExtract(key, source)
                                    : simulation.canExtract(mount.storage())))
                        return true;
                }
            }
        }
        return false;
    }

    private static boolean canExtract(MountedStorage[] mounts, AEKey key,
            appeng.api.networking.security.BaseActionSource source, @Nullable TransferAttempt simulation,
            NetworkStorage network) {
        for (int i = 0; i < mounts.length; i++) {
            MountedStorage mount = mounts[i];
            if (!network.isQueuedForRemoval(mount.storage())
                    && (simulation == null ? mount.storage().canExtract(key, source)
                            : simulation.canExtract(mount.storage())))
                return true;
        }
        return false;
    }

    /** A stable query array is rebuilt only after membership changes, never on each canExtract call. */
    private static final class IndexedMountSet extends TreeSet<MountedStorage> {

        private static final MountedStorage[] EMPTY = new MountedStorage[0];
        private @Nullable MountedStorage[] cached = EMPTY;

        IndexedMountSet() {
            super(ORDER);
        }

        @Override
        public boolean add(MountedStorage mount) {
            boolean changed = super.add(mount);
            if (changed) cached = null;
            return changed;
        }

        @Override
        public boolean remove(Object mount) {
            boolean changed = super.remove(mount);
            if (changed) cached = null;
            return changed;
        }

        MountedStorage[] array() {
            if (cached == null) cached = toArray(EMPTY);
            return cached;
        }
    }

    private static Iterable<MountedStorage> merge(@Nullable Iterable<MountedStorage> known,
            @Nullable Iterable<MountedStorage> dynamic) {
        if (known == null || known instanceof java.util.Collection<?>collection && collection.isEmpty()) {
            return dynamic == null ? Collections.emptyList() : dynamic;
        }
        if (dynamic == null || dynamic instanceof java.util.Collection<?>collection && collection.isEmpty())
            return known;
        return () -> new Iterator<MountedStorage>() {

            final Iterator<MountedStorage> left = known == null ? Collections.emptyIterator() : known.iterator();
            final Iterator<MountedStorage> right = dynamic == null ? Collections.emptyIterator() : dynamic.iterator();
            @Nullable
            MountedStorage a = left.hasNext() ? left.next() : null;
            @Nullable
            MountedStorage b = right.hasNext() ? right.next() : null;

            @Override
            public boolean hasNext() {
                return a != null || b != null;
            }

            @Override
            public MountedStorage next() {
                if (a != null && (b == null || ORDER.compare(a, b) < 0)) {
                    MountedStorage result = a;
                    a = left.hasNext() ? left.next() : null;
                    return result;
                }
                if (b == null) throw new NoSuchElementException();
                if (a == b) a = left.hasNext() ? left.next() : null;
                MountedStorage result = b;
                b = right.hasNext() ? right.next() : null;
                return result;
            }
        };
    }

    private final class State implements StorageCellRouting.PresenceListener {

        private @Nullable Subscription presenceSubscription;
        final MountedStorage mount;
        final ObjectOpenHashSet<AEKey> keys = new ObjectOpenHashSet<>();
        @Nullable
        ObjectOpenHashSet<AEKey> dirty;
        @Nullable
        State previousPending;
        @Nullable
        State nextPending;
        boolean queued;
        boolean active = true;
        boolean full = true;

        @Override
        public void presenceChanged(AEKey key, boolean present) {
            // Do not mutate candidate sets while a transfer is iterating them.
            if (!active) return;
            if (!full) {
                if (dirty == null) dirty = new ObjectOpenHashSet<>();
                dirty.add(key);
            }
            enqueue(this);
        }

        State(MountedStorage mount) {
            this.mount = mount;
        }
    }
}
