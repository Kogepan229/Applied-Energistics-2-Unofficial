package appeng.api.networking.storage;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyTypeFilter;

/**
 * DO NOT IMPLEMENT. The grid injects this into storage amount watcher hosts.
 */
@ApiStatus.NonExtendable
@NullMarked
public interface IStorageAmountWatcher {

    void watchExactAmount(AEKey key);

    void watchFuzzyAmount(AEKey key, FuzzyMode mode, long stopAfter);

    void watchTypeAmount(AEKeyTypeFilter types, long stopAfter);

    /**
     * Restrict the current subscription to changes of {@code amount >= threshold}. Calling a watch method again
     * restores ordinary amount notifications. The callback still receives the current amount when a boundary is
     * crossed.
     */
    void watchThreshold(long threshold);

    void clear();
}
