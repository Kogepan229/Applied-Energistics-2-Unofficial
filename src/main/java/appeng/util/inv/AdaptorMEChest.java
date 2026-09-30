package appeng.util.inv;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;

import appeng.api.config.Actionable;
import appeng.api.config.InsertionMode;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEStack;
import appeng.me.storage.CellInventory;
import appeng.tile.storage.TileChest;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

public class AdaptorMEChest extends AdaptorIInventory {

    private final TileChest meChest;
    private final IInventory i;

    public AdaptorMEChest(WrapperMCISidedInventory i, TileChest meChest) {
        super(i);
        this.meChest = meChest;
        this.i = i;
    }

    @Override
    public ItemStack addItems(final ItemStack toBeAdded) {
        return this.addItems(toBeAdded, InsertionMode.DEFAULT);
    }

    @Override
    public ItemStack addItems(ItemStack toBeAdded, InsertionMode insertionMode) {
        ItemStack leftover = this.addItemsToStorage(toBeAdded, Actionable.MODULATE);
        if (leftover != null && leftover.stackSize == toBeAdded.stackSize) {
            if (CellInventory.isCell(toBeAdded)) {
                return addCell(toBeAdded, true);
            }
        }
        return leftover;
    }

    @Override
    public ItemStack simulateAdd(final ItemStack toBeSimulated) {
        return this.simulateAdd(toBeSimulated, InsertionMode.DEFAULT);
    }

    @Override
    public ItemStack simulateAdd(ItemStack toBeSimulated, InsertionMode insertionMode) {
        ItemStack leftover = this.addItemsToStorage(toBeSimulated, Actionable.SIMULATE);
        if (leftover != null && leftover.stackSize == toBeSimulated.stackSize) {
            if (CellInventory.isCell(toBeSimulated)) {
                return addCell(toBeSimulated, false);
            }
        }
        return leftover;
    }

    @Override
    public IAEStack<?> addStack(IAEStack<?> toBeAdded, InsertionMode insertionMode) {
        return addStackToMonitor(toBeAdded, Actionable.MODULATE);
    }

    @Override
    public IAEStack<?> simulateAddStack(IAEStack<?> toBeSimulated, InsertionMode insertionMode) {
        return addStackToMonitor(toBeSimulated, Actionable.SIMULATE);
    }

    private IAEStack<?> addStackToMonitor(IAEStack<?> aes, Actionable act) {
        if (aes == null) return null;
        final AEKey key = aes.getKey();

        final long inserted = ((act) == appeng.api.config.Actionable.SIMULATE
                ? meChest.getInventory().simulateInsert(key, aes.getStackSize(), meChest.getActionSource())
                : meChest.getInventory().insert(key, aes.getStackSize(), meChest.getActionSource()));
        return inserted >= aes.getStackSize() ? null : key.toAEStack(aes.getStackSize() - inserted);
    }

    private ItemStack addItemsToStorage(ItemStack stack, Actionable mode) {
        final AEItemKey key = AEItemKey.of(stack);
        if (key == null) {
            return stack;
        }

        final long inserted = ((mode) == appeng.api.config.Actionable.SIMULATE
                ? meChest.getInventory().simulateInsert(key, stack.stackSize, meChest.getActionSource())
                : meChest.getInventory().insert(key, stack.stackSize, meChest.getActionSource()));
        return inserted >= stack.stackSize ? null : key.toStack(stack.stackSize - inserted);
    }

    @Override
    public boolean containsItems() {
        final MEStorage storage = meChest.getInventory();
        final KeyCounter available = new KeyCounter();
        storage.visitAmounts(available::add);
        for (Object2LongMap.Entry<AEKey> entry : available) {
            if (entry.getLongValue() > 0) {
                return true;
            }
        }
        return false;
    }

    private ItemStack addCell(final ItemStack cell, final boolean modulate) {
        // Snippet of AdaptorIInventory to prevent invalid stacks from transferring
        final ItemStack leftoverItems = cell.copy();
        final ItemStack nextItem = leftoverItems.copy();
        nextItem.stackSize = 1; // Max stack size of cell should be 1
        leftoverItems.stackSize -= nextItem.stackSize;
        if (modulate) {
            this.i.setInventorySlotContents(0, nextItem);
            this.i.markDirty();
        }
        if (leftoverItems.stackSize <= 0) {
            return null;
        }
        return leftoverItems;
    }
}
