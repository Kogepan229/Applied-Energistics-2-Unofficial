package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import addon.storage.ExampleRoutingCell;
import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.exceptions.AppEngException;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.StorageMountOptions;
import appeng.me.storage.ItemCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;
import appeng.util.item.AEItemStack;

public class LocalRoutingIndexFunctionalTest {

    private static final BaseActionSource SOURCE = new BaseActionSource();
    private static final AEKey A = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEKey B = AEItemKey.of(new ItemStack(Items.apple));

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    private static ItemStack stack() {
        return AEApi.instance().definitions().items().cell1k().maybeStack(1).get();
    }

    @Test
    void addonPresenceCapabilityTracksExternalMutationsAndDetachesOnUnmount() {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        ExampleRoutingCell fallback = new ExampleRoutingCell(100);
        ExampleRoutingCell target = new ExampleRoutingCell(100);
        network.mount(fallback, StorageMountOptions.priority(0));
        network.mount(target, StorageMountOptions.priority(0));
        try {
            StorageUpdateCoordinator.flush();
            assertEquals(0, network.simulateExtract(A, 1, SOURCE));
            assertEquals(1, target.listenerCount());
            target.set(A, 10);
            fallback.resetCounts();
            target.resetCounts();
            assertEquals(5, network.insert(A, 5, SOURCE));
            assertEquals(0, fallback.preferences + fallback.transfers);
            assertEquals(15, target.readAmount(A));
            assertEquals(0, target.scans);

            target.set(A, 0);
            fallback.set(A, 7);
            fallback.resetCounts();
            target.resetCounts();
            assertEquals(7, network.extract(A, 20, SOURCE));
            assertEquals(0, target.transfers + target.scans + fallback.scans);
            network.unmount(target);
            assertEquals(0, target.listenerCount());
            target.set(A, 9);
            network.mount(target, StorageMountOptions.priority(0));
            assertEquals(9, network.simulateExtract(A, 20, SOURCE));
        } finally {
            network.close();
        }
        assertEquals(0, target.listenerCount());
        assertEquals(0, fallback.listenerCount());
    }

    @Test
    void presentCellsArePreferredOnlyWithinTheirOwnPriority() {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        ExampleRoutingCell highEmpty = new ExampleRoutingCell(100);
        ExampleRoutingCell highHolder = new ExampleRoutingCell(100);
        ExampleRoutingCell middleHolder = new ExampleRoutingCell(100);
        ExampleRoutingCell lowHolder = new ExampleRoutingCell(100);
        highHolder.set(A, 1);
        middleHolder.set(A, 1);
        lowHolder.set(A, 1);
        network.mount(highEmpty, StorageMountOptions.priority(10));
        network.mount(highHolder, StorageMountOptions.priority(10));
        network.mount(middleHolder, StorageMountOptions.priority(5));
        network.mount(lowHolder, StorageMountOptions.priority(0));
        try {
            assertEquals(2, network.insert(A, 2, SOURCE));
            assertEquals(3, highHolder.readAmount(A));
            assertEquals(0, highEmpty.readAmount(A));

            network.unmount(highEmpty);
            network.unmount(highHolder);
            assertEquals(2, network.insert(A, 2, SOURCE));
            assertEquals(3, middleHolder.readAmount(A));
            assertEquals(1, lowHolder.readAmount(A));

            middleHolder.set(A, 0);
            network.unmount(middleHolder);
            assertEquals(2, network.insert(A, 2, SOURCE));
            assertEquals(3, lowHolder.readAmount(A));
        } finally {
            network.close();
        }
    }

    @Test
    void skipsUnrelatedCellsAndTracksRelocationWithUnchangedNetworkTotal() throws Exception {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        List<CountingCell> unrelated = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            CountingCell cell = new CountingCell(stack());
            cell.insert(B, 10, SOURCE);
            network.mount(cell, StorageMountOptions.priority(0));
            unrelated.add(cell);
        }
        CountingCell target = new CountingCell(stack());
        target.insert(A, 10, SOURCE);
        network.mount(target, StorageMountOptions.priority(0));
        unrelated.forEach(CountingCell::reset);
        target.reset();
        assertEquals(5, network.insert(A, 5, SOURCE));
        assertEquals(1, target.inserts);
        assertEquals(0, unrelated.stream().mapToInt(c -> c.preferences + c.inserts).sum());
        assertEquals(3, network.extract(A, 3, SOURCE));
        assertEquals(1, target.extracts);
        assertEquals(0, unrelated.stream().mapToInt(c -> c.extracts).sum());
        assertEquals(12, network.readAmount(A));

        CountingCell replacement = unrelated.get(0);
        assertEquals(12, target.extract(A, 12, SOURCE));
        assertEquals(12, replacement.insert(A, 12, SOURCE));
        assertEquals(12, network.readAmount(A));
        unrelated.forEach(CountingCell::reset);
        target.reset();
        assertEquals(12, network.extract(A, 12, SOURCE));
        assertEquals(1, replacement.extracts);
        assertEquals(0, target.extracts);
        assertEquals(0, target.scans + unrelated.stream().mapToInt(c -> c.scans).sum());
        assertEquals(0, network.readAmount(A));
    }

    @Test
    void emptyPartitionedCellIsPreferredBeforeEarlierFallback() throws Exception {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        CountingCell fallback = new CountingCell(stack());
        ItemStack partitionedStack = stack();
        new ItemCellInventory(partitionedStack, null).getConfigAEInventory()
                .putAEStackInSlot(0, AEItemStack.create(new ItemStack(Items.stick)));
        CountingCell partitioned = new CountingCell(partitionedStack);
        assertTrue(partitioned.isPreformatted());
        network.mount(fallback, StorageMountOptions.priority(0));
        network.mount(partitioned, StorageMountOptions.priority(0));
        assertEquals(10, network.insert(A, 10, SOURCE));
        assertEquals(10, partitioned.readAmount(A));
        assertEquals(0, fallback.inserts);
    }

    @Test
    void thousandKindsAcrossSubnetsKeepSimulationCandidatesSparse() throws Exception {
        NetworkStorage root = new NetworkStorage(new MockGrid());
        List<NetworkStorage> networks = new ArrayList<>();
        List<CountingCell> cells = new ArrayList<>();
        List<CountingCell> targets = new ArrayList<>();
        networks.add(root);
        try {
            for (int n = 0; n < 8; n++) {
                NetworkStorage subnet = new NetworkStorage(new MockGrid());
                networks.add(subnet);
                for (int k = 0; k < 125; k++) {
                    CountingCell cell = new CountingCell(stack());
                    AEKey key = AEItemKey.of(new ItemStack(Items.stick, 1, n * 125 + k + 1));
                    cell.insert(key, 100, SOURCE);
                    subnet.mount(cell, StorageMountOptions.priority(0));
                    cells.add(cell);
                }
                CountingCell target = new CountingCell(stack());
                target.insert(A, 10, SOURCE);
                subnet.mount(target, StorageMountOptions.priority(0));
                targets.add(target);
                // Two paths per subnet must share the same simulation, without broadening cell candidates.
                for (int path = 0; path < 2; path++) {
                    var bus = new appeng.api.storage.StorageBusStorage();
                    bus.setConnectedStorage(subnet.getStorageAccess());
                    root.mount(bus, StorageMountOptions.builder().build());
                }
            }
            root.copySnapshot();
            cells.forEach(CountingCell::reset);
            targets.forEach(CountingCell::reset);

            assertEquals(80, root.simulateExtract(A, 100, SOURCE));
            assertEquals(80, root.simulateExtract(A, 100, SOURCE));
            int unrelated = cells.stream().mapToInt(c -> c.extracts).sum();
            int matching = targets.stream().mapToInt(c -> c.extracts).sum();
            System.out.println(
                    "Sparse transfer: 1000 unrelated kinds, 8 subnets, 16 links, unrelated probes=" + unrelated
                            + ", matching probes="
                            + matching);
            assertEquals(0, unrelated);
            assertEquals(16, matching);
            assertEquals(80, root.readAmount(A));
        } finally {
            networks.forEach(NetworkStorage::close);
        }
    }

    @Test
    void queuedCellRemovalAndRemountDoNotResurrectOldCandidates() throws Exception {
        for (int removed = 0; removed < 3; removed++) {
            NetworkStorage network = new NetworkStorage(new MockGrid());
            CountingCell[] cells = { new CountingCell(stack()), new CountingCell(stack()), new CountingCell(stack()) };
            try {
                for (CountingCell cell : cells) {
                    cell.insert(A, 10, SOURCE);
                    network.mount(cell, StorageMountOptions.priority(0));
                    cell.reset();
                }
                network.unmount(cells[removed]);
                assertEquals(20, network.simulateExtract(A, 100, SOURCE));
                assertEquals(0, cells[removed].scans + cells[removed].extracts);
                for (CountingCell cell : cells) network.unmount(cell);
                network.mount(cells[removed], StorageMountOptions.priority(0));
                assertEquals(10, network.extract(A, 100, SOURCE));
                assertEquals(0, network.readAmount(A));
            } finally {
                network.close();
            }
        }
    }

    @Test
    void transfersTrackCellPresenceWithoutPublishingQuantityChanges() throws Exception {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        CountingCell first = new CountingCell(stack());
        CountingCell second = new CountingCell(stack());
        int[] delivered = { 0 };
        network.mount(first, StorageMountOptions.priority(0));
        network.mount(second, StorageMountOptions.priority(0));
        var subscription = StorageUpdateCoordinator.subscribe(second, new appeng.api.storage.StorageChangeSink() {

            @Override
            public void recordDirtyKey(AEKey key) {
                delivered[0]++;
            }

            @Override
            public void recordFullDirty() {
                delivered[0]++;
            }
        });
        try {
            StorageUpdateCoordinator.flush();
            // Resolve initial routing snapshots while both cells are empty.
            assertEquals(0, network.simulateExtract(A, 1, SOURCE));
            delivered[0] = 0;
            second.insert(A, 10, SOURCE);
            first.reset();
            second.reset();
            assertEquals(1, network.simulateInsert(A, 1, SOURCE));
            assertEquals(0, first.inserts);
            assertEquals(1, second.inserts);
            assertEquals(0, delivered[0]);
            assertEquals(10, network.extract(A, 10, SOURCE));
            first.insert(A, 7, SOURCE);
            first.reset();
            second.reset();
            assertEquals(7, network.simulateExtract(A, 20, SOURCE));
            assertEquals(0, second.extracts);
            assertEquals(0, delivered[0]);
            // Quantity readers still resolve and deliver the deferred changes correctly.
            assertEquals(7, network.readAmount(A));
            assertTrue(delivered[0] > 0);
        } finally {
            subscription.close();
            network.close();
        }
    }

    @Test
    void exhaustingSeveralCellsDoesNotInvalidateAnActiveCandidateIterator() throws Exception {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        try {
            for (int i = 0; i < 4; i++) {
                CountingCell cell = new CountingCell(stack());
                cell.insert(A, 5, SOURCE);
                network.mount(cell, StorageMountOptions.priority(0));
            }
            assertEquals(20, network.extract(A, 100, SOURCE));
            assertEquals(0, network.simulateExtract(A, 1, SOURCE));
            assertEquals(3, network.insert(A, 3, SOURCE));
            assertEquals(3, network.extract(A, 100, SOURCE));
            assertEquals(0, network.readAmount(A));
        } finally {
            network.close();
        }
    }

    private static final class CountingCell extends ItemCellInventory {

        int inserts;
        int extracts;
        int preferences;
        int scans;

        CountingCell(ItemStack stack) throws AppEngException {
            super(stack, null);
        }

        void reset() {
            inserts = extracts = preferences = scans = 0;
        }

        @Override
        public long insert(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(key, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(key, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey key, long amount, Actionable mode, BaseActionSource source) {
            inserts++;
            return ((mode) == appeng.api.config.Actionable.SIMULATE ? super.simulateInsert(key, amount, source)
                    : super.insert(key, amount, source));
        }

        @Override
        public long extract(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(key, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateExtract(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(key, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long extractInternal(AEKey key, long amount, Actionable mode, BaseActionSource source) {
            extracts++;
            return ((mode) == appeng.api.config.Actionable.SIMULATE ? super.simulateExtract(key, amount, source)
                    : super.extract(key, amount, source));
        }

        @Override
        public boolean isPreferredStorageFor(AEKey key, BaseActionSource source) {
            preferences++;
            return super.isPreferredStorageFor(key, source);
        }

        @Override
        protected void visitObserved(appeng.api.storage.AmountVisitor out) {
            scans++;
            super.visitObserved(out);
        }
    }
}
