package appeng.me.storage;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.NullMarked;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypeFilter;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCandidateQuery;
import it.unimi.dsi.fastutil.objects.AbstractObject2LongMap.BasicEntry;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

/** Cached per-key quantities with direct lookup and fuzzy candidate traversal. */
@NullMarked
final class AmountIndex {

    // The monitor's only quantity copy: exact lookups and fuzzy candidate traversal share the grouped counter.
    private KeyCounter cachedStacks = new KeyCounter();
    private final AmountQueryIndex queryIndex = new AmountQueryIndex(this);

    AmountQueryIndex getQueryIndex() {
        return this.queryIndex;
    }

    KeyCounter getCachedStacks() {
        return this.cachedStacks;
    }

    long getAmount(AEKey key) {
        return this.cachedStacks.get(key);
    }

    long getFuzzyAmount(AEKey key, FuzzyMode mode, long stopAfter) {
        long amount = 0;
        for (Object2LongMap.Entry<AEKey> entry : this.cachedStacks.findFuzzy(key, mode)) {
            amount = addAmount(amount, entry.getLongValue());
            if (amount > stopAfter) {
                break;
            }
        }
        return amount;
    }

    long getTypeAmount(AEKeyTypeFilter types, long stopAfter) {
        long amount = 0;
        for (Object2LongMap.Entry<AEKey> entry : this.cachedStacks) {
            if (!types.isEnabled(entry.getKey().getType())) {
                continue;
            }
            amount = addAmount(amount, entry.getLongValue());
            if (amount > stopAfter) {
                break;
            }
        }
        return amount;
    }

    void forEachCandidate(StorageCandidateQuery query, AmountVisitor sink) {
        AEKey fuzzyKey = query.fuzzyKey();
        FuzzyMode fuzzyMode = query.fuzzyMode();
        AEKeyType type = query.type();
        Iterable<Object2LongMap.Entry<AEKey>> entries;
        if (fuzzyKey != null && fuzzyMode != null) entries = this.cachedStacks.findFuzzy(fuzzyKey, fuzzyMode);
        else if (type != null) entries = this.cachedStacks.entriesOfType(type);
        else entries = this.cachedStacks;
        // Transfer callbacks may update this index, including removing keys from the backing iterator.
        List<Object2LongMap.Entry<AEKey>> candidates = new ArrayList<>();
        int limit = query.limit();
        for (Object2LongMap.Entry<AEKey> entry : entries) {
            if (query.matches(entry.getKey(), entry.getLongValue())) {
                candidates.add(new BasicEntry<>(entry.getKey(), entry.getLongValue()));
                if (candidates.size() >= limit) break;
            }
        }
        for (Object2LongMap.Entry<AEKey> entry : candidates) {
            if (!sink.visit(entry.getKey(), entry.getLongValue())) break;
        }
    }

    long updateAmount(AEKey key, long amount) {
        this.queryIndex.updateAmount(key, getAmount(key), Math.max(0, amount));
        if (amount <= 0) {
            this.cachedStacks.remove(key);
            return 0;
        }

        this.cachedStacks.set(key, amount);
        return amount;
    }

    /** Replaces the index with a complete scan and reports every key whose amount differs from the old index. */
    void rebuildFrom(MEStorage storage, ChangeSink changeSink, StorageMonitorStats stats) {
        // A fresh counter, so the previous scan's buckets are not retained as a second copy.
        KeyCounter rebuilt = new KeyCounter();
        storage.visitAmounts(rebuilt::add);
        rebuilt.removeEmptySubmaps();
        stats.recordFullRebuild(rebuilt.size());

        KeyCounter previous = this.cachedStacks;
        rebuilt.forEachEntry((key, amount) -> { if (previous.get(key) != amount) changeSink.onChange(key, amount); });
        previous.forEachEntry(
                (key, amount) -> { if (amount != 0 && rebuilt.get(key) == 0) changeSink.onChange(key, 0); });
        this.cachedStacks = rebuilt;
        this.queryIndex.rebuild();
    }

    private static long addAmount(long current, long amount) {
        if (amount > 0 && current > Long.MAX_VALUE - amount) {
            return Long.MAX_VALUE;
        }
        if (amount < 0 && current < Long.MIN_VALUE - amount) {
            return Long.MIN_VALUE;
        }
        return current + amount;
    }

    @FunctionalInterface
    interface ChangeSink {

        ChangeSink IGNORE = (key, amount) -> {};

        void onChange(AEKey key, long amount);
    }
}
