package addon.storage;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import appeng.api.config.AccessRestriction;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.IMEStorageAccess;
import appeng.api.storage.KeyFilter;
import appeng.api.storage.KeyTypeFilteredStorage;
import appeng.api.storage.KeyTypeStorageView;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageBusStorage;

/** Public-only configuration example; also compiled without any AE2 implementation classes. */
@NullMarked
public final class ConfiguredStorageBus {

    private ConfiguredStorageBus() {}

    public static MEStorage fluidView(MEStorage storage) {
        return new KeyTypeFilteredStorage(storage, AEKeyType.fluids());
    }

    public static MEStorage combinedView(IMEStorageAccess access, BaseActionSource source, IChatComponent description) {
        return new KeyTypeStorageView(type -> access.getStorage(type, source), description);
    }

    public static StorageBusStorage connect(IStorageGrid grid, AEKey key) {
        StorageBusStorage bus = new StorageBusStorage();
        bus.setConnectedStorage(grid.getStorageAccess());
        bus.setInsertFilter(KeyFilter.of(key));
        bus.setExtractFilter(KeyFilter.of(key));
        bus.setAccessRestriction(AccessRestriction.READ_WRITE);
        return bus;
    }
}
