package appeng.me.storage;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageBusStorage;
import appeng.core.AELog;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

/** Optional core diagnostics, kept outside the addon bus policy API. */
@ApiStatus.Internal
@NullMarked
public final class StorageBusDiagnostics {

    private StorageBusDiagnostics() {}

    public static boolean validatePolledSnapshot(StorageBusStorage bus, MEStorage polledStorage) {
        if (!(polledStorage instanceof DebugPolledExternalStorage polled)) return true;
        KeyCounter visible = new KeyCounter();
        bus.visitAmounts(visible::add);
        visible.removeEmptySubmaps();
        KeyCounter unfiltered = new KeyCounter();
        polled.debugCollectFreshAvailableStacks(unfiltered);
        KeyCounter fresh = new KeyCounter();
        for (Object2LongMap.Entry<AEKey> entry : unfiltered) {
            if (bus.isVisible(entry.getKey())) fresh.add(entry.getKey(), entry.getLongValue());
        }
        fresh.removeEmptySubmaps();
        boolean same = visible.size() == fresh.size();
        if (same) for (Object2LongMap.Entry<AEKey> entry : visible) {
            if (fresh.get(entry.getKey()) != entry.getLongValue()) {
                same = false;
                break;
            }
        }
        if (same) return true;
        AELog.warn(
                "Storage Bus polled external storage snapshot mismatch for %s. visible keys=%d fresh keys=%d",
                polledStorage.getDescription().getUnformattedText(),
                visible.size(),
                fresh.size());
        bus.reportPolledExternalStorageChanged();
        return false;
    }
}
