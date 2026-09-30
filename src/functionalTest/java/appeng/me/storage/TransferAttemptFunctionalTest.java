package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import addon.storage.ExampleRoutingCell;
import appeng.api.AEApi;
import appeng.api.config.AccessRestriction;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.KeyFilter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageMountOptions;
import appeng.test.mockme.MockGrid;

@NullMarked
public class TransferAttemptFunctionalTest {

    private static final AEKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEKey OTHER = AEItemKey.of(new ItemStack(Items.apple));
    private static final BaseActionSource SOURCE = new BaseActionSource();
    private final List<NetworkStorage> networks = new ArrayList<>();

    private NetworkStorage network() {
        var network = new NetworkStorage(new MockGrid());
        networks.add(network);
        return network;
    }

    @AfterEach
    void close() {
        networks.forEach(NetworkStorage::close);
        StorageUpdateCoordinator.shutdown();
    }

    private StorageBusStorage link(NetworkStorage from, MEStorage to, int priority, boolean sticky) {
        var bus = new StorageBusStorage();
        bus.setConnectedStorage(to instanceof NetworkStorage network ? network.getStorageAccess() : to);
        from.mount(bus, StorageMountOptions.builder().priority(priority).sticky(sticky).build());
        return bus;
    }

    private long transfer(MEStorage storage, boolean simulate, boolean insert) {
        if (insert) return simulate ? storage.simulateInsert(KEY, 100, SOURCE) : storage.insert(KEY, 100, SOURCE);
        return simulate ? storage.simulateExtract(KEY, 100, SOURCE) : storage.extract(KEY, 100, SOURCE);
    }

    @Test
    void diamondsAndCyclesVisitSuccessfulCappedLeavesOnceInBothModesAndDirections() {
        for (boolean simulate : new boolean[] { true, false }) {
            for (boolean insert : new boolean[] { true, false }) {
                var root = network();
                var left = network();
                var right = network();
                var bottom = network();
                var leaf = new CappedStorage(new Object(), 3);
                bottom.mount(leaf, StorageMountOptions.priority(0));
                link(root, left, 0, false);
                link(root, right, 0, false);
                link(left, bottom, 0, false);
                link(right, bottom, 0, false);
                link(bottom, root, 0, false);
                assertEquals(3, transfer(root, simulate, insert));
                assertEquals(1, leaf.transfers);
                assertEquals(3, transfer(root, simulate, insert));
                assertEquals(2, leaf.transfers, "each public call starts an independent attempt");
            }
        }
    }

    @Test
    void zeroResultDoesNotConsumeSharedOwnerAndQueriesDoNotConsumeIt() {
        for (boolean simulate : new boolean[] { true, false }) {
            for (boolean insert : new boolean[] { true, false }) {
                Object owner = new Object();
                var rejected = new CappedStorage(owner, 0);
                var accepted = new CappedStorage(owner, 3);
                var alias = new CappedStorage(owner, 3);
                var root = network();
                root.mount(rejected, StorageMountOptions.priority(insert ? 1 : -1));
                root.mount(accepted, StorageMountOptions.priority(0));
                root.mount(alias, StorageMountOptions.priority(insert ? -1 : 1));
                assertTrue(root.canExtract(KEY, SOURCE));
                assertEquals(3, transfer(root, simulate, insert));
                assertTrue(rejected.transfers > 0);
                assertEquals(1, accepted.transfers);
                assertEquals(0, alias.transfers);
            }
        }
    }

    @Test
    void rejectedFilterAndAccessPathsLeaveAllowedPathAvailable() {
        for (boolean simulate : new boolean[] { true, false }) {
            for (boolean insert : new boolean[] { true, false }) {
                var root = network();
                var leaf = new CappedStorage(new Object(), 3);
                var filtered = link(root, leaf, insert ? 2 : -2, false);
                filtered.setStorageFilter(new KeyFilter() {

                    @Override
                    public boolean matches(AEKey key) {
                        return OTHER.equals(key);
                    }

                    @Override
                    public boolean isEmpty() {
                        return false;
                    }

                    @Override
                    public Iterable<AEKey> getKeys() {
                        return java.util.Collections.singleton(OTHER);
                    }
                });
                filtered.setFilterAvailableContents(true);
                var forbidden = link(root, leaf, insert ? 1 : -1, false);
                forbidden.setAccessRestriction(insert ? AccessRestriction.READ : AccessRestriction.WRITE);
                link(root, leaf, 0, false);
                assertEquals(3, transfer(root, simulate, insert));
                assertEquals(1, leaf.transfers);
            }
        }
    }

    @Test
    void distinctTransferScopesAreNotMerged() {
        var root = network();
        var first = new CappedStorage(new Object(), 3);
        var second = new CappedStorage(new Object(), 5);
        root.mount(first, StorageMountOptions.priority(0));
        root.mount(second, StorageMountOptions.priority(0));
        assertEquals(8, transfer(root, true, true));
        assertEquals(8, transfer(root, false, false));
    }

    @Test
    void successfulCellInsertionKeepsStickyRoutePreferredWithoutLeakingToFallback() throws Exception {
        for (boolean simulate : new boolean[] { true, false }) {
            var root = network();
            var first = network();
            var later = network();
            var bottom = network();
            var cell = new ItemCellInventory(AEApi.instance().definitions().items().cell1k().maybeStack(1).get(), null);
            var fallback = new CappedStorage(new Object(), 3);
            long capacity = cell.simulateInsert(KEY, Long.MAX_VALUE, SOURCE);
            first.mount(cell, StorageMountOptions.priority(0));
            bottom.mount(cell, StorageMountOptions.priority(0));
            later.mount(fallback, StorageMountOptions.priority(0));
            link(root, first, 1, false);
            link(root, later, 0, false);
            link(later, bottom, 0, true);
            link(bottom, root, 0, false);
            long accepted = simulate ? root.simulateInsert(KEY, capacity + 1, SOURCE)
                    : root.insert(KEY, capacity + 1, SOURCE);
            assertEquals(capacity, accepted);
            assertEquals(0, fallback.transfers, "full sticky destination must still block fallback");
            assertEquals(simulate ? 0 : capacity, cell.readAmount(KEY));
        }
    }

    @Test
    void addonCellInsertionKeepsStickyRoutePreferredInSimulationAndExecution() {
        for (boolean simulate : new boolean[] { true, false }) {
            var root = network();
            var first = network();
            var later = network();
            var bottom = network();
            var cell = new ExampleRoutingCell(3);
            var fallback = new CappedStorage(new Object(), 10);
            first.mount(cell, StorageMountOptions.priority(0));
            bottom.mount(cell, StorageMountOptions.priority(0));
            later.mount(fallback, StorageMountOptions.priority(0));
            link(root, first, 1, false);
            link(root, later, 0, false);
            link(later, bottom, 0, true);
            link(bottom, root, 0, false);
            assertEquals(3, simulate ? root.simulateInsert(KEY, 4, SOURCE) : root.insert(KEY, 4, SOURCE));
            assertEquals(0, fallback.transfers);
            assertEquals(simulate ? 0 : 3, cell.readAmount(KEY));
        }
    }

    @Test
    void independentNestedPublicCallDoesNotConsumeOuterAttempt() {
        var nested = network();
        var root = network();
        var target = new CappedStorage(new Object(), 3);
        nested.mount(target, StorageMountOptions.priority(0));
        var trigger = new CappedStorage(new Object(), 1) {

            @Override
            public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
                assertEquals(3, nested.simulateInsert(key, 100, source));
                return super.simulateInsert(key, amount, source);
            }
        };
        root.mount(trigger, StorageMountOptions.priority(1));
        root.mount(target, StorageMountOptions.priority(0));
        assertEquals(4, root.simulateInsert(KEY, 100, SOURCE));
        assertEquals(2, target.transfers);
    }

    @Test
    void exceptionReleasesAttemptAndNetworkForNextTransfer() {
        var root = network();
        var first = new CappedStorage(new Object(), 3);
        var failing = new CappedStorage(new Object(), 1) {

            @Override
            public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
                throw new IllegalStateException("fixture");
            }
        };
        root.mount(first, StorageMountOptions.priority(1));
        root.mount(failing, StorageMountOptions.priority(0));
        assertThrows(IllegalStateException.class, () -> root.simulateInsert(KEY, 100, SOURCE));
        root.unmount(failing);
        assertEquals(3, root.simulateInsert(KEY, 100, SOURCE));
        assertEquals(2, first.transfers);
    }

    private static class CappedStorage extends AbstractMountableStorage {

        private final Object owner;
        private final long limit;
        int transfers;

        CappedStorage(Object owner, long limit) {
            this.owner = owner;
            this.limit = limit;
        }

        @Override
        public Object getTransferIdentity() {
            return owner;
        }

        @Override
        protected long observedAmount(AEKey key) {
            return key.equals(KEY) ? 100 : 0;
        }

        @Override
        protected void visitObserved(AmountVisitor visitor) {
            visitor.visit(KEY, 100);
        }

        @Override
        public boolean canExtract(AEKey key, BaseActionSource source) {
            return key.equals(KEY);
        }

        @Override
        public long insert(AEKey key, long amount, BaseActionSource source) {
            return probe(amount);
        }

        @Override
        public long extract(AEKey key, long amount, BaseActionSource source) {
            return probe(amount);
        }

        @Override
        public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
            return probe(amount);
        }

        @Override
        public long simulateExtract(AEKey key, long amount, BaseActionSource source) {
            return probe(amount);
        }

        private long probe(long amount) {
            transfers++;
            return Math.min(amount, limit);
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Capped fixture");
        }
    }
}
