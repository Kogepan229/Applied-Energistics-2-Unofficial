package appeng.me.storage;

import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.storage.StorageChangeSink;

public interface TickingMEStorage {

    TickRateModulation onTick(StorageChangeSink changes);
}
