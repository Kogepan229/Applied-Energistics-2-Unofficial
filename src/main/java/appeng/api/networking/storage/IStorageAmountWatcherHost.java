package appeng.api.networking.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface IStorageAmountWatcherHost {

    /**
     * Provides the storage amount watcher for this host for the current network. The old watcher has already been
     * removed when this gets called.
     */
    void updateWatcher(IStorageAmountWatcher newWatcher);

    void onAmountChange(long amount);
}
