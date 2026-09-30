package appeng.me.storage;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.util.item.OreHelper;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

/** Shared, incrementally maintained totals for active watcher queries. */
@NullMarked
final class AmountQueryIndex {

    private final AmountIndex amounts;
    private final Map<StorageAmountQuery, Aggregate> aggregates = new HashMap<>();
    private final Map<AEKey, Aggregate> exactAggregates = new HashMap<>();
    private final Map<StorageAmountQuery, Aggregate> filteredAggregates = new HashMap<>();
    private final ReferenceOpenHashSet<Aggregate> changedAggregates = new ReferenceOpenHashSet<>();
    private final KeyCounter singleKey = new KeyCounter();
    private long matchingRevision = OreHelper.INSTANCE.getRevision();

    AmountQueryIndex(AmountIndex amounts) {
        this.amounts = amounts;
    }

    /** Called after the quantity index has replaced both caches. */
    void rebuild() {
        for (Aggregate aggregate : aggregates.values()) rebuildAggregate(aggregate);
    }

    private void refreshMatchingRules() {
        long revision = OreHelper.INSTANCE.getRevision();
        if (matchingRevision == revision) return;
        matchingRevision = revision;
        for (Aggregate aggregate : filteredAggregates.values()) {
            if (aggregate.query instanceof StorageAmountQuery.Fuzzy) rebuildAggregate(aggregate);
        }
    }

    Aggregate acquire(StorageAmountQuery query) {
        refreshMatchingRules();
        Aggregate aggregate = aggregates.get(query);
        if (aggregate == null) {
            aggregate = new Aggregate(query);
            aggregates.put(query, aggregate);
            AEKey exact = query.exactKey();
            if (exact == null) filteredAggregates.put(query, aggregate);
            else exactAggregates.put(exact, aggregate);
            rebuildAggregate(aggregate);
        }
        aggregate.references++;
        return aggregate;
    }

    void release(Aggregate aggregate) {
        if (--aggregate.references == 0) {
            aggregates.remove(aggregate.query);
            filteredAggregates.remove(aggregate.query);
            AEKey exact = aggregate.query.exactKey();
            if (exact != null) exactAggregates.remove(exact);
            changedAggregates.remove(aggregate);
        }
    }

    Iterable<Aggregate> drainChangedAggregates() {
        refreshMatchingRules();
        var changed = new ArrayList<>(changedAggregates);
        changedAggregates.clear();
        return changed;
    }

    private void rebuildAggregate(Aggregate aggregate) {
        long previous = aggregate.amount();
        aggregate.total = 0;
        aggregate.overflow = null;
        AEKey exact = aggregate.query.exactKey();
        if (exact != null) {
            aggregate.add(amounts.getAmount(exact));
        } else if (aggregate.query instanceof StorageAmountQuery.Fuzzy fuzzy) {
            for (var entry : amounts.getCachedStacks().findFuzzy(fuzzy.key(), fuzzy.mode()))
                aggregate.add(entry.getLongValue());
        } else {
            for (var entry : amounts.getCachedStacks()) {
                if (aggregate.query.matches(entry.getKey(), singleKey)) aggregate.add(entry.getLongValue());
            }
        }
        if (previous != aggregate.amount()) changedAggregates.add(aggregate);
    }

    /** Apply a per-key delta before the quantity index changes, so rule refreshes still see the old amounts. */
    void updateAmount(AEKey key, long oldAmount, long newAmount) {
        refreshMatchingRules();
        if (aggregates.isEmpty() || oldAmount == newAmount) return;
        Aggregate exact = exactAggregates.get(key);
        if (exact != null) updateAggregate(exact, newAmount - oldAmount);
        if (filteredAggregates.isEmpty()) return;
        singleKey.clear();
        singleKey.set(key, 1);
        for (Aggregate aggregate : filteredAggregates.values()) {
            if (aggregate.query.matches(key, singleKey)) updateAggregate(aggregate, newAmount - oldAmount);
        }
        singleKey.clear();
    }

    private void updateAggregate(Aggregate aggregate, long delta) {
        long previous = aggregate.amount();
        aggregate.add(delta);
        if (previous != aggregate.amount()) changedAggregates.add(aggregate);
    }

    /** Exact sum of public per-key quantities; do not subtract from an already saturated sum. */
    static final class Aggregate {

        final StorageAmountQuery query;
        private int references;
        private long total;
        private @Nullable BigInteger overflow;

        private Aggregate(StorageAmountQuery query) {
            this.query = query;
        }

        long amount() {
            return overflow == null ? total : Long.MAX_VALUE;
        }

        private void add(long delta) {
            if (overflow == null && !(delta > 0 && total > Long.MAX_VALUE - delta)) {
                total += delta;
                return;
            }
            BigInteger next = (overflow == null ? BigInteger.valueOf(total) : overflow).add(BigInteger.valueOf(delta));
            if (next.bitLength() < 64) {
                total = next.longValue();
                overflow = null;
            } else overflow = next;
        }
    }

}
