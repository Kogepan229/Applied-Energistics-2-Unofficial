package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.FuzzyMode;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.StorageChangeSink;
import appeng.me.storage.ExternalItemStorage;
import appeng.util.InventoryAdaptor;
import appeng.util.inv.AdaptorIInventory;
import appeng.util.inv.IInventoryDestination;
import appeng.util.inv.ItemSlot;

@NullMarked
public class ExternalItemStorageFunctionalTest {

    private static final AEItemKey STICK = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey DIAMOND = AEItemKey.of(new ItemStack(Items.diamond));

    @Test
    public void standaloneInsertSimulationDoesNotMutateInventoryOrReserveNextOperation() {
        InventoryBasic inventory = new InventoryBasic("external", true, 1);
        ExternalItemStorage storage = new ExternalItemStorage(new AdaptorIInventory(inventory));
        BaseActionSource source = new BaseActionSource();

        assertEquals(64, storage.simulateInsert(STICK, 80, source));
        assertEquals(64, storage.simulateInsert(STICK, 80, source));
        assertNull(inventory.getStackInSlot(0));
        assertEquals(64, storage.insert(STICK, 80, source));
        assertEquals(64, inventory.getStackInSlot(0).stackSize);
        assertEquals(0, storage.simulateInsert(STICK, 1, source));
    }

    @Test
    public void removesSlotZeroWhenAdaptorBecomesEmpty() {
        MutableInventoryAdaptor adaptor = new MutableInventoryAdaptor();
        ExternalItemStorage storage = new ExternalItemStorage(adaptor);
        CountingChangeSink sink = new CountingChangeSink();
        storage.setChangeSink(sink);

        adaptor.setSlots(slot(0, new ItemStack(Items.stick, 3)));
        assertEquals(TickRateModulation.URGENT, storage.onTick());
        assertKeyNotifications(sink, STICK, 1);
        assertAvailable(storage, STICK, 3);

        adaptor.setSlots();
        sink.clear();
        assertEquals(TickRateModulation.URGENT, storage.onTick());
        assertKeyNotifications(sink, STICK, 1);
        assertAvailable(storage, STICK, 0);

        sink.clear();
        assertEquals(TickRateModulation.SLOWER, storage.onTick());
        assertKeyNotifications(sink, STICK, 0);
    }

    @Test
    public void removesUnobservedNonContiguousSlots() {
        MutableInventoryAdaptor adaptor = new MutableInventoryAdaptor();
        ExternalItemStorage storage = new ExternalItemStorage(adaptor);
        CountingChangeSink sink = new CountingChangeSink();
        storage.setChangeSink(sink);

        adaptor.setSlots(slot(0, new ItemStack(Items.stick, 3)), slot(2, new ItemStack(Items.diamond, 5)));
        assertEquals(TickRateModulation.URGENT, storage.onTick());
        assertKeyNotifications(sink, STICK, 1);
        assertKeyNotifications(sink, DIAMOND, 1);
        assertAvailable(storage, STICK, 3);
        assertAvailable(storage, DIAMOND, 5);

        adaptor.setSlots(slot(2, new ItemStack(Items.diamond, 5)));
        sink.clear();
        assertEquals(TickRateModulation.URGENT, storage.onTick());
        assertKeyNotifications(sink, STICK, 1);
        assertKeyNotifications(sink, DIAMOND, 0);
        assertAvailable(storage, STICK, 0);
        assertAvailable(storage, DIAMOND, 5);

        sink.clear();
        assertEquals(TickRateModulation.SLOWER, storage.onTick());
    }

    @Test
    public void movingSameKeyBetweenSlotsReportsNoChange() {
        MutableInventoryAdaptor adaptor = new MutableInventoryAdaptor();
        ExternalItemStorage storage = new ExternalItemStorage(adaptor);
        CountingChangeSink sink = new CountingChangeSink();
        storage.setChangeSink(sink);

        adaptor.setSlots(slot(0, new ItemStack(Items.stick, 3)));
        assertEquals(TickRateModulation.URGENT, storage.onTick());

        adaptor.setSlots(slot(2, new ItemStack(Items.stick, 3)));
        sink.clear();
        assertEquals(TickRateModulation.SLOWER, storage.onTick());
        assertKeyNotifications(sink, STICK, 0);
        assertAvailable(storage, STICK, 3);
    }

    @Test
    public void debugFreshScanReadsCurrentAdaptorContents() {
        MutableInventoryAdaptor adaptor = new MutableInventoryAdaptor();
        ExternalItemStorage storage = new ExternalItemStorage(adaptor);
        KeyCounter available = new KeyCounter();

        adaptor.setSlots(slot(0, new ItemStack(Items.stick, 3)), slot(2, new ItemStack(Items.diamond, 5)));

        storage.debugCollectFreshAvailableStacks(available);

        assertEquals(3, available.get(STICK));
        assertEquals(5, available.get(DIAMOND));
    }

    private static void assertAvailable(ExternalItemStorage storage, AEItemKey key, long amount) {
        KeyCounter available = new KeyCounter();
        storage.visitAmounts(available::add);
        assertEquals(amount, available.get(key));
    }

    private static void assertKeyNotifications(CountingChangeSink sink, AEKey key, long amount) {
        assertEquals(amount, sink.keyNotifications.get(key));
    }

    private static SlotSnapshot slot(int slot, ItemStack stack) {
        return new SlotSnapshot(slot, stack);
    }

    private static final class MutableInventoryAdaptor extends InventoryAdaptor {

        private List<SlotSnapshot> slots = Collections.emptyList();

        private void setSlots(SlotSnapshot... slots) {
            this.slots = Arrays.asList(slots);
        }

        @Override
        public Iterator<ItemSlot> iterator() {
            return new Iterator<>() {

                private final ItemSlot slot = new ItemSlot();
                private final Iterator<SlotSnapshot> snapshots = MutableInventoryAdaptor.this.slots.iterator();

                @Override
                public boolean hasNext() {
                    return this.snapshots.hasNext();
                }

                @Override
                public ItemSlot next() {
                    SlotSnapshot snapshot = this.snapshots.next();
                    this.slot.setSlot(snapshot.slot);
                    this.slot.setExtractable(true);
                    this.slot.setItemStack(snapshot.stack.copy());
                    return this.slot;
                }
            };
        }

        @Override
        public @Nullable ItemStack removeItems(int amount, ItemStack filter, IInventoryDestination destination) {
            return null;
        }

        @Override
        public @Nullable ItemStack simulateRemove(int amount, ItemStack filter, IInventoryDestination destination) {
            return null;
        }

        @Override
        public @Nullable ItemStack removeSimilarItems(int amount, ItemStack filter, FuzzyMode fuzzyMode,
                IInventoryDestination destination) {
            return null;
        }

        @Override
        public @Nullable ItemStack simulateSimilarRemove(int amount, ItemStack filter, FuzzyMode fuzzyMode,
                IInventoryDestination destination) {
            return null;
        }

        @Override
        public @Nullable ItemStack addItems(ItemStack toBeAdded) {
            return toBeAdded;
        }

        @Override
        public @Nullable ItemStack simulateAdd(ItemStack toBeSimulated) {
            return toBeSimulated;
        }

        @Override
        public boolean containsItems() {
            return !this.slots.isEmpty();
        }
    }

    private static final class SlotSnapshot {

        private final int slot;
        private final ItemStack stack;

        private SlotSnapshot(int slot, ItemStack stack) {
            this.slot = slot;
            this.stack = stack;
        }
    }

    private static final class CountingChangeSink implements StorageChangeSink {

        private final KeyCounter keyNotifications = new KeyCounter();

        @Override
        public void recordDirtyKey(AEKey key) {
            this.keyNotifications.add(key, 1);
        }

        @Override
        public void recordFullDirty() {}

        private void clear() {
            this.keyNotifications.clear();
        }
    }
}
