package appeng.api.storage;

import appeng.api.networking.ticking.TickRateModulation;

/**
 * External observation hook, called at the Storage Bus interval and on explicit refresh. The modulation result controls
 * the next periodic observation interval. Observe only this object's own state: do not poll delegates in this hook.
 * Explicit refresh calls each reachable object's hook once, then follows its forwarding target. Implementing this
 * interface on a wrapper does not hide its delegate from refresh. Report changes through the registered
 * {@link MountableStorage#setChangeSink(StorageChangeSink)} sink, just as for local mutations.
 */
@org.jspecify.annotations.NullMarked
public interface TickingMEStorage {

    TickRateModulation onTick();
}
