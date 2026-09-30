package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.glodblock.github.common.parts.PartFluidInterface;
import com.glodblock.github.common.parts.PartFluidP2PInterface;
import com.glodblock.github.common.tile.TileFluidInterface;
import com.gtnewhorizon.gtnhlib.capability.Capabilities;

import appeng.api.networking.IGrid;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.MachineSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.IMEStorageAccess;
import appeng.api.storage.MountableStorage;
import appeng.me.helpers.AENetworkProxy;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;
import appeng.test.mockme.MockGridNode;
import appeng.util.item.AEFluidStack;

public class FluidInterfaceAccessFunctionalTest {

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    @Test
    void fluidInterfaceSelectsLocalOrNetworkIndependentlyForEachType() throws Exception {
        var tile = new TileFluidInterface();
        var grid = new MockGrid();
        var node = new MockGridNode() {

            @Override
            public boolean isActive() {
                return true;
            }

            @Override
            public IGrid getGrid() {
                return grid;
            }
        };
        var nodeField = AENetworkProxy.class.getDeclaredField("node");
        nodeField.setAccessible(true);
        nodeField.set(tile.getProxy(), node);
        var source = new MachineSource(tile);
        var access = Capabilities.getCapability(tile, IMEStorageAccess.class, ForgeDirection.NORTH);
        assertSame(tile, access);
        IStorageGrid storageGrid = grid.getCache(IStorageGrid.class);
        var network = storageGrid.getStorageAccess();
        var denied = new BaseActionSource();
        var localItems = access.getStorage(AEKeyType.items(), denied);
        var localFluids = access.getStorage(AEKeyType.fluids(), denied);
        assertNotNull(localItems);
        assertNotNull(localFluids);
        assertNotSame(network, localItems);
        assertNotSame(network, localFluids);
        for (int config : new int[] { 0, 1, 3, 2, 0 }) {
            tile.getInterfaceDuality().getConfig()
                    .setInventorySlotContents(0, (config & 1) == 0 ? null : new ItemStack(Items.stick));
            tile.getDualityFluid().getConfig().setFluidInSlot(
                    0,
                    (config & 2) == 0 ? null : AEFluidStack.create(new FluidStack(FluidRegistry.WATER, 1)));
            assertSame(
                    (config & 1) == 0 ? network : localItems,
                    access.getStorage(AEKeyType.items(), source),
                    "items: " + config);
            assertSame(
                    (config & 2) == 0 ? network : localFluids,
                    access.getStorage(AEKeyType.fluids(), source),
                    "fluids: " + config);
            assertSame(localItems, access.getStorage(AEKeyType.items(), denied));
            assertSame(localFluids, access.getStorage(AEKeyType.fluids(), denied));
        }
        assertFalse(tile.getMonitorable(ForgeDirection.NORTH, source).getInventory() instanceof MountableStorage);
    }

    @Test
    void fluidPartsExposeTypedAccessInsteadOfTheirCompositeView() {
        var part = new PartFluidInterface(new ItemStack(Items.stick));
        var tunnel = new PartFluidP2PInterface(new ItemStack(Items.stick));
        assertSame(part, part.getCapability(IMEStorageAccess.class, ForgeDirection.NORTH));
        assertSame(tunnel, tunnel.getCapability(IMEStorageAccess.class, ForgeDirection.NORTH));
        for (IMEStorageAccess access : new IMEStorageAccess[] { part, tunnel }) {
            var items = access.getStorage(AEKeyType.items(), new BaseActionSource());
            var fluids = access.getStorage(AEKeyType.fluids(), new BaseActionSource());
            assertNotNull(items);
            assertNotNull(fluids);
            assertNotSame(items, fluids);
        }
    }
}
