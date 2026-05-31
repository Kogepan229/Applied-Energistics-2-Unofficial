package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;

/**
 * Capability for exposing ME storage that represents another ME network.
 */
@NullMarked
public interface IMENetworkStorageAccess {

    @Nullable
    NetworkStorageAccess getNetworkStorage(BaseActionSource source);
}
