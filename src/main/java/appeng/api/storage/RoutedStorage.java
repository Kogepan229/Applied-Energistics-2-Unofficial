package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.me.storage.StorageRouting;

/**
 * Forwarding contract for buses and decorators. Prefer AbstractRoutedStorage, which seals the ordinary entry points.
 * Direct implementors must preserve these defaults and put restrictions in the route/context-aware query hooks. A null
 * query context means an ordinary observation. A non-null context carries simulated insertion visibility.
 */
@NullMarked
public interface RoutedStorage extends MEStorage {

    long routeInsert(AEKey key, long amount, BaseActionSource source, TransferContext attempt);

    long routeExtract(AEKey key, long amount, BaseActionSource source, TransferContext attempt);

    @Override
    default long insert(AEKey key, long amount, BaseActionSource source) {
        return StorageRouting.run(this, key, amount, source, Actionable.MODULATE, true);
    }

    @Override
    default long extract(AEKey key, long amount, BaseActionSource source) {
        return StorageRouting.run(this, key, amount, source, Actionable.MODULATE, false);
    }

    @Override
    default long simulateInsert(AEKey key, long amount, BaseActionSource source) {
        return StorageRouting.run(this, key, amount, source, Actionable.SIMULATE, true);
    }

    @Override
    default long simulateExtract(AEKey key, long amount, BaseActionSource source) {
        return StorageRouting.run(this, key, amount, source, Actionable.SIMULATE, false);
    }

    @Override
    default boolean canExtract(AEKey key, BaseActionSource source) {
        return canExtract(key, source, null);
    }

    @Override
    default boolean isPreferredStorageFor(AEKey key, BaseActionSource source) {
        return isPreferredStorageFor(key, source, null);
    }

    default boolean canExtract(AEKey key, BaseActionSource source, @Nullable TransferContext attempt) {
        return simulateExtract(key, 1, source) > 0;
    }

    default boolean isPreferredStorageFor(AEKey key, BaseActionSource source, @Nullable TransferContext attempt) {
        return false;
    }
}
