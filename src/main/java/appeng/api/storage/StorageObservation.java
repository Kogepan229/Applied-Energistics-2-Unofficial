package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.networking.ticking.TickRateModulation;
import appeng.me.storage.StorageUpdateCoordinator;

/**
 * Storage change subscriptions and polling on the server thread. These commit internal changes without publishing
 * user/watcher callbacks.
 */
@NullMarked
public final class StorageObservation {

    private StorageObservation() {}

    /**
     * Observe local and reachable network changes without replacing another consumer's sink. Does not require prior
     * reads or load quantities. Delivers coalesced invalidations; close the registration on detach.
     */
    public static Subscription subscribe(MountableStorage storage, StorageChangeSink consumer) {
        return StorageUpdateCoordinator.subscribe(storage, consumer);
    }

    /**
     * Forward a delegate's own changes, including connection-policy changes, without subscribing to its linked graph.
     * Use this when implementing a forwarding connection that already declares that graph through getLinkedNetwork().
     * This avoids feeding remote content invalidations back as local topology changes. Close on detach/reconnect.
     */
    public static Subscription subscribeSource(MountableStorage storage, StorageChangeSink consumer) {
        return StorageUpdateCoordinator.subscribeSource(storage, consumer);
    }

    /** Poll one external endpoint and commit changes. Use its result to schedule the next observation. */
    public static TickRateModulation poll(MEStorage storage) {
        TickRateModulation result = StorageUpdateCoordinator.pollExternal(storage);
        StorageUpdateCoordinator.flush();
        return result;
    }

    /**
     * Observe each endpoint before following its forwarding target, once per object even across shared paths/cycles.
     */
    public static void refresh(MEStorage storage) {
        StorageUpdateCoordinator.refreshExternal(storage);
    }
}
