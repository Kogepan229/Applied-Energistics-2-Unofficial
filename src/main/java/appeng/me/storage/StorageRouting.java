package appeng.me.storage;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;

/** Implementation entry point used by the public forwarding defaults. */
@ApiStatus.Internal
@NullMarked
public final class StorageRouting {

    private StorageRouting() {}

    public static long run(MEStorage storage, AEKey key, long amount, BaseActionSource source, Actionable mode,
            boolean insert) {
        return TransferAttempt.run(storage, key, amount, source, mode, insert);
    }
}
