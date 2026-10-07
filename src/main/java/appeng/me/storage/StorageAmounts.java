package appeng.me.storage;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCandidateQuery;
import it.unimi.dsi.fastutil.objects.AbstractObject2LongMap.BasicEntry;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

@NullMarked
public final class StorageAmounts {

    private StorageAmounts() {}

    public static long getStoredAmount(MEStorage storage, AEKey key) {
        return storage.readAmount(key);
    }

    /** Candidate query over an unindexed storage. Candidates are captured before any is delivered. */
    public static void forEachStoredCandidate(MEStorage storage, StorageCandidateQuery query, AmountVisitor sink) {
        // Candidate consumers may transfer items or refresh the network. Detach before invoking them.
        List<Object2LongMap.Entry<AEKey>> candidates = new ArrayList<>();
        int limit = query.limit();
        AEKey fuzzyKey = query.fuzzyKey();
        var fuzzyMode = query.fuzzyMode();
        if (fuzzyKey == null || fuzzyMode == null) {
            storage.visitAmounts((key, amount) -> {
                if (query.matches(key, amount)) candidates.add(new BasicEntry<>(key, amount));
                return candidates.size() < limit;
            });
        } else {
            KeyCounter available = new KeyCounter();
            storage.visitAmounts(available::add);
            for (Object2LongMap.Entry<AEKey> entry : available.findFuzzy(fuzzyKey, fuzzyMode)) {
                if (query.matches(entry.getKey(), entry.getLongValue())) {
                    candidates.add(new BasicEntry<>(entry.getKey(), entry.getLongValue()));
                    if (candidates.size() >= limit) break;
                }
            }
        }
        for (Object2LongMap.Entry<AEKey> entry : candidates) {
            if (!sink.visit(entry.getKey(), entry.getLongValue())) break;
        }
    }
}
