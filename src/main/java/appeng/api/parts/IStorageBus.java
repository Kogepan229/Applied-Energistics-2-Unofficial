package appeng.api.parts;

import appeng.api.implementations.IUpgradeableHost;
import appeng.api.networking.ticking.IGridTickable;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEStackType;
import appeng.api.storage.data.IItemList;
import appeng.helpers.IOreFilterable;
import appeng.helpers.IPrimaryGuiIconProvider;
import appeng.helpers.IPriorityHost;
import appeng.integration.IntegrationType;
import appeng.tile.inventory.IIAEStackInventory;
import appeng.transformer.annotations.Integration.Interface;
import appeng.util.IConfigManagerHost;
import buildcraft.api.transport.IPipeConnection;

@Interface(iname = IntegrationType.BuildCraftTransport, iface = "buildcraft.api.transport.IPipeConnection")
public interface IStorageBus extends IGridTickable, IPipeConnection, IPriorityHost, IOreFilterable, IConfigManagerHost,
        IUpgradeableHost, IIAEStackInventory, IPrimaryGuiIconProvider {

    boolean needSyncGUI();

    void setNeedSyncGUI(boolean needSyncGUI);

    /**
     * Returns the storage connected to the storage bus before storage-bus access and partition settings are applied.
     */
    MEStorage getConnectedStorage();

    /**
     * Returns the storage view mounted into this network by the storage bus, including access, partition and subnet
     * bridge behavior.
     */
    MEStorage getMountedStorage();

    IAEStackType<?> getStackType();

    default IItemList getItemList() {
        return getStackType().createList();
    }
}
