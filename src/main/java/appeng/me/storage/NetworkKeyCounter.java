package appeng.me.storage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

@NullMarked
public final class NetworkKeyCounter {

    private final NetworkStorage owner;
    private final SegmentStore store;
    private final List<Predicate<AEKey>> filters = new ArrayList<>();

    public NetworkKeyCounter(NetworkStorage owner) {
        this.owner = owner;
        this.store = new SegmentStore();
    }

    private NetworkKeyCounter(NetworkKeyCounter source) {
        this.owner = source.owner;
        // Filtered views of an in-progress scan must see segments appended later.
        this.store = source.store;
    }

    public NetworkStorage getOwner() {
        return this.owner;
    }

    public void addFilter(Predicate<AEKey> filter) {
        this.filters.add(filter);
    }

    public void addNetworkStacks(NetworkStorage network, KeyCounter stacks) {
        addSegment(network, Segment.flat(stacks));
    }

    public void addNested(NetworkStorage network, NetworkKeyCounter nested) {
        addSegment(network, Segment.nested(nested));
    }

    private void addSegment(NetworkStorage network, Segment segment) {
        this.store.segments.computeIfAbsent(network, ignored -> new ArrayList<>()).add(segment);
    }

    public NetworkKeyCounter createFilteredView(Predicate<AEKey> filter) {
        NetworkKeyCounter copy = new NetworkKeyCounter(this);
        if (this.filters.isEmpty()) {
            copy.filters.add(filter);
        } else {
            for (Predicate<AEKey> existing : this.filters) {
                copy.filters.add(existing.and(filter));
            }
        }
        return copy;
    }

    public void buildFinalList(KeyCounter out) {
        collect((network, key, amount) -> out.add(key, amount));
    }

    private void collect(EntryConsumer consumer) {
        Set<NetworkStorage> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        IdentityHashMap<NetworkStorage, Set<AEKey>> emittedKeys = new IdentityHashMap<>();
        collect(consumer, visited, emittedKeys, null);
    }

    private void collect(EntryConsumer consumer, Set<NetworkStorage> visitedNetworks,
            IdentityHashMap<NetworkStorage, Set<AEKey>> emittedKeys, @Nullable Predicate<AEKey> inheritedFilter) {
        visitedNetworks.add(this.owner);
        Predicate<AEKey> filter = combineFilter(inheritedFilter);
        for (Map.Entry<NetworkStorage, List<Segment>> entry : this.store.segments.entrySet()) {
            NetworkStorage network = entry.getKey();
            for (Segment segment : entry.getValue()) {
                segment.collect(network, consumer, visitedNetworks, emittedKeys, filter);
            }
        }
    }

    private @Nullable Predicate<AEKey> combineFilter(@Nullable Predicate<AEKey> inheritedFilter) {
        Predicate<AEKey> localFilter = buildFilter();
        if (inheritedFilter == null) {
            return localFilter;
        }
        return localFilter == null ? inheritedFilter : inheritedFilter.and(localFilter);
    }

    private @Nullable Predicate<AEKey> buildFilter() {
        Predicate<AEKey> filter = null;
        for (Predicate<AEKey> current : this.filters) {
            filter = filter == null ? current : filter.or(current);
        }
        return filter;
    }

    private static final class SegmentStore {

        private final Map<NetworkStorage, List<Segment>> segments = new IdentityHashMap<>();
    }

    private static final class Segment {

        private final @Nullable KeyCounter flat;
        private final @Nullable NetworkKeyCounter nested;

        private Segment(@Nullable KeyCounter flat, @Nullable NetworkKeyCounter nested) {
            this.flat = flat;
            this.nested = nested;
        }

        static Segment flat(KeyCounter stacks) {
            return new Segment(stacks, null);
        }

        static Segment nested(NetworkKeyCounter nested) {
            return new Segment(null, nested);
        }

        void collect(NetworkStorage network, EntryConsumer consumer, Set<NetworkStorage> visitedNetworks,
                IdentityHashMap<NetworkStorage, Set<AEKey>> emittedKeys, @Nullable Predicate<AEKey> filter) {
            if (this.nested != null) {
                if (visitedNetworks.contains(this.nested.owner)) {
                    return;
                }

                Set<NetworkStorage> branchVisited = copyVisitedNetworks(visitedNetworks);
                this.nested.collect(consumer, branchVisited, emittedKeys, filter);
                return;
            }

            KeyCounter flat = this.flat;
            if (flat == null) {
                return;
            }

            Set<AEKey> emittedForNetwork = emittedKeys.computeIfAbsent(network, ignored -> new HashSet<>());
            for (Object2LongMap.Entry<AEKey> entry : flat) {
                AEKey key = entry.getKey();
                if ((filter == null || filter.test(key)) && emittedForNetwork.add(key)) {
                    consumer.add(network, key, entry.getLongValue());
                }
            }
        }

        private static Set<NetworkStorage> copyVisitedNetworks(Set<NetworkStorage> visitedNetworks) {
            Set<NetworkStorage> copy = Collections.newSetFromMap(new IdentityHashMap<>());
            copy.addAll(visitedNetworks);
            return copy;
        }
    }

    @FunctionalInterface
    private interface EntryConsumer {

        void add(NetworkStorage network, AEKey key, long amount);
    }
}
