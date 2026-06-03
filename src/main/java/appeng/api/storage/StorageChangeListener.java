package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

@NullMarked
public interface StorageChangeListener {

    void onExactChange(AEKey key, long delta);

    default void onDirtyKey(AEKey key) {
        onFullChange();
    }

    void onFullChange();

    default void onFullChange(StorageFullChangeReason reason, String source) {
        onFullChange();
    }
}
