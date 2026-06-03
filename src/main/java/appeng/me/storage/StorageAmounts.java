package appeng.me.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.StorageCandidateQuery;
import appeng.api.storage.StorageMonitor;
import appeng.api.storage.StoredCandidateSink;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

@NullMarked
public final class StorageAmounts {

    private StorageAmounts() {}

    public static long getStoredAmount(AmountIndexedStorage storage, AEKey key) {
        return storage.getStoredAmount(key);
    }

    public static void forEachStoredCandidate(AmountIndexedStorage storage, StorageCandidateQuery query,
            StoredCandidateSink sink) {
        if (storage instanceof StorageMonitor monitor) {
            monitor.forEachStoredCandidate(query, sink);
            return;
        }

        KeyCounter available = new KeyCounter();
        storage.getAvailableStacks(available);
        AEKey fuzzyKey = query.fuzzyKey();
        var fuzzyMode = query.fuzzyMode();
        Iterable<Object2LongMap.Entry<AEKey>> entries = fuzzyKey != null && fuzzyMode != null
                ? available.findFuzzy(fuzzyKey, fuzzyMode)
                : available;
        for (Object2LongMap.Entry<AEKey> entry : entries) {
            AEKey key = entry.getKey();
            long amount = entry.getLongValue();
            if (amount > 0 && query.matches(key) && !sink.accept(key, amount)) {
                break;
            }
        }
    }
}
