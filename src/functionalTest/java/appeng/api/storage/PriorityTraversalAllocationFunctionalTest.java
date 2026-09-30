package appeng.api.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.me.storage.ItemCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;

/** Opt-in comparison of priority traversal across shared, cyclic and filtered network paths. */
@NullMarked
public class PriorityTraversalAllocationFunctionalTest {

    @Test
    void measurePriorityTraversal() throws Exception {
        if (!"true".equals(System.getenv("AE2_PRIORITY_BENCHMARK"))) return;
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().getId();
        for (int scenario = 0; scenario < 2; scenario++) {
            List<NetworkStorage> networks = new ArrayList<>();
            NetworkStorage root = network(networks);
            try {
                NetworkStorage left = network(networks);
                NetworkStorage right = network(networks);
                link(root, left, 10);
                link(root, right, 0);
                for (int leafIndex = 0; leafIndex < 4; leafIndex++) {
                    NetworkStorage leaf = network(networks);
                    var cell = new ItemCellInventory(
                            AEApi.instance().definitions().items().cell1k().maybeStack(1).get(),
                            null);
                    for (int keyIndex = 0; keyIndex < 16; keyIndex++) {
                        cell.insert(
                                AEItemKey.of(new ItemStack(Items.stick, 1, leafIndex * 16 + keyIndex + 1)),
                                100,
                                new BaseActionSource());
                    }
                    leaf.mount(cell, StorageMountOptions.priority(leafIndex));
                    StorageBusStorage filtered = link(left, leaf, leafIndex);
                    if (scenario == 1) {
                        filtered.setExtractFilter(new KeyFilter() {

                            @Override
                            public boolean matches(AEKey key) {
                                return key instanceof AEItemKey item && (item.getDamage() & 1) == 0;
                            }

                            @Override
                            public boolean isEmpty() {
                                return false;
                            }

                            @Override
                            public Iterable<AEKey> getKeys() {
                                return java.util.Collections.emptyList();
                            }
                        });
                        filtered.setFilterAvailableContents(true);
                    }
                    link(right, leaf, leafIndex);
                    link(leaf, root, 0);
                }
                Sum sum = new Sum();
                root.visitAmounts(sum::add);
                assertEquals(6400, sum.amount);
                for (int round = -10; round < 5; round++) {
                    int operations = 1000;
                    sum.amount = 0;
                    long allocated = bean.getThreadAllocatedBytes(thread);
                    long start = System.nanoTime();
                    for (int i = 0; i < operations; i++) root.forEachAvailableStacksByPriority(false, sum::add);
                    long nanos = System.nanoTime() - start;
                    long bytes = bean.getThreadAllocatedBytes(thread) - allocated;
                    assertEquals(6400L * operations, sum.amount);
                    if (round >= 0) System.out.println(
                            "Priority traversal scenario=" + scenario
                                    + " round="
                                    + round
                                    + " bytes/op="
                                    + (double) bytes / operations
                                    + " ns/op="
                                    + (double) nanos / operations);
                }
            } finally {
                networks.forEach(NetworkStorage::close);
                StorageUpdateCoordinator.shutdown();
            }
        }
    }

    private static NetworkStorage network(List<NetworkStorage> networks) {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        networks.add(network);
        return network;
    }

    private static StorageBusStorage link(NetworkStorage source, NetworkStorage target, int priority) {
        StorageBusStorage bus = new StorageBusStorage();
        bus.setConnectedStorage(target.getStorageAccess());
        source.mount(bus, StorageMountOptions.priority(priority));
        return bus;
    }

    private static final class Sum {

        long amount;

        void add(AEKey key, long amount) {
            this.amount += amount;
        }
    }
}
