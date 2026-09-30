package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

/** Detached immutable quantities. Safe to retain across storage updates and server ticks. */
@NullMarked
public final class InventorySnapshot {

    private final Object2LongOpenHashMap<AEKey> amounts = new Object2LongOpenHashMap<>();

    public InventorySnapshot(KeyCounter contents) {
        contents.forEachEntry(this::put);
    }

    private static final InventorySnapshot EMPTY = new InventorySnapshot();

    public static InventorySnapshot empty() {
        return EMPTY;
    }

    private InventorySnapshot() {}

    public static InventorySnapshot copyOf(MEStorage storage) {
        InventorySnapshot result = new InventorySnapshot();
        storage.visitAmounts(result::put);
        return result;
    }

    public static InventorySnapshot copyOf(MEStorage storage, java.util.function.Predicate<AEKey> filter) {
        InventorySnapshot result = new InventorySnapshot();
        storage.visitAmounts((key, amount) -> { if (filter.test(key)) result.put(key, amount); });
        return result;
    }

    private void put(AEKey key, long amount) {
        if (amount < 0) throw new IllegalArgumentException("Negative inventory amount");
        if (amount > 0) amounts.put(key, amount);
    }

    public long getAmount(AEKey key) {
        return amounts.getLong(key);
    }

    public void visitAmounts(AmountConsumer consumer) {
        visitAmounts((key, amount) -> {
            consumer.accept(key, amount);
            return true;
        });
    }

    public void visitAmounts(AmountVisitor sink) {
        var entries = amounts.object2LongEntrySet().fastIterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (!sink.visit(entry.getKey(), entry.getLongValue())) return;
        }
    }
}
