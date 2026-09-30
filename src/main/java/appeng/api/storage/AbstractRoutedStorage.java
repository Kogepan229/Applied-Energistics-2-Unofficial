package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;

/**
 * Recommended base for forwarding storage. Override the route and context-aware query hooks only: direct callers and
 * network routing then use exactly the same restrictions. Subclasses must preserve the context when forwarding.
 */
@NullMarked
public abstract class AbstractRoutedStorage implements RoutedStorage {

    @Override
    public final long insert(AEKey key, long amount, BaseActionSource source) {
        return RoutedStorage.super.insert(key, amount, source);
    }

    @Override
    public final long extract(AEKey key, long amount, BaseActionSource source) {
        return RoutedStorage.super.extract(key, amount, source);
    }

    @Override
    public final long simulateInsert(AEKey key, long amount, BaseActionSource source) {
        return RoutedStorage.super.simulateInsert(key, amount, source);
    }

    @Override
    public final long simulateExtract(AEKey key, long amount, BaseActionSource source) {
        return RoutedStorage.super.simulateExtract(key, amount, source);
    }

    @Override
    public final boolean canExtract(AEKey key, BaseActionSource source) {
        return canExtract(key, source, null);
    }

    @Override
    public final boolean isPreferredStorageFor(AEKey key, BaseActionSource source) {
        return isPreferredStorageFor(key, source, null);
    }
}
