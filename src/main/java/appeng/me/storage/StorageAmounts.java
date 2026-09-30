package appeng.me.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCandidateQuery;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

@NullMarked
public final class StorageAmounts {

    private StorageAmounts() {}

    public static long getStoredAmount(MEStorage storage, AEKey key) {
        return storage.readAmount(key);
    }

    public static void forEachStoredCandidate(MEStorage storage, StorageCandidateQuery query, AmountVisitor sink) {
        if (storage instanceof StorageMonitor monitor) {
            monitor.forEachStoredCandidate(query, sink);
            return;
        }

        AEKey fuzzyKey = query.fuzzyKey();
        var fuzzyMode = query.fuzzyMode();
        if (fuzzyKey == null || fuzzyMode == null) {
            // Candidate consumers may transfer items or refresh the network. Detach before invoking them.
            appeng.api.storage.InventorySnapshot.copyOf(storage, query::matches).visitAmounts(sink);
            return;
        }
        KeyCounter available = new KeyCounter();
        storage.visitAmounts(available::add);
        Iterable<Object2LongMap.Entry<AEKey>> entries = fuzzyKey != null && fuzzyMode != null
                ? available.findFuzzy(fuzzyKey, fuzzyMode)
                : available;
        for (Object2LongMap.Entry<AEKey> entry : entries) {
            AEKey key = entry.getKey();
            long amount = entry.getLongValue();
            if (amount > 0 && query.matches(key) && !sink.visit(key, amount)) {
                break;
            }
        }
    }
}
