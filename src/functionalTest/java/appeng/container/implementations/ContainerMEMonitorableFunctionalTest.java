package appeng.container.implementations;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import appeng.api.config.CraftingAllow;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingCPUListener;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.storage.data.IAEStack;

@NullMarked
public class ContainerMEMonitorableFunctionalTest {

    private static final AEItemKey STICK = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey DIAMOND = AEItemKey.of(new ItemStack(Items.diamond));

    @Test
    public void unpinningIgnoresUnrelatedBusyCpuAndResetsOnlyMatchingOutput() {
        FakeCpu matchingIdleCpu = new FakeCpu(STICK.toAEStack(1), false);
        FakeCpu unrelatedBusyCpu = new FakeCpu(DIAMOND.toAEStack(1), true);

        assertTrue(
                ContainerMEMonitorable
                        .resetFinalOutputForUnpinnedKey(Arrays.asList(matchingIdleCpu, unrelatedBusyCpu), STICK));
        assertTrue(matchingIdleCpu.reset);
        assertFalse(unrelatedBusyCpu.reset);
    }

    @Test
    public void unpinningMatchingBusyCpuStopsBeforeLaterIdleCpu() {
        FakeCpu matchingIdleCpu = new FakeCpu(STICK.toAEStack(1), false);
        FakeCpu matchingBusyCpu = new FakeCpu(STICK.toAEStack(1), true);

        assertFalse(
                ContainerMEMonitorable
                        .resetFinalOutputForUnpinnedKey(Arrays.asList(matchingBusyCpu, matchingIdleCpu), STICK));
        assertFalse(matchingIdleCpu.reset);
        assertFalse(matchingBusyCpu.reset);
    }

    @Test
    public void unpinningPreservesImmediateResetBeforeMatchingBusyCpu() {
        FakeCpu matchingIdleCpu = new FakeCpu(STICK.toAEStack(1), false);
        FakeCpu matchingBusyCpu = new FakeCpu(STICK.toAEStack(1), true);

        assertFalse(
                ContainerMEMonitorable
                        .resetFinalOutputForUnpinnedKey(Arrays.asList(matchingIdleCpu, matchingBusyCpu), STICK));
        assertTrue(matchingIdleCpu.reset);
        assertFalse(matchingBusyCpu.reset);
    }

    @Test
    public void unpinningIgnoresOnlyNonplayerCpu() {
        FakeCpu onlyNonplayerCpu = new FakeCpu(STICK.toAEStack(1), false);
        onlyNonplayerCpu.mode = CraftingAllow.ONLY_NONPLAYER;

        assertTrue(
                ContainerMEMonitorable
                        .resetFinalOutputForUnpinnedKey(Collections.singletonList(onlyNonplayerCpu), STICK));
        assertFalse(onlyNonplayerCpu.reset);
    }

    private static final class FakeCpu implements ICraftingCPU {

        private final IAEStack<?> output;
        private final boolean busy;
        private CraftingAllow mode = CraftingAllow.ALLOW_ALL;
        private boolean reset;

        private FakeCpu(IAEStack<?> output, boolean busy) {
            this.output = output;
            this.busy = busy;
        }

        @Override
        public boolean isBusy() {
            return this.busy;
        }

        @Override
        public BaseActionSource getActionSource() {
            return new BaseActionSource();
        }

        @Override
        public void addListener(ICraftingCPUListener listener) {}

        @Override
        public void removeListener(ICraftingCPUListener listener) {}

        @Override
        public long getAvailableStorage() {
            return 0;
        }

        @Override
        public int getCoProcessors() {
            return 0;
        }

        @Override
        public String getName() {
            return "";
        }

        @Override
        public IAEStack<?> getFinalMultiOutput() {
            return this.output;
        }

        @Override
        public CraftingAllow getCraftingAllowMode() {
            return this.mode;
        }

        @Override
        public void resetFinalOutput() {
            this.reset = true;
        }
    }
}
