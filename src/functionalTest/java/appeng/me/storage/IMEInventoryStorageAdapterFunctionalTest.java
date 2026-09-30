package appeng.me.storage;

import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;
import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageChannel;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;

@NullMarked
public class IMEInventoryStorageAdapterFunctionalTest {

    private static final AEKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final BaseActionSource SOURCE = new BaseActionSource();

    @Test
    void insertProbesRemainIndependentWithoutMutatingOrNotifying() {
        LegacyInventory inventory = new LegacyInventory(0);
        IMEInventoryStorageAdapter storage = adapt(inventory);

        assertEquals(48, storage.simulateInsert(KEY, 48, SOURCE));
        assertEquals(48, storage.simulateInsert(KEY, 48, SOURCE));
        assertEquals(1, storage.simulateInsert(KEY, 1, SOURCE));

        assertEquals(0, inventory.amount);
        assertEquals(0, inventory.notifications);
        assertEquals(64, storage.simulateInsert(KEY, 64, SOURCE));

        assertEquals(64, storage.insert(KEY, 80, SOURCE));
        assertEquals(64, inventory.amount);
        assertEquals(1, inventory.notifications);
    }

    @Test
    void extractProbesRemainIndependentWithoutMutatingOrNotifying() {
        LegacyInventory inventory = new LegacyInventory(10);
        IMEInventoryStorageAdapter storage = adapt(inventory);

        assertEquals(8, storage.simulateExtract(KEY, 8, SOURCE));
        assertEquals(8, storage.simulateExtract(KEY, 8, SOURCE));
        assertEquals(1, storage.simulateExtract(KEY, 1, SOURCE));
        assertTrue(storage.canExtract(KEY, SOURCE));
        assertEquals(10, inventory.amount);
        assertEquals(0, inventory.notifications);
        assertEquals(10, storage.simulateExtract(KEY, 20, SOURCE));

        assertEquals(4, storage.extract(KEY, 4, SOURCE));
        assertEquals(6, inventory.amount);
        assertEquals(1, inventory.notifications);
    }

    private static IMEInventoryStorageAdapter adapt(LegacyInventory inventory) {
        IMEInventoryStorageAdapter storage = new IMEInventoryStorageAdapter(
                inventory,
                ITEM_STACK_TYPE,
                new ChatComponentText("Legacy inventory"));
        storage.setChangeSink(new StorageChangeSink() {

            @Override
            public void recordExactDelta(AEKey key, long delta) {
                inventory.notifications++;
            }

            @Override
            public void recordDirtyKey(AEKey key) {
                inventory.notifications++;
            }

            @Override
            public void recordFullDirty() {
                inventory.notifications++;
            }
        });
        return storage;
    }

    private static final class LegacyInventory implements IMEInventory<IAEItemStack> {

        private long amount;
        private int notifications;

        private LegacyInventory(long amount) {
            this.amount = amount;
        }

        @Override
        public @Nullable IAEItemStack injectItems(IAEItemStack input, Actionable mode, BaseActionSource source) {
            long inserted = Math.min(input.getStackSize(), 64 - amount);
            if (mode == Actionable.MODULATE) amount += inserted;
            return inserted == input.getStackSize() ? null : input.copy().setStackSize(input.getStackSize() - inserted);
        }

        @Override
        public @Nullable IAEItemStack extractItems(IAEItemStack request, Actionable mode, BaseActionSource source) {
            long extracted = Math.min(request.getStackSize(), amount);
            if (mode == Actionable.MODULATE) amount -= extracted;
            return extracted == 0 ? null : request.copy().setStackSize(extracted);
        }

        @Override
        public IItemList<IAEItemStack> getAvailableItems(IItemList<IAEItemStack> out, int iteration) {
            if (amount > 0) out.add((IAEItemStack) KEY.toAEStack(amount));
            return out;
        }

        @Override
        public StorageChannel getChannel() {
            return StorageChannel.ITEMS;
        }
    }
}
