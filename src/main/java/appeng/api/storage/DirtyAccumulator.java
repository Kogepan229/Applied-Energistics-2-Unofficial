package appeng.api.storage;

import java.util.Set;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

@NullMarked
final class DirtyAccumulator {

    private Object2LongMap<AEKey> exactDeltas = new Object2LongOpenHashMap<>();
    private Object2LongMap<AEKey> drainedExactDeltas = new Object2LongOpenHashMap<>();
    private final Set<AEKey> dirtyKeys = new ObjectOpenHashSet<>();
    private boolean fullDirty = true;
    private boolean watchedKeysDirty = true;

    boolean isFullDirty() {
        return this.fullDirty;
    }

    void setFullDirty(boolean fullDirty) {
        this.fullDirty = fullDirty;
    }

    boolean areWatchedKeysDirty() {
        return this.watchedKeysDirty;
    }

    void setWatchedKeysDirty(boolean watchedKeysDirty) {
        this.watchedKeysDirty = watchedKeysDirty;
    }

    Object2LongMap<AEKey> exactDeltas() {
        return this.exactDeltas;
    }

    Object2LongMap<AEKey> drainExactDeltas() {
        Object2LongMap<AEKey> drained = this.exactDeltas;
        this.exactDeltas = this.drainedExactDeltas;
        this.drainedExactDeltas = drained;
        this.exactDeltas.clear();
        return drained;
    }

    long removeExactDelta(AEKey key) {
        return this.exactDeltas.removeLong(key);
    }

    void finishDrainedExactDeltas(Object2LongMap<AEKey> drained) {
        drained.clear();
    }

    Set<AEKey> dirtyKeys() {
        return this.dirtyKeys;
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

    void clearPendingKeyChanges() {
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
            markWatchedKeyDirty();
            return;
        }
        this.exactDeltas.put(key, this.exactDeltas.getLong(key) + delta);
    }

    void recordDirtyKey(AEKey key) {
        if (this.fullDirty) {
            markWatchedKeyDirty();
            return;
        }
        this.exactDeltas.removeLong(key);
        this.dirtyKeys.add(key);
    }

    void markWatchedKeyDirty() {
        this.watchedKeysDirty = true;
    }
}
