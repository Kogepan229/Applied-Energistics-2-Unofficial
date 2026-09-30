package appeng.api.storage;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;

/**
 * Borrowed, synchronous continuation of one key, direction and action source. Implemented by AE2; never construct,
 * retain, close or use it on another thread. Forward through this context after applying your access rules. Calling a
 * target's ordinary transfer methods starts an independent operation instead. Positive leaves are used once; zero
 * results and queries do not consume them. Simulation must not mutate storage or topology.
 */
@ApiStatus.NonExtendable
@NullMarked
public interface TransferContext {

    AEKey key();

    BaseActionSource source();

    boolean isSimulation();

    long transfer(MEStorage target, long amount);

    boolean canExtract(MEStorage target);

    boolean isPreferred(MEStorage target);
}
