package appeng.me.storage;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.NullMarked;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCandidateQuery;
import appeng.util.AEStackTypeFilter;
import it.unimi.dsi.fastutil.objects.AbstractObject2LongMap.BasicEntry;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

/** Cached per-key quantities with direct lookup and fuzzy candidate traversal. */
@NullMarked
final class AmountIndex {

    // Keep the grouped fuzzy index alongside flat exact lookups; neither needs rebuilding for a per-key update.
    private final KeyCounter cachedStacks = new KeyCounter();
    private final KeyCounter.EntryConsumer updateCachedStack = this::updateCachedStack;
    private Object2LongMap<AEKey> cachedAmounts = new Object2LongOpenHashMap<>();
    private Object2LongMap<AEKey> newCachedAmounts = new Object2LongOpenHashMap<>();
    private ChangeSink changeSink = ChangeSink.IGNORE;
    private final AmountQueryIndex queryIndex = new AmountQueryIndex(this);

    AmountQueryIndex getQueryIndex() {
        return this.queryIndex;
    }

    KeyCounter getCachedStacks() {
        return this.cachedStacks;
    }

    long getAmount(AEKey key) {
        return this.cachedAmounts.getLong(key);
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

    long getTypeAmount(AEStackTypeFilter types, long stopAfter) {
        long amount = 0;
        for (Object2LongMap.Entry<AEKey> entry : this.cachedStacks) {
            if (!types.isEnabled(entry.getKey().toAEStack().getStackType())) {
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
        Iterable<Object2LongMap.Entry<AEKey>> entries = fuzzyKey != null && fuzzyMode != null
                ? this.cachedStacks.findFuzzy(fuzzyKey, fuzzyMode)
                : this.cachedStacks;
        // Transfer callbacks may update this index, including removing keys from the backing iterator.
        List<Object2LongMap.Entry<AEKey>> candidates = new ArrayList<>();
        for (Object2LongMap.Entry<AEKey> entry : entries) {
            if (entry.getLongValue() > 0 && query.matches(entry.getKey())) {
                candidates.add(new BasicEntry<>(entry.getKey(), entry.getLongValue()));
            }
        }
        for (Object2LongMap.Entry<AEKey> entry : candidates) {
            if (!sink.visit(entry.getKey(), entry.getLongValue())) break;
        }
    }

    long updateAmount(AEKey key, long amount) {
        this.queryIndex.updateAmount(key, getAmount(key), Math.max(0, amount));
        if (amount <= 0) {
            this.cachedAmounts.removeLong(key);
            this.cachedStacks.remove(key);
            return 0;
        }

        this.cachedAmounts.put(key, amount);
        this.cachedStacks.set(key, amount);
        return amount;
    }

    void rebuildFrom(MEStorage storage, ChangeSink changeSink, StorageMonitorStats stats) {
        this.changeSink = changeSink;
        this.cachedStacks.clear();
        this.newCachedAmounts.clear();
        storage.visitAmounts(this.cachedStacks::add);
        this.cachedStacks.removeEmptySubmaps();
        stats.recordFullRebuild(this.cachedStacks.size());

        this.cachedStacks.forEachEntry(this.updateCachedStack);

        for (AEKey key : this.cachedAmounts.keySet()) {
            changeSink.onChange(key, 0);
        }

        this.cachedAmounts.clear();
        Object2LongMap<AEKey> previousAmounts = this.cachedAmounts;
        this.cachedAmounts = this.newCachedAmounts;
        this.newCachedAmounts = previousAmounts;
        this.changeSink = ChangeSink.IGNORE;
        this.queryIndex.rebuild();
    }

    private void updateCachedStack(AEKey key, long newAmount) {
        long oldAmount = this.cachedAmounts.removeLong(key);
        this.newCachedAmounts.put(key, newAmount);
        if (oldAmount != newAmount) {
            this.changeSink.onChange(key, newAmount);
        }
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
