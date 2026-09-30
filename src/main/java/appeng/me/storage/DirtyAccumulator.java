package appeng.me.storage;

import java.util.Set;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

@NullMarked
final class DirtyAccumulator {

    // Full invalidation supersedes per-key changes; a dirty key supersedes its exact delta.
    private Object2LongOpenHashMap<AEKey> exactDeltas = new Object2LongOpenHashMap<>();
    private Object2LongOpenHashMap<AEKey> drainedExactDeltas = new Object2LongOpenHashMap<>();
    private final Set<AEKey> dirtyKeys = new ObjectOpenHashSet<>();
    private boolean fullDirty = true;
    private boolean watchedKeysDirty = true;

    boolean isFullDirty() {
        return this.fullDirty;
    }

    /** Consume existing changes before rebuilding, retaining any changes recorded during the rebuild. */
    void beginFullRebuild() {
        this.fullDirty = false;
        this.watchedKeysDirty = false;
        clearPendingKeyChanges();
    }

    boolean areWatchedKeysDirty() {
        return this.watchedKeysDirty;
    }

    /** Refreshing watched keys does not make the complete index valid. */
    void finishWatchedKeyRefresh() {
        this.watchedKeysDirty = false;
    }

    int pendingExactDeltaCount() {
        return this.exactDeltas.size();
    }

    Object2LongMap<AEKey> drainExactDeltas() {
        Object2LongOpenHashMap<AEKey> drained = this.exactDeltas;
        this.exactDeltas = this.drainedExactDeltas;
        this.drainedExactDeltas = drained;
        this.exactDeltas.clear();
        return drained;
    }

    long removeExactDelta(AEKey key) {
        return this.exactDeltas.removeLong(key);
    }

    void finishDrainedExactDeltas() {
        this.drainedExactDeltas.clear();
    }

    Iterable<AEKey> pendingDirtyKeys() {
        return this.dirtyKeys;
    }

    int pendingDirtyKeyCount() {
        return this.dirtyKeys.size();
    }

    void finishDirtyKeyFlush() {
        this.dirtyKeys.clear();
    }

    boolean removeDirtyKey(AEKey key) {
        return this.dirtyKeys.remove(key);
    }

    boolean hasDirtyKeys() {
        return !this.dirtyKeys.isEmpty();
    }

    boolean hasExactDeltas() {
        return !this.exactDeltas.isEmpty();
    }

    private void clearPendingKeyChanges() {
        this.exactDeltas.clear();
        this.dirtyKeys.clear();
    }

    void recordFullDirty() {
        this.fullDirty = true;
        this.watchedKeysDirty = true;
        clearPendingKeyChanges();
    }

    void recordExactChange(AEKey key, long delta) {
        if (delta == 0 || this.dirtyKeys.contains(key)) {
            return;
        }
        if (this.fullDirty) {
            markWatchedKeysDirty();
            return;
        }
        this.exactDeltas.addTo(key, delta);
    }

    void recordDirtyKey(AEKey key) {
        if (this.fullDirty) {
            markWatchedKeysDirty();
            return;
        }
        this.exactDeltas.removeLong(key);
        this.dirtyKeys.add(key);
    }

    void markWatchedKeysDirty() {
        this.watchedKeysDirty = true;
    }
}
