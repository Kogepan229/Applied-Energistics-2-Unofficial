package appeng.test.me.storage;

import static appeng.test.me.storage.MonitorTestSupport.snapshot;
import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.init.Items;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageMountOptions;
import appeng.me.storage.ExternalItemStorage;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;
import appeng.util.inv.AdaptorIInventory;

class ExternalPollingFunctionalTest {

    private static final AEKey KEY = AEItemKey.of(new ItemStack(Items.stick));

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    private NetworkStorage network() {
        return new NetworkStorage(new MockGrid());
    }

    @Test
    void readsDoNotPollButScheduledObservationReportsChanges() {
        InventoryBasic inventory = new InventoryBasic("poll", false, 1);
        CountingStorage source = new CountingStorage(inventory);
        NetworkStorage network = network();
        network.mount(source, StorageMountOptions.priority(0));
        assertEquals(0, network.readAmount(KEY));
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 7));
        for (int i = 0; i < 60; i++) assertEquals(0, network.readAmount(KEY));
        assertEquals(0, source.polls);
        assertEquals(0, network.readAmount(KEY));
        assertEquals(TickRateModulation.URGENT, StorageUpdateCoordinator.pollExternal(source));
        StorageUpdateCoordinator.flush();
        assertEquals(7, network.readAmount(KEY));
        assertEquals(TickRateModulation.SLOWER, StorageUpdateCoordinator.pollExternal(source));
        assertEquals(2, source.polls);
    }

    @Test
    void transfersUseLiveExternalContentsBeforePolling() {
        InventoryBasic inventory = new InventoryBasic("poll", false, 1);
        CountingStorage source = new CountingStorage(inventory);
        NetworkStorage network = network();
        network.mount(source, StorageMountOptions.priority(0));
        var action = new appeng.api.networking.security.BaseActionSource();
        assertEquals(0, network.readAmount(KEY));
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 7));
        assertEquals(7, network.simulateExtract(KEY, 20, action));
        assertEquals(7, network.extract(KEY, 20, action));
        assertNull(inventory.getStackInSlot(0));
        assertEquals(0, network.readAmount(KEY));
        assertEquals(64, network.simulateInsert(KEY, 100, action));
        assertEquals(64, network.insert(KEY, 100, action));
        assertEquals(64, network.readAmount(KEY));
        inventory.setInventorySlotContents(0, null);
        assertEquals(0, network.simulateExtract(KEY, 64, action));
        assertEquals(0, network.extract(KEY, 64, action));
        assertEquals(0, source.polls, "Transfers do not trigger scheduled onTick calls");
    }

    @Test
    void storageBusUsesConfiguredIntervalAndPollModulation() throws Exception {
        var bus = new appeng.parts.misc.PartStorageBus(
                appeng.api.AEApi.instance().definitions().parts().storageBus().maybeStack(1).get());
        assertTrue(bus.getTickingRequest(null).isSleeping);
        InventoryBasic inventory = new InventoryBasic("bus", false, 1);
        CountingStorage source = new CountingStorage(inventory);
        var field = appeng.parts.misc.PartStorageBus.class.getDeclaredField("connectedStorage");
        field.setAccessible(true);
        field.set(bus, source);
        var request = bus.getTickingRequest(null);
        assertEquals(appeng.core.settings.TickRates.StorageBus.getMin(), request.minTickRate);
        assertEquals(appeng.core.settings.TickRates.StorageBus.getMax(), request.maxTickRate);
        assertFalse(request.isSleeping);
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 3));
        assertEquals(TickRateModulation.URGENT, bus.tickingRequest(null, request.minTickRate));
        assertEquals(TickRateModulation.SLOWER, bus.tickingRequest(null, request.minTickRate));
        assertEquals(2, source.polls);
    }

    @Test
    void craftingInventoryRefreshesExternalAdditionsBeforeCapturingIngredients() {
        InventoryBasic inventory = new InventoryBasic("poll", false, 1);
        CountingStorage source = new CountingStorage(inventory);
        var grid = new appeng.me.cache.GridStorageCache(new MockGrid());
        NetworkStorage network = grid.getNetworkStorage();
        try {
            network.mount(source, StorageMountOptions.priority(0));
            assertEquals(0, network.readAmount(KEY));
            inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 11));
            // Generic storage capture has no network-refresh responsibility.
            new appeng.crafting.MECraftingInventory(network, true, false, false);
            assertEquals(0, source.polls);
            var model = new appeng.crafting.MECraftingInventory(grid, true, false, false);
            assertEquals(1, source.polls);
            assertEquals(11, model.extract(KEY, 20, appeng.api.config.Actionable.SIMULATE));
            inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 13));
            var next = new appeng.crafting.MECraftingInventory(
                    grid,
                    new appeng.api.networking.security.BaseActionSource(),
                    true,
                    false,
                    false);
            assertEquals(2, source.polls);
            assertEquals(13, next.extract(KEY, 20, appeng.api.config.Actionable.SIMULATE));
        } finally {
            grid.onDestroy();
        }
    }

    @Test
    void refreshRechecksImmediatelyThroughSubnetAndPreservesSnapshot() {
        InventoryBasic inventory = new InventoryBasic("poll", false, 1);
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 4));
        CountingStorage source = new CountingStorage(inventory);
        NetworkStorage child = network();
        StorageBusStorage localBus = new StorageBusStorage();
        localBus.setConnectedStorage(source);
        child.mount(localBus, StorageMountOptions.priority(0));
        NetworkStorage root = network();
        for (int i = 0; i < 2; i++) {
            StorageBusStorage link = new StorageBusStorage();
            link.setConnectedStorage(child.getStorageAccess());
            root.mount(link, StorageMountOptions.builder().build());
        }
        StorageUpdateCoordinator.pollExternal(source);
        assertEquals(1, source.polls);
        var snapshot = root.copySnapshot();
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 9));
        assertEquals(4, root.readAmount(KEY));
        root.refresh();
        assertEquals(2, source.polls, "Duplicate subnet links must not repeat the explicit refresh");
        assertEquals(9, root.readAmount(KEY));
        assertEquals(4, snapshot.getAmount(KEY));
        inventory.setInventorySlotContents(0, null);
        StorageUpdateCoordinator.pollExternal(source);
        assertEquals(0, root.readAmount(KEY));
        child.close();
    }

    @Test
    void networkMonitorTracksExplicitExternalPolling() {
        InventoryBasic inventory = new InventoryBasic("standalone", false, 1);
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 4));
        var source = new CountingStorage(inventory);
        NetworkStorage network = network();
        network.mount(source, StorageMountOptions.priority(0));
        var monitor = new appeng.me.storage.StorageMonitor(network);
        try {
            assertEquals(4, snapshot(monitor).getAmount(KEY));
            inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 9));
            StorageUpdateCoordinator.pollExternal(source);
            assertEquals(9, monitor.readAmount(KEY));
            assertEquals(9, snapshot(monitor).getAmount(KEY));
        } finally {
            monitor.close();
        }
    }

    private static class CountingStorage
            implements appeng.api.storage.MountableStorage, appeng.api.storage.TickingMEStorage {

        private final ExternalItemStorage delegate;

        int polls;

        CountingStorage(InventoryBasic inventory) {
            delegate = new ExternalItemStorage(new AdaptorIInventory(inventory));
        }

        @Override
        public void setChangeSink(@org.jspecify.annotations.Nullable StorageChangeSink sink) {
            delegate.setChangeSink(sink);
        }

        @Override
        public long readAmount(AEKey key) {
            return delegate.readAmount(key);
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor consumer) {
            delegate.visitAmounts(consumer);
        }

        @Override
        public net.minecraft.util.IChatComponent getDescription() {
            return delegate.getDescription();
        }

        @Override
        public long insert(AEKey key, long amount, appeng.api.networking.security.BaseActionSource source) {
            return delegate.insert(key, amount, source);
        }

        @Override
        public long simulateInsert(AEKey key, long amount, appeng.api.networking.security.BaseActionSource source) {
            return delegate.simulateInsert(key, amount, source);
        }

        @Override
        public long extract(AEKey key, long amount, appeng.api.networking.security.BaseActionSource source) {
            return delegate.extract(key, amount, source);
        }

        @Override
        public long simulateExtract(AEKey key, long amount, appeng.api.networking.security.BaseActionSource source) {
            return delegate.simulateExtract(key, amount, source);
        }

        @Override
        public TickRateModulation onTick() {
            polls++;
            TickRateModulation result = delegate.onTick();
            return result;
        }
    }
}
