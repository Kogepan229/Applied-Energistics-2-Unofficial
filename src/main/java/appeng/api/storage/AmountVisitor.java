package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

/** Visits stored quantities; the callback must not be retained. */
@NullMarked
@FunctionalInterface
public interface AmountVisitor {

    /** Returns true to continue enumeration, or false to stop immediately. */
    boolean visit(AEKey key, long amount);
}
