package appeng.api.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.management.ManagementFactory;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.me.storage.ItemCellInventory;
import appeng.tile.inventory.AppEngInternalInventory;
import appeng.tile.misc.TileInterface;

/** Opt-in allocation measurements of real cell and Interface simulation paths. */
public class SimulationStateAllocationFunctionalTest {

    @Test
    void measureSimulationStateAllocation() throws Exception {
        if (!"true".equals(System.getenv("AE2_SIMULATION_STATE_BENCHMARK"))) return;
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().getId();
        var source = new BaseActionSource();
        var key = AEItemKey.of(new ItemStack(Items.stick));
        var absent = AEItemKey.of(new ItemStack(Items.apple));
        var fluid = AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1));
        var cell = new ItemCellInventory(AEApi.instance().definitions().items().cell1k().maybeStack(1).get(), null);
        cell.insert(key, 100, source);
        var inventory = new AppEngInternalInventory(null, 9);
        inventory.setInventorySlotContents(0, new ItemStack(Items.stick, 32));
        var duality = new TileInterface().getInterfaceDuality();
        duality.setStorage(inventory);
        duality.setHasConfig(true);
        var port = duality.getInventory();
        for (int scenario = 0; scenario < 6; scenario++) {
            for (int round = -5; round < 5; round++) {
                long allocated = bean.getThreadAllocatedBytes(thread);
                long start = System.nanoTime();
                long result = 0;
                int operations = 100000;
                for (int i = 0; i < operations; i++) {
                    if (scenario == 0) result += cell.simulateExtract(key, 1, source);
                    else if (scenario == 1) result += cell.simulateInsert(key, 1, source);
                    else if (scenario == 2) result += cell.simulateExtract(absent, 1, source);
                    else if (scenario == 3) result += cell.simulateInsert(fluid, 1, source);
                    else if (scenario == 4) result += port.simulateExtract(key, 1, source);
                    else if (scenario == 5) result += port.simulateInsert(key, 1, source);

                }
                long nanos = System.nanoTime() - start;
                long bytes = bean.getThreadAllocatedBytes(thread) - allocated;
                assertEquals((long) operations * (scenario == 2 || scenario == 3 ? 0 : 1), result);
                if (round >= 0) System.out.println(
                        "Simulation state scenario=" + scenario
                                + " round="
                                + round
                                + " bytes/op="
                                + (double) bytes / operations
                                + " ns/op="
                                + (double) nanos / operations);
            }
        }
        assertEquals(100, cell.readAmount(key));
        assertEquals(32, inventory.getStackInSlot(0).stackSize);
    }
}
