package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface StorageMounts {

    default void mount(MEStorage storage) {
        mount(storage, StorageMountOptions.builder().build());
    }

    default void mount(MEStorage storage, int priority) {
        mount(storage, StorageMountOptions.priority(priority));
    }

    void mount(MEStorage storage, StorageMountOptions options);
}
