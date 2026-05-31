package appeng.api.networking;

import org.jetbrains.annotations.ApiStatus;

import appeng.api.stacks.AEKey;

/**
 * DO NOT IMPLEMENT. The grid injects this into storage watcher hosts.
 */
@ApiStatus.NonExtendable
public interface IStackWatcher {

    void setWatchAll(boolean watchAll);

    void add(AEKey key);

    void remove(AEKey key);

    void reset();
}
