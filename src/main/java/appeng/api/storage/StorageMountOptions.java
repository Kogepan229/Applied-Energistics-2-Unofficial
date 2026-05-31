package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.me.storage.NetworkBridge;

@NullMarked
public final class StorageMountOptions {

    public static final int DEFAULT_PRIORITY = 0;

    private final int priority;
    private final boolean sticky;
    private final @Nullable NetworkBridge bridge;

    private StorageMountOptions(Builder builder) {
        this.priority = builder.priority;
        this.sticky = builder.sticky;
        this.bridge = builder.bridge;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static StorageMountOptions priority(int priority) {
        return builder().priority(priority).build();
    }

    public int priority() {
        return this.priority;
    }

    public boolean sticky() {
        return this.sticky;
    }

    /**
     * Optional metadata for storages that can expose another network. This is a capability marker for the mount, not a
     * guarantee that the storage is currently linked to another network.
     */
    public @Nullable NetworkBridge bridge() {
        return this.bridge;
    }

    public static final class Builder {

        private int priority = DEFAULT_PRIORITY;
        private boolean sticky = false;
        private @Nullable NetworkBridge bridge;

        public Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        public Builder sticky(boolean sticky) {
            this.sticky = sticky;
            return this;
        }

        public Builder bridge(@Nullable NetworkBridge bridge) {
            this.bridge = bridge;
            return this;
        }

        public StorageMountOptions build() {
            return new StorageMountOptions(this);
        }
    }
}
