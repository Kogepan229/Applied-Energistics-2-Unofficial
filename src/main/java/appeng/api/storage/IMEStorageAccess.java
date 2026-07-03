package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKeyType;

/**
 * Capability for exposing local ME storage. Implementations must not return a network passthrough here.
 */
@NullMarked
public interface IMEStorageAccess {

    @Nullable
    ObservableStorage getStorage(AEKeyType keyType, BaseActionSource source);
}
