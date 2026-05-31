package appeng.me.storage;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

@NullMarked
public final class PrioritizedNetworkKeyCounter {

    private final NetworkStorage owner;
    private final SegmentStore store;
    private final List<Predicate<AEKey>> filters = new ArrayList<>();

    public PrioritizedNetworkKeyCounter(NetworkStorage owner) {
        this.owner = owner;
        this.store = new SegmentStore();
    }

    private PrioritizedNetworkKeyCounter(PrioritizedNetworkKeyCounter source) {
        this.owner = source.owner;
        // Filtered views of an in-progress scan must see segments appended later.
        this.store = source.store;
    }

    public void addFilter(Predicate<AEKey> filter) {
        this.filters.add(filter);
    }

    public PrioritizedNetworkKeyCounter createFilteredView(Predicate<AEKey> filter) {
        PrioritizedNetworkKeyCounter copy = new PrioritizedNetworkKeyCounter(this);
        if (this.filters.isEmpty()) {
            copy.filters.add(filter);
        } else {
            for (Predicate<AEKey> existing : this.filters) {
                copy.filters.add(existing.and(filter));
            }
        }
        return copy;
    }

    public void addNetworkStacks(NetworkStorage network, int priority, KeyCounter stacks) {
        addSegment(network, priority, Segment.flat(stacks));
    }

    public void addNested(NetworkStorage network, int priority, PrioritizedNetworkKeyCounter nested) {
        addSegment(network, priority, Segment.nested(nested));
    }

    private void addSegment(NetworkStorage network, int priority, Segment segment) {
        this.store.segments.computeIfAbsent(network, ignored -> new TreeMap<>())
                .computeIfAbsent(priority, ignored -> new ArrayList<>()).add(segment);
    }

    public void forEach(boolean ascendingPriority, EntryConsumer consumer) {
        List<CollectedEntry> entries = new ArrayList<>();
        Set<NetworkStorage> visited = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        IdentityHashMap<NetworkStorage, Map<Integer, Set<AEKey>>> emittedKeys = new IdentityHashMap<>();
        collect(
                (network, key, amount, priorities) -> entries.add(new CollectedEntry(key, amount, priorities)),
                visited,
                emittedKeys,
                null,
                ascendingPriority,
                new IdentityHashMap<>());
        entries.sort((left, right) -> compareNetworkPriorities(left.priorities, right.priorities, ascendingPriority));
        for (CollectedEntry entry : entries) {
            consumer.add(entry.key, entry.amount);
        }
    }

    public void buildFinalList(KeyCounter out, boolean ascendingPriority) {
        forEach(ascendingPriority, out::add);
    }

    private void collect(InternalEntryConsumer consumer, Set<NetworkStorage> visited,
            IdentityHashMap<NetworkStorage, Map<Integer, Set<AEKey>>> emittedKeys,
            @Nullable Predicate<AEKey> inheritedFilter, boolean ascendingPriority,
            IdentityHashMap<NetworkStorage, Integer> networkPriorities) {
        visited.add(this.owner);
        Comparator<Integer> order = ascendingPriority ? Comparator.naturalOrder() : Comparator.reverseOrder();
        @Nullable
        Predicate<AEKey> filter = combineFilter(inheritedFilter);

        for (Map.Entry<NetworkStorage, NavigableMap<Integer, List<Segment>>> entry : this.store.segments.entrySet()) {
            NetworkStorage network = entry.getKey();
            Iterator<Map.Entry<Integer, List<Segment>>> priorities = entry.getValue().entrySet().stream()
                    .sorted(Map.Entry.comparingByKey(order)).iterator();
            while (priorities.hasNext()) {
                Map.Entry<Integer, List<Segment>> priority = priorities.next();
                for (Segment segment : priority.getValue()) {
                    segment.collect(
                            this.owner,
                            network,
                            priority.getKey(),
                            consumer,
                            visited,
                            emittedKeys,
                            filter,
                            ascendingPriority,
                            networkPriorities);
                }
            }
        }
    }

    private static int compareNetworkPriorities(IdentityHashMap<NetworkStorage, Integer> left,
            IdentityHashMap<NetworkStorage, Integer> right, boolean ascendingPriority) {
        if (ascendingPriority) {
            return compareNetworkPriorities(left, right);
        }
        return compareNetworkPriorities(right, left);
    }

    private static int compareNetworkPriorities(IdentityHashMap<NetworkStorage, Integer> left,
            IdentityHashMap<NetworkStorage, Integer> right) {
        for (Map.Entry<NetworkStorage, Integer> entry : left.entrySet()) {
            Integer otherPriority = right.get(entry.getKey());
            if (otherPriority != null) {
                int result = Integer.compare(entry.getValue(), otherPriority);
                if (result != 0) {
                    return result;
                }
            }
        }
        return 0;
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

        private final Map<NetworkStorage, NavigableMap<Integer, List<Segment>>> segments = new IdentityHashMap<>();
    }

    private static final class Segment {

        private final @Nullable KeyCounter flat;
        private final @Nullable PrioritizedNetworkKeyCounter nested;

        private Segment(@Nullable KeyCounter flat, @Nullable PrioritizedNetworkKeyCounter nested) {
            this.flat = flat;
            this.nested = nested;
        }

        static Segment flat(KeyCounter stacks) {
            return new Segment(stacks, null);
        }

        static Segment nested(PrioritizedNetworkKeyCounter nested) {
            return new Segment(null, nested);
        }

        void collect(NetworkStorage owner, NetworkStorage network, int priority, InternalEntryConsumer consumer,
                Set<NetworkStorage> visitedNetworks,
                IdentityHashMap<NetworkStorage, Map<Integer, Set<AEKey>>> emittedKeys,
                @Nullable Predicate<AEKey> filter, boolean ascendingPriority,
                IdentityHashMap<NetworkStorage, Integer> networkPriorities) {
            if (this.nested != null) {
                if (visitedNetworks.contains(this.nested.owner)) {
                    return;
                }

                Set<NetworkStorage> branchVisited = copyVisitedNetworks(visitedNetworks);
                IdentityHashMap<NetworkStorage, Integer> nestedPriorities = copyNetworkPriorities(networkPriorities);
                nestedPriorities.putIfAbsent(owner, priority);
                this.nested.collect(consumer, branchVisited, emittedKeys, filter, ascendingPriority, nestedPriorities);
                return;
            }

            KeyCounter flat = this.flat;
            if (flat == null) {
                return;
            }

            Set<AEKey> emittedForNetwork = emittedKeys.computeIfAbsent(network, ignored -> new TreeMap<>())
                    .computeIfAbsent(priority, ignored -> new HashSet<>());
            for (Object2LongMap.Entry<AEKey> entry : flat) {
                AEKey key = entry.getKey();
                if ((filter == null || filter.test(key)) && emittedForNetwork.add(key)) {
                    IdentityHashMap<NetworkStorage, Integer> entryPriorities = copyNetworkPriorities(networkPriorities);
                    entryPriorities.putIfAbsent(network, priority);
                    consumer.add(network, key, entry.getLongValue(), entryPriorities);
                }
            }
        }

        private static Set<NetworkStorage> copyVisitedNetworks(Set<NetworkStorage> visitedNetworks) {
            Set<NetworkStorage> copy = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
            copy.addAll(visitedNetworks);
            return copy;
        }

        private static IdentityHashMap<NetworkStorage, Integer> copyNetworkPriorities(
                IdentityHashMap<NetworkStorage, Integer> networkPriorities) {
            return new IdentityHashMap<>(networkPriorities);
        }
    }

    private static final class CollectedEntry {

        private final AEKey key;
        private final long amount;
        private final IdentityHashMap<NetworkStorage, Integer> priorities;

        private CollectedEntry(AEKey key, long amount, IdentityHashMap<NetworkStorage, Integer> priorities) {
            this.key = key;
            this.amount = amount;
            this.priorities = priorities;
        }
    }

    @FunctionalInterface
    public interface EntryConsumer {

        void add(AEKey key, long amount);
    }

    @FunctionalInterface
    private interface InternalEntryConsumer {

        void add(NetworkStorage network, AEKey key, long amount, IdentityHashMap<NetworkStorage, Integer> priorities);
    }
}
