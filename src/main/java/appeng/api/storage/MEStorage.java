package appeng.api.storage;

import java.util.Objects;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import com.google.common.base.Preconditions;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

/**
 * AEKey based storage API.
 * <p>
 * Implementations accept arbitrary keys and return {@code 0} for keys they do not handle.
 */
@NullMarked
public interface MEStorage {

    default boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
        return false;
    }

    default long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        return 0;
    }

    default long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        return 0;
    }

    default void getAvailableStacks(KeyCounter out) {}

    IChatComponent getDescription();

    static void checkPreconditions(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        Objects.requireNonNull(what, "Cannot pass a null key");
        Objects.requireNonNull(mode, "Cannot pass a null mode");
        Objects.requireNonNull(source, "Cannot pass a null source");
        Preconditions.checkArgument(amount >= 0, "Cannot pass a negative amount");
    }
}
