package appeng.me.storage;

import java.math.BigInteger;
import java.util.function.BiConsumer;
import java.util.function.ObjLongConsumer;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

/**
 * Long fast path, retaining overflow until quantities are exposed through the long API. A key's exact quantity is
 * {@link #large} when that is present, otherwise {@link #small}.
 */
@NullMarked
final class ExactAmounts {

    private final Object2LongOpenHashMap<AEKey> small = new Object2LongOpenHashMap<>();
    private final Object2ObjectOpenHashMap<AEKey, BigInteger> large = new Object2ObjectOpenHashMap<>();

    ExactAmounts() {}

    void clear() {
        small.clear();
        large.clear();
    }

    /** The exact quantity when it fits a long; 0 when it is {@link #large}. */
    long small(AEKey key) {
        return small.getLong(key);
    }

    /** The exact quantity when it exceeds {@link Long#MAX_VALUE}, otherwise null. */
    @Nullable
    BigInteger large(AEKey key) {
        return large.isEmpty() ? null : large.get(key);
    }

    private boolean isLarge(AEKey key) {
        return !large.isEmpty() && large.containsKey(key);
    }

    private BigInteger big(AEKey key) {
        BigInteger value = large(key);
        return value == null ? BigInteger.valueOf(small.getLong(key)) : value;
    }

    /** Adds another instance's exact quantity of a key. */
    void addExact(ExactAmounts source, AEKey key) {
        BigInteger value = source.large(key);
        if (value == null) add(key, source.small(key));
        else add(key, value);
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

    long amount(AEKey key) {
        return isLarge(key) ? Long.MAX_VALUE : small.getLong(key);
    }

    void add(AEKey key, long delta) {
        if (!isLarge(key)) {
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

    void forEach(ObjLongConsumer<AEKey> smallConsumer, BiConsumer<AEKey, BigInteger> largeConsumer) {
        small.object2LongEntrySet().fastForEach(e -> smallConsumer.accept(e.getKey(), e.getLongValue()));
        large.forEach(largeConsumer);
    }
}
