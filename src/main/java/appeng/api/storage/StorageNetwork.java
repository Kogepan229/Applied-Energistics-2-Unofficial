package appeng.api.storage;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;

import appeng.api.networking.IGrid;

/**
 * AE2-issued network identity for a storage connection. Obtain it from IStorageGrid.getStorageAccess() or
 * IMEStorageAccess. Do not implement or cast it to an implementation class. Transfers must use the StorageConnection
 * endpoint so that wrappers and their access restrictions remain in effect.
 */
@ApiStatus.NonExtendable
@NullMarked
public interface StorageNetwork {

    IGrid getGrid();
}
