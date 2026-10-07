package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import addon.storage.ExampleStorageBus;
import appeng.api.AEApi;
import appeng.api.config.AccessRestriction;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.DelegatingMountableStorage;
import appeng.api.storage.KeyFilter;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.StorageObservation;
import appeng.api.storage.TickingMEStorage;
import appeng.api.storage.TransferContext;
import appeng.me.storage.ItemCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;

@NullMarked
public class PublicStorageApiFunctionalTest {

    private static final AEKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEKey OTHER = AEItemKey.of(new ItemStack(Items.apple));
    private static final BaseActionSource SOURCE = new BaseActionSource();
    private final List<NetworkStorage> networks = new ArrayList<>();

    private NetworkStorage network() {
        var network = new NetworkStorage(new MockGrid());
        networks.add(network);
        return network;
    }

    private StorageConnection access(NetworkStorage network) {
        return network.getStorageAccess();
    }

    private ExampleStorageBus link(NetworkStorage from, NetworkStorage to, int priority, boolean sticky) {
        var bus = new ExampleStorageBus(access(to));
        from.mount(bus, StorageMountOptions.builder().priority(priority).sticky(sticky).build());
        return bus;
    }

    @AfterEach
    void close() {
        networks.forEach(NetworkStorage::close);
        StorageUpdateCoordinator.shutdown();
    }

    @Test
    void independentBusDeduplicatesDiamondsCyclesAndPerCallLimits() {
        for (boolean simulate : new boolean[] { false, true }) {
            for (boolean insert : new boolean[] { false, true }) {
                var root = network();
                var left = network();
                var right = network();
                var bottom = network();
                var leaf = new ExternalInventory();
                bottom.mount(leaf, StorageMountOptions.priority(0));
                link(root, left, 0, false);
                link(root, right, 0, false);
                link(left, bottom, 0, false);
                link(right, bottom, 0, false);
                link(bottom, root, 0, false);
                long moved = insert ? (simulate ? root.simulateInsert(KEY, 30, SOURCE) : root.insert(KEY, 30, SOURCE))
                        : (simulate ? root.simulateExtract(KEY, 30, SOURCE) : root.extract(KEY, 30, SOURCE));
                assertEquals(3, moved);
                assertEquals(1, leaf.transfers);
            }
        }
    }

    @Test
    void independentFiltersSourcesAndReadOnlyRulesApplyToBothEntryPaths() {
        var root = network();
        var leaf = new ExternalInventory();
        var denied = new ExampleStorageBus(leaf);
        var allowed = new ExampleStorageBus(leaf);
        denied.filters(key -> false, key -> false, key -> true);
        root.mount(denied, StorageMountOptions.priority(1));
        root.mount(allowed, StorageMountOptions.priority(0));
        assertEquals(3, root.simulateInsert(KEY, 30, SOURCE));
        assertEquals(1, leaf.transfers);
        allowed.readOnly(true);
        assertEquals(0, allowed.insert(KEY, 1, SOURCE));
        assertEquals(0, allowed.simulateInsert(KEY, 1, SOURCE));
        assertEquals(0, root.insert(KEY, 1, SOURCE));
        assertEquals(0, root.simulateInsert(KEY, 1, SOURCE));
        assertEquals(3, root.simulateExtract(KEY, 30, SOURCE));
        allowed.sources(source -> source != SOURCE);
        assertEquals(0, root.extract(KEY, 3, SOURCE));
        assertEquals(0, root.simulateExtract(KEY, 3, SOURCE));
        assertEquals(3, root.extract(KEY, 3, new BaseActionSource()));
    }

    @Test
    void customStickyConnectionSeesSimulatedInsertionInAnInitiallyEmptyCell() throws Exception {
        for (boolean simulate : new boolean[] { false, true }) {
            var root = network();
            var first = network();
            var later = network();
            var bottom = network();
            var cell = new ItemCellInventory(AEApi.instance().definitions().items().cell1k().maybeStack(1).get(), null);
            var fallback = new ExternalInventory();
            long capacity = cell.simulateInsert(KEY, Long.MAX_VALUE, SOURCE);
            first.mount(cell, StorageMountOptions.priority(0));
            bottom.mount(cell, StorageMountOptions.priority(0));
            later.mount(fallback, StorageMountOptions.priority(0));
            link(root, first, 1, false);
            link(root, later, 0, false);
            link(later, bottom, 0, true);
            link(bottom, root, 0, false);
            assertEquals(
                    capacity,
                    simulate ? root.simulateInsert(KEY, capacity + 1, SOURCE) : root.insert(KEY, capacity + 1, SOURCE));
            assertEquals(0, fallback.transfers);
            assertEquals(simulate ? 0 : capacity, cell.readAmount(KEY));
        }
    }

    @Test
    void publicBusCanBeConfiguredWithoutImplementationTypes() {
        var leaf = new ExternalInventory();
        var root = network();
        var bus = new StorageBusStorage();
        bus.setConnectedStorage(leaf);
        bus.setStorageFilter(KeyFilter.of(KEY));
        bus.setAccessRestriction(AccessRestriction.READ);
        root.mount(bus, StorageMountOptions.priority(0));
        assertEquals(0, bus.simulateInsert(KEY, 3, SOURCE));
        assertEquals(0, root.insert(KEY, 3, SOURCE));
        assertEquals(0, root.simulateExtract(OTHER, 3, SOURCE));
        assertEquals(3, root.simulateExtract(KEY, 3, SOURCE));
        bus.disconnect();
        assertEquals(0, root.readAmount(KEY));
    }

    @Test
    void localAndLinkedTargetsCanChangeWhileSeveralParentsAndAStandaloneReaderObserve() {
        var one = network();
        var two = network();
        var remote = network();
        var local = new ExternalInventory();
        var distant = new ExternalInventory();
        distant.amount = 70;
        remote.mount(distant, StorageMountOptions.priority(0));
        var bus = new ExampleStorageBus(local);
        one.mount(bus, StorageMountOptions.priority(0));
        two.mount(bus, StorageMountOptions.priority(0));
        int[] notifications = { 0 };
        try (var subscription = StorageObservation.subscribe(bus, counter(notifications))) {
            assertEquals(20, one.readAmount(KEY));
            assertEquals(20, two.readAmount(KEY));
            bus.connect(access(remote));
            assertEquals(70, one.readAmount(KEY));
            assertEquals(70, two.readAmount(KEY));
            assertEquals(70, bus.readAmount(KEY));
            assertTrue(notifications[0] > 0);
            one.unmount(bus);
            notifications[0] = 0;
            distant.insert(KEY, 2, SOURCE);
            StorageObservation.refresh(bus);
            assertEquals(72, two.readAmount(KEY));
            assertEquals(72, bus.readAmount(KEY));
            assertTrue(notifications[0] > 0, "standalone observation survives mounting and removing a parent");
            bus.filters(key -> true, key -> true, key -> false);
            assertEquals(0, two.readAmount(KEY));
            assertEquals(0, bus.readAmount(KEY));
            // Hidden display does not imply blocked extraction.
            assertEquals(3, two.simulateExtract(KEY, 3, SOURCE));
            bus.filters(key -> true, key -> true, key -> true);
            bus.connect(local);
            assertEquals(20, two.readAmount(KEY));
            notifications[0] = 0;
            distant.insert(KEY, 2, SOURCE);
            StorageObservation.refresh(remote);
            assertEquals(0, notifications[0], "old network subscription detached");
        }
        two.unmount(bus);
        assertNull(local.sink);
    }

    @Test
    void standaloneObservationDoesNotSendLinkedTopologyChangesBackAroundACycle() {
        var root = network();
        var child = network();
        child.mount(new ExternalInventory(), StorageMountOptions.priority(0));
        var bus = link(root, child, 0, false);
        link(child, root, 0, false);
        int[] notifications = { 0 };
        try (var subscription = StorageObservation.subscribe(bus, counter(notifications))) {
            assertEquals(20, root.readAmount(KEY));
            assertEquals(20, bus.readAmount(KEY));
            child.mount(new ExternalInventory(), StorageMountOptions.priority(0));
            assertEquals(40, root.readAmount(KEY));
            assertEquals(40, bus.readAmount(KEY));
            assertTrue(notifications[0] > 0);
        }
    }

    @Test
    void frameworkRefreshFollowsCustomLocalConnectionsAndDeduplicatesExternalPolling() {
        var root = network();
        var leaf = new ExternalInventory();
        root.mount(new ExampleStorageBus(leaf), StorageMountOptions.priority(0));
        root.mount(new ExampleStorageBus(leaf), StorageMountOptions.priority(0));
        assertEquals(40, root.readAmount(KEY));
        leaf.nextObserved = 7;
        StorageObservation.refresh(root);
        assertEquals(1, leaf.polls);
        assertEquals(14, root.readAmount(KEY));
        leaf.nextObserved = 11;
        assertEquals(TickRateModulation.SLOWER, StorageObservation.poll(leaf));
        assertEquals(22, root.readAmount(KEY));
    }

    @Test
    void routingPreservesTheCapabilityEndpointInsteadOfTransferringToTheRawNetwork() {
        var target = network();
        var root = network();
        var leaf = new ExternalInventory();
        target.mount(leaf, StorageMountOptions.priority(0));
        var readOnly = new ExampleStorageBus(access(target));
        readOnly.readOnly(true);
        var outer = new StorageBusStorage();
        outer.setConnectedStorage(readOnly);
        root.mount(outer, StorageMountOptions.priority(0));
        assertEquals(0, root.insert(KEY, 3, SOURCE));
        assertEquals(0, root.simulateInsert(KEY, 3, SOURCE));
        assertEquals(3, root.simulateExtract(KEY, 3, SOURCE));
    }

    @Test
    void publicDelegatingBaseUsesOneRestrictionHookAndContextIsBorrowed() {
        var leaf = new ExternalInventory();
        var root = network();
        @Nullable
        TransferContext[] captured = { null };
        var readOnly = new DelegatingMountableStorage(leaf) {

            @Override
            public long routeInsert(AEKey key, long amount, BaseActionSource source, TransferContext context) {
                captured[0] = context;
                assertSame(KEY, context.key());
                assertSame(SOURCE, context.source());
                return 0;
            }
        };
        root.mount(readOnly, StorageMountOptions.priority(0));
        assertEquals(0, readOnly.insert(KEY, 3, SOURCE));
        assertEquals(0, readOnly.simulateInsert(KEY, 3, SOURCE));
        assertEquals(0, root.insert(KEY, 3, SOURCE));
        assertEquals(0, root.simulateInsert(KEY, 3, SOURCE));
        assertEquals(0, leaf.transfers);
        assertThrows(NullPointerException.class, () -> captured[0].key());
        assertEquals(3, root.simulateExtract(KEY, 3, SOURCE));
    }

    private StorageChangeSink counter(int[] count) {
        return new StorageChangeSink() {

            @Override
            public void recordDirtyKey(AEKey key) {
                count[0]++;
            }

            @Override
            public void recordFullDirty() {
                count[0]++;
            }
        };
    }

    @Test
    void capabilityVisibilityIsComposedAcrossWrappersAndAllReadPaths() {
        var target = network();
        target.mount(new ExternalInventory(), StorageMountOptions.priority(0));
        var hidden = new ExampleStorageBus(access(target));
        hidden.filters(key -> true, key -> true, key -> false);
        var wrapper = new DelegatingMountableStorage(hidden);
        var outer = new StorageBusStorage();
        outer.setConnectedStorage(wrapper);
        var root = network();
        root.mount(outer, StorageMountOptions.priority(0));
        assertVisibleAmount(outer, root, 0);
        hidden.filters(key -> true, key -> true, key -> true);
        assertVisibleAmount(outer, root, 20);
        hidden.filters(key -> true, key -> true, key -> false);
        assertVisibleAmount(outer, root, 0);
        hidden.connect(new ExternalInventory());
        hidden.filters(key -> true, key -> true, key -> true);
        assertNull(outer.getLinkedNetwork());
        assertVisibleAmount(outer, root, 20);
    }

    private void assertVisibleAmount(StorageBusStorage bus, NetworkStorage network, long expected) {
        assertEquals(expected, bus.readAmount(KEY));
        assertEquals(expected, network.readAmount(KEY));
        assertEquals(expected, bus.copySnapshot().getAmount(KEY));
        assertEquals(expected, network.copySnapshot().getAmount(KEY));
        long[] priority = { 0 };
        network.forEachAvailableStacksByPriority(
                false,
                (key, amount) -> { if (key.equals(KEY)) priority[0] += amount; });
        assertEquals(expected, priority[0]);
    }

    @Test
    void standaloneSubscriptionObservesUnreadKeysWithoutRequestingQuantities() {
        var target = network();
        var leaf = new ExternalInventory();
        target.mount(leaf, StorageMountOptions.priority(0));
        var bus = new ExampleStorageBus(access(target));
        int[] notifications = { 0 };
        try (var subscription = StorageObservation.subscribe(bus, counter(notifications))) {
            StorageObservation.refresh(bus);
            assertEquals(0, leaf.reads);
            assertEquals(0, leaf.scans);
            notifications[0] = 0;
            leaf.insert(KEY, 2, SOURCE);
            StorageObservation.refresh(bus);
            assertEquals(1, notifications[0]);
            assertEquals(0, leaf.reads);
            assertEquals(0, leaf.scans);
            assertEquals(0, bus.readAmount(OTHER));
            notifications[0] = 0;
            leaf.insert(KEY, 2, SOURCE);
            StorageObservation.refresh(bus);
            assertEquals(1, notifications[0], "key observation does not narrow the subscription");
            assertEquals(0, leaf.scans);
        }
        notifications[0] = 0;
        leaf.insert(KEY, 2, SOURCE);
        StorageObservation.refresh(target);
        assertEquals(0, notifications[0], "closed graph subscriptions must be detached");
    }

    @Test
    void graphObservationHonorsFiltersAlternativePathsAndCycles() {
        var root = network();
        var left = network();
        var right = network();
        var bottom = network();
        var leaf = new ExternalInventory();
        bottom.mount(leaf, StorageMountOptions.priority(0));
        var first = link(root, left, 0, false);
        var second = link(root, right, 0, false);
        link(left, bottom, 0, false);
        link(right, bottom, 0, false);
        link(bottom, root, 0, false);
        first.filters(key -> true, key -> true, key -> false);
        second.filters(key -> true, key -> true, key -> false);
        int[] changes = { 0 };
        try (var subscription = StorageObservation.subscribe(access(root), counter(changes))) {
            StorageObservation.refresh(access(root));
            changes[0] = 0;
            leaf.insert(KEY, 1, SOURCE);
            StorageObservation.refresh(access(root));
            assertEquals(0, changes[0]);
            second.filters(key -> true, key -> true, key -> true);
            StorageObservation.refresh(access(root));
            assertTrue(changes[0] > 0, "visibility changes invalidate subscribers without a prior read");
            changes[0] = 0;
            leaf.insert(KEY, 1, SOURCE);
            StorageObservation.refresh(access(root));
            assertEquals(1, changes[0]);
            first.filters(key -> true, key -> true, key -> true);
            StorageObservation.refresh(access(root));
            changes[0] = 0;
            leaf.insert(KEY, 1, SOURCE);
            StorageObservation.refresh(access(root));
            assertEquals(1, changes[0], "two visible paths still deliver one dirty key");
            assertEquals(0, leaf.reads);
            assertEquals(0, leaf.scans);
        }
    }

    @Test
    void graphObservationKeepsPerKeyVisibilityAcrossRepeatedEventsAndFilterChanges() {
        var root = network();
        var child = network();
        var leaf = new ExternalInventory();
        child.mount(leaf, StorageMountOptions.priority(0));
        var bus = link(root, child, 0, false);
        bus.filters(key -> true, key -> true, KEY::equals);
        int[] changes = { 0 };
        try (var subscription = StorageObservation.subscribe(access(root), counter(changes))) {
            StorageObservation.refresh(access(root));
            StorageChangeSink source = java.util.Objects.requireNonNull(leaf.sink);
            for (int round = 0; round < 2; round++) {
                changes[0] = 0;
                source.recordDirtyKey(KEY);
                StorageObservation.refresh(access(root));
                assertEquals(1, changes[0]);
                changes[0] = 0;
                source.recordDirtyKey(OTHER);
                StorageObservation.refresh(access(root));
                assertEquals(0, changes[0]);
            }
            bus.filters(key -> true, key -> true, OTHER::equals);
            StorageObservation.refresh(access(root));
            changes[0] = 0;
            source.recordDirtyKey(KEY);
            StorageObservation.refresh(access(root));
            assertEquals(0, changes[0], "a filter change replaces the cached visibility");
            source.recordDirtyKey(OTHER);
            StorageObservation.refresh(access(root));
            assertEquals(1, changes[0]);
        }
    }

    @Test
    void explicitRefreshObservesWrappersBeforeFollowingSharedDelegates() {
        var leaf = new ExternalInventory();
        class PolledWrapper extends DelegatingMountableStorage implements TickingMEStorage {

            int polls;
            int leafPollsAtFirstObservation = -1;

            PolledWrapper() {
                super(leaf);
            }

            @Override
            public TickRateModulation onTick() {
                if (polls++ == 0) leafPollsAtFirstObservation = leaf.polls;
                return TickRateModulation.SLOWER;
            }
        }
        var first = new PolledWrapper();
        var second = new PolledWrapper();
        var root = network();
        root.mount(first, StorageMountOptions.priority(0));
        root.mount(second, StorageMountOptions.priority(0));
        StorageObservation.refresh(root);
        assertEquals(1, first.polls);
        assertEquals(1, second.polls);
        assertEquals(1, leaf.polls);
        assertEquals(0, first.leafPollsAtFirstObservation);
    }

    private static final class ExternalInventory implements MountableStorage, TickingMEStorage {

        long amount = 20;
        long nextObserved = -1;
        int polls;
        int transfers;
        int reads;
        int scans;
        @Nullable
        StorageChangeSink sink;

        @Override
        public long readAmount(AEKey key) {
            reads++;
            return key.equals(KEY) ? amount : 0;
        }

        @Override
        public void visitAmounts(AmountVisitor visitor) {
            scans++;
            if (amount > 0) visitor.visit(KEY, amount);
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public boolean canExtract(AEKey key, BaseActionSource source) {
            return readAmount(key) > 0;
        }

        @Override
        public long insert(AEKey key, long count, BaseActionSource source) {
            return transfer(key, count, true, false);
        }

        @Override
        public long extract(AEKey key, long count, BaseActionSource source) {
            return transfer(key, count, false, false);
        }

        @Override
        public long simulateInsert(AEKey key, long count, BaseActionSource source) {
            return transfer(key, count, true, true);
        }

        @Override
        public long simulateExtract(AEKey key, long count, BaseActionSource source) {
            return transfer(key, count, false, true);
        }

        private long transfer(AEKey key, long count, boolean insert, boolean simulate) {
            if (!key.equals(KEY)) return 0;
            transfers++;
            long moved = Math.min(3, insert ? count : Math.min(count, amount));
            if (!simulate && moved > 0) {
                amount += insert ? moved : -moved;
                if (sink != null) sink.recordDirtyKey(key);
            }
            return moved;
        }

        @Override
        public TickRateModulation onTick() {
            polls++;
            if (nextObserved >= 0) {
                amount = nextObserved;
                nextObserved = -1;
                if (sink != null) sink.recordDirtyKey(KEY);
            }
            return TickRateModulation.SLOWER;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("External fixture");
        }
    }
}
