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

    default void projectAvailableStacks(StorageGraphProjection projection, StorageGraphProjection.Branch branch,
            Optional<Predicate<AEKey>> filter) {
        NetworkStorage linkedNetwork = getLinkedNetwork();
        if (linkedNetwork != null) {
            projection.projectAvailableStacks(linkedNetwork, branch, filter);
        }
    }

    default void projectAvailableStacksByPriority(StorageGraphProjection projection, NetworkStorage parentNetwork,
            StorageGraphProjection.Branch branch, int parentPriority, Optional<Predicate<AEKey>> filter) {
        NetworkStorage linkedNetwork = getLinkedNetwork();
        if (linkedNetwork != null) {
            projection.projectAvailableStacksByPriority(linkedNetwork, branch, filter);
        }
    }

    default long getStoredAmount(AEKey key, StorageAmountQueryContext context) {
        NetworkStorage linkedNetwork = getLinkedNetwork();
        return linkedNetwork == null ? 0 : linkedNetwork.getStoredAmount(key, context);
    }
}
