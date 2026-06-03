package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

@NullMarked
public interface StorageChangeSink {

    void recordExactDelta(AEKey key, long delta);

    void recordDirtyKey(AEKey key);

    void recordFullDirty();

    default void recordFullDirty(StorageFullChangeReason reason, String source) {
        recordFullDirty();
    }
}
