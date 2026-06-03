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
import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;

import javax.annotation.Nonnull;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import com.gtnewhorizon.gtnhlib.item.ItemStackNBT;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.config.IncludeExclude;
import appeng.api.config.Upgrades;
import appeng.api.exceptions.AppEngException;
import appeng.api.implementations.items.IStorageCell;
import appeng.api.implementations.items.IUpgradeModule;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.CellState;
import appeng.api.storage.ExactDeltaStorage;
import appeng.api.storage.ICellInventory;
import appeng.api.storage.ISaveProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCell;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.tile.inventory.IAEStackInventory;
import appeng.util.prioritylist.DefaultPriorityList;
import appeng.util.prioritylist.FuzzyPriorityList;
import appeng.util.prioritylist.IPartitionList;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

public abstract class CellInventory implements ICellInventory, AmountIndexedStorage, ExactDeltaStorage {

    private static final String STACK_SLOT = "#";
    private static final String STACK_SLOT_COUNT = "@";
    protected final NBTTagCompound tagCompound;
    protected final ISaveProvider container;
    private int maxTypes = 63;
    protected short storedTypes = 0;
    protected long storedCount = 0;
    protected final KeyCounter cellStacks;
    private final ItemStack cellItem;
    private final IStorageCell cellType;
    private boolean cardVoidOverflow = false;
    private boolean cardDistribution = false;
    private boolean sticky = false;
    private IncludeExclude partitionMode = IncludeExclude.WHITELIST;
    private IPartitionList partitionList = DefaultPriorityList.INSTANCE;
    private byte restrictionTypes = 0;
    private long restrictionLong = 0;
    private int typeWeight = 1;
    private final int distTypesCount;
    private @Nullable StorageChangeSink changeSink;

    protected CellInventory(final ItemStack o, final ISaveProvider container) throws AppEngException {
        if (o == null) {
            throw new AppEngException("ItemStack was used as a cell, but was not a cell!");
        }

        this.cellItem = o;

        if (this.cellItem.getItem() instanceof IStorageCell type) {
            this.cellType = type;
            this.maxTypes = this.cellType.getTotalTypes(this.cellItem);
            this.typeWeight = type.getStackType().getAmountPerByte();
        } else this.cellType = null;

        if (this.cellType == null) {
            throw new AppEngException("ItemStack was used as a cell, but was not a cell!");
        }

        if (!this.cellType.isStorageCell(this.cellItem)) {
            throw new AppEngException("ItemStack was used as a cell, but was not a cell!");
        }

        if (this.maxTypes > 63) {
            this.maxTypes = 63;
        }
        if (this.maxTypes < 1) {
            this.maxTypes = 1;
        }

        this.container = container;
        this.tagCompound = ItemStackNBT.get(o);

        this.storedTypes = this.tagCompound.getShort(getStackTypeTag());
        this.storedCount = this.tagCompound.getLong(getStackCountTag());
        this.restrictionTypes = this.tagCompound.getByte("cellRestrictionTypes");
        this.restrictionLong = this.tagCompound.getLong("cellRestrictionAmount");

        this.cellStacks = new KeyCounter();
        this.loadCellStacks();

        final IInventory upgrades = this.getUpgradesInventory();
        final IAEStackInventory config = this.getConfigAEInventory();
        boolean hasInverter = false;
        boolean hasFuzzy = false;
        boolean hasOreFilter = false;
        for (int x = 0; x < upgrades.getSizeInventory(); x++) {
            final ItemStack is = upgrades.getStackInSlot(x);
            if (is != null && is.getItem() instanceof IUpgradeModule) {
                final Upgrades u = ((IUpgradeModule) is.getItem()).getType(is);
                if (u != null) {
                    switch (u) {
                        case VOID_OVERFLOW -> cardVoidOverflow = true;
                        case DISTRIBUTION -> cardDistribution = true;
                        case INVERTER -> hasInverter = true;
                        case FUZZY -> hasFuzzy = true;
                        case ORE_FILTER -> hasOreFilter = true;
                        case STICKY -> sticky = true;
                        default -> {}
                    }
                }
            }
        }

        this.partitionMode = hasInverter ? IncludeExclude.BLACKLIST : IncludeExclude.WHITELIST;
        this.partitionList = this
                .createPartitionList(hasFuzzy, config, this.getFuzzyMode(), hasOreFilter, this.getOreFilter());

        if (this.restrictionTypes > 0) this.distTypesCount = this.restrictionTypes;
        else {
            int types = 0;
            for (int i = 0; i < config.getSizeInventory(); i++) {
                if (config.getAEStackInSlot(i) != null) types++;
            }

            this.distTypesCount = types == 0 ? this.maxTypes : Math.min(types, this.maxTypes);
        }
    }

    private static boolean isNonStorableStorageCell(final AEKey key) {
        if (!(key instanceof AEItemKey itemKey)) {
            return false;
        }

        try {
            if (itemKey.getItem() instanceof IStorageCell sc) {
                return !sc.storableInStorageCell();
            }
        } catch (final Throwable err) {
            return true;
        }

        return false;
    }

    public static boolean isCell(final ItemStack itemStack) {
        if (itemStack == null) {
            return false;
        }

        final Item type = itemStack.getItem();

        if (type instanceof IStorageCell cell) {
            return cell.isStorageCell(itemStack);
        }

        return false;
    }

    public static StorageCell getCell(final ItemStack o, final ISaveProvider container2, IAEStackType<?> type) {
        try {
            if (type == ITEM_STACK_TYPE) return new ItemCellInventory(o, container2);
            if (type == FLUID_STACK_TYPE) return new FluidCellInventory(o, container2);
        } catch (final AppEngException ignored) {}
        return null;
    }

    private void updateItemCount(final long delta) {
        this.storedCount += delta;
        this.tagCompound.setLong(getStackCountTag(), this.storedCount);
    }

    protected void saveChanges() {
        // cellItems.clean();
        long itemCount = 0;

        // add new pretty stuff...
        int x = 0;

        for (final Object2LongMap.Entry<AEKey> entry : this.cellStacks) {
            final IAEStack<?> v = this.toCellStack(entry.getKey(), entry.getLongValue());
            if (v == null) {
                continue;
            }
            itemCount += entry.getLongValue();

            final NBTBase c = this.tagCompound.getTag(STACK_SLOT + x);

            if (c instanceof NBTTagCompound nbt) {
                v.writeToNBT(nbt);
            } else {
                final NBTTagCompound g = new NBTTagCompound();
                v.writeToNBT(g);
                this.tagCompound.setTag(STACK_SLOT + x, g);
            }

            this.tagCompound.setLong(STACK_SLOT_COUNT + x, entry.getLongValue());

            x++;
        }

        final short oldStoredItems = this.storedTypes;

        this.storedTypes = (short) this.cellStacks.size();

        if (this.cellStacks.isEmpty()) {
            this.tagCompound.removeTag(getStackTypeTag());
        } else {
            this.tagCompound.setShort(getStackTypeTag(), this.storedTypes);
        }

        this.storedCount = itemCount;

        if (itemCount == 0) {
            this.tagCompound.removeTag(getStackCountTag());
        } else {
            this.tagCompound.setLong(getStackCountTag(), itemCount);
        }

        // clean any old crusty stuff...
        for (; x < oldStoredItems && x < this.maxTypes; x++) {
            this.tagCompound.removeTag(STACK_SLOT + x);
            this.tagCompound.removeTag(STACK_SLOT_COUNT + x);
        }

        if (this.container != null) {
            this.container.saveChanges();
        }
    }

    protected void loadCellStacks() {
        final int types = (int) this.getStoredItemTypes();

        for (int x = 0; x < types; x++) {
            final IAEStack<?> ias = readStack(this.tagCompound.getCompoundTag(STACK_SLOT + x));
            if (ias != null) {
                ias.setStackSize(this.tagCompound.getLong(STACK_SLOT_COUNT + x));
                final AEKey key = ias.getKey();
                if (ias.getStackSize() > 0) {
                    this.cellStacks.add(key, ias.getStackSize());
                } else {
                    // Dirty Compact for EC2
                    ias.setStackSize(this.tagCompound.getCompoundTag(STACK_SLOT + x).getLong("Cnt"));
                    if (ias.getStackSize() > 0) {
                        this.cellStacks.add(key, ias.getStackSize());
                    }
                }
            }
        }

        if (this.cellStacks.size() != types) {
            // fix broken singularity cells
            this.saveChanges();
        }
    }

    protected abstract IAEStack<?> readStack(NBTTagCompound tag);

    @Override
    @NullMarked
    public long getStoredAmount(AEKey key) {
        return this.cellStacks.get(key);
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {
        this.changeSink = sink;
    }

    @Override
    @NullMarked
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);

        if (!this.canStore(what)) {
            return 0;
        }

        if (!this.partitionList.matchesFilter(what, this.partitionMode)) {
            return 0;
        }

        if (this.cellType.isBlackListed(this.cellItem, what)) {
            return 0;
        }

        if (CellInventory.isNonStorableStorageCell(what)) {
            final ItemStack cellStack = ((AEItemKey) what).toStack();
            final StorageCell cellInventory = getCell(
                    cellStack,
                    null,
                    ((IStorageCell) cellStack.getItem()).getStackType());

            // same as isEmpty but less effort
            if (cellInventory != null && !cellInventory.canFitInsideCell()) {
                return 0;
            }
        }

        final long currentAmount = this.cellStacks.get(what);
        final long inserted = Math.min(amount, this.getRemainingInsertableAmount(currentAmount));

        if (inserted > 0 && mode == Actionable.MODULATE) {
            this.cellStacks.add(what, inserted);
            this.updateItemCount(inserted);
            this.saveChanges();
            this.reportExactDelta(what, inserted);
        }

        return this.shouldVoidOverflow(currentAmount, inserted) ? amount : inserted;
    }

    @Override
    @NullMarked
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);

        if (!this.canStore(what)) {
            return 0;
        }

        final long currentAmount = this.cellStacks.get(what);
        if (currentAmount <= 0) {
            return 0;
        }

        final long extracted = Math.min(amount, currentAmount);
        if (mode == Actionable.MODULATE) {
            if (currentAmount <= amount) {
                this.cellStacks.remove(what);
            } else {
                this.cellStacks.remove(what, amount);
            }
            this.updateItemCount(-extracted);
            this.saveChanges();
            this.reportExactDelta(what, -extracted);
        }

        return extracted;
    }

    @Override
    @NullMarked
    public void getAvailableStacks(KeyCounter out) {
        out.addAll(this.cellStacks);
    }

    @Override
    @NullMarked
    public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
        if (!this.canStore(what)) {
            return false;
        }
        if (this.partitionMode == IncludeExclude.WHITELIST && this.partitionList.isListed(what)) {
            return true;
        }
        return this.cellStacks.get(what) > 0;
    }

    @Override
    @NullMarked
    public IChatComponent getDescription() {
        return new ChatComponentText(this.cellItem.getDisplayName());
    }

    @Override
    public CellState getStatus() {
        if (this.getStoredItemCount() == 0) {
            return CellState.EMPTY;
        }
        if (this.canHoldNewItem()) {
            return CellState.NOT_EMPTY;
        }
        if (this.getRemainingItemCount() > 0) {
            return CellState.TYPES_FULL;
        }
        return CellState.FULL;
    }

    @Override
    public boolean canFitInsideCell() {
        return this.cellType.storableInStorageCell() || this.cellStacks.isEmpty();
    }

    @Override
    public boolean isSticky() {
        return this.sticky;
    }

    @Override
    public void persist() {
        this.saveChanges();
    }

    private void reportExactDelta(AEKey key, long delta) {
        StorageChangeSink sink = this.changeSink;
        if (sink != null && delta != 0) {
            sink.recordExactDelta(key, delta);
        }
    }

    private boolean canStore(AEKey what) {
        return this.getStackType().getId().equals(what.getType().getId());
    }

    private IAEStack<?> toCellStack(AEKey what, long amount) {
        final IAEStack<?> stack = what.toAEStack(amount);
        if (stack.getStackType() != this.getStackType()) {
            return null;
        }
        return stack;
    }

    @Override
    public ItemStack getItemStack() {
        return this.cellItem;
    }

    @Override
    public double getIdleDrain() {
        return this.cellType.getIdleDrain(this.cellItem);
    }

    @Override
    public FuzzyMode getFuzzyMode() {
        return this.cellType.getFuzzyMode(this.cellItem);
    }

    @Override
    public String getOreFilter() {
        return this.cellType.getOreFilter(this.cellItem);
    }

    public boolean isPreformatted() {
        return !this.partitionList.isEmpty();
    }

    public boolean isFuzzy() {
        return this.partitionList instanceof FuzzyPriorityList;
    }

    public IncludeExclude getIncludeExcludeMode() {
        return this.partitionMode;
    }

    protected IPartitionList createPartitionList(boolean hasFuzzy, IAEStackInventory config, FuzzyMode fzMode,
            boolean hasOreFilter, String filter) {
        return DefaultPriorityList.INSTANCE;
    }

    @Override
    @Deprecated
    public IInventory getConfigInventory() {
        return this.cellType.getConfigInventory(this.cellItem);
    }

    @Override
    public IAEStackInventory getConfigAEInventory() {
        return this.cellType.getConfigAEInventory(this.cellItem);
    }

    @Override
    public IInventory getUpgradesInventory() {
        return this.cellType.getUpgradesInventory(this.cellItem);
    }

    @Override
    public int getBytesPerType() {
        return this.cellType.getBytesPerType(this.cellItem);
    }

    @Override
    public boolean canHoldNewItem() {
        final long bytesFree = this.getFreeBytes();

        return (bytesFree > this.getBytesPerType()
                || (bytesFree == this.getBytesPerType() && this.getUnusedItemCount() > 0))
                && (restrictionLong <= 0 || restrictionLong > getStoredItemCount())
                && this.getRemainingItemTypes() > 0;
    }

    @Override
    public long getTotalBytes() {
        return this.cellType.getBytesLong(this.cellItem);
    }

    @Override
    public long getFreeBytes() {
        return this.getTotalBytes() - this.getUsedBytes();
    }

    @Override
    public long getUsedBytes() {
        final long bytesForItemCount = (this.getStoredItemCount() + this.getUnusedItemCount()) / this.typeWeight;

        return this.getStoredItemTypes() * this.getBytesPerType() + bytesForItemCount;
    }

    @Override
    public long getTotalItemTypes() {
        if (restrictionTypes > 0) return restrictionTypes;
        return this.maxTypes;
    }

    public long getMaxTypes() {
        return this.maxTypes;
    }

    @Override
    public long getStoredItemCount() {
        return this.storedCount;
    }

    @Override
    public long getStoredItemTypes() {
        return this.storedTypes;
    }

    @Override
    public long getRemainingItemTypes() {
        final long bytesPerType = this.getBytesPerType();

        final long basedOnStorage = bytesPerType > 0 ? this.getFreeBytes() / bytesPerType : this.getMaxTypes();
        final long baseOnTotal = this.getTotalItemTypes() - this.getStoredItemTypes();

        return Math.min(basedOnStorage, baseOnTotal);
    }

    private long getRemainingInsertableAmount(long currentAmount) {
        if (currentAmount > 0) {
            return cardDistribution ? this.getRemainingItemsForExistingDistributedType(currentAmount)
                    : this.getRemainingItemCount();
        }

        if (!this.canHoldNewItem()) {
            return 0;
        }

        if (cardDistribution) {
            return this.getRemainingItemsForNewDistributedType();
        }

        if (restrictionLong > 0) {
            return this.getRemainingItemCount();
        }

        final long remaining = this.getRemainingItemCount() - this.getBytesPerType() * (long) this.typeWeight;
        return remaining > 0 ? remaining : 0;
    }

    private boolean shouldVoidOverflow(long currentAmount, long inserted) {
        return cardVoidOverflow && (currentAmount > 0 || inserted > 0);
    }

    private long getRemainingItemsForExistingDistributedType(long currentAmount) {
        long remaining;

        if (restrictionLong > 0) {
            remaining = Math.min((restrictionLong / this.distTypesCount) - currentAmount, getRemainingItemCount());
        } else {
            remaining = (((getTotalBytes() / this.distTypesCount) - getBytesPerType()) * this.typeWeight)
                    - currentAmount;
        }
        return remaining > 0 ? remaining : 0;
    }

    private long getRemainingItemsForNewDistributedType() {
        long remaining;

        if (restrictionLong > 0) {
            remaining = Math.min(
                    restrictionLong / this.distTypesCount,
                    ((this.getTotalBytes() / this.distTypesCount) - this.getBytesPerType()) * (long) this.typeWeight);
        } else {
            remaining = ((this.getTotalBytes() / this.distTypesCount) - this.getBytesPerType())
                    * (long) this.typeWeight;
        }
        return remaining > 0 ? remaining : 0;
    }

    @Override
    public long getRemainingItemCount() {
        if (restrictionLong > 0) {
            return Math.min(
                    restrictionLong - this.getStoredItemCount(),
                    this.getFreeBytes() * this.typeWeight + this.getUnusedItemCount());
        }
        final long remaining = this.getFreeBytes() * this.typeWeight + this.getUnusedItemCount();

        return remaining > 0 ? remaining : 0;
    }

    @Override
    public int getUnusedItemCount() {
        final long div = this.getStoredItemCount() % this.typeWeight;

        if (div == 0) {
            return 0;
        }

        return (int) (this.typeWeight - div);
    }

    @Override
    @Nonnull
    public IAEStackType<?> getStackType() {
        return this.cellType.getStackType();
    }

    protected abstract String getStackTypeTag();

    protected abstract String getStackCountTag();
}
