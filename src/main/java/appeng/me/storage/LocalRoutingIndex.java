package appeng.me.storage;

import java.util.ArrayList;
import java.util.Arrays;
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
import appeng.api.storage.StorageCell;
import appeng.api.storage.StorageCellRouting;
import appeng.api.storage.Subscription;
import appeng.me.storage.NetworkStorage.MountedStorage;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

/** Only opt-in cell presence is indexed. Other storage always remains eligible for a live transfer. */
@NullMarked
final class LocalRoutingIndex {

    private static final Comparator<MountedStorage> ORDER = Comparator.comparingInt(MountedStorage::priority)
            .thenComparingLong(MountedStorage::order);
    private static final MountedStorage[] NO_MOUNTS = new MountedStorage[0];
    private final Map<MountedStorage, State> cells = new IdentityHashMap<>();
    private final Map<StorageCell, List<MountedStorage>> cellMounts = new IdentityHashMap<>();
    private final NavigableSet<MountedStorage> dynamic = new IndexedMountSet();
    // Most keys are in one cell, so each key keeps an immutable array in ORDER, replaced when its cells change.
    private final Object2ObjectOpenHashMap<AEKey, MountedStorage[]> present = new Object2ObjectOpenHashMap<>();
    private final Object2ObjectOpenHashMap<AEKey, MountedStorage[]> preferredPresent = new Object2ObjectOpenHashMap<>();
    private final Int2ObjectOpenHashMap<NavigableSet<MountedStorage>> preferredDynamic = new Int2ObjectOpenHashMap<>();
    private @Nullable State pendingHead;
    private @Nullable State pendingTail;

    void mount(MountedStorage mount) {
        if (mount.storage() instanceof StorageCellRouting cell) {
            State state = new State(mount, cell);
            cells.put(mount, state);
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
        state.presenceSubscription.close();
        removePending(state);
        List<MountedStorage> mounts = cellMounts.get((StorageCell) mount.storage());
        mounts.remove(mount);
        if (mounts.isEmpty()) cellMounts.remove((StorageCell) mount.storage());
        // The index holds the cell's present keys, except presence changes not yet resolved.
        if (!state.initial) {
            mount.storage().visitAmounts((AEKey key, long amount) -> remove(key, mount));
            if (state.dirty != null) for (AEKey key : state.dirty) remove(key, mount);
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
        // Synchronous presence notifications keep candidates current without committing quantity changes.
        // Cells without that capability are queried live through the dynamic candidate sets.
        while (pendingHead != null) {
            State state = pendingHead;
            removePending(state);
            if (!state.active) continue;
            boolean initial = state.initial;
            var dirty = state.dirty;
            state.initial = false;
            state.dirty = null;
            // Detach this batch before querying storage: reentrant changes enqueue a new batch.
            if (initial) {
                // Nothing is indexed for this cell yet, so its current contents are the whole difference.
                state.mount.storage().visitAmounts((AEKey key, long amount) -> update(state, key, amount > 0));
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
            add(present, key, state.mount);
            if (preferenceRequiresContents(state.mount)) add(preferredPresent, key, state.mount);
        } else remove(key, state.mount);
    }

    private void remove(AEKey key, MountedStorage mount) {
        remove(present, key, mount);
        remove(preferredPresent, key, mount);
    }

    /** Whether the cell mount is indexed as holding the key. */
    private boolean isIndexed(AEKey key, MountedStorage mount) {
        MountedStorage[] mounts = present.get(key);
        return mounts != null && Arrays.binarySearch(mounts, mount, ORDER) >= 0;
    }

    private static void add(Object2ObjectOpenHashMap<AEKey, MountedStorage[]> index, AEKey key, MountedStorage mount) {
        MountedStorage[] mounts = index.get(key);
        if (mounts == null) {
            index.put(key, new MountedStorage[] { mount });
            return;
        }
        int found = Arrays.binarySearch(mounts, mount, ORDER);
        if (found >= 0) return;
        int at = -found - 1;
        MountedStorage[] next = new MountedStorage[mounts.length + 1];
        System.arraycopy(mounts, 0, next, 0, at);
        next[at] = mount;
        System.arraycopy(mounts, at, next, at + 1, mounts.length - at);
        index.put(key, next);
    }

    private static void remove(Object2ObjectOpenHashMap<AEKey, MountedStorage[]> index, AEKey key,
            MountedStorage mount) {
        MountedStorage[] mounts = index.get(key);
        if (mounts == null) return;
        int at = Arrays.binarySearch(mounts, mount, ORDER);
        if (at < 0) return;
        if (mounts.length == 1) {
            index.remove(key);
            return;
        }
        MountedStorage[] next = new MountedStorage[mounts.length - 1];
        System.arraycopy(mounts, 0, next, 0, at);
        System.arraycopy(mounts, at + 1, next, at, next.length - at);
        index.put(key, next);
    }

    Iterable<MountedStorage> extractionCandidates(AEKey key, @Nullable TransferAttempt context) {
        MountedStorage[] known = present.get(key);
        Iterable<MountedStorage> candidates = merge(known == null ? null : Arrays.asList(known), dynamic);
        if (context == null) return candidates;
        NavigableSet<MountedStorage> added = null;
        for (StorageCell cell : context.insertedCells()) {
            List<MountedStorage> mounts = cellMounts.get(cell);
            if (mounts == null) continue;
            for (MountedStorage mount : mounts) {
                if (isIndexed(key, mount)) continue;
                if (added == null) added = new IndexedMountSet();
                added.add(mount);
            }
        }
        return added == null ? candidates : merge(candidates, added);
    }

    void preferredCandidates(AEKey key, int priority, @Nullable TransferAttempt simulation, PreferredCursor cursor) {
        MountedStorage[] known = preferredPresent.get(key);
        if (known == null) known = NO_MOUNTS;
        // ORDER sorts by priority first, so this priority's mounts are one contiguous range.
        int knownFrom = firstAtLeast(known, priority);
        int knownTo = firstAtLeast(known, priority + 1L);
        var opaque = preferredDynamic.get(priority);
        IndexedMountSet added = null;
        if (simulation != null) {
            for (StorageCell cell : simulation.insertedCells()) {
                List<MountedStorage> mounts = cellMounts.get(cell);
                if (mounts == null) continue;
                for (int i = 0; i < mounts.size(); i++) {
                    MountedStorage mount = mounts.get(i);
                    if (mount.priority() != priority || isIndexed(key, mount)) continue;
                    if (added == null) added = new IndexedMountSet();
                    added.add(mount);
                }
            }
        }
        cursor.reset(known, knownFrom, knownTo, array(opaque), array(added));
    }

    /** The first index whose priority is at least {@code priority}, in an array sorted by ORDER. */
    private static int firstAtLeast(MountedStorage[] mounts, long priority) {
        int low = 0;
        int high = mounts.length;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (mounts[middle].priority() < priority) low = middle + 1;
            else high = middle;
        }
        return low;
    }

    private static MountedStorage[] array(@Nullable NavigableSet<MountedStorage> mounts) {
        return mounts == null ? NO_MOUNTS : ((IndexedMountSet) mounts).array();
    }

    /** One cursor per guarded router, retaining no candidates between operations. */
    static final class PreferredCursor {

        private MountedStorage[] known = NO_MOUNTS;
        private MountedStorage[] dynamic = NO_MOUNTS;
        private MountedStorage[] added = NO_MOUNTS;
        private int k;
        private int knownEnd;
        private int d;
        private int a;

        /** Iterates {@code known[knownFrom, knownTo)} merged with the other two arrays, each sorted by ORDER. */
        void reset(MountedStorage[] known, int knownFrom, int knownTo, MountedStorage[] dynamic,
                MountedStorage[] added) {
            this.known = known;
            this.dynamic = dynamic;
            this.added = added;
            k = knownFrom;
            knownEnd = knownTo;
            d = a = 0;
        }

        void clear() {
            reset(NO_MOUNTS, 0, 0, NO_MOUNTS, NO_MOUNTS);
        }

        @Nullable
        MountedStorage next() {
            MountedStorage result = k < knownEnd ? known[k] : null;
            if (d < dynamic.length && (result == null || ORDER.compare(dynamic[d], result) < 0)) result = dynamic[d];
            if (a < added.length && (result == null || ORDER.compare(added[a], result) < 0)) result = added[a];
            if (result == null) return null;
            if (k < knownEnd && known[k] == result) k++;
            if (d < dynamic.length && dynamic[d] == result) d++;
            if (a < added.length && added[a] == result) a++;
            return result;
        }
    }

    boolean canExtract(AEKey key, appeng.api.networking.security.BaseActionSource source,
            @Nullable TransferAttempt simulation, NetworkStorage network) {
        MountedStorage[] known = present.get(key);
        if (known != null && canExtract(known, key, source, simulation, network)) return true;
        if (canExtract(((IndexedMountSet) dynamic).array(), key, source, simulation, network)) return true;
        if (simulation != null) {
            for (StorageCell cell : simulation.insertedCells()) {
                List<MountedStorage> mounts = cellMounts.get(cell);
                if (mounts == null) continue;
                for (int i = 0; i < mounts.size(); i++) {
                    MountedStorage mount = mounts.get(i);
                    if (!isIndexed(key, mount) && network.isRoutable(mount)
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
            if (network.isRoutable(mount) && (simulation == null ? mount.storage().canExtract(key, source)
                    : simulation.canExtract(mount.storage())))
                return true;
        }
        return false;
    }

    /** A stable query array is rebuilt only after membership changes, never on each canExtract call. */
    private static final class IndexedMountSet extends TreeSet<MountedStorage> {

        private MountedStorage @Nullable [] cached = NO_MOUNTS;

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
            if (cached == null) cached = toArray(NO_MOUNTS);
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

        private final Subscription presenceSubscription;
        final MountedStorage mount;
        @Nullable
        ObjectOpenHashSet<AEKey> dirty;
        @Nullable
        State previousPending;
        @Nullable
        State nextPending;
        boolean queued;
        boolean active = true;
        /** No contents are indexed until the first resolve. */
        boolean initial = true;

        @Override
        public void presenceChanged(AEKey key, boolean present) {
            // Do not mutate candidate sets while a transfer is iterating them.
            if (!active) return;
            if (!initial) {
                if (dirty == null) dirty = new ObjectOpenHashSet<>();
                dirty.add(key);
            }
            enqueue(this);
        }

        State(MountedStorage mount, StorageCellRouting cell) {
            this.mount = mount;
            this.presenceSubscription = cell.subscribePresence(this);
        }
    }
}
