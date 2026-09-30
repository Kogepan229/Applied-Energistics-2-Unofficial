package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
public final class StorageMountOptions {

    public static final int DEFAULT_PRIORITY = 0;

    private final int priority;
    private final boolean sticky;

    private StorageMountOptions(Builder builder) {
        this.priority = builder.priority;
        this.sticky = builder.sticky;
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

    public static final class Builder {

        private int priority = DEFAULT_PRIORITY;
        private boolean sticky = false;

        public Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        public Builder sticky(boolean sticky) {
            this.sticky = sticky;
            return this;
        }

        public StorageMountOptions build() {
            return new StorageMountOptions(this);
        }
    }
}
