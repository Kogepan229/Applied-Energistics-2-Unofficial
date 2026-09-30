package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.KeyTypeFilteredStorage;
import appeng.api.storage.KeyTypeStorageView;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;

@NullMarked
public class KeyTypeStorageViewFunctionalTest {

    private static final BaseActionSource SOURCE = new BaseActionSource();
    private static final AEKey ITEM = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEKey FLUID = AEFluidKey.of(new FluidStack(FluidRegistry.WATER, 1));

    @Test
    void compositeViewSelectsEachTypeAndTracksProviderChanges() {
        var first = new Inventory();
        var second = new Inventory();
        first.insert(ITEM, 10, SOURCE);
        first.insert(FLUID, 999, SOURCE);
        second.insert(FLUID, 20, SOURCE);
        var selected = new AtomicReference<MEStorage>(second);
        MEStorage view = new KeyTypeStorageView(
                type -> type == AEKeyType.items() ? first : type == AEKeyType.fluids() ? selected.get() : null,
                new ChatComponentText("Combined"));
        assertFalse(view instanceof MountableStorage);
        assertEquals(10, view.readAmount(ITEM));
        assertEquals(20, view.copySnapshot().getAmount(FLUID));
        assertEquals(7, view.simulateExtract(FLUID, 7, SOURCE));
        assertEquals(20, second.readAmount(FLUID));
        assertEquals(7, view.extract(FLUID, 7, SOURCE));
        assertEquals(13, second.readAmount(FLUID));
        assertEquals(3, view.insert(ITEM, 3, SOURCE));
        assertEquals(13, first.readAmount(ITEM));
        selected.set(first);
        assertEquals(999, view.readAmount(FLUID));
        assertEquals(999, view.copySnapshot().getAmount(FLUID));
        assertTrue(view.isPreferredStorageFor(FLUID, SOURCE));
        assertTrue(view.canExtract(FLUID, SOURCE));
    }

    @Test
    void singleTypeFilterAppliesToReadsTransfersAndRoutingQueries() {
        var storage = new Inventory();
        storage.insert(ITEM, 10, SOURCE);
        storage.insert(FLUID, 20, SOURCE);
        MEStorage view = new KeyTypeFilteredStorage(storage, AEKeyType.fluids());
        assertFalse(view instanceof MountableStorage);
        assertEquals(0, view.readAmount(ITEM));
        assertEquals(0, view.copySnapshot().getAmount(ITEM));
        assertEquals(20, view.copySnapshot().getAmount(FLUID));
        assertFalse(view.canExtract(ITEM, SOURCE));
        assertFalse(view.isPreferredStorageFor(ITEM, SOURCE));
        assertTrue(view.canExtract(FLUID, SOURCE));
        assertTrue(view.isPreferredStorageFor(FLUID, SOURCE));
        assertEquals(0, view.insert(ITEM, 5, SOURCE));
        assertEquals(0, view.extract(ITEM, 5, SOURCE));
        assertEquals(0, view.simulateInsert(ITEM, 5, SOURCE));
        assertEquals(0, view.simulateExtract(ITEM, 5, SOURCE));
        assertEquals(10, storage.readAmount(ITEM));
        assertEquals(5, view.simulateInsert(FLUID, 5, SOURCE));
        assertEquals(5, view.simulateExtract(FLUID, 5, SOURCE));
        assertEquals(20, storage.readAmount(FLUID));
        assertEquals(5, view.insert(FLUID, 5, SOURCE));
        assertEquals(7, view.extract(FLUID, 7, SOURCE));
        assertEquals(18, storage.readAmount(FLUID));
    }

    @Test
    void unsupportedTypeIsEmptyForEveryOperation() {
        var view = new KeyTypeStorageView(type -> null, new ChatComponentText("Empty"));
        assertEquals(0, view.readAmount(ITEM));
        assertEquals(0, view.insert(ITEM, 5, SOURCE));
        assertEquals(0, view.extract(ITEM, 5, SOURCE));
        assertEquals(0, view.simulateInsert(ITEM, 5, SOURCE));
        assertEquals(0, view.simulateExtract(ITEM, 5, SOURCE));
        assertFalse(view.canExtract(ITEM, SOURCE));
        assertFalse(view.isPreferredStorageFor(ITEM, SOURCE));
        view.visitAmounts(
                (appeng.api.storage.AmountConsumer) (key, amount) -> fail("Empty view must not emit contents"));
    }

    @Test
    void cancellationStopsEnumerationBeforeResolvingAnotherType() {
        var storage = new Inventory();
        storage.insert(ITEM, 1, SOURCE);
        storage.insert(FLUID, 1, SOURCE);
        int[] visited = { 0 };
        var view = new KeyTypeStorageView(type -> {
            assertEquals(0, visited[0], "Cancellation must stop further provider calls");
            return storage;
        }, new ChatComponentText("Cancellation"));
        view.visitAmounts((key, amount) -> {
            visited[0]++;
            return false;
        });
        assertEquals(1, visited[0]);
    }

    private static final class Inventory implements MEStorage {

        private final Map<AEKey, Long> amounts = new HashMap<>();

        @Override
        public long readAmount(AEKey key) {
            return amounts.getOrDefault(key, 0L);
        }

        @Override
        public void visitAmounts(AmountVisitor visitor) {
            for (var entry : amounts.entrySet()) {
                if (entry.getValue() > 0 && !visitor.visit(entry.getKey(), entry.getValue())) return;
            }
        }

        @Override
        public long insert(AEKey key, long amount, BaseActionSource source) {
            amounts.merge(key, amount, Long::sum);
            return amount;
        }

        @Override
        public long extract(AEKey key, long amount, BaseActionSource source) {
            long extracted = simulateExtract(key, amount, source);
            amounts.put(key, readAmount(key) - extracted);
            return extracted;
        }

        @Override
        public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
            return amount;
        }

        @Override
        public long simulateExtract(AEKey key, long amount, BaseActionSource source) {
            return Math.min(amount, readAmount(key));
        }

        @Override
        public boolean isPreferredStorageFor(AEKey key, BaseActionSource source) {
            return true;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Inventory");
        }
    }
}
