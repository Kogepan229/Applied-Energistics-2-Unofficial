package appeng.tile.storage;

import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.data.IAEStackType;

@NullMarked
public class TileChestFunctionalTest {

    private static final AEItemKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final BaseActionSource SOURCE = new BaseActionSource();

    @Test
    public void realCellInsertionPreservesProbeIndependenceAndNotifiesOnce() throws Exception {
        TileChest chest = chestWithCell(0);
        assertSame(chest.getStorageCell(ITEM_STACK_TYPE), chest.getStorageCell());
        MountableStorage monitor = (MountableStorage) chest.getInventory();
        CountingChangeSink sink = new CountingChangeSink();
        monitor.setChangeSink(sink);

        long capacity = monitor.simulateInsert(KEY, Long.MAX_VALUE, SOURCE);
        assertTrue(capacity > 0);
        assertEquals(1, monitor.simulateInsert(KEY, 1, SOURCE));
        assertEquals(0, monitor.readAmount(KEY));
        assertEquals(0, sink.dirtyKeys);

        assertEquals(4, monitor.insert(KEY, 4, SOURCE));
        assertEquals(4, chest.getStorage(ITEM_STACK_TYPE).readAmount(KEY));
        assertEquals(1, sink.dirtyKeys);
    }

    @Test
    public void realCellExtractionPreservesProbeIndependenceAndNotifiesOnce() throws Exception {
        TileChest chest = chestWithCell(4);
        MEStorage storage = chest.getStorage(ITEM_STACK_TYPE);
        CountingChangeSink sink = new CountingChangeSink();
        ((MountableStorage) chest.getInventory()).setChangeSink(sink);

        assertEquals(3, storage.simulateExtract(KEY, 3, SOURCE));
        assertEquals(3, storage.simulateExtract(KEY, 3, SOURCE));
        assertEquals(4, storage.readAmount(KEY));
        assertEquals(0, sink.dirtyKeys);

        assertEquals(3, storage.extract(KEY, 3, SOURCE));
        assertEquals(1, storage.readAmount(KEY));
        assertEquals(1, sink.dirtyKeys);
    }

    private static TileChest chestWithCell(long amount) {
        ItemStack cell = AEApi.instance().definitions().items().cell1k().maybeStack(1).get();
        if (amount > 0) {
            var storage = AEApi.instance().registries().cell().getCellInventory(cell, null, ITEM_STACK_TYPE);
            assertEquals(amount, storage.insert(KEY, amount, SOURCE));
        }
        TileChest chest = new TileChest() {

            @Override
            public void saveChanges(IMEInventory cellInventory) {
                // This fixture has no world chunk to mark dirty; use the real cell and chest storage path.
            }
        };
        chest.getInternalInventory().setInventorySlotContents(1, cell);
        return chest;
    }

    @Test
    public void monitorableInventoryIsStableMountableStorage() {
        TestTileChest chest = new TestTileChest(new MutableStorage());
        MEStorage first = chest.getInventory();
        MEStorage second = chest.getInventory();

        assertSame(first, second);
        assertTrue(first instanceof MountableStorage);
    }

    @Test
    public void monitorableInventoryReportsChangedKeysForMutations() {
        MutableStorage backingStorage = new MutableStorage();
        MountableStorage storage = (MountableStorage) new TestTileChest(backingStorage).getInventory();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setChangeSink(sink);

        assertEquals(4, storage.insert(KEY, 4, SOURCE));
        assertEquals(1, storage.extract(KEY, 1, SOURCE));

        assertEquals(3, backingStorage.amount);
        assertEquals(2, sink.dirtyKeys);
        assertEquals(0, sink.fullDirty);
    }

    @Test
    public void monitorableInventoryReportsFullDirtyForCellReplacement() {
        TestTileChest chest = new TestTileChest(new MutableStorage());
        MountableStorage storage = (MountableStorage) chest.getInventory();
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
        assertNull(chest.getStorageCell());
    }

    private static final class TestTileChest extends TileChest {

        private final MEStorage storage;

        private TestTileChest(MEStorage storage) {
            this.storage = storage;
        }

        @Override
        public MEStorage getStorage(IAEStackType<?> type) {
            return type == ITEM_STACK_TYPE ? this.storage : null;
        }
    }

    private static final class MutableStorage implements MountableStorage {

        private long amount;

        @Override
        public long insert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (mode == Actionable.MODULATE) {
                this.amount += amount;
            }
            return amount;
        }

        @Override
        public long extract(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateExtract(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long extractInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            long extracted = Math.min(this.amount, amount);
            if (mode == Actionable.MODULATE) {
                this.amount -= extracted;
            }
            return extracted;
        }

        @Override
        public long readAmount(AEKey key) {
            return this.amount;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            if (this.amount > 0) {
                if (!out.visit(KEY, this.amount)) return;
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

        private int dirtyKeys;
        private int fullDirty;

        @Override
        public void recordDirtyKey(AEKey key) {
            this.dirtyKeys++;
        }

        @Override
        public void recordFullDirty() {
            this.fullDirty++;
        }
    }
}
