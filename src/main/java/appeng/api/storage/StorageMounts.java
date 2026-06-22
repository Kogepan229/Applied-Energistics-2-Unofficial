package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface StorageMounts {

    default void mount(MEStorage storage) {
        mount(asObservableStorage(storage), StorageMountOptions.builder().build());
    }

    default void mount(MEStorage storage, int priority) {
        mount(asObservableStorage(storage), StorageMountOptions.priority(priority));
    }

    default void mount(MEStorage storage, StorageMountOptions options) {
        mount(asObservableStorage(storage), options);
    }

    void mount(ObservableStorage storage, StorageMountOptions options);

    static ObservableStorage asObservableStorage(MEStorage storage) {
        if (storage instanceof ObservableStorage observableStorage) {
            return observableStorage;
        }
        throw new IllegalArgumentException("Mounted storage must implement ObservableStorage: " + storage);
    }
}
