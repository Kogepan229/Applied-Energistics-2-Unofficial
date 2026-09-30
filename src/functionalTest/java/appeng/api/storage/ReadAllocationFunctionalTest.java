package appeng.api.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.config.FuzzyMode;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStorageAmountWatcher;
import appeng.api.networking.storage.IStorageAmountWatcherHost;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.me.storage.ItemCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.NullMEStorage;
import appeng.me.storage.StorageMonitor;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;
import appeng.util.AEStackTypeFilter;

/** Opt-in measurements of reads and monitor updates, without timing assertions. */
public class ReadAllocationFunctionalTest {

    /** Cached reads, exact/dirty key reads, then exact/dirty/cancelled publications with aggregate queries. */
    @Test
    void measureMonitorUpdates() {
        if (!"true".equals(System.getenv("AE2_READ_BENCHMARK"))) return;
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().getId();
        AEKey key = AEItemKey.of(new ItemStack(Items.stick));
        int operations = Integer.parseInt(System.getenv().getOrDefault("AE2_MONITOR_BENCH_OPERATIONS", "100000"));
        int warmupRounds = Integer.parseInt(System.getenv().getOrDefault("AE2_MONITOR_BENCH_WARMUP", "10"));
        int measurementRounds = Integer.parseInt(System.getenv().getOrDefault("AE2_MONITOR_BENCH_ROUNDS", "5"));
        System.out.println(
                "Monitor benchmark java=" + System.getProperty("java.runtime.version")
                        + " maxHeap="
                        + Runtime.getRuntime().maxMemory()
                        + " operations="
                        + operations
                        + " warmupRounds="
                        + warmupRounds
                        + " measurementRounds="
                        + measurementRounds);
        for (int scenario = 0; scenario < 6; scenario++) {
            var storage = new MutableAmountStorage(key);
            StorageMonitor monitor = new StorageMonitor(storage);
            CountingHost host = new CountingHost();
            try {
                if (scenario >= 3) {
                    monitor.createAmountWatcher(host).watchExactAmount(key);
                    monitor.createAmountWatcher(host).watchTypeAmount(new AEStackTypeFilter(), 0);
                    monitor.createAmountWatcher(host).watchFuzzyAmount(key, FuzzyMode.IGNORE_ALL, 0);
                }
                monitor.updateCachedStacks();
                StorageUpdateCoordinator.publish();
                for (int round = -warmupRounds; round < measurementRounds; round++) {
                    host.notifications = 0;
                    long allocated = bean.getThreadAllocatedBytes(thread);
                    long start = System.nanoTime();
                    long result = 0;
                    for (int i = 0; i < operations; i++) {
                        if (scenario == 5) {
                            monitor.onExactChange(key, 1);
                            monitor.onExactChange(key, -1);
                        } else if (scenario != 0) {
                            long delta = (i & 1) == 0 ? 1 : -1;
                            storage.amount += delta;
                            if ((scenario & 1) == 1) monitor.onExactChange(key, delta);
                            else monitor.onDirtyKey(key);
                        }
                        if (scenario >= 3) {
                            StorageUpdateCoordinator.publish();
                            result += host.amount;
                        } else result += monitor.readAmount(key);
                    }
                    long nanos = System.nanoTime() - start;
                    long bytes = bean.getThreadAllocatedBytes(thread) - allocated;
                    assertEquals(100L * operations + (scenario == 0 || scenario == 5 ? 0 : operations / 2), result);
                    assertEquals(scenario == 3 || scenario == 4 ? 3 * operations : 0, host.notifications);
                    assertEquals(1, monitor.getFullRebuildCount());
                    if (round >= 0) System.out.println(
                            "Monitor allocation scenario=" + scenario
                                    + " round="
                                    + round
                                    + " bytes/op="
                                    + (double) bytes / operations
                                    + " ns/op="
                                    + (double) nanos / operations);
                }
            } finally {
                monitor.close();
                StorageUpdateCoordinator.shutdown();
            }
        }
    }

    /** Isolate monitor costs from transfer allocations and cell serialization. */
    private static final class MutableAmountStorage extends DelegatingMEStorage {

        private final AEKey key;
        private long amount = 100;

        private MutableAmountStorage(AEKey key) {
            super(NullMEStorage.INSTANCE);
            this.key = key;
        }

        @Override
        public long readAmount(AEKey key) {
            return this.key.equals(key) ? amount : 0;
        }

        @Override
        public void visitAmounts(AmountVisitor sink) {
            sink.visit(key, amount);
        }
    }

    private static final class CountingHost implements IStorageAmountWatcherHost {

        long amount;
        int notifications;

        @Override
        public void updateWatcher(IStorageAmountWatcher watcher) {}

        @Override
        public void onAmountChange(long amount) {
            this.amount = amount;
            notifications++;
        }
    }

    @Test
    void measureReads() throws Exception {
        if (!"true".equals(System.getenv("AE2_READ_BENCHMARK"))) return;
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().getId();
        BaseActionSource source = new BaseActionSource();
        List<NetworkStorage> networks = new ArrayList<>();
        NetworkStorage root = new NetworkStorage(new MockGrid());
        networks.add(root);
        AEKey[] keys = new AEKey[1000];
        try {
            for (int n = 0; n < 8; n++) {
                NetworkStorage subnet = new NetworkStorage(new MockGrid());
                networks.add(subnet);
                for (int k = 0; k < 125; k++) {
                    int index = n * 125 + k;
                    keys[index] = AEItemKey.of(new ItemStack(Items.stick, 1, index + 1));
                    var cell = new ItemCellInventory(
                            AEApi.instance().definitions().items().cell1k().maybeStack(1).get(),
                            null);
                    cell.insert(keys[index], 100, source);
                    subnet.mount(cell, StorageMountOptions.priority(0));
                }
                for (int p = 0; p < 2; p++) {
                    StorageBusStorage bus = new StorageBusStorage();
                    bus.setConnectedStorage(subnet.getStorageAccess());
                    root.mount(bus, StorageMountOptions.builder().build());
                }
            }
            MEStorage cell = new ItemCellInventory(
                    AEApi.instance().definitions().items().cell1k().maybeStack(1).get(),
                    null);
            cell.insert(keys[0], 100, source);
            root.visitAmounts((key, amount) -> { assertEquals(100, amount); });
            for (int scenario = 0; scenario < 6; scenario++) {
                MEStorage target = scenario < 3 ? cell : root;
                for (int round = -5; round < 5; round++) {
                    int operations = scenario % 3 == 0 ? 100000 : 2000;
                    long allocated = bean.getThreadAllocatedBytes(thread);
                    long start = System.nanoTime();
                    long result = 0;
                    for (int i = 0; i < operations; i++) {
                        if (scenario % 3 == 0) result += target.readAmount(keys[0]);
                        else if (scenario % 3 == 1) {
                            long[] found = { 0 };
                            target.visitAmounts((key, amount) -> {
                                if (!key.equals(keys[0])) return true;
                                found[0] = amount;
                                return false;
                            });
                            result += found[0];
                        } else result += target.copySnapshot().getAmount(keys[0]);
                    }
                    long nanos = System.nanoTime() - start;
                    long bytes = bean.getThreadAllocatedBytes(thread) - allocated;
                    assertEquals(100L * operations, result);
                    if (round >= 0) System.out.println(
                            "Read allocation scenario=" + scenario
                                    + " round="
                                    + round
                                    + " bytes/op="
                                    + (double) bytes / operations
                                    + " ns/op="
                                    + (double) nanos / operations);
                }
            }
        } finally {
            networks.forEach(NetworkStorage::close);
            StorageUpdateCoordinator.shutdown();
        }
    }
}
