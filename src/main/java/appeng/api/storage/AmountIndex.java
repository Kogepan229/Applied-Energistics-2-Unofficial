package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.util.AEStackTypeFilter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

@NullMarked
final class AmountIndex {

    private final KeyCounter cachedStacks = new KeyCounter();
    private final KeyCounter.EntryConsumer updateCachedStack = this::updateCachedStack;
    private Object2LongMap<AEKey> cachedAmounts = new Object2LongOpenHashMap<>();
    private Object2LongMap<AEKey> newCachedAmounts = new Object2LongOpenHashMap<>();
    private ChangeSink changeSink = ChangeSink.IGNORE;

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

    void forEachCandidate(StorageCandidateQuery query, StoredCandidateSink sink) {
        AEKey fuzzyKey = query.fuzzyKey();
        FuzzyMode fuzzyMode = query.fuzzyMode();
        Iterable<Object2LongMap.Entry<AEKey>> entries = fuzzyKey != null && fuzzyMode != null
                ? this.cachedStacks.findFuzzy(fuzzyKey, fuzzyMode)
                : this.cachedStacks;
        for (Object2LongMap.Entry<AEKey> entry : entries) {
            AEKey key = entry.getKey();
            long amount = entry.getLongValue();
            if (amount > 0 && query.matches(key) && !sink.accept(key, amount)) {
                break;
            }
        }
    }

    long updateAmount(AEKey key, long amount) {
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
        storage.getAvailableStacks(this.cachedStacks);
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
