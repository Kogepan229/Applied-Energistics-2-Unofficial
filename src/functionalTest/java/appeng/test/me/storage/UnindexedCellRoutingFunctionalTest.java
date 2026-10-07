package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import addon.storage.ExampleRoutingCell;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.CellState;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageCell;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.data.IAEStackType;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;

class UnindexedCellRoutingFunctionalTest {

    private static final BaseActionSource SOURCE = new BaseActionSource();
    private static final AEKey KEY = AEItemKey.of(new ItemStack(Items.stick));

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    @Test
    void mixedCellsTrackExternalMutationsWithoutFlushingOrScanning() {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        ExampleRoutingCell indexed = new ExampleRoutingCell(100);
        UnindexedCell live = new UnindexedCell(100);
        ExampleRoutingCell unrelated = new ExampleRoutingCell(100);
        int[] delivered = { 0 };
        var subscription = StorageUpdateCoordinator.subscribe(unrelated, new StorageChangeSink() {

            @Override
            public void recordDirtyKey(AEKey key) {
                delivered[0]++;
            }

            @Override
            public void recordFullDirty() {
                delivered[0]++;
            }
        });
        network.mount(indexed, StorageMountOptions.priority(0));
        network.mount(live, StorageMountOptions.priority(0));
        try {
            StorageUpdateCoordinator.flush();
            assertEquals(0, network.simulateExtract(KEY, 1, SOURCE));
            indexed.resetCounts();
            live.contents.resetCounts();
            delivered[0] = 0;
            unrelated.set(KEY, 1);

            // Mutate outside the network, then transfer immediately without publishing quantity changes.
            live.contents.set(KEY, 10);
            assertTrue(network.canExtract(KEY, SOURCE));
            assertEquals(5, network.simulateInsert(KEY, 5, SOURCE));
            assertEquals(10, live.readAmount(KEY));
            assertEquals(5, network.insert(KEY, 5, SOURCE));
            assertEquals(0, indexed.preferences + indexed.transfers);
            assertEquals(15, network.extract(KEY, 20, SOURCE));
            assertFalse(network.canExtract(KEY, SOURCE));

            // Relocating the whole stock does not change the network total, but must change routing immediately.
            live.contents.set(KEY, 7);
            assertEquals(7, network.simulateExtract(KEY, 20, SOURCE));
            live.contents.set(KEY, 0);
            indexed.set(KEY, 7);
            assertEquals(7, network.extract(KEY, 20, SOURCE));
            assertEquals(0, network.simulateExtract(KEY, 1, SOURCE));
            assertEquals(0, live.contents.scans + indexed.scans);
            assertEquals(0, delivered[0], "Transfers must not flush unrelated pending storage changes");

            live.contents.set(KEY, 9);
            network.unmount(live);
            assertFalse(network.canExtract(KEY, SOURCE));
            assertEquals(0, network.simulateExtract(KEY, 20, SOURCE));
            network.mount(live, StorageMountOptions.priority(0));
            assertEquals(9, network.simulateExtract(KEY, 20, SOURCE));
            assertEquals(0, live.contents.scans);
            assertEquals(0, delivered[0]);

            // Quantity reads still commit deferred updates normally.
            assertEquals(9, network.readAmount(KEY));
            assertTrue(delivered[0] > 0);
        } finally {
            subscription.close();
            network.close();
        }
    }

    @Test
    void unindexedPreferredCellsKeepEmptyPreferenceAndStickyBehavior() {
        for (boolean sticky : new boolean[] { false, true }) {
            NetworkStorage network = new NetworkStorage(new MockGrid());
            ExampleRoutingCell fallback = new ExampleRoutingCell(100);
            UnindexedCell preferred = new UnindexedCell(10);
            preferred.preferredKey = KEY;
            network.mount(fallback, StorageMountOptions.priority(sticky ? 10 : 0));
            network.mount(preferred, StorageMountOptions.builder().sticky(sticky).build());
            try {
                long accepted = sticky ? 10 : 15;
                assertEquals(accepted, network.simulateInsert(KEY, 15, SOURCE));
                assertEquals(0, preferred.readAmount(KEY));
                assertEquals(accepted, network.insert(KEY, 15, SOURCE));
                assertEquals(10, preferred.readAmount(KEY));
                assertEquals(sticky ? 0 : 5, fallback.readAmount(KEY));
                assertEquals(0, preferred.contents.scans);
            } finally {
                network.close();
            }
        }
    }

    @Test
    void livePreferenceDoesNotOverridePriorityAndExtractionKeepsPriorityOrder() {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        ExampleRoutingCell higher = new ExampleRoutingCell(100);
        UnindexedCell lower = new UnindexedCell(100);
        lower.contents.set(KEY, 10);
        network.mount(higher, StorageMountOptions.priority(10));
        network.mount(lower, StorageMountOptions.priority(0));
        try {
            assertEquals(5, network.insert(KEY, 5, SOURCE));
            assertEquals(5, higher.readAmount(KEY));
            assertEquals(10, lower.readAmount(KEY));
            assertEquals(3, network.extract(KEY, 3, SOURCE));
            assertEquals(5, higher.readAmount(KEY));
            assertEquals(7, lower.readAmount(KEY));
        } finally {
            network.close();
        }
    }

    @Test
    void sharedUnindexedCellIsNotCountedTwiceDuringSimulationOrTransfer() {
        NetworkStorage root = new NetworkStorage(new MockGrid());
        NetworkStorage subnet = new NetworkStorage(new MockGrid());
        UnindexedCell live = new UnindexedCell(10);
        subnet.mount(live, StorageMountOptions.priority(0));
        for (int i = 0; i < 2; i++) {
            StorageBusStorage link = new StorageBusStorage();
            link.setConnectedStorage(subnet.getStorageAccess());
            root.mount(link, StorageMountOptions.priority(0));
        }
        try {
            assertEquals(10, root.simulateInsert(KEY, 20, SOURCE));
            assertEquals(0, live.readAmount(KEY));
            assertEquals(10, root.insert(KEY, 20, SOURCE));
            assertEquals(10, root.simulateExtract(KEY, 20, SOURCE));
            assertEquals(10, live.readAmount(KEY));
            assertEquals(10, root.extract(KEY, 20, SOURCE));
            assertEquals(0, root.simulateExtract(KEY, 20, SOURCE));
            assertEquals(0, live.contents.scans);
        } finally {
            root.close();
            subnet.close();
        }
    }

    /** A leaf cell exposing only quantity notifications, deliberately without StorageCellRouting. */
    @NullMarked
    private static final class UnindexedCell implements StorageCell {

        private final ExampleRoutingCell contents;
        private @Nullable AEKey preferredKey;

        private UnindexedCell(long capacity) {
            contents = new ExampleRoutingCell(capacity);
        }

        @Override
        public boolean isPreferredStorageFor(AEKey key, BaseActionSource source) {
            return key.equals(preferredKey) || contents.isPreferredStorageFor(key, source);
        }

        @Override
        public boolean canExtractAfterInsert(AEKey key, BaseActionSource source) {
            return true;
        }

        @Override
        public boolean isPreferredAfterInsert(AEKey key, BaseActionSource source) {
            return true;
        }

        @Override
        public long readAmount(AEKey key) {
            return contents.readAmount(key);
        }

        @Override
        public void visitAmounts(AmountVisitor visitor) {
            contents.visitAmounts(visitor);
        }

        @Override
        public long insert(AEKey key, long amount, BaseActionSource source) {
            return contents.insert(key, amount, source);
        }

        @Override
        public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
            return contents.simulateInsert(key, amount, source);
        }

        @Override
        public long extract(AEKey key, long amount, BaseActionSource source) {
            return contents.extract(key, amount, source);
        }

        @Override
        public long simulateExtract(AEKey key, long amount, BaseActionSource source) {
            return contents.simulateExtract(key, amount, source);
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            contents.setChangeSink(sink);
        }

        @Override
        public IAEStackType<?> getStackType() {
            return contents.getStackType();
        }

        @Override
        public CellState getStatus() {
            return contents.getStatus();
        }

        @Override
        public double getIdleDrain() {
            return 0;
        }

        @Override
        public void persist() {}

        @Override
        public IChatComponent getDescription() {
            return contents.getDescription();
        }
    }
}
