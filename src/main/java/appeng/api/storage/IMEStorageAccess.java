package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;

/**
 * Capability for exposing local ME storage. Implementations must not return a network passthrough here.
 */
@NullMarked
public interface IMEStorageAccess {

    @Nullable
    AmountIndexedStorage getStorage(BaseActionSource source);
}
