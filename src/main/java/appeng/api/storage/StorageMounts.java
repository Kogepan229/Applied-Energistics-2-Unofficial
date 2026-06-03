package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface StorageMounts {

    default void mount(MEStorage storage) {
        mount(asIndexedStorage(storage), StorageMountOptions.builder().build());
    }

    default void mount(MEStorage storage, int priority) {
        mount(asIndexedStorage(storage), StorageMountOptions.priority(priority));
    }

    default void mount(MEStorage storage, StorageMountOptions options) {
        mount(asIndexedStorage(storage), options);
    }

    void mount(AmountIndexedStorage storage, StorageMountOptions options);

    static AmountIndexedStorage asIndexedStorage(MEStorage storage) {
        if (storage instanceof AmountIndexedStorage indexedStorage) {
            return indexedStorage;
        }
        throw new IllegalArgumentException("Mounted storage must implement AmountIndexedStorage: " + storage);
    }
}
