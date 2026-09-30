package appeng.api.storage;

import java.util.Objects;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import com.google.common.base.Preconditions;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;

/**
 * AEKey based storage API.
 * <p>
 * Implementations accept arbitrary keys and return {@code 0} for keys they do not handle.
 */
@NullMarked
public interface MEStorage {

    /** Reads one observed key, reflecting known changes without requesting a complete snapshot. */
    long readAmount(AEKey key);

    /**
     * Synchronously emits each positive key once on the server thread, without copying the inventory. The consumer must
     * not mutate the storage, its connected inventories or visibility settings, or trigger updates/publication that
     * change the enumerated quantities. Copy the required candidates first when performing transfers or keeping values
     * across updates. Stop traversal immediately when the sink returns false. Initial network reads may build a
     * complete view.
     */
    void visitAmounts(AmountVisitor sink);

    /** Enumerates all quantities using the same callback contract as the cancellable overload. */
    default void visitAmounts(AmountConsumer consumer) {
        visitAmounts((key, amount) -> {
            consumer.accept(key, amount);
            return true;
        });
    }

    /** Returns detached immutable quantities. Implementations may capture directly to avoid an intermediate copy. */
    default InventorySnapshot copySnapshot() {
        return InventorySnapshot.copyOf(this);
    }

    long insert(AEKey key, long amount, BaseActionSource source);

    long extract(AEKey key, long amount, BaseActionSource source);

    /** A single-key probe. Does not mutate storage or retain state between calls. */
    long simulateInsert(AEKey key, long amount, BaseActionSource source);

    /** A single-key probe. Does not mutate storage or retain state between calls. */
    long simulateExtract(AEKey key, long amount, BaseActionSource source);

    default boolean canExtract(AEKey key, BaseActionSource source) {
        return simulateExtract(key, 1, source) > 0;
    }

    default boolean isPreferredStorageFor(AEKey key, BaseActionSource source) {
        return false;
    }

    /**
     * Identity of this transfer scope. Share only between ports with identical accessible contents and transfer rules;
     * different sides or slot views of one inventory must not be merged merely because they share a backing object.
     */
    default Object getTransferIdentity() {
        return this;
    }

    /**
     * Routing query after a positive simulated insertion while part of the same request remains unhandled. Called with
     * the same key and source. Opaque ports retain their observed answer; managed ports can project key presence
     * without storing virtual quantities. Wrappers must still apply their access rules before querying the leaf.
     */
    default boolean canExtractAfterInsert(AEKey key, BaseActionSource source) {
        return canExtract(key, source);
    }

    /** Routing preference under the same conditions as {@link #canExtractAfterInsert}. */
    default boolean isPreferredAfterInsert(AEKey key, BaseActionSource source) {
        return isPreferredStorageFor(key, source);
    }

    IChatComponent getDescription();

    static void checkPreconditions(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        Objects.requireNonNull(what, "Cannot pass a null key");
        Objects.requireNonNull(mode, "Cannot pass a null mode");
        checkPreconditions(what, amount, source);
    }

    static void checkPreconditions(AEKey what, long amount, BaseActionSource source) {
        Objects.requireNonNull(what, "Cannot pass a null key");
        Objects.requireNonNull(source, "Cannot pass a null source");
        Preconditions.checkArgument(amount >= 0, "Cannot pass a negative amount");
    }
}
