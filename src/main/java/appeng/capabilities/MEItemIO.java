package appeng.capabilities;

import java.util.Collection;
import java.util.OptionalInt;
import java.util.stream.IntStream;

import net.minecraft.item.ItemStack;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import com.gtnewhorizon.gtnhlib.capability.item.ItemIO;
import com.gtnewhorizon.gtnhlib.item.AbstractInventoryIterator;
import com.gtnewhorizon.gtnhlib.item.ImmutableItemStack;
import com.gtnewhorizon.gtnhlib.item.InventoryIterator;
import com.gtnewhorizon.gtnhlib.item.ItemStack2IntFunction;
import com.gtnewhorizon.gtnhlib.item.ItemStackPredicate;
import com.gtnewhorizon.gtnhlib.util.ItemUtil;

import appeng.api.config.Actionable;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.StorageCandidateQuery;
import appeng.api.storage.data.IAEItemStack;
import appeng.helpers.DualityInterface;
import appeng.me.GridAccessException;
import appeng.me.storage.StorageAmounts;
import appeng.parts.misc.PartInterface;
import appeng.tile.misc.TileInterface;
import appeng.util.Platform;
import appeng.util.item.ImmutableAEItemStackWrapper;

public class MEItemIO implements ItemIO {

    private final DualityInterface duality;
    private final IEnergyGrid energyGrid;
    private final AmountIndexedStorage storage;

    private int[] allowedSourceSlots, allowedSinkSlots;

    private static final int[] SLOTS = IntStream.range(0, 9).toArray();

    public MEItemIO(TileInterface iface) throws GridAccessException {
        this.energyGrid = iface.getProxy().getGrid().getCache(IEnergyGrid.class);
        this.storage = iface.getProxy().getGrid().<IStorageGrid>getCache(IStorageGrid.class).getInventory();

        this.duality = iface.getInterfaceDuality();
    }

    public MEItemIO(PartInterface iface) throws GridAccessException {
        this.energyGrid = iface.getProxy().getGrid().getCache(IEnergyGrid.class);
        this.storage = iface.getProxy().getGrid().<IStorageGrid>getCache(IStorageGrid.class).getInventory();

        this.duality = iface.getInterfaceDuality();
    }

    @Override
    public @NotNull InventoryIterator sourceIterator() {
        return getInventoryIterator(allowedSourceSlots);
    }

    @Override
    public @NotNull InventoryIterator sinkIterator() {
        return getInventoryIterator(allowedSinkSlots);
    }

    @Override
    public void setAllowedSourceSlots(int[] allowedSourceSlots) {
        this.allowedSourceSlots = allowedSourceSlots;
    }

    @Override
    public void setAllowedSinkSlots(int @Nullable [] slots) {
        this.allowedSinkSlots = slots;
    }

    @Override
    public @Nullable ItemStack pull(@Nullable ItemStackPredicate filter, @Nullable ItemStack2IntFunction amount) {
        InventoryIterator iter = sourceIterator();

        while (iter.hasNext()) {
            ImmutableItemStack stack = iter.next();

            if (stack == null || stack.isEmpty()) continue;

            if (filter == null || filter.test(stack)) {
                int toExtract = amount == null ? stack.getStackSize() : amount.apply(stack);

                return iter.extract(toExtract, false);
            }
        }

        return null;
    }

    @Override
    public int store(ImmutableItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;

        if (!duality.getProxy().isActive()) return stack.getStackSize();

        AEItemKey key = AEItemKey.of(stack.toStack());
        if (key == null) return stack.getStackSize();

        long inserted = storage.insert(key, stack.getStackSize(), Actionable.MODULATE, duality.getActionSource());
        return Platform.longToInt(stack.getStackSize() - inserted);
    }

    @Override
    public OptionalInt getStoredItemsInSink(@Nullable ItemStackPredicate filter) {
        if (!duality.getProxy().isActive()) return OptionalInt.empty();

        if (filter == null) {
            long[] sum = { 0 };
            StorageAmounts.forEachStoredCandidate(
                    storage,
                    StorageCandidateQuery.filter(key -> key instanceof AEItemKey),
                    (key, amount) -> {
                        sum[0] += amount;
                        return true;
                    });

            return sum[0] == 0 ? ZERO : OptionalInt.of(Platform.longToInt(sum[0]));
        }

        Collection<ItemStack> stacks = filter.getStacks();

        long sum = 0;

        ImmutableAEItemStackWrapper wrapper = new ImmutableAEItemStackWrapper();

        if (stacks != null) {
            for (ItemStack stack : stacks) {
                AEItemKey key = AEItemKey.of(stack);
                if (key == null) continue;

                long amount = StorageAmounts.getStoredAmount(storage, key);
                IAEItemStack available = amount <= 0 ? null : key.toAEStack(amount);

                if (available != null && filter.test(wrapper.set(available))) {
                    sum += available.getStackSize();
                }
            }
        } else {
            long[] filteredSum = { sum };
            StorageAmounts.forEachStoredCandidate(
                    storage,
                    StorageCandidateQuery.filter(key -> key instanceof AEItemKey),
                    (key, amount) -> {
                        if (key instanceof AEItemKey itemKey) {
                            IAEItemStack stack = itemKey.toAEStack(amount);
                            if (filter.test(wrapper.set(stack))) {
                                filteredSum[0] += stack.getStackSize();
                            }
                        }
                        return true;
                    });
            sum = filteredSum[0];
        }

        return sum == 0 ? ZERO : OptionalInt.of(Platform.longToInt(sum));
    }

    private @NotNull InventoryIterator getInventoryIterator(int[] allowedSlots) {
        if (!duality.getProxy().isActive()) return InventoryIterator.EMPTY;

        return new MEInventoryIterator(allowedSlots);
    }

    private class MEInventoryIterator extends AbstractInventoryIterator {

        public MEInventoryIterator(int[] allowedSlots) {
            super(MEItemIO.SLOTS, allowedSlots);
        }

        @Override
        protected ItemStack getStackInSlot(int slot) {
            IAEItemStack config = duality.getConfig().getAEStackInSlot(slot);
            ItemStack stored = duality.getStorage().getStackInSlot(slot);

            if (config == null) return stored;

            final IAEItemStack blindCheck = config.copy().setStackSize(Integer.MAX_VALUE);
            AEKey key = blindCheck.getKey();
            IAEItemStack inMESystem = null;
            if (key != null) {
                long extracted = storage
                        .extract(key, blindCheck.getStackSize(), Actionable.SIMULATE, duality.getActionSource());
                if (extracted > 0 && key instanceof AEItemKey itemKey) {
                    inMESystem = itemKey.toAEStack(extracted);
                }
            }

            ItemStack output = null;
            long totalAmount = 0;
            boolean isStorageEmpty = ItemUtil.isStackEmpty(stored);

            if (!isStorageEmpty) {
                output = stored.splitStack(0);
                totalAmount = stored.stackSize;
            }

            if (inMESystem != null) {
                ItemStack inSystem = inMESystem.getItemStack();
                if (isStorageEmpty) {
                    output = inSystem;
                    totalAmount = inMESystem.getStackSize();
                } else if (ItemUtil.areStacksEqual(output, inSystem)) {
                    totalAmount += inMESystem.getStackSize();
                }
            }

            if (output != null) {
                output.stackSize = Platform.longToInt(totalAmount);
            }

            return output;
        }

        @Override
        public ItemStack extract(int amount, boolean force) {
            int slot = getCurrentSlot();
            IAEItemStack config = duality.getConfig().getAEStackInSlot(slot);
            ItemStack stored = duality.getStorage().getStackInSlot(slot);

            if (config == null) return stored;

            if (!ItemUtil.areStacksEqual(stored, config.getItemStack())) {
                return stored;
            }

            ItemStack result = config.getItemStack();
            result.stackSize = 0;

            AEKey key = config.getKey();
            long extracted = key == null ? 0
                    : Platform.poweredExtraction(energyGrid, storage, key, amount, duality.getActionSource());

            if (extracted > 0) {
                result.stackSize += Platform.longToInt(extracted);
                amount -= Platform.longToInt(extracted);
            }

            // Only extract from the slot if there wasn't enough in the network because interface ticks are
            // comparatively expensive
            if (amount > 0 && !ItemUtil.isStackEmpty(stored)) {
                ItemStack fromSlot = duality.getStorage()
                        .decrStackSize(getCurrentSlot(), Math.min(amount, stored.stackSize));

                result.stackSize += fromSlot.stackSize;
            }

            return result;
        }

        @Override
        public int insert(ImmutableItemStack stack, boolean force) {
            AEItemKey key = AEItemKey.of(stack.toStack());
            if (key == null) return stack.getStackSize();

            long inserted = storage.insert(key, stack.getStackSize(), Actionable.MODULATE, duality.getActionSource());
            return Platform.longToInt(stack.getStackSize() - inserted);
        }
    }
}
