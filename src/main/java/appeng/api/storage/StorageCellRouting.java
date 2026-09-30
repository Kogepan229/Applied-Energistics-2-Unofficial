package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

/**
 * Optional routing capabilities for cells. Implementations report every transition between zero and positive observed
 * quantity synchronously, after changing their contents and before returning from a mutation. This includes mutations
 * outside MEStorage. Quantity notifications through MountableStorage are still required independently.
 */
@NullMarked
public interface StorageCellRouting extends StorageCell {

    /**
     * Adds an independent presence listener; registration must not enumerate contents or invoke the listener. Closing
     * the subscription detaches it. Listeners only invalidate routing state: they must not query or mutate storage,
     * change subscriptions, or invoke user callbacks from the notification.
     */
    Subscription subscribePresence(PresenceListener listener);

    /**
     * True promises that an absent key is never preferred, for any action source. This property must remain stable
     * while mounted; remount the cell when it changes. False leaves preference queries on the conservative live path.
     */
    default boolean isPreferredOnlyWhenPresent() {
        return false;
    }

    @FunctionalInterface
    interface PresenceListener {

        void presenceChanged(AEKey key, boolean present);
    }
}
