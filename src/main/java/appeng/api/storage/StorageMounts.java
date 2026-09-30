package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface StorageMounts {

    default void mount(MountableStorage storage) {
        mount(storage, StorageMountOptions.builder().build());
    }

    default void mount(MountableStorage storage, int priority) {
        mount(storage, StorageMountOptions.priority(priority));
    }

    void mount(MountableStorage storage, StorageMountOptions options);

    static MountableStorage asMountableStorage(MEStorage storage) {
        if (storage instanceof MountableStorage mountableStorage) {
            return mountableStorage;
        }
        throw new IllegalArgumentException("Mounted storage must implement MountableStorage: " + storage);
    }
}
