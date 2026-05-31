package appeng.me.storage;

import java.util.Optional;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;

@NullMarked
public interface NetworkBridge {

    /**
     * Returns the network currently exposed through this bridge, or {@code null} when the mounted storage should be
     * scanned as local storage.
     */
    @Nullable
    NetworkStorage getLinkedNetwork();

    NetworkKeyCounter getAvailableStacksTree(StorageScanContext context, Optional<Predicate<AEKey>> filter);

    PrioritizedNetworkKeyCounter getAvailableStacksByPriority(StorageScanContext context);
}
