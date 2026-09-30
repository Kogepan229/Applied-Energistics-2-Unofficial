package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;

/**
 * A mounted connection that may expose a network. Reads and transfers always access the visible storage. While linked,
 * the framework excludes this connection from local aggregation and accounts for its inventory through the network
 * graph instead. Report a full change when the linked network or any visibility setting changes. Visibility queries
 * must not mutate storage or topology. Forwarding implementations also implement {@link RoutedStorage}, normally by
 * extending {@link AbstractRoutedStorage}. The endpoint itself is the capability: do not detach its visibility or
 * policy from the network identity. Compose delegate visibility with your own rules. The framework manages graph
 * observations; forwarding implementations use {@link StorageObservation#subscribeSource} for delegate changes. Never
 * replace another storage's change sink directly.
 */
@NullMarked
public interface StorageConnection extends MountableStorage {

    /**
     * Returns the network currently exposed through this bridge, or {@code null} when the mounted storage should be
     * scanned as local storage.
     */
    @Nullable
    StorageNetwork getLinkedNetwork();

    /**
     * Actual forwarding target, including intervening wrappers. Refresh observes this endpoint before following it. If
     * null, the declared network is the fallback target. Never skip a wrapper that owns an observation hook.
     */
    default @Nullable MEStorage getConnectedStorage() {
        return null;
    }

    /** False hides all contents and lets both traversal paths skip the entire connection. */
    default boolean canListAvailableContents() {
        return true;
    }

    /** When contents can be listed, false promises that every key is visible and lets both paths skip isVisible. */
    default boolean hasVisibilityFilter() {
        return false;
    }

    /**
     * The shared per-key visibility rule for ordinary and priority enumeration.
     */
    default boolean isVisible(AEKey key) {
        return true;
    }

}
