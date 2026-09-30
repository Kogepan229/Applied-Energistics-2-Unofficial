package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Arrays;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import com.glodblock.github.loader.ItemAndBlockHolder;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.StorageMountOptions;
import appeng.me.storage.FluidCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageMonitor;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;

/** Optional read-only import of extracted cell tags; mutations only affect the in-memory copies. */
@EnabledIfEnvironmentVariable(named = "AE2_CELL_FIXTURES", matches = ".+")
public class SavedFluidCellDiagnosticFunctionalTest {

    @Test
    void savedCellsMatchNetworkThroughLoadingAndDraining() throws Exception {
        var files = new File(System.getenv("AE2_CELL_FIXTURES")).listFiles((dir, name) -> name.endsWith(".gz"));
        assertNotNull(files);
        assertTrue(files.length > 0);
        Arrays.sort(files);
        NetworkStorage network = new NetworkStorage(new MockGrid());
        NetworkStorage peer = new NetworkStorage(new MockGrid());
        var peerMonitor = new StorageMonitor(peer);
        peer.addChangeListener(peerMonitor);
        var outward = new appeng.api.storage.StorageBusStorage();
        outward.setConnectedStorage(peer.getStorageAccess());
        network.mount(outward, StorageMountOptions.builder().build());
        var inward = new appeng.api.storage.StorageBusStorage();
        inward.setConnectedStorage(network.getStorageAccess());
        peer.mount(inward, StorageMountOptions.builder().build());
        StorageMonitor monitor = new StorageMonitor(network);
        network.addChangeListener(monitor);
        KeyCounter expected = new KeyCounter();
        var source = new BaseActionSource();
        var cells = new ArrayList<FluidCellInventory>();
        int missing = 0;
        try {
            for (File file : files) {
                ItemStack stack = new ItemStack(ItemAndBlockHolder.SINGULARITY_CELL);
                try (var in = new FileInputStream(file)) {
                    stack.setTagCompound(CompressedStreamTools.readCompressed(in));
                }
                FluidCellInventory cell = new FluidCellInventory(stack, null);
                KeyCounter actual = new KeyCounter();
                cell.visitAmounts(actual::add);
                if (actual.isEmpty()) {
                    missing++;
                    continue;
                }
                for (var entry : actual) {
                    assertEquals(stack.getTagCompound().getLong("@0"), entry.getLongValue(), file.getName());
                    assertEquals(
                            entry.getLongValue(),
                            cell.simulateExtract(entry.getKey(), Long.MAX_VALUE, source),
                            file.getName());
                }
                cells.add(cell);
                network.mount(cell, StorageMountOptions.priority(0));
                expected.addAll(actual);
                for (var entry : expected) {
                    assertEquals(entry.getLongValue(), network.readAmount(entry.getKey()), "during mount " + file);
                    assertEquals(entry.getLongValue(), monitor.readAmount(entry.getKey()), "monitor mount " + file);
                    assertEquals(entry.getLongValue(), peerMonitor.readAmount(entry.getKey()), "peer monitor " + file);
                }
                if (cells.size() % 7 == 0) monitor.copySnapshot();
                if (cells.size() % 11 == 0) StorageUpdateCoordinator.publish();
            }
            System.out.println(
                    "Saved fluid fixtures: " + cells.size() + " readable, " + missing + " unavailable in test runtime");
            assertTrue(cells.size() > 300);
            for (var entry : expected) {
                long amount = entry.getLongValue();
                assertEquals(amount, monitor.copySnapshot().getAmount(entry.getKey()), "initial listing");
                assertEquals(amount, network.simulateExtract(entry.getKey(), Long.MAX_VALUE, source));
                assertEquals(amount / 2, network.extract(entry.getKey(), amount / 2, source));
                assertEquals(amount - amount / 2, network.extract(entry.getKey(), Long.MAX_VALUE, source));
                assertEquals(0, monitor.readAmount(entry.getKey()), "after draining");
            }
        } finally {
            monitor.close();
            network.close();
            peer.close();
            StorageUpdateCoordinator.shutdown();
        }
    }
}
