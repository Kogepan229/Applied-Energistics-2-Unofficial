package appeng.test.me.storage;

import static appeng.test.me.storage.MonitorTestSupport.snapshot;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageMountOptions;
import appeng.me.storage.ItemCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageMonitor;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;
import appeng.tile.inventory.AppEngInternalInventory;
import appeng.tile.misc.TileInterface;

public class ManagedStorageFunctionalTest {

    private static final BaseActionSource SOURCE = new BaseActionSource();
    private static final AEKey A = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEKey B = AEItemKey.of(new ItemStack(Items.apple));
    private static final AEKey C = AEItemKey.of(new ItemStack(Items.carrot));

    @Test
    void localContractRejectsNetworkWrappersAndLinkSwitchKeepsObservedReadsValid() {
        NetworkStorage root = new NetworkStorage(new MockGrid());
        NetworkStorage child = new NetworkStorage(new MockGrid());
        var generic = new appeng.api.storage.DelegatingMEStorage(child);
        assertThrows(IllegalArgumentException.class, () -> new appeng.api.storage.DelegatingMountableStorage(generic));
        StorageBusStorage bus = new StorageBusStorage();
        root.mount(bus, StorageMountOptions.priority(0));
        bus.setConnectedStorage(child.getStorageAccess());
        assertEquals(0, bus.readAmount(A));
        assertThrows(IllegalArgumentException.class, () -> bus.setConnectedStorage(generic));
        assertSame(child, bus.getLinkedNetwork());
        bus.setConnectedStorage(appeng.me.storage.NullMEStorage.INSTANCE);
        assertEquals(0, root.readAmount(A));
        assertEquals(0, bus.readAmount(A));
        root.close();
        child.close();
    }

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    private ItemStack stack() {
        return AEApi.instance().definitions().items().cell1k().maybeStack(1).get();
    }

    private NetworkStorage network() {
        return new NetworkStorage(new MockGrid());
    }

    private void link(NetworkStorage from, NetworkStorage to) {
        StorageBusStorage bus = new StorageBusStorage();
        bus.setConnectedStorage(to.getStorageAccess());
        from.mount(bus, StorageMountOptions.builder().build());
    }

    @Test
    void changesOnlyQuantityTagsAndMovesLastSlotWithoutReencoding() throws Exception {
        ItemStack stack = stack();
        ItemCellInventory cell = new ItemCellInventory(stack, null);
        cell.insert(A, 10, SOURCE);
        cell.insert(B, 20, SOURCE);
        cell.insert(C, 30, SOURCE);
        NBTTagCompound tag = stack.getTagCompound();
        NBTTagCompound first = tag.getCompoundTag("#0");
        NBTTagCompound last = tag.getCompoundTag("#2");
        last.setString("retained-extension", "value");
        cell.insert(A, 3, SOURCE);
        assertSame(first, tag.getCompoundTag("#0"));
        assertSame(last, tag.getCompoundTag("#2"));
        assertEquals(13, tag.getLong("@0"));
        cell.extract(B, 20, SOURCE);
        assertSame(last, tag.getCompoundTag("#1"));
        assertFalse(tag.hasKey("#2"));
        assertFalse(tag.hasKey("@2"));
        ItemCellInventory reloaded = new ItemCellInventory(stack, null);
        assertEquals(13, reloaded.readAmount(A));
        assertEquals(30, reloaded.readAmount(C));
        assertEquals(43, tag.getLong("ic"));
    }

    @Test
    void readsLegacyCountAndPreservesUnknownPayload() throws Exception {
        ItemStack stack = stack();
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagCompound payload = A.toNBT();
        payload.removeTag(AEKey.TYPE_FIELD);
        payload.setLong("Cnt", 123);
        tag.setTag("#0", payload);
        tag.setShort("it", (short) 1);
        tag.setLong("ic", 123);
        stack.setTagCompound(tag);
        ItemCellInventory cell = new ItemCellInventory(stack, null);
        assertEquals(123, cell.readAmount(A));
        cell.extract(A, 23, SOURCE);
        assertEquals(100, payload.getLong("Cnt"));
        assertEquals(100, tag.getLong("@0"));
        assertFalse(payload.hasKey(AEKey.TYPE_FIELD));

        payload.setString(AEKey.TYPE_FIELD, "missing-mod-type");
        NBTTagCompound before = (NBTTagCompound) tag.copy();
        ItemCellInventory unreadable = new ItemCellInventory(stack, null);
        assertEquals(0, unreadable.insert(B, 10, SOURCE));
        unreadable.persist();
        assertEquals(before, tag);
        assertFalse(unreadable.canHoldNewItem());
    }

    @Test
    void sharesOwnerChangesAcrossMountsAndReleasesOnlyOneSubscription() throws Exception {
        ItemCellInventory cell = new ItemCellInventory(stack(), null);
        NetworkStorage a = network();
        NetworkStorage b = network();
        a.mount(cell, StorageMountOptions.priority(0));
        b.mount(cell, StorageMountOptions.priority(0));
        cell.insert(A, 12, SOURCE);
        assertEquals(12, a.readAmount(A));
        assertEquals(12, b.readAmount(A));
        a.unmount(cell);
        cell.extract(A, 2, SOURCE);
        assertEquals(0, a.readAmount(A));
        assertEquals(10, b.readAmount(A));
    }

    @Test
    void diamondsDeduplicateNetworksAndNewKeysDoNotSnapshotFutureBatches() throws Exception {
        NetworkStorage root = network();
        NetworkStorage left = network();
        NetworkStorage right = network();
        NetworkStorage bottom = network();
        link(root, left);
        link(root, right);
        link(left, bottom);
        link(right, bottom);
        link(bottom, root);
        ItemCellInventory first = new ItemCellInventory(stack(), null);
        ItemCellInventory second = new ItemCellInventory(stack(), null);
        left.mount(first, StorageMountOptions.priority(0));
        bottom.mount(second, StorageMountOptions.priority(0));
        assertEquals(0, root.readAmount(A));
        first.insert(A, 7, SOURCE);
        second.insert(A, 11, SOURCE);
        assertEquals(18, root.readAmount(A));
        second.extract(A, 5, SOURCE);
        assertEquals(13, root.readAmount(A));
    }

    @Test
    void simulationSharesCellCapacityAcrossAliasesWithoutMutatingSave() throws Exception {
        ItemStack stack = stack();
        ItemCellInventory cell = new ItemCellInventory(stack, null);
        cell.insert(A, 10, SOURCE);
        NetworkStorage root = network();
        NetworkStorage child = network();
        root.mount(cell, StorageMountOptions.priority(0));
        child.mount(cell, StorageMountOptions.priority(0));
        link(root, child);
        NBTTagCompound saved = (NBTTagCompound) stack.getTagCompound().copy();
        assertEquals(10, root.simulateExtract(A, 20, SOURCE));
        assertEquals(saved, stack.getTagCompound());
        assertEquals(10, cell.readAmount(A));

        assertEquals(8, root.simulateExtract(A, 8, SOURCE));
        assertEquals(8, root.simulateExtract(A, 8, SOURCE));
        assertEquals(saved, stack.getTagCompound());
    }

    @Test
    void readNeverPublishesAndCallbackMutationWaitsForNextCommit() throws Exception {
        ItemCellInventory cell = new ItemCellInventory(stack(), null);
        NetworkStorage network = network();
        network.mount(cell, StorageMountOptions.priority(0));
        StorageMonitor monitor = new StorageMonitor(network);

        List<Long> updates = new ArrayList<>();
        monitor.createStackWatcher(new appeng.api.networking.storage.IStackWatcherHost() {

            @Override
            public void updateWatcher(appeng.api.networking.storage.IStackWatcher watcher) {}

            @Override
            public void onStackChange(AEKey key, long amount) {
                updates.add(amount);
                if (amount == 5) {
                    cell.insert(A, 1, SOURCE);
                    StorageUpdateCoordinator.publish();
                }
            }
        }).watch(A);
        snapshot(monitor);
        cell.insert(A, 5, SOURCE);
        assertEquals(5, monitor.readAmount(A));
        assertTrue(updates.isEmpty());
        var snapshot = network.copySnapshot();
        StorageUpdateCoordinator.publish();
        assertEquals(java.util.Arrays.asList(5L), updates);
        assertEquals(5, snapshot.getAmount(A));
        assertEquals(6, monitor.readAmount(A));
        assertEquals(java.util.Arrays.asList(5L), updates);
        StorageUpdateCoordinator.publish();
        assertEquals(java.util.Arrays.asList(5L, 6L), updates);
    }

    @Test
    void sharedInterfaceInventoryReportsDirectChangesToEveryConsumer() {
        var first = new appeng.tile.misc.TileInterface().getInterfaceDuality();
        var second = new appeng.tile.misc.TileInterface().getInterfaceDuality();
        var shared = new appeng.tile.inventory.AppEngInternalInventory(null, 9);
        first.setStorage(shared);
        second.setStorage(shared);
        first.setHasConfig(true);
        second.setHasConfig(true);
        NetworkStorage a = network();
        NetworkStorage b = network();
        a.mount((appeng.api.storage.MountableStorage) first.getInventory(), StorageMountOptions.priority(0));
        b.mount((appeng.api.storage.MountableStorage) second.getInventory(), StorageMountOptions.priority(0));
        assertEquals(0, a.readAmount(A));
        assertEquals(0, b.readAmount(A));
        shared.setInventorySlotContents(0, new ItemStack(Items.stick, 12));
        assertEquals(12, a.readAmount(A));
        assertEquals(12, b.readAmount(A));
        a.close();
        shared.decrStackSize(0, 3);
        assertEquals(9, b.readAmount(A));
        var replacement = new appeng.tile.inventory.AppEngInternalInventory(null, 9);
        second.setStorage(replacement);
        shared.setInventorySlotContents(0, new ItemStack(Items.stick, 40));
        assertEquals(0, b.readAmount(A));
        replacement.setInventorySlotContents(1, new ItemStack(Items.stick, 2));
        assertEquals(2, b.readAmount(A));
    }

    @Test
    void interfaceAliasesShareOneTransferAttempt() {
        var first = new appeng.tile.misc.TileInterface().getInterfaceDuality();
        var second = new appeng.tile.misc.TileInterface().getInterfaceDuality();
        var shared = new appeng.tile.inventory.AppEngInternalInventory(null, 1);
        first.setStorage(shared);
        second.setStorage(shared);
        first.setHasConfig(true);
        second.setHasConfig(true);

        assertEquals(64, first.getInventory().simulateInsert(A, 64, SOURCE));
        assertEquals(64, second.getInventory().simulateInsert(B, 64, SOURCE));
        assertNull(shared.getStackInSlot(0));
        assertEquals(0, second.getInventory().simulateExtract(A, 64, SOURCE));
        assertEquals(64, first.getInventory().simulateInsert(B, 64, SOURCE));
        assertNull(shared.getStackInSlot(0));
        NetworkStorage root = network();
        root.mount((appeng.api.storage.MountableStorage) first.getInventory(), StorageMountOptions.priority(0));
        root.mount((appeng.api.storage.MountableStorage) second.getInventory(), StorageMountOptions.priority(0));
        assertEquals(64, root.simulateInsert(A, 128, SOURCE));
        assertNull(shared.getStackInSlot(0));
        assertEquals(64, root.insert(A, 128, SOURCE));
        root.close();
    }

    @Test
    void cellAndInterfaceProbesRemainIndependentInEitherOrder() throws Exception {
        for (boolean interfaceFirst : new boolean[] { false, true }) {
            var cell = new ItemCellInventory(stack(), null);
            cell.insert(A, 10, SOURCE);
            var inventory = new AppEngInternalInventory(null, 1);
            inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 10));
            var duality = new TileInterface().getInterfaceDuality();
            duality.setStorage(inventory);
            duality.setHasConfig(true);
            var port = duality.getInventory();

            if (interfaceFirst) assertEquals(4, port.simulateExtract(A, 4, SOURCE));
            assertEquals(4, cell.simulateExtract(A, 4, SOURCE));
            if (!interfaceFirst) assertEquals(4, port.simulateExtract(A, 4, SOURCE));
            assertEquals(10, cell.simulateExtract(A, 10, SOURCE));
            assertEquals(10, port.simulateExtract(A, 10, SOURCE));
            assertTrue(cell.canExtract(A, SOURCE));
            assertTrue(port.canExtract(A, SOURCE));

            assertEquals(10, cell.readAmount(A));
            assertEquals(10, inventory.getStackInSlot(0).stackSize);
        }
    }

    @Test
    void freshInterfaceSimulationObservesRealMutation() {
        var inventory = new AppEngInternalInventory(null, 1);
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 10));
        var duality = new TileInterface().getInterfaceDuality();
        duality.setStorage(inventory);
        duality.setHasConfig(true);
        var storage = duality.getInventory();

        assertEquals(4, storage.simulateExtract(A, 4, SOURCE));

        // Each probe observes the current inventory.
        inventory.decrStackSize(0, 1);
        assertEquals(9, storage.simulateExtract(A, 10, SOURCE));
        assertEquals(9, inventory.getStackInSlot(0).stackSize);
    }

    @Test
    void externalFreshnessAndProbesUseEachAdapterIndependently() {
        var inventory = new net.minecraft.inventory.InventoryBasic("external", false, 1);
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 10));
        var first = new appeng.me.storage.ExternalItemStorage(new appeng.util.inv.AdaptorIInventory(inventory));
        var second = new appeng.me.storage.ExternalItemStorage(new appeng.util.inv.AdaptorIInventory(inventory));
        NetworkStorage network = network();
        network.mount(first, StorageMountOptions.priority(0));
        network.mount(second, StorageMountOptions.priority(0));
        assertEquals(20, network.readAmount(A));
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 7));
        assertEquals(20, network.readAmount(A));
        network.refresh();
        assertEquals(14, network.readAmount(A));

        assertEquals(5, first.simulateExtract(A, 5, SOURCE));
        assertEquals(5, first.simulateExtract(A, 5, SOURCE));
        assertEquals(5, second.simulateExtract(A, 5, SOURCE));
        assertEquals(7, inventory.getStackInSlot(0).stackSize);
    }

    @Test
    void legacyFluidAliasAndCountsRemainReadableWithoutRewritingPayload() throws Exception {
        var item = new appeng.items.storage.ItemExtremeStorageCell("fluid_codec_test", 1024, 63, 8, 0) {

            @Override
            public appeng.api.storage.data.IAEStackType<?> getStackType() {
                return appeng.util.item.AEFluidStackType.FLUID_STACK_TYPE;
            }
        };
        ItemStack stack = new ItemStack(item);
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagCompound payload = new NBTTagCompound();
        payload.setString("Fluid", "water");
        payload.setLong("Cnt", 1234);
        tag.setTag("#0", payload);
        tag.setShort("ft", (short) 1);
        tag.setLong("fc", 1234);
        stack.setTagCompound(tag);
        var cell = new appeng.me.storage.FluidCellInventory(stack, null);
        AEKey water = appeng.api.stacks.AEFluidKey.of(net.minecraftforge.fluids.FluidRegistry.WATER);
        assertEquals(1234, cell.readAmount(water));
        assertEquals(34, cell.extract(water, 34, SOURCE));
        assertSame(payload, tag.getCompoundTag("#0"));
        assertEquals("water", payload.getString("Fluid"));
        assertEquals(1200, payload.getLong("Cnt"));
        assertEquals(1200, tag.getLong("@0"));
        assertEquals(1200, new appeng.me.storage.FluidCellInventory(stack, null).readAmount(water));
    }
}
