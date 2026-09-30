package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKeyType;

/**
 * Authoritative, per-key-type capability for exposing a local inventory or a StorageConnection to a network. A null
 * result means this type/source has no accessible endpoint; callers must not fall back to another capability or a
 * composite monitorable view. Return a stable endpoint while the selection is unchanged, and notify neighbors when
 * configuration, access or connectivity changes the selected endpoint.
 */
@NullMarked
public interface IMEStorageAccess {

    @Nullable
    MountableStorage getStorage(AEKeyType keyType, BaseActionSource source);
}
