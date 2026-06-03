package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public interface ExactDeltaStorage extends MEStorage {

    void setChangeSink(@Nullable StorageChangeSink sink);
}
