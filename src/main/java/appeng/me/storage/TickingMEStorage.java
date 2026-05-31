package appeng.me.storage;

import appeng.api.networking.ticking.TickRateModulation;

public interface TickingMEStorage {

    TickRateModulation onTick();
}
