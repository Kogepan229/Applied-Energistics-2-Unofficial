package appeng.me.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

/**
 * Keeps one cleared key set for swapping with a set being drained. A taken set belongs to the caller until it is
 * recycled, so a drain interrupted by an exception never leaves two owners of one set.
 */
@NullMarked
final class SpareKeySet {

    private static final int MIN_RETAINED_KEYS = 64;
    private static final int MAX_RETAINED_KEYS = 1024;

    private @Nullable ObjectOpenHashSet<AEKey> spare;

    /**
     * How many keys a cleared working table keeps room for after holding {@code size} keys. Steady commits reuse the
     * table without regrowing it, while a full rescan's table is released instead of being held by an idle network.
     */
    static int retainedKeys(int size) {
        return Math.min(Math.max(MIN_RETAINED_KEYS, size), MAX_RETAINED_KEYS);
    }

    ObjectOpenHashSet<AEKey> take() {
        ObjectOpenHashSet<AEKey> set = spare;
        if (set == null) return new ObjectOpenHashSet<>();
        spare = null;
        return set;
    }

    /** Clears a drained set for the next take. */
    void recycle(ObjectOpenHashSet<AEKey> set) {
        int size = set.size();
        set.clear();
        set.trim(retainedKeys(size));
        spare = set;
    }
}
