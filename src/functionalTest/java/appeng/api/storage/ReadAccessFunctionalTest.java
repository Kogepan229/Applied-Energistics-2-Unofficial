package appeng.api.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.config.AccessRestriction;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.me.storage.ItemCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageMonitor;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;

@NullMarked
public class ReadAccessFunctionalTest {

    @Test
    void cellReadsAreDirectAndOwnedCopiesEnumerateOnce() throws Exception {
        var cell = new CountingCell();
        var key = AEItemKey.of(new ItemStack(Items.stick));
        var secondKey = AEItemKey.of(new ItemStack(Items.apple));
        var source = new BaseActionSource();
        cell.insert(key, 100, source);
        cell.insert(secondKey, 30, source);
        for (int i = 0; i < 100; i++) assertEquals(100, cell.readAmount(key));
        assertEquals(0, cell.scans);
        var collected = new appeng.api.stacks.KeyCounter();
        cell.visitAmounts(collected::add);
        assertEquals(100, collected.get(key));
        assertEquals(30, collected.get(secondKey));
        assertEquals(1, cell.scans);
        assertEquals(2, cell.entriesVisited, "The default consumer overload must visit every entry");
        assertEquals(0, cell.snapshots, "Direct enumeration must not allocate an owned snapshot");
        var snapshot = cell.copySnapshot();
        assertEquals(2, cell.scans, "An owned copy must enumerate the cell only once");

        int[] visited = { 0 };
        cell.visitAmounts((entry, amount) -> {
            visited[0]++;
            return false;
        });
        assertEquals(1, visited[0]);
        assertEquals(3, cell.scans);
        assertEquals(5, cell.entriesVisited, "The cell traversal must stop after the first rejected entry");
        assertEquals(1, cell.snapshots, "Early-stop enumeration must not create an intermediate snapshot");
        cell.extract(key, 40, source);
        assertEquals(100, snapshot.getAmount(key));
        assertEquals(60, cell.readAmount(key));
    }

    @Test
    void transparentWrapperEnumeratesCachedNetworkWithoutRescanningCells() throws Exception {
        var network = new NetworkStorage(new MockGrid());
        try {
            var cell = new CountingCell();
            var key = AEItemKey.of(new ItemStack(Items.stick));
            var secondKey = AEItemKey.of(new ItemStack(Items.apple));
            var source = new BaseActionSource();
            cell.insert(key, 100, source);
            cell.insert(secondKey, 100, source);
            network.mount(cell, StorageMountOptions.priority(0));
            network.visitAmounts((entry, amount) -> { assertEquals(100, amount); });
            // Transfer candidates have their own initial scan, independent of the read view.
            network.canExtract(key, source);
            int initialScans = cell.scans;
            var wrapper = new DelegatingMEStorage(network);
            var snapshot = wrapper.copySnapshot();
            int[] visited = { 0 };
            wrapper.visitAmounts((entry, amount) -> {
                visited[0]++;
                return false;
            });
            assertEquals(1, visited[0]);
            network.extract(key, 40, source);
            assertEquals(60, wrapper.readAmount(key));
            assertEquals(100, snapshot.getAmount(key));
            assertEquals(initialScans, cell.scans);
        } finally {
            network.close();
            StorageUpdateCoordinator.shutdown();
        }
    }

    @Test
    void busSnapshotKeepsVisibilityAfterSettingsAndDelegateChange() throws Exception {
        var first = new CountingCell();
        var second = new CountingCell();
        var key = AEItemKey.of(new ItemStack(Items.stick));
        var hidden = AEItemKey.of(new ItemStack(Items.apple));
        var source = new BaseActionSource();
        first.insert(key, 100, source);
        first.insert(hidden, 30, source);
        second.insert(key, 50, source);
        var bus = new StorageBusStorage();
        bus.setConnectedStorage(first);
        bus.setStorageFilter(new appeng.api.storage.KeyFilter() {

            @Override
            public boolean matches(AEKey input) {
                return key.equals(input);
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterable<AEKey> getKeys() {
                return java.util.Collections.singleton(key);
            }
        });
        var read = bus.copySnapshot();
        assertEquals(0, read.getAmount(hidden));
        bus.setStorageFilter(appeng.api.storage.KeyFilter.empty());
        bus.setConnectedStorage(second);
        bus.setAccessRestriction(AccessRestriction.WRITE);
        assertEquals(100, read.getAmount(key));
        assertEquals(0, read.getAmount(hidden));
        assertEquals(0, bus.readAmount(key));
        assertEquals(0, bus.copySnapshot().getAmount(key));
    }

    @Test
    void candidateConsumersCanExtractAndRefreshWithoutChangingRemainingCandidates() throws Exception {
        for (int mode = 0; mode < 3; mode++) {
            var network = new NetworkStorage(new MockGrid());
            StorageMonitor monitor = null;
            try {
                var cell = new CountingCell();
                var first = AEItemKey.of(new ItemStack(Items.stick));
                var second = AEItemKey.of(new ItemStack(Items.apple));
                var source = new BaseActionSource();
                cell.insert(first, 10, source);
                cell.insert(second, 20, source);
                network.mount(cell, StorageMountOptions.priority(0));
                MEStorage target = mode == 0 ? cell : network;
                if (mode == 2) {
                    monitor = new StorageMonitor(network);

                }
                MEStorage storage = target;
                StorageMonitor quantityMonitor = monitor;
                StoredCandidateSource candidates = monitor == null
                        ? (query, sink) -> appeng.me.storage.StorageAmounts.forEachStoredCandidate(storage, query, sink)
                        : monitor::forEachStoredCandidate;
                var seen = new appeng.api.stacks.KeyCounter();
                candidates.forEachStoredCandidate(StorageCandidateQuery.all(), (key, amount) -> {
                    seen.add(key, amount);
                    // Remove both keys on the first callback, then force the backing view/index to update.
                    storage.extract(first, 10, source);
                    storage.extract(second, 20, source);
                    assertEquals(0, storage.readAmount(first));
                    assertEquals(0, storage.readAmount(second));
                    if (quantityMonitor != null) {
                        assertEquals(0, quantityMonitor.readAmount(first));
                        assertEquals(0, quantityMonitor.readAmount(second));
                    }
                    return true;
                });
                assertEquals(10, seen.get(first), "First candidate must retain its captured amount, mode=" + mode);
                assertEquals(20, seen.get(second), "Second candidate must survive removal, mode=" + mode);
            } finally {
                if (monitor != null) monitor.close();
                network.close();
                StorageUpdateCoordinator.shutdown();
            }
        }
    }

    private static final class CountingCell extends ItemCellInventory {

        int scans;
        int snapshots;
        int entriesVisited;

        CountingCell() throws appeng.api.exceptions.AppEngException {
            super(AEApi.instance().definitions().items().cell1k().maybeStack(1).get(), null);
        }

        @Override
        protected void visitObserved(AmountVisitor consumer) {
            scans++;
            super.visitObserved((key, amount) -> {
                entriesVisited++;
                return consumer.visit(key, amount);
            });
        }

        @Override
        public InventorySnapshot copySnapshot() {
            snapshots++;
            return super.copySnapshot();
        }
    }
}
