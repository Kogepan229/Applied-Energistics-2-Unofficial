package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;

@NullMarked
public interface ObservableStorage extends AmountIndexedStorage {

    /**
     * Connects this storage to its mounted network.
     * <p>
     * When a {@link Actionable#MODULATE} {@link #insert(AEKey, long, Actionable, BaseActionSource)} or
     * {@link #extract(AEKey, long, Actionable, BaseActionSource)} changes the amount visible through this storage, the
     * implementation must report that change to the currently installed sink before the method returns. It may report
     * an exact delta, a dirty key, or a full dirty change depending on what it can prove cheaply.
     * <p>
     * Storages whose visible contents cannot change, such as void sinks or insert-only in-world sinks with
     * {@code getStoredAmount(...)=0}, may implement this as a no-op.
     * <p>
     * The network does not perform before/after amount fallback for observable storages. Failing to report a visible
     * change will leave storage monitors and watchers stale.
     */
    void setChangeSink(@Nullable StorageChangeSink sink);
}
