package appeng.api.networking.storage;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

/**
 * DO NOT IMPLEMENT. The grid injects this into storage stack watcher hosts.
 */
@ApiStatus.NonExtendable
@NullMarked
public interface IStackWatcher {

    void watch(AEKey key);

    void unwatch(AEKey key);

    void watchAll(boolean enabled);

    void clear();
}
