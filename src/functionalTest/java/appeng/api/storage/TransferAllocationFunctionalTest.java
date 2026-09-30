package appeng.api.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.me.storage.ItemCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;

/** Opt-in measurements on the real transfer implementation, without timing assertions. */
public class TransferAllocationFunctionalTest {

    @Test
    void measureTransfers() throws Exception {
        if (!"true".equals(System.getenv("AE2_TRANSFER_BENCHMARK"))) return;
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
            for (int scenario = 0; scenario < 4; scenario++) {
                for (int round = -5; round < 5; round++) {
                    long allocated = bean.getThreadAllocatedBytes(thread);
                    long start = System.nanoTime();
                    long result = 0;
                    int operations = 100000;
                    for (int i = 0; i < operations; i++) {
                        AEKey key = keys[i % keys.length];
                        if (scenario == 0) result += root.simulateExtract(key, 200, source);
                        else if (scenario == 1) result += root.simulateInsert(key, 1, source);
                        else {
                            result += root.extract(key, 1, source);
                            result += root.insert(key, 1, source);
                            // Include deferred view maintenance at a bounded simulated tick cadence.
                            if (scenario == 3 && (i + 1) % 100 == 0) StorageUpdateCoordinator.flush();
                        }
                    }
                    long nanos = System.nanoTime() - start;
                    long bytes = bean.getThreadAllocatedBytes(thread) - allocated;
                    assertEquals((long) operations * (scenario == 0 ? 100 : scenario == 1 ? 1 : 2), result);
                    if (round >= 0) System.out.println(
                            "Transfer allocation scenario=" + scenario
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
