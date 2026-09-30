package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldSettings.GameType;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidRegistry;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import com.glodblock.github.common.parts.PartFluidStorageBus;

import appeng.api.implementations.tiles.ITileStorageMonitorable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.parts.IPartHost;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.IMEStorageAccess;
import appeng.api.storage.IStorageMonitorable;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageMountOptions;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.parts.misc.PartStorageBus;
import appeng.test.DummySaveHandler;
import appeng.test.mockme.MockGrid;

/** Exercises the real Storage Bus connection cache across an interface's startup transition. */
@NullMarked
public class StorageBusConnectionFunctionalTest {

    @Test
    void interfaceBecomingReadyReplacesLocalFallbackWithNetworkLink() throws Exception {
        var main = new NetworkStorage(new MockGrid());
        var subnet = new NetworkStorage(new MockGrid());
        var source = new BaseActionSource();
        var key = AEFluidKey.of(new net.minecraftforge.fluids.FluidStack(FluidRegistry.WATER, 1));
        var cellStack = new ItemStack(com.glodblock.github.loader.ItemAndBlockHolder.SINGULARITY_CELL);
        var cell = appeng.api.AEApi.instance().registries().cell()
                .getCellInventory(cellStack, null, appeng.util.item.AEFluidStackType.FLUID_STACK_TYPE);
        assertEquals(10000, cell.insert(key, 10000, source));
        main.mount((appeng.api.storage.MountableStorage) cell, StorageMountOptions.builder().build());
        var initialContents = new appeng.api.stacks.KeyCounter();
        main.visitAmounts(initialContents::add);
        assertEquals(10000, initialContents.get(key));
        var target = new StartingInterface(main, (MountableStorage) cell);
        var hostTile = new TileEntity();
        var server = MinecraftServer.getServer();
        final int testDimension = 257;
        net.minecraftforge.common.DimensionManager.registerDimension(testDimension, 0);
        hostTile.setWorldObj(
                new WorldServer(
                        server,
                        new DummySaveHandler(),
                        "StorageBusConnectionTest",
                        testDimension,
                        new WorldSettings(0, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                        server.theProfiler) {

                    @Override
                    public TileEntity getTileEntity(int x, int y, int z) {
                        return target;
                    }

                    @Override
                    public File getChunkSaveLocation() {
                        return new File("dummy-ignoreme");
                    }
                });
        var host = (IPartHost) Proxy.newProxyInstance(
                IPartHost.class.getClassLoader(),
                new Class<?>[] { IPartHost.class },
                (proxy, method, args) -> {
                    if (method.getName().equals("getTile")) return hostTile;
                    throw new UnsupportedOperationException(method.getName());
                });
        var part = new PartFluidStorageBus(new ItemStack(Items.stick));
        part.setPartHostInfo(ForgeDirection.SOUTH, host, hostTile);
        var returnBus = new StorageBusStorage();
        try {
            part.getConnectedStorage();
            var mounted = (StorageBusStorage) field("mountedStorage").get(part);
            assertNull(mounted.getLinkedNetwork());
            subnet.mount(mounted, StorageMountOptions.builder().build());
            assertEquals(10000, subnet.readAmount(key));

            // The interface becomes active without changing its tile identity. A neighbor notification
            // requests the same cache refresh used during chunk loading.
            target.ready = true;
            part.onNeighborChanged();
            part.tickingRequest(null, 1);
            assertSame(main, mounted.getLinkedNetwork());
            returnBus.setConnectedStorage(subnet.getStorageAccess());
            main.mount(returnBus, StorageMountOptions.builder().build());
            assertEquals(10000, main.readAmount(key));
            assertEquals(10000, subnet.readAmount(key));
            assertEquals(5000, main.extract(key, 5000, source));
            assertEquals(5000, subnet.readAmount(key));
            assertEquals(5000, main.extract(key, 10000, source));
            assertEquals(0, main.readAmount(key));
            assertEquals(0, subnet.readAmount(key));
            assertEquals(1234, main.insert(key, 1234, source));
            assertEquals(1234, subnet.readAmount(key));
            target.denied = true;
            part.onNeighborChanged();
            part.tickingRequest(null, 1);
            assertSame(appeng.me.storage.NullMEStorage.INSTANCE, mounted.getConnectedStorage());
        } finally {
            main.close();
            subnet.close();
            StorageUpdateCoordinator.shutdown();
            net.minecraftforge.common.DimensionManager.setWorld(testDimension, null);
            net.minecraftforge.common.DimensionManager.unregisterDimension(testDimension);
        }
    }

    @Test
    void deniedTypedCapabilityDoesNotFallBackToLegacyMonitorable() {
        class DeniedInterface extends TileEntity implements IMEStorageAccess, ITileStorageMonitorable {

            @Override
            public @Nullable MountableStorage getStorage(AEKeyType type, BaseActionSource source) {
                return null;
            }

            @Override
            public IStorageMonitorable getMonitorable(ForgeDirection side, BaseActionSource source) {
                fail("Typed capability denial must not fall through to a monitorable view");
                return () -> appeng.me.storage.NullMEStorage.INSTANCE;
            }
        }
        var target = new DeniedInterface();
        var source = new BaseActionSource();
        var handler = new appeng.me.storage.AEExternalHandler();
        assertTrue(handler.canHandle(target, ForgeDirection.NORTH, AEKeyType.fluids(), source));
        assertNull(handler.getStorage(target, ForgeDirection.NORTH, AEKeyType.fluids(), source));
        var fluidHandler = new com.glodblock.github.inventory.external.AEFluidInterfaceHandler();
        assertTrue(fluidHandler.canHandle(target, ForgeDirection.NORTH, AEKeyType.fluids(), source));
        assertNull(fluidHandler.getStorage(target, ForgeDirection.NORTH, AEKeyType.fluids(), source));
    }

    private static Field field(String name) throws Exception {
        Field field = PartStorageBus.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class StartingInterface extends TileEntity implements IMEStorageAccess {

        private final NetworkStorage network;
        private final MountableStorage local;
        boolean ready;
        boolean denied;

        StartingInterface(NetworkStorage network, MountableStorage local) {
            this.network = network;
            this.local = local;
        }

        @Override
        public @Nullable MountableStorage getStorage(AEKeyType type, BaseActionSource source) {
            return denied ? null : ready ? network.getStorageAccess() : local;
        }
    }
}
