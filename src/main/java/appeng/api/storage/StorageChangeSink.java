package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

/** Invalidates observed source quantities; the network computes deltas after rereading the source. */
@NullMarked
public interface StorageChangeSink {

    void recordDirtyKey(AEKey key);

    void recordFullDirty();

    default void recordFullDirty(StorageFullChangeReason reason, String source) {
        recordFullDirty();
    }
}
