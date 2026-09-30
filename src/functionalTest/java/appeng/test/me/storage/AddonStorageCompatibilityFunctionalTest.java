package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.glodblock.github.common.tile.TileFluidInterface;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.data.IAEItemStack;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;
import gregtech.common.inventory.AEInventory;
import thaumcraft.api.aspects.Aspect;
import thaumicenergistics.api.ThEApi;
import thaumicenergistics.common.inventory.EssentiaCellInventory;
import thaumicenergistics.common.storage.AEEssentiaKey;

public class AddonStorageCompatibilityFunctionalTest {

    private static final BaseActionSource SOURCE = new BaseActionSource();

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    @Test
    void essentiaCellRetainsSparseLegacySlotsAndAmountAlias() throws Exception {
        ItemStack stack = ThEApi.instance().items().EssentiaCell_1k.getStack();
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagCompound air = new NBTTagCompound();
        air.setString("AspectTag", Aspect.AIR.getTag());
        air.setLong("Amount", 100);
        air.setString("custom", "retained");
        NBTTagCompound fire = new NBTTagCompound();
        fire.setString("AspectTag", Aspect.FIRE.getTag());
        fire.setLong("Cnt", 50);
        tag.setTag("Essentia#2", air);
        tag.setTag("Essentia#7", fire);
        tag.setShort("et", (short) 2);
        tag.setLong("ec", 150);
        stack.setTagCompound(tag);
        NBTTagCompound original = (NBTTagCompound) tag.copy();
        EssentiaCellInventory cell = new EssentiaCellInventory(stack, null);
        assertEquals(original, tag);
        assertEquals(100, cell.readAmount(AEEssentiaKey.of(Aspect.AIR)));
        assertEquals(25, cell.extract(AEEssentiaKey.of(Aspect.AIR), 25, SOURCE));
        assertSame(air, tag.getCompoundTag("Essentia#2"));
        assertEquals(75, air.getLong("Amount"));
        assertEquals(75, air.getLong("Cnt"));
        assertEquals(75, cell.extract(AEEssentiaKey.of(Aspect.AIR), 75, SOURCE));
        assertSame(fire, tag.getCompoundTag("Essentia#2"));
        assertFalse(tag.hasKey("Essentia#7"));
        assertFalse(tag.hasKey("#0"));
        cell.insert(AEEssentiaKey.of(Aspect.WATER), 20, SOURCE);
        EssentiaCellInventory reloaded = new EssentiaCellInventory(stack, null);
        assertEquals(50, reloaded.readAmount(AEEssentiaKey.of(Aspect.FIRE)));
        assertEquals(20, reloaded.readAmount(AEEssentiaKey.of(Aspect.WATER)));
        assertEquals(70, tag.getLong("ec"));
    }

    @Test
    void unknownEssentiaPayloadStaysReadOnlyAndUntouched() throws Exception {
        ItemStack stack = ThEApi.instance().items().EssentiaCell_1k.getStack();
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagCompound unknown = new NBTTagCompound();
        unknown.setString("AspectTag", "missing-aspect-addon-fixture");
        unknown.setLong("Cnt", 100);
        tag.setTag("Essentia#0", unknown);
        tag.setShort("et", (short) 1);
        tag.setLong("ec", 100);
        stack.setTagCompound(tag);
        NBTTagCompound original = (NBTTagCompound) tag.copy();
        EssentiaCellInventory cell = new EssentiaCellInventory(stack, null);
        assertEquals(0, cell.insert(AEEssentiaKey.of(Aspect.AIR), 1, SOURCE));
        assertEquals(original, tag);
    }

    @Test
    void fluidInterfaceProbesRemainIndependentAndDirectMutationsReachBothRoots() throws Exception {
        var duality = new TileFluidInterface().getDualityFluid();
        MountableStorage source = duality.getStorage(AEKeyType.fluids(), SOURCE);
        assertNotNull(source);
        AEKey water = AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1));
        AEKey lava = AEFluidKey.of(new FluidStack(FluidRegistry.LAVA, 1));

        long capacity = source.simulateInsert(water, Long.MAX_VALUE, SOURCE);
        assertTrue(capacity > 0);
        assertEquals(1, source.simulateInsert(lava, 1, SOURCE));
        assertEquals(0, source.simulateExtract(water, Long.MAX_VALUE, SOURCE));
        assertEquals(capacity, source.simulateInsert(lava, Long.MAX_VALUE, SOURCE));
        assertEquals(0, source.readAmount(water));
        assertEquals(0, source.readAmount(lava));
        NetworkStorage first = new NetworkStorage(new MockGrid());
        NetworkStorage second = new NetworkStorage(new MockGrid());
        first.mount(source, StorageMountOptions.priority(0));
        second.mount(source, StorageMountOptions.priority(0));
        first.readAmount(water);
        second.readAmount(water);
        duality.getTanks().fill(0, new FluidStack(FluidRegistry.WATER, 100), true);
        assertEquals(100, first.readAmount(water));
        assertEquals(100, second.readAmount(water));
        first.close();
        duality.getTanks().fill(0, new FluidStack(FluidRegistry.WATER, 50), true);
        assertEquals(150, second.readAmount(water));
        assertEquals(100, source.simulateExtract(water, 100, SOURCE));
        assertEquals(150, source.readAmount(water));
        assertEquals(150, second.readAmount(water));
    }

    @Test
    void fluidCellCanBeFullyExtractedThroughTwoSubnetPathsAfterPoweredSimulation() throws Exception {
        var cell = new appeng.me.storage.FluidCellInventory(
                new ItemStack(com.glodblock.github.loader.ItemAndBlockHolder.CELL1K),
                null);
        AEKey water = AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1));
        assertEquals(10000, cell.insert(water, 10000, SOURCE));
        NetworkStorage subnet = new NetworkStorage(new MockGrid());
        NetworkStorage root = new NetworkStorage(new MockGrid());
        subnet.mount(cell, StorageMountOptions.priority(0));
        for (int i = 0; i < 2; i++) {
            var bus = new appeng.api.storage.StorageBusStorage();
            bus.setConnectedStorage(subnet.getStorageAccess());
            root.mount(bus, StorageMountOptions.builder().build());
        }
        var monitor = new appeng.me.storage.StorageMonitor(root);
        root.addChangeListener(monitor);
        try {
            assertEquals(10000, monitor.readAmount(water));
            assertEquals(10000, monitor.copySnapshot().getAmount(water));
            appeng.api.networking.energy.IEnergySource energy = (amount, mode, multiplier) -> amount;
            for (int i = 0; i < 2; i++) {
                assertEquals(
                        10000,
                        appeng.util.Platform.poweredExtraction(
                                energy,
                                monitor,
                                water,
                                Long.MAX_VALUE,
                                SOURCE,
                                Actionable.SIMULATE));
                assertEquals(10000, cell.readAmount(water));
            }
            assertEquals(
                    10000,
                    appeng.util.Platform
                            .poweredExtraction(energy, monitor, water, Long.MAX_VALUE, SOURCE, Actionable.MODULATE));
            assertEquals(0, cell.readAmount(water));
            assertEquals(0, monitor.readAmount(water));
        } finally {
            monitor.close();
        }
    }

    @Test
    void fluidSubnetMonitorsTrackRefillsAndPartialExtractions() throws Exception {
        var cell = new appeng.me.storage.FluidCellInventory(
                new ItemStack(com.glodblock.github.loader.ItemAndBlockHolder.CELL1K),
                null);
        AEKey water = AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1));
        NetworkStorage subnet = new NetworkStorage(new MockGrid());
        NetworkStorage root = new NetworkStorage(new MockGrid());
        subnet.mount(cell, StorageMountOptions.priority(0));
        var subMonitor = new appeng.me.storage.StorageMonitor(subnet);
        subnet.addChangeListener(subMonitor);
        for (int i = 0; i < 2; i++) {
            var bus = new appeng.api.storage.StorageBusStorage();
            bus.setConnectedStorage(subnet.getStorageAccess());
            root.mount(bus, StorageMountOptions.builder().build());
        }
        var monitor = new appeng.me.storage.StorageMonitor(root);
        root.addChangeListener(monitor);
        try {
            assertEquals(0, subMonitor.readAmount(water));
            assertEquals(0, monitor.copySnapshot().getAmount(water));
            for (int cycle = 0; cycle < 3; cycle++) {
                assertEquals(10000, monitor.insert(water, 10000, SOURCE));
                assertEquals(10000, monitor.copySnapshot().getAmount(water), "root refill " + cycle);
                assertEquals(10000, subMonitor.copySnapshot().getAmount(water), "subnet refill " + cycle);
                for (int remaining = 9000; remaining >= 0; remaining -= 1000) {
                    assertEquals(1000, monitor.simulateExtract(water, 1000, SOURCE));
                    assertEquals(1000, monitor.extract(water, 1000, SOURCE));
                    assertEquals(remaining, cell.readAmount(water), "cell remaining");
                    assertEquals(remaining, subnet.readAmount(water), "subnet remaining");
                    assertEquals(remaining, root.readAmount(water), "root remaining");
                    assertEquals(remaining, monitor.copySnapshot().getAmount(water), "root monitor remaining");
                    assertEquals(remaining, subMonitor.copySnapshot().getAmount(water), "subnet monitor remaining");
                    StorageUpdateCoordinator.publish();
                }
            }
        } finally {
            monitor.close();
            subMonitor.close();
        }
    }

    @Test
    void keyTypeViewDoesNotCountUnifiedFluidInventoryTwice() throws Exception {
        var cell = new appeng.me.storage.FluidCellInventory(
                new ItemStack(com.glodblock.github.loader.ItemAndBlockHolder.CELL1K),
                null);
        AEKey water = AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1));
        cell.insert(water, 10000, SOURCE);
        var adapter = new appeng.api.storage.KeyTypeStorageView(
                type -> type == AEKeyType.items() || type == AEKeyType.fluids() ? cell : null,
                new net.minecraft.util.ChatComponentText("Fluid Interface channels"));
        var monitor = new appeng.me.storage.StorageMonitor(adapter);
        try {
            long listed = monitor.copySnapshot().getAmount(water);
            long extracted = monitor.extract(water, listed, SOURCE);
            long remaining = monitor.readAmount(water);
            assertAll(
                    () -> assertEquals(10000, listed, "listed quantity"),
                    () -> assertEquals(listed, extracted, "extract full displayed quantity"),
                    () -> assertEquals(0, remaining, "no phantom remainder"));
        } finally {
            monitor.close();
        }
    }

    @Test
    void mainNetworkFluidCellsRemainExtractableAfterHalfIsRemoved() throws Exception {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        var monitor = new appeng.me.storage.StorageMonitor(network);
        network.addChangeListener(monitor);
        AEKey water = AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1));
        java.util.List<appeng.me.storage.FluidCellInventory> cells = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            var stack = new ItemStack(com.glodblock.github.loader.ItemAndBlockHolder.CELL1K);
            var seed = new appeng.me.storage.FluidCellInventory(stack, null);
            assertEquals(10000, seed.insert(water, 10000, SOURCE));
            var cell = new appeng.me.storage.FluidCellInventory(stack, null);
            cells.add(cell);
            network.mount(cell, StorageMountOptions.priority(i));
        }
        try {
            assertEquals(20000, monitor.copySnapshot().getAmount(water));
            assertEquals(10000, network.simulateExtract(water, 10000, SOURCE));
            assertEquals(10000, network.extract(water, 10000, SOURCE));
            assertEquals(10000, monitor.copySnapshot().getAmount(water));
            StorageUpdateCoordinator.publish();
            assertEquals(10000, network.simulateExtract(water, Long.MAX_VALUE, SOURCE));
            appeng.api.networking.energy.IEnergySource energy = (amount, mode, multiplier) -> amount;
            assertEquals(
                    10000,
                    appeng.util.Platform
                            .poweredExtraction(energy, network, water, Long.MAX_VALUE, SOURCE, Actionable.MODULATE));
            assertEquals(0, monitor.copySnapshot().getAmount(water));
            for (var cell : cells) assertEquals(0, cell.readAmount(water));
        } finally {
            monitor.close();
        }
    }

    @Test
    void singularityInitialNbtQuantityIsCountedOnceAndLaterInsertsRemainExtractable() throws Exception {
        AEKey water = AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1));
        long stored = 5_000_000_000L;
        for (boolean legacy : new boolean[] { true, false }) {
            var stack = new ItemStack(com.glodblock.github.loader.ItemAndBlockHolder.SINGULARITY_CELL);
            NBTTagCompound tag = new NBTTagCompound();
            NBTTagCompound payload = water.toNBT();
            if (legacy) payload.removeTag(AEKey.TYPE_FIELD);
            payload.setLong("Cnt", stored);
            tag.setTag("#0", payload);
            tag.setLong("@0", stored);
            tag.setShort("ft", (short) 1);
            tag.setLong("fc", stored);
            stack.setTagCompound(tag);
            var original = tag.copy();
            var cell = new appeng.me.storage.FluidCellInventory(stack, null);
            assertEquals(original, tag, "read must preserve saved NBT");
            NetworkStorage network = new NetworkStorage(new MockGrid());
            var monitor = new appeng.me.storage.StorageMonitor(network);
            network.addChangeListener(monitor);
            try {
                assertEquals(0, monitor.copySnapshot().getAmount(water));
                network.mount(cell, StorageMountOptions.priority(0));
                assertEquals(stored, cell.readAmount(water), "initial cell quantity");
                assertEquals(stored, monitor.copySnapshot().getAmount(water), "initial listing");
                assertEquals(stored / 2, network.extract(water, stored / 2, SOURCE));
                assertEquals(stored / 2, monitor.copySnapshot().getAmount(water), "half left");
                assertEquals(stored / 2, network.simulateExtract(water, Long.MAX_VALUE, SOURCE));
                assertEquals(stored / 2, network.extract(water, Long.MAX_VALUE, SOURCE));
                assertEquals(0, monitor.copySnapshot().getAmount(water));
                assertEquals(12345, network.insert(water, 12345, SOURCE));
                assertEquals(12345, monitor.copySnapshot().getAmount(water), "newly inserted quantity");
                assertEquals(12345, network.extract(water, Long.MAX_VALUE, SOURCE));
                assertEquals(0, monitor.copySnapshot().getAmount(water));
            } finally {
                monitor.close();
                network.close();
            }
        }
    }

    @Test
    void compressedInventoryProbesAreIndependentAndObserveRealMutation() {
        AEInventory inventory = new TestInventory();
        AEKey a = AEItemKey.of(new ItemStack(Items.stick));
        AEKey b = AEItemKey.of(new ItemStack(Items.apple));

        assertEquals(128, inventory.simulateInsert(a, 128, SOURCE));
        assertEquals(1, inventory.simulateInsert(b, 1, SOURCE));
        assertEquals(0, inventory.simulateExtract(a, 128, SOURCE));
        assertEquals(128, inventory.simulateInsert(b, 128, SOURCE));
        assertTrue(inventory.isEmpty());
        // Subsequent probes observe real mutations.
        inventory.insert(a, 10, SOURCE);
        assertEquals(10, inventory.simulateExtract(a, 20, SOURCE));
        assertEquals(10, inventory.readAmount(a));
    }

    @Test
    void compressedExtractionHonorsRequestedTotalAcrossSlots() {
        AEInventory inventory = new TestInventory();
        AEKey key = AEItemKey.of(new ItemStack(Items.stick));
        assertEquals(128, inventory.insert(key, 128, SOURCE));
        assertEquals(80, inventory.simulateExtract(key, 80, SOURCE));
        assertEquals(128, inventory.readAmount(key));
        assertEquals(80, inventory.extract(key, 80, SOURCE));
        assertEquals(48, inventory.readAmount(key));
    }

    @Test
    void compressedInventoryStickyQueriesMatchRealInsertionAcrossAliases() {
        for (boolean linkedSticky : new boolean[] { false, true }) {
            for (boolean simulate : new boolean[] { false, true }) {
                AEKey key = AEItemKey.of(new ItemStack(Items.stick));
                var inventory = new TestInventory();
                var fallback = new TestInventory();
                var root = new NetworkStorage(new MockGrid());
                var later = new NetworkStorage(new MockGrid());
                var bottom = new NetworkStorage(new MockGrid());
                try {
                    root.mount(inventory, StorageMountOptions.priority(1));
                    var bus = new appeng.api.storage.StorageBusStorage();
                    bus.setConnectedStorage(later.getStorageAccess());
                    root.mount(bus, StorageMountOptions.priority(0));
                    later.mount(fallback, StorageMountOptions.priority(0));
                    var sticky = new appeng.api.storage.StorageBusStorage();
                    if (linkedSticky) {
                        bottom.mount(inventory, StorageMountOptions.priority(0));
                        sticky.setConnectedStorage(bottom.getStorageAccess());
                        later.mount(sticky, StorageMountOptions.builder().sticky(true).build());
                    } else later.mount(inventory, StorageMountOptions.builder().sticky(true).build());
                    long accepted = simulate ? root.simulateInsert(key, 129, SOURCE) : root.insert(key, 129, SOURCE);
                    // A full inventory no longer prefers insertion; a subnet containing the key remains preferred.
                    assertEquals(linkedSticky ? 128 : 129, accepted);
                    assertEquals(simulate ? 0 : 128, inventory.readAmount(key));
                    assertEquals(simulate || linkedSticky ? 0 : 1, fallback.readAmount(key));
                } finally {
                    root.close();
                    later.close();
                    bottom.close();
                }
            }
        }
    }

    @Test
    void gtReadOnlyCellWrapperRejectsInsertionThroughTheNetworkToo() throws Exception {
        var inventory = new TestInventory();
        AEKey key = AEItemKey.of(new ItemStack(Items.stick));
        inventory.insert(key, 10, SOURCE);
        Class<?> wrapper = Class
                .forName("gregtech.common.tileentities.machines.outputme.base.MTEHatchOutputMEBase$ReadOnlyStorage");
        var constructor = wrapper.getDeclaredConstructor(appeng.api.storage.MEStorage.class);
        constructor.setAccessible(true);
        // Exercise the actual GT wrapper with a real GT inventory.
        MountableStorage storage = (MountableStorage) constructor.newInstance(inventory);
        NetworkStorage root = new NetworkStorage(new MockGrid());
        try {
            root.mount(storage, StorageMountOptions.priority(0));
            assertEquals(0, storage.insert(key, 5, SOURCE));
            assertEquals(0, storage.simulateInsert(key, 5, SOURCE));
            assertEquals(0, root.insert(key, 5, SOURCE));
            assertEquals(0, root.simulateInsert(key, 5, SOURCE));
            assertEquals(10, root.readAmount(key));
            assertEquals(4, root.simulateExtract(key, 4, SOURCE));
            assertEquals(4, root.extract(key, 4, SOURCE));
            assertEquals(6, inventory.readAmount(key));
        } finally {
            root.close();
        }
    }

    private static final class TestInventory extends AEInventory {

        TestInventory() {
            super(2);
        }

        @Override
        public long getAESlotLimit(int slot, IAEItemStack stack) {
            return 64;
        }

        @Override
        protected AEInventory copyImpl() {
            return new TestInventory();
        }

        @Override
        public BaseActionSource getActionSource() {
            return SOURCE;
        }
    }
}
