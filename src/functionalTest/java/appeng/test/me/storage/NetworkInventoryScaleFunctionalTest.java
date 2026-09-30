package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.KeyFilter;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageMountOptions;
import appeng.me.storage.AbstractMountableStorage;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

@NullMarked
public class NetworkInventoryScaleFunctionalTest {

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    @Test
    void thousandKeysAcrossThirtyOneNetworksMatchesIndependentReachabilityOracle() {
        final int networkCount = 31;
        final int keyCount = 1000;
        NetworkStorage[] networks = new NetworkStorage[networkCount];
        AEKey[] keys = new AEKey[keyCount];
        List<Source> sources = new ArrayList<>();
        List<Link> links = new ArrayList<>();
        long[][] local = new long[networkCount][keyCount];
        for (int k = 0; k < keyCount; k++) keys[k] = AEItemKey.of(new ItemStack(Items.stick, 1, k));
        for (int n = 0; n < networkCount; n++) {
            networks[n] = new NetworkStorage(new MockGrid());
            for (int c = 0; c < 20; c++) {
                Source source = new Source(n);
                sources.add(source);
                for (int slot = 0; slot < 20; slot++) {
                    int k = (n * 101 + c * 37 + slot * 31) % keyCount;
                    source.amounts.put(keys[k], 100 + slot);
                    local[n][k] += 100 + slot;
                }
                networks[n].mount(source, StorageMountOptions.priority(c));
            }
        }
        for (int n = 1; n < networkCount; n++) addLink(networks, links, (n - 1) / 2, n, 0);
        // More than 64 conditional edges, parallel paths and cycles, using only value-based key equality.
        for (int e = 0; e < 75; e++) addLink(networks, links, e % networkCount, (e * 7 + 3) % networkCount, e % 11 + 2);
        verify(networks, links, keys, local);
        int initialScans = sources.stream().mapToInt(s -> s.scans).sum();
        assertEquals(620, initialScans);
        Random random = new Random(0xAE2);
        for (int round = 0; round < 20; round++) {
            for (int edit = 0; edit < 100; edit++) {
                Source source = sources.get(random.nextInt(sources.size()));
                int k = random.nextInt(keyCount);
                long old = source.amounts.getLong(keys[k]);
                long next = random.nextBoolean() ? old + 7 : Math.max(0, old - 11);
                source.set(keys[k], next);
                local[source.network][k] += next - old;
            }
            verify(networks, links, keys, local);
        }
        assertEquals(initialScans, sources.stream().mapToInt(s -> s.scans).sum());
        assertTrue(sources.stream().mapToInt(s -> s.reads).sum() <= 2000);
        Link removed = links.remove(0);
        networks[removed.from].unmount(removed.bus);
        verify(networks, links, keys, local);
    }

    @Test
    void overflowIsRetainedAfterRemovalAndExternalMountsRemainIndependent() {
        AEKey key = AEItemKey.of(new ItemStack(Items.stick));
        Source first = new Source(0);
        Source second = new Source(0);
        first.set(key, Long.MAX_VALUE);
        second.set(key, Long.MAX_VALUE);
        NetworkStorage network = new NetworkStorage(new MockGrid());
        network.mount(first, StorageMountOptions.priority(0));
        network.mount(second, StorageMountOptions.priority(0));
        assertEquals(Long.MAX_VALUE, network.readAmount(key));
        first.set(key, Long.MAX_VALUE - 10);
        assertEquals(Long.MAX_VALUE, network.readAmount(key));
        network.unmount(second);
        assertEquals(Long.MAX_VALUE - 10, network.readAmount(key));
        network.mount(first, StorageMountOptions.priority(1));
        assertEquals(Long.MAX_VALUE, network.readAmount(key));
        first.set(key, 7);
        assertEquals(14, network.readAmount(key));
    }

    @Test
    void closingOneViewKeepsSharedLocalWarmAndResubscriptionReadsDetachedChanges() {
        AEKey key = AEItemKey.of(new ItemStack(Items.stick));
        NetworkStorage[] networks = { new NetworkStorage(new MockGrid()), new NetworkStorage(new MockGrid()),
                new NetworkStorage(new MockGrid()) };
        List<Link> links = new ArrayList<>();
        addLink(networks, links, 0, 2, 0);
        addLink(networks, links, 1, 2, 0);
        Source source = new Source(2);
        source.set(key, 10);
        networks[2].mount(source, StorageMountOptions.priority(0));
        networks[0].copySnapshot();
        networks[1].copySnapshot();
        assertEquals(1, source.scans);
        networks[0].close();
        assertEquals(10, networks[1].readAmount(key));
        assertEquals(1, source.scans);
        networks[1].close();
        source.set(key, 25);
        networks[2].copySnapshot();
        assertEquals(25, networks[2].readAmount(key));
        assertEquals(2, source.scans);
    }

    @Test
    void fullRefreshReplacesMountQuantitiesAndRetainsOverflowUntilExposed() {
        AEKey a = AEItemKey.of(Items.stick);
        AEKey b = AEItemKey.of(Items.apple);
        AEKey c = AEItemKey.of(Items.diamond);
        AEKey d = AEItemKey.of(Items.coal);
        Source first = new Source(0);
        Source second = new Source(0);
        first.set(a, Long.MAX_VALUE);
        first.set(b, 7);
        first.set(c, 9);
        second.set(a, 20);
        NetworkStorage network = new NetworkStorage(new MockGrid());
        network.mount(first, StorageMountOptions.priority(0));
        network.mount(second, StorageMountOptions.priority(0));
        assertEquals(Long.MAX_VALUE, network.copySnapshot().getAmount(a));

        first.amounts.clear();
        first.amounts.put(a, Long.MAX_VALUE - 5);
        first.amounts.put(c, 0);
        first.amounts.put(d, 11);
        first.invalidateAll();
        second.amounts.clear();
        second.amounts.put(b, 13);
        second.invalidateAll();
        var snapshot = network.copySnapshot();
        assertEquals(Long.MAX_VALUE - 5, snapshot.getAmount(a));
        assertEquals(13, snapshot.getAmount(b));
        assertEquals(0, snapshot.getAmount(c));
        assertEquals(11, snapshot.getAmount(d));

        first.set(a, 5);
        second.set(b, 0);
        snapshot = network.copySnapshot();
        assertEquals(5, snapshot.getAmount(a));
        assertEquals(0, snapshot.getAmount(b));
        assertEquals(11, snapshot.getAmount(d));
        assertEquals(2, first.scans);
        assertEquals(2, second.scans);

        first.amounts.clear();
        first.invalidateAll();
        snapshot = network.copySnapshot();
        assertEquals(0, snapshot.getAmount(a));
        assertEquals(0, snapshot.getAmount(d));
    }

    @Test
    void unconditionalSubnetsSkipFiltersAndRemainDeduplicatedAcrossTopologyChanges() {
        AEKey key = AEItemKey.of(Items.stick);
        NetworkStorage[] networks = new NetworkStorage[4];
        Source[] sources = new Source[4];
        for (int n = 0; n < networks.length; n++) {
            networks[n] = new NetworkStorage(new MockGrid());
            sources[n] = new Source(n);
            networks[n].mount(sources[n], StorageMountOptions.priority(0));
        }
        sources[0].set(key, 10);
        sources[1].set(key, 20);
        sources[2].set(key, 30);
        List<Link> links = new ArrayList<>();
        addLink(networks, links, 0, 1, 0);
        addLink(networks, links, 1, 2, 0);
        addLink(networks, links, 2, 1, 0);
        CountingFilter redundantFilter = new CountingFilter(false);
        StorageBusStorage redundant = filteredLink(networks[0], networks[2], redundantFilter);
        CountingFilter conditionalFilter = new CountingFilter(true);
        StorageBusStorage conditional = filteredLink(networks[1], networks[3], conditionalFilter);

        assertEquals(60, networks[0].copySnapshot().getAmount(key));
        sources[2].set(key, 37);
        assertEquals(67, networks[0].copySnapshot().getAmount(key));
        assertEquals(0, redundantFilter.calls);
        assertEquals(0, conditionalFilter.calls);

        // The same key also appears behind a filter: only that network's contribution is conditional.
        sources[3].set(key, 40);
        assertEquals(107, networks[0].copySnapshot().getAmount(key));
        assertTrue(conditionalFilter.calls > 0);
        conditional.setStorageFilter(new CountingFilter(false));
        assertEquals(67, networks[0].copySnapshot().getAmount(key));

        networks[1].unmount(links.get(1).bus);
        assertEquals(30, networks[0].copySnapshot().getAmount(key));
        redundant.setStorageFilter(null);
        assertEquals(67, networks[0].copySnapshot().getAmount(key));
        redundant.setStorageFilter(new CountingFilter(false));
        assertEquals(30, networks[0].copySnapshot().getAmount(key));
    }

    private static StorageBusStorage filteredLink(NetworkStorage from, NetworkStorage to, KeyFilter filter) {
        StorageBusStorage bus = new StorageBusStorage();
        bus.setConnectedStorage(to.getStorageAccess());
        bus.setStorageFilter(filter);
        from.mount(bus, StorageMountOptions.priority(0));
        return bus;
    }

    private static final class CountingFilter implements KeyFilter {

        private final boolean accepts;
        int calls;

        CountingFilter(boolean accepts) {
            this.accepts = accepts;
        }

        @Override
        public boolean matches(AEKey key) {
            calls++;
            return accepts;
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public Iterable<AEKey> getKeys() {
            return Collections.emptyList();
        }
    }

    private static void addLink(NetworkStorage[] networks, List<Link> links, int from, int to, int modulus) {
        StorageBusStorage bus = new StorageBusStorage();
        bus.setConnectedStorage(networks[to].getStorageAccess());
        if (modulus != 0) bus.setStorageFilter(new KeyFilter() {

            @Override
            public boolean matches(AEKey key) {
                return ((AEItemKey) key).getItemDamage() % modulus != 0;
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterable<AEKey> getKeys() {
                return Collections.emptyList();
            }
        });
        networks[from].mount(bus, StorageMountOptions.builder().build());
        links.add(new Link(from, to, modulus, bus));
    }

    private static void verify(NetworkStorage[] networks, List<Link> links, AEKey[] keys, long[][] local) {
        for (int root = 0; root < 4; root++) {
            KeyCounter snapshot = new KeyCounter();
            networks[root].visitAmounts(snapshot::add);
            for (int k = 0; k < keys.length; k++) {
                // Repeated transitive closure is deliberately independent of the production BFS/signature cache.
                boolean[] reached = new boolean[networks.length];
                reached[root] = true;
                boolean changed;
                do {
                    changed = false;
                    for (Link link : links) {
                        if (reached[link.from] && !reached[link.to] && (link.modulus == 0 || k % link.modulus != 0)) {
                            reached[link.to] = true;
                            changed = true;
                        }
                    }
                } while (changed);
                long expected = 0;
                for (int n = 0; n < networks.length; n++) if (reached[n]) expected += local[n][k];
                assertEquals(expected, snapshot.get(keys[k]), "root=" + root + " key=" + k);
                assertEquals(expected, networks[root].readAmount(keys[k]));
            }
        }
    }

    private static final class Link {

        final int from;
        final int to;
        final int modulus;
        final StorageBusStorage bus;

        Link(int from, int to, int modulus, StorageBusStorage bus) {
            this.from = from;
            this.to = to;
            this.modulus = modulus;
            this.bus = bus;
        }
    }

    private static final class Source extends AbstractMountableStorage {

        final int network;
        final Object2LongOpenHashMap<AEKey> amounts = new Object2LongOpenHashMap<>();
        int reads;
        int scans;

        Source(int network) {
            this.network = network;
        }

        void set(AEKey key, long amount) {
            if (amount == 0) amounts.removeLong(key);
            else amounts.put(key, amount);
            markChanged(key);
        }

        void invalidateAll() {
            markAllChanged();
        }

        @Override
        protected long observedAmount(AEKey key) {
            reads++;
            return amounts.getLong(key);
        }

        @Override
        protected void visitObserved(appeng.api.storage.AmountVisitor out) {
            scans++;
            var entries = amounts.object2LongEntrySet().fastIterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                if (!out.visit(entry.getKey(), entry.getLongValue())) return;
            }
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
            return 0;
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
            return 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Managed test source");
        }
    }
}
