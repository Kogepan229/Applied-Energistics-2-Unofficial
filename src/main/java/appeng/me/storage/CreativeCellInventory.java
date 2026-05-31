/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.me.storage;

import static appeng.util.item.AEFluidStackType.FLUID_STACK_TYPE;

import javax.annotation.Nonnull;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import com.glodblock.github.util.Util;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.implementations.items.IStorageCell;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.CellState;
import appeng.api.storage.ICellInventory;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.storage.data.IItemList;
import appeng.items.contents.CellConfig;
import appeng.tile.inventory.IAEStackInventory;

public class CreativeCellInventory<StackType extends IAEStack<StackType>> implements ICellInventory<StackType> {

    private final IItemList<StackType> listCache;
    private final ItemStack cellItem;
    private final IStorageCell cellType;

    public CreativeCellInventory(final ItemStack o) {
        this.cellItem = o;
        this.cellType = (IStorageCell) o.getItem();
        this.listCache = (IItemList<StackType>) this.getStackType().createPrimitiveList();

        final IAEStackInventory cc = o.getItem() instanceof IStorageCell sc ? sc.getConfigAEInventory(o)
                : new IAEStackInventory(null, 0);
        for (int i = 0; i < cc.getSizeInventory(); i++) {
            IAEStack<?> aes = cc.getAEStackInSlot(i);
            if (aes != null) {
                if (this.getStackType() == FLUID_STACK_TYPE && aes instanceof IAEItemStack ais) {
                    aes = Util.getAEFluidFromItem(ais.getItemStack());
                }

                aes.setStackSize((long) (Math.pow(2, 52) - 1));
                this.listCache.add((StackType) aes);
            }
        }
    }

    @Override
    @NullMarked
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        final StackType stack = this.toCellStack(what, amount);
        return stack != null && this.listCache.findPrecise(stack) != null ? amount : 0;
    }

    @Override
    @NullMarked
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        final StackType stack = this.toCellStack(what, amount);
        return stack != null && this.listCache.findPrecise(stack) != null ? amount : 0;
    }

    @Override
    @NullMarked
    public void getAvailableStacks(KeyCounter out) {
        for (final StackType stack : this.listCache) {
            final AEKey key = stack.getKey();
            if (key != null) {
                out.add(key, stack.getStackSize());
            }
        }
    }

    @Override
    @NullMarked
    public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
        final StackType stack = this.toCellStack(what, 1);
        return stack != null && this.listCache.findPrecise(stack) != null;
    }

    @Override
    @NullMarked
    public IChatComponent getDescription() {
        return new ChatComponentText(this.cellItem.getDisplayName());
    }

    @Override
    public CellState getStatus() {
        return CellState.TYPES_FULL;
    }

    @Override
    public void persist() {}

    private StackType toCellStack(AEKey what, long amount) {
        final IAEStack<?> stack = what.toAEStack(amount);
        if (stack.getStackType() != this.getStackType()) {
            return null;
        }
        return (StackType) stack;
    }

    @Nonnull
    @Override
    public IAEStackType<?> getStackType() {
        return this.cellType.getStackType();
    }

    @Override
    public IAEStackInventory getConfigAEInventory() {
        return new CellConfig(this.cellItem);
    }

    @Override
    public ItemStack getItemStack() {
        return this.cellItem;
    }

    @Override
    public double getIdleDrain() {
        return this.cellType.getIdleDrain();
    }

    @Override
    public FuzzyMode getFuzzyMode() {
        return FuzzyMode.IGNORE_ALL;
    }

    @Override
    public IInventory getUpgradesInventory() {
        return this.cellType.getUpgradesInventory(this.cellItem);
    }

    @Override
    public int getBytesPerType() {
        return 0;
    }

    @Override
    public boolean canHoldNewItem() {
        return false;
    }

    @Override
    public long getTotalBytes() {
        return 0;
    }

    @Override
    public long getFreeBytes() {
        return 0;
    }

    @Override
    public long getUsedBytes() {
        return 0;
    }

    @Override
    public long getTotalItemTypes() {
        return 0;
    }

    @Override
    public long getStoredItemCount() {
        return 0;
    }

    @Override
    public long getStoredItemTypes() {
        return 0;
    }

    @Override
    public long getRemainingItemTypes() {
        return 0;
    }

    @Override
    public long getRemainingItemCount() {
        return 0;
    }

    @Override
    public long getRemainingItemsCountDist(StackType l) {
        return 0;
    }

    @Override
    public int getUnusedItemCount() {
        return 0;
    }

    @Override
    public String getOreFilter() {
        return "";
    }
}
