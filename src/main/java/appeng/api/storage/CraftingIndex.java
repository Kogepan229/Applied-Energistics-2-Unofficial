package appeng.api.storage;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

/** Shared craftability, versioned independently of stored quantities and per-terminal serial numbers. */
@NullMarked
public final class CraftingIndex {

    public static final Snapshot EMPTY = new Snapshot(0, Collections.emptySet());
    private Snapshot snapshot = EMPTY;

    public Snapshot snapshot() {
        return snapshot;
    }

    public void replace(Collection<AEKey> craftable, Collection<AEKey> emitable) {
        Set<AEKey> keys = new HashSet<>(craftable);
        keys.addAll(emitable);
        if (!keys.equals(snapshot.keys))
            snapshot = new Snapshot(snapshot.revision + 1, Collections.unmodifiableSet(keys));
    }

    public static final class Snapshot {

        private final long revision;
        private final Set<AEKey> keys;

        private Snapshot(long revision, Set<AEKey> keys) {
            this.revision = revision;
            this.keys = keys;
        }

        public long revision() {
            return revision;
        }

        public Set<AEKey> keys() {
            return keys;
        }
    }
}
