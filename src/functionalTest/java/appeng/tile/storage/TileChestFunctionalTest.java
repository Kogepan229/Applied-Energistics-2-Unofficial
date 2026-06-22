package appeng.tile.storage;

import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.ObservableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.data.IAEStackType;

@NullMarked
public class TileChestFunctionalTest {

    private static final AEItemKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final BaseActionSource SOURCE = new BaseActionSource();

    @Test
    public void monitorableInventoryIsStableObservableStorage() {
        TestTileChest chest = new TestTileChest(new MutableStorage());
        AmountIndexedStorage first = chest.getInventory();
        AmountIndexedStorage second = chest.getInventory();

        assertSame(first, second);
        assertTrue(first instanceof ObservableStorage);
    }

    @Test
    public void monitorableInventoryReportsExactDeltasForMutations() {
        MutableStorage backingStorage = new MutableStorage();
        ObservableStorage storage = (ObservableStorage) new TestTileChest(backingStorage).getInventory();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setChangeSink(sink);

        assertEquals(4, storage.insert(KEY, 4, Actionable.MODULATE, SOURCE));
        assertEquals(1, storage.extract(KEY, 1, Actionable.MODULATE, SOURCE));

        assertEquals(3, backingStorage.amount);
        assertEquals(3, sink.exactDelta);
        assertEquals(0, sink.fullDirty);
    }

    @Test
    public void monitorableInventoryReportsFullDirtyForCellReplacement() {
        TestTileChest chest = new TestTileChest(new MutableStorage());
        ObservableStorage storage = (ObservableStorage) chest.getInventory();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setChangeSink(sink);

        chest.invalidateCellCache();

        assertEquals(1, sink.fullDirty);
    }

    @Test
    public void emptyChestHasNoStorageForRequestedType() {
        TileChest chest = new TileChest();

        assertThrows(Exception.class, () -> chest.getStorage(ITEM_STACK_TYPE));
        assertThrows(Exception.class, () -> chest.getStorageCell(ITEM_STACK_TYPE));
    }

    private static final class TestTileChest extends TileChest {

        private final AmountIndexedStorage storage;

        private TestTileChest(AmountIndexedStorage storage) {
            this.storage = storage;
        }

        @Override
        public AmountIndexedStorage getStorage(IAEStackType<?> type) {
            return type == ITEM_STACK_TYPE ? this.storage : null;
        }
    }

    private static final class MutableStorage implements ObservableStorage {

        private long amount;

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (mode == Actionable.MODULATE) {
                this.amount += amount;
            }
            return amount;
        }

        @Override
        public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            long extracted = Math.min(this.amount, amount);
            if (mode == Actionable.MODULATE) {
                this.amount -= extracted;
            }
            return extracted;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return this.amount;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            if (this.amount > 0) {
                out.add(KEY, this.amount);
            }
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {}

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Mutable Storage");
        }
    }

    private static final class CountingChangeSink implements StorageChangeSink {

        private long exactDelta;
        private int fullDirty;

        @Override
        public void recordExactDelta(AEKey key, long delta) {
            this.exactDelta += delta;
        }

        @Override
        public void recordDirtyKey(AEKey key) {}

        @Override
        public void recordFullDirty() {
            this.fullDirty++;
        }
    }
}
