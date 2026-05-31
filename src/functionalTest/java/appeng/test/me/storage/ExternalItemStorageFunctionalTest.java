package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.FuzzyMode;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.KeyCounter;
import appeng.me.storage.ExternalItemStorage;
import appeng.util.InventoryAdaptor;
import appeng.util.inv.IInventoryDestination;
import appeng.util.inv.ItemSlot;

@NullMarked
public class ExternalItemStorageFunctionalTest {

    private static final AEItemKey STICK = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey DIAMOND = AEItemKey.of(new ItemStack(Items.diamond));

    @Test
    public void removesSlotZeroWhenAdaptorBecomesEmpty() {
        MutableInventoryAdaptor adaptor = new MutableInventoryAdaptor();
        ExternalItemStorage storage = new ExternalItemStorage(adaptor);

        adaptor.setSlots(slot(0, new ItemStack(Items.stick, 3)));
        assertEquals(TickRateModulation.URGENT, storage.onTick());
        assertAvailable(storage, STICK, 3);

        adaptor.setSlots();
        assertEquals(TickRateModulation.URGENT, storage.onTick());
        assertAvailable(storage, STICK, 0);

        assertEquals(TickRateModulation.SLOWER, storage.onTick());
    }

    @Test
    public void removesUnobservedNonContiguousSlots() {
        MutableInventoryAdaptor adaptor = new MutableInventoryAdaptor();
        ExternalItemStorage storage = new ExternalItemStorage(adaptor);

        adaptor.setSlots(slot(0, new ItemStack(Items.stick, 3)), slot(2, new ItemStack(Items.diamond, 5)));
        assertEquals(TickRateModulation.URGENT, storage.onTick());
        assertAvailable(storage, STICK, 3);
        assertAvailable(storage, DIAMOND, 5);

        adaptor.setSlots(slot(2, new ItemStack(Items.diamond, 5)));
        assertEquals(TickRateModulation.URGENT, storage.onTick());
        assertAvailable(storage, STICK, 0);
        assertAvailable(storage, DIAMOND, 5);

        assertEquals(TickRateModulation.SLOWER, storage.onTick());
    }

    private static void assertAvailable(ExternalItemStorage storage, AEItemKey key, long amount) {
        KeyCounter available = new KeyCounter();
        storage.getAvailableStacks(available);
        assertEquals(amount, available.get(key));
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
}
