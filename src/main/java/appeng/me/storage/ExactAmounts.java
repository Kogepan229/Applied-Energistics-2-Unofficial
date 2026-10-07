package appeng.me.storage;

import java.math.BigInteger;
import java.util.function.BiConsumer;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

/** Long fast path, retaining overflow until quantities are exposed through the long API. */
@NullMarked
final class ExactAmounts {

    private final Object2LongOpenHashMap<AEKey> small = new Object2LongOpenHashMap<>();
    private final Object2ObjectOpenHashMap<AEKey, BigInteger> large = new Object2ObjectOpenHashMap<>();

    ExactAmounts() {}

    void clear() {
        small.clear();
        large.clear();
    }

    Number exact(AEKey key) {
        BigInteger value = large.get(key);
        return value == null ? Long.valueOf(small.getLong(key)) : value;
    }

    private BigInteger big(AEKey key) {
        BigInteger value = large.get(key);
        return value == null ? BigInteger.valueOf(small.getLong(key)) : value;
    }

    void add(AEKey key, Number delta) {
        if (delta instanceof BigInteger value) add(key, value);
        else add(key, delta.longValue());
    }

    void apply(AEKey key, Number before, Number after) {
        if (before instanceof Long && after instanceof Long) {
            add(key, after.longValue() - before.longValue());
        } else {
            BigInteger old = before instanceof BigInteger value ? value : BigInteger.valueOf(before.longValue());
            BigInteger next = after instanceof BigInteger value ? value : BigInteger.valueOf(after.longValue());
            add(key, next.subtract(old));
        }
    }

    void visitAmounts(appeng.api.storage.AmountVisitor sink) {
        var entries = small.object2LongEntrySet().fastIterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (!sink.visit(entry.getKey(), entry.getLongValue())) return;
        }
        for (AEKey key : large.keySet()) {
            if (!sink.visit(key, Long.MAX_VALUE)) return;
        }
    }

    /** The quantity the long API exposes for an exact value: saturated at {@link Long#MAX_VALUE}. */
    static long exposed(Number exact) {
        return exact instanceof BigInteger ? Long.MAX_VALUE : exact.longValue();
    }

    long amount(AEKey key) {
        return large.containsKey(key) ? Long.MAX_VALUE : small.getLong(key);
    }

    void add(AEKey key, long delta) {
        if (!large.containsKey(key)) {
            long old = small.getLong(key);
            try {
                long value = Math.addExact(old, delta);
                if (value < 0) throw new IllegalStateException("Negative storage total");
                if (value == 0) small.removeLong(key);
                else small.put(key, value);
                return;
            } catch (ArithmeticException overflow) {
                // Promote this key only.
            }
        }
        add(key, BigInteger.valueOf(delta));
    }

    void add(AEKey key, BigInteger delta) {
        BigInteger value = big(key).add(delta);
        if (value.signum() < 0) throw new IllegalStateException("Negative storage total");
        if (value.bitLength() < 64) {
            large.remove(key);
            if (value.signum() == 0) small.removeLong(key);
            else small.put(key, value.longValue());
        } else {
            small.removeLong(key);
            large.put(key, value);
        }
    }

    void forEach(BiConsumer<AEKey, Number> consumer) {
        small.object2LongEntrySet().fastForEach(e -> consumer.accept(e.getKey(), Long.valueOf(e.getLongValue())));
        large.forEach(consumer);
    }
}
