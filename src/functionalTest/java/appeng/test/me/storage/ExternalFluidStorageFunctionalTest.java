package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTankInfo;
import net.minecraftforge.fluids.IFluidHandler;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.StorageFilter;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.StorageChangeSink;
import appeng.me.storage.ExternalFluidStorage;

@NullMarked
public class ExternalFluidStorageFunctionalTest {

    private static final ForgeDirection SIDE = ForgeDirection.UP;
    private static final AEFluidKey WATER = fluidKey(FluidRegistry.WATER);
    private static final AEFluidKey LAVA = fluidKey(FluidRegistry.LAVA);

    @Test
    public void extractableOnlyChecksTheFluidFromEachTank() {
        ExternalFluidStorage storage = new ExternalFluidStorage(new SelectiveFluidHandler(), SIDE);
        KeyCounter available = new KeyCounter();

        storage.getAvailableStacks(available);

        assertEquals(1000, available.get(WATER));
        assertEquals(0, available.get(LAVA));
    }

    @Test
    public void unrestrictedModeShowsAllTanks() {
        ExternalFluidStorage storage = new ExternalFluidStorage(new SelectiveFluidHandler(), SIDE);
        storage.setMode(StorageFilter.NONE);
        KeyCounter available = new KeyCounter();

        storage.getAvailableStacks(available);

        assertEquals(1000, available.get(WATER));
        assertEquals(1000, available.get(LAVA));
    }

    @Test
    public void debugFreshScanReadsCurrentTankContents() {
        ExternalFluidStorage storage = new ExternalFluidStorage(new SelectiveFluidHandler(), SIDE);
        KeyCounter available = new KeyCounter();

        storage.debugCollectFreshAvailableStacks(available);

        assertEquals(1000, available.get(WATER));
        assertEquals(0, available.get(LAVA));
    }

    @Test
    public void tankAmountChangesReportExactDelta() {
        MutableFluidHandler handler = new MutableFluidHandler();
        ExternalFluidStorage storage = new ExternalFluidStorage(handler, SIDE);
        CountingChangeSink sink = new CountingChangeSink();

        handler.setTanks(new FluidStack(FluidRegistry.WATER, 1000));
        assertEquals(TickRateModulation.URGENT, storage.onTick(sink));
        assertDelta(sink, WATER, 1000);

        handler.setTanks(new FluidStack(FluidRegistry.WATER, 1500));
        sink.clear();
        assertEquals(TickRateModulation.URGENT, storage.onTick(sink));
        assertDelta(sink, WATER, 500);

        handler.setTanks(new FluidStack(FluidRegistry.WATER, 1500));
        sink.clear();
        assertEquals(TickRateModulation.SLOWER, storage.onTick(sink));
        assertDelta(sink, WATER, 0);
    }

    @Test
    public void tankFluidChangesReportRemovalAndAddition() {
        MutableFluidHandler handler = new MutableFluidHandler();
        ExternalFluidStorage storage = new ExternalFluidStorage(handler, SIDE);
        CountingChangeSink sink = new CountingChangeSink();

        handler.setTanks(new FluidStack(FluidRegistry.WATER, 1000));
        assertEquals(TickRateModulation.URGENT, storage.onTick(sink));

        handler.setTanks(new FluidStack(FluidRegistry.LAVA, 250));
        sink.clear();
        assertEquals(TickRateModulation.URGENT, storage.onTick(sink));
        assertDelta(sink, WATER, -1000);
        assertDelta(sink, LAVA, 250);
    }

    private static AEFluidKey fluidKey(Fluid fluid) {
        AEFluidKey key = AEFluidKey.of(new FluidStack(fluid, 1));
        assertNotNull(key);
        return key;
    }

    private static void assertDelta(CountingChangeSink sink, AEKey key, long amount) {
        assertEquals(amount, sink.exactDeltas.get(key));
    }

    private static final class SelectiveFluidHandler implements IFluidHandler {

        private final FluidStack water = new FluidStack(FluidRegistry.WATER, 1000);
        private final FluidStack lava = new FluidStack(FluidRegistry.LAVA, 1000);

        @Override
        public int fill(ForgeDirection from, FluidStack resource, boolean doFill) {
            return 0;
        }

        @Override
        public @Nullable FluidStack drain(ForgeDirection from, FluidStack resource, boolean doDrain) {
            if (resource == null || resource.getFluid() != FluidRegistry.WATER) {
                return null;
            }

            return new FluidStack(FluidRegistry.WATER, Math.min(this.water.amount, resource.amount));
        }

        @Override
        public @Nullable FluidStack drain(ForgeDirection from, int maxDrain, boolean doDrain) {
            return new FluidStack(FluidRegistry.WATER, Math.min(this.water.amount, maxDrain));
        }

        @Override
        public boolean canFill(ForgeDirection from, Fluid fluid) {
            return false;
        }

        @Override
        public boolean canDrain(ForgeDirection from, Fluid fluid) {
            return fluid == FluidRegistry.WATER;
        }

        @Override
        public FluidTankInfo[] getTankInfo(ForgeDirection from) {
            return new FluidTankInfo[] { new FluidTankInfo(this.water.copy(), 1000),
                    new FluidTankInfo(this.lava.copy(), 1000) };
        }
    }

    private static final class MutableFluidHandler implements IFluidHandler {

        private FluidStack[] tanks = new FluidStack[0];

        private void setTanks(FluidStack... tanks) {
            this.tanks = tanks;
        }

        @Override
        public int fill(ForgeDirection from, FluidStack resource, boolean doFill) {
            return 0;
        }

        @Override
        public @Nullable FluidStack drain(ForgeDirection from, FluidStack resource, boolean doDrain) {
            return null;
        }

        @Override
        public @Nullable FluidStack drain(ForgeDirection from, int maxDrain, boolean doDrain) {
            return null;
        }

        @Override
        public boolean canFill(ForgeDirection from, Fluid fluid) {
            return false;
        }

        @Override
        public boolean canDrain(ForgeDirection from, Fluid fluid) {
            return true;
        }

        @Override
        public FluidTankInfo[] getTankInfo(ForgeDirection from) {
            FluidTankInfo[] info = new FluidTankInfo[this.tanks.length];
            for (int i = 0; i < this.tanks.length; i++) {
                info[i] = new FluidTankInfo(this.tanks[i].copy(), 10000);
            }
            return info;
        }
    }

    private static final class CountingChangeSink implements StorageChangeSink {

        private final KeyCounter exactDeltas = new KeyCounter();

        @Override
        public void recordExactDelta(AEKey key, long delta) {
            this.exactDeltas.add(key, delta);
        }

        @Override
        public void recordDirtyKey(AEKey key) {}

        @Override
        public void recordFullDirty() {}

        private void clear() {
            this.exactDeltas.clear();
        }
    }
}
