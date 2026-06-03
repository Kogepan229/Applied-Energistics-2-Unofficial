package appeng.api.networking.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

@NullMarked
public interface IStackWatcherHost {

    /**
     * Provides the storage stack watcher for this host for the current network. The old watcher has already been
     * removed when this gets called.
     */
    void updateWatcher(IStackWatcher newWatcher);

    void onStackChange(AEKey what, long amount);
}
