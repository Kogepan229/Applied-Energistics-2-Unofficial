package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

/** Receives a positive absolute quantity for a key; the callback must not be retained. */
@NullMarked
@FunctionalInterface
public interface AmountConsumer {

    void accept(AEKey key, long amount);
}
