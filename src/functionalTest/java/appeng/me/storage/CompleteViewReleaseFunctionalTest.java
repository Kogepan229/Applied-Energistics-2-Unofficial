package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.StorageCandidateQuery;
import appeng.api.storage.StorageMountOptions;
import appeng.test.mockme.MockGrid;

public class CompleteViewReleaseFunctionalTest {

    private static final AEKey A = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEKey B = AEItemKey.of(new ItemStack(Items.apple));
    private static final BaseActionSource SOURCE = new BaseActionSource();

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    @Test
    void idleCompleteQuantitiesAreReleasedWhileKeyedWatchersKeepUpdating() throws Exception {
        NetworkStorage network = networkWithCell();
        StorageMonitor monitor = new StorageMonitor(network);
        Host host = new Host();
        monitor.createStackWatcher(host).watch(A);

        assertEquals(30, completeTotal(monitor));
        StorageUpdateCoordinator.publish();
        host.amounts.clear();
        assertTrue(monitor.needsCompleteView());
        assertEquals(20, network.localInventory().amounts.amount(B));

        tick(monitor, network, StorageMonitor.RELEASE_AFTER_IDLE_TICKS + InventoryView.RELEASE_AFTER_IDLE_TICKS);
        StorageUpdateCoordinator.publish();

        assertFalse(monitor.needsCompleteView());
        // Only the watched key is still tracked by the network's local inventory.
        assertEquals(10, network.localInventory().amounts.amount(A));
        assertEquals(0, network.localInventory().amounts.amount(B));
        assertTrue(host.amounts.isEmpty(), "Releasing does not report unchanged amounts");

        assertEquals(5, network.insert(A, 5, SOURCE));
        StorageUpdateCoordinator.publish();
        assertEquals(java.util.Collections.singletonList(15L), host.amounts);

        assertEquals(35, completeTotal(monitor));
        assertTrue(monitor.needsCompleteView());
    }

    @Test
    void completeQuantitiesAreKeptWhileWatchAllIsActive() throws Exception {
        NetworkStorage network = networkWithCell();
        StorageMonitor monitor = new StorageMonitor(network);
        Host host = new Host();
        monitor.createStackWatcher(host).watchAll(true);
        StorageUpdateCoordinator.publish();
        host.amounts.clear();

        tick(monitor, network, 2 * (StorageMonitor.RELEASE_AFTER_IDLE_TICKS + InventoryView.RELEASE_AFTER_IDLE_TICKS));
        StorageUpdateCoordinator.publish();

        assertTrue(monitor.needsCompleteView());
        assertEquals(20, network.localInventory().amounts.amount(B));
        assertEquals(5, network.insert(B, 5, SOURCE));
        StorageUpdateCoordinator.publish();
        assertEquals(java.util.Collections.singletonList(25L), host.amounts);
    }

    private static NetworkStorage networkWithCell() throws Exception {
        var cell = new ItemCellInventory(AEApi.instance().definitions().items().cell1k().maybeStack(1).get(), null);
        cell.insert(A, 10, SOURCE);
        cell.insert(B, 20, SOURCE);
        NetworkStorage network = new NetworkStorage(new MockGrid());
        network.mount(cell, StorageMountOptions.priority(0));
        return network;
    }

    private static long completeTotal(StorageMonitor monitor) {
        long[] total = { 0 };
        monitor.forEachStoredCandidate(StorageCandidateQuery.all(), (key, amount) -> {
            total[0] += amount;
            return true;
        });
        return total[0];
    }

    private static void tick(StorageMonitor monitor, NetworkStorage network, int ticks) {
        for (int i = 0; i < ticks; i++) {
            monitor.tick();
            network.tick();
        }
    }

    private static final class Host implements IStackWatcherHost {

        final List<Long> amounts = new ArrayList<>();

        @Override
        public void updateWatcher(IStackWatcher newWatcher) {}

        @Override
        public void onStackChange(AEKey what, long amount) {
            amounts.add(amount);
        }
    }
}
