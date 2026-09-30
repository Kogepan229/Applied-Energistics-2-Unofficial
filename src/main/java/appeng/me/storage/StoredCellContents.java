package appeng.me.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

/** Owns quantities and their persistent slots; no dirty history is needed while unmounted. */
@NullMarked
final class StoredCellContents {

    private final appeng.api.storage.CellContentsCodec codec;
    private final Object2IntOpenHashMap<AEKey> slots = new Object2IntOpenHashMap<>();
    private final @Nullable AEKey[] keys;
    private final long[] amounts;
    private int size;
    private long total;
    private boolean writable = true;

    StoredCellContents(appeng.api.storage.CellContentsCodec codec, int capacity) {
        this.codec = codec;
        slots.defaultReturnValue(-1);
        int storedSize = codec.size();
        keys = new AEKey[Math.max(capacity, Math.max(0, storedSize))];
        amounts = new long[keys.length];
        if (storedSize < 0 || storedSize > capacity) writable = false;
        for (int i = 0; i < storedSize; i++) {
            AEKey key = codec.key(i);
            long amount = codec.amount(i);
            if (key == null || amount <= 0 || slots.containsKey(key) || Long.MAX_VALUE - total < amount) {
                // Keep the original NBT untouched. Unknown entries must never become free capacity.
                writable = false;
                continue;
            }
            slots.put(key, i);
            keys[i] = key;
            amounts[i] = amount;
            total += amount;
        }
        size = Math.max(0, storedSize);
    }

    boolean isWritable() {
        return writable;
    }

    int size() {
        return size;
    }

    long total() {
        return total;
    }

    long get(AEKey key) {
        int slot = slots.getInt(key);
        return slot < 0 ? 0 : amounts[slot];
    }

    void set(AEKey key, long amount) {
        if (!writable) throw new IllegalStateException("Cell contains unreadable entries");
        if (amount < 0) throw new IllegalArgumentException("Negative cell quantity");
        int slot = slots.getInt(key);
        long old = slot < 0 ? 0 : amounts[slot];
        if (old == amount) return;
        long newTotal = Math.addExact(total - old, amount);
        if (amount == 0) {
            int last = --size;
            codec.remove(slot, last);
            slots.removeInt(key);
            if (slot != last) {
                AEKey moved = java.util.Objects.requireNonNull(keys[last]);
                keys[slot] = moved;
                amounts[slot] = amounts[last];
                slots.put(moved, slot);
            }
            keys[last] = null;
            amounts[last] = 0;
        } else if (slot < 0) {
            if (size == keys.length) throw new IllegalStateException("Cell type capacity exceeded");
            slot = size++;
            keys[slot] = key;
            amounts[slot] = amount;
            slots.put(key, slot);
            codec.append(slot, key, amount);
        } else {
            amounts[slot] = amount;
            codec.quantity(slot, amount);
        }
        total = newTotal;
        codec.totals(size, total);
    }

    void visit(appeng.api.storage.AmountVisitor out) {
        for (int i = 0; i < size; i++) {
            AEKey key = keys[i];
            if (key != null && !out.visit(key, amounts[i])) return;
        }
    }
}
