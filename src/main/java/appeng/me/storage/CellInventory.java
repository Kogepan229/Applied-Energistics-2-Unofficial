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

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import javax.annotation.Nonnull;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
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
import appeng.api.storage.CellState;
import appeng.api.storage.ICellInventory;
import appeng.api.storage.ISaveProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCell;
import appeng.api.storage.StorageCellRouting;
import appeng.api.storage.Subscription;
import appeng.api.storage.data.IAEStackType;
import appeng.tile.inventory.IAEStackInventory;
import appeng.util.prioritylist.DefaultPriorityList;
import appeng.util.prioritylist.FuzzyPriorityList;
import appeng.util.prioritylist.IPartitionList;

public abstract class CellInventory extends AbstractMountableStorage implements ICellInventory, StorageCellRouting {

    protected final NBTTagCompound tagCompound;
    protected final ISaveProvider container;
    private int maxTypes = 63;
    private final StoredCellContents contents;
    private @Nullable List<PresenceListener> presenceListeners;

    @Override
    @NullMarked
    public final Subscription subscribePresence(PresenceListener listener) {
        Objects.requireNonNull(listener, "listener");
        if (presenceListeners == null) presenceListeners = new ArrayList<>(1);
        presenceListeners.add(listener);
        return new Subscription() {

            private boolean closed;

            @Override
            public void close() {
                if (closed) return;
                closed = true;
                if (presenceListeners == null) return;
                presenceListeners.remove(listener);
                if (presenceListeners.isEmpty()) presenceListeners = null;
            }
        };
    }

    @Override
    public boolean isPreferredOnlyWhenPresent() {
        return !isPreformatted();
    }

    @NullMarked
    private void updatePresence(AEKey key, long before, long after) {
        if ((before > 0) == (after > 0) || presenceListeners == null) return;
        for (int i = 0; i < presenceListeners.size(); i++) {
            presenceListeners.get(i).presenceChanged(key, after > 0);
        }
    }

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

        this.restrictionTypes = this.tagCompound.getByte("cellRestrictionTypes");
        this.restrictionLong = this.tagCompound.getLong("cellRestrictionAmount");

        this.contents = new StoredCellContents(createCellContentsCodec(tagCompound), maxTypes);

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

    protected void saveChanges() {
        if (this.container != null) this.container.saveChanges();
    }

    /** Called during construction; implementations must not depend on subclass instance initialization. */
    protected appeng.api.storage.CellContentsCodec createCellContentsCodec(NBTTagCompound tag) {
        return new CellNbtCodec(tag, getKeyType().getId(), getStackTypeTag(), getStackCountTag());
    }

    @Override
    @NullMarked
    protected long observedAmount(AEKey key) {
        return this.contents.get(key);
    }

    @Override
    public long insert(AEKey what, long amount, BaseActionSource source) {
        return insertContents(what, amount, source, false);
    }

    @Override
    public long simulateInsert(AEKey what, long amount, BaseActionSource source) {
        return insertContents(what, amount, source, true);
    }

    @NullMarked
    private long insertContents(AEKey what, long amount, BaseActionSource source, boolean simulate) {
        MEStorage.checkPreconditions(what, amount, source);

        if (!this.contents.isWritable() || !this.canStore(what)) {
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

        final long currentAmount = this.contents.get(what);
        final long total = contents.total();
        final long types = contents.size();
        final long inserted = Math.min(
                amount,
                Math.min(Long.MAX_VALUE - total, this.getRemainingInsertableAmount(currentAmount, total, types)));

        if (inserted > 0 && !simulate) {
            this.contents.set(what, currentAmount + inserted);
            updatePresence(what, currentAmount, currentAmount + inserted);
            this.saveChanges();
            this.reportExactDelta(what, inserted);
        }

        return this.shouldVoidOverflow(currentAmount, inserted) ? amount : inserted;
    }

    @Override
    public long extract(AEKey what, long amount, BaseActionSource source) {
        return extractContents(what, amount, source, false);
    }

    @Override
    public long simulateExtract(AEKey what, long amount, BaseActionSource source) {
        return extractContents(what, amount, source, true);
    }

    @NullMarked
    private long extractContents(AEKey what, long amount, BaseActionSource source, boolean simulate) {
        MEStorage.checkPreconditions(what, amount, source);

        if (!this.contents.isWritable() || !this.canStore(what)) {
            return 0;
        }

        final long currentAmount = this.contents.get(what);
        if (currentAmount <= 0 || amount == 0) {
            return 0;
        }

        final long extracted = Math.min(amount, currentAmount);
        if (!simulate) {
            this.contents.set(what, currentAmount - extracted);
            updatePresence(what, currentAmount, currentAmount - extracted);
            this.saveChanges();
            this.reportExactDelta(what, -extracted);
        }

        return extracted;
    }

    @Override
    @NullMarked
    protected void visitObserved(appeng.api.storage.AmountVisitor out) {
        this.contents.visit(out);
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source) {
        MEStorage.checkPreconditions(key, 1, Actionable.SIMULATE, source);
        if (!contents.isWritable() || !canStore(key)) return false;
        return contents.get(key) > 0;
    }

    @Override
    @NullMarked
    public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
        if (!this.contents.isWritable() || !this.canStore(what)) {
            return false;
        }
        if (this.partitionMode == IncludeExclude.WHITELIST && this.partitionList.isListed(what)) {
            return true;
        }
        return this.contents.get(what) > 0;
    }

    @Override
    public Object getTransferIdentity() {
        return contents;
    }

    @Override
    public boolean canExtractAfterInsert(AEKey key, BaseActionSource source) {
        return true;
    }

    @Override
    public boolean isPreferredAfterInsert(AEKey key, BaseActionSource source) {
        return true;
    }

    @Override
    @NullMarked
    public IChatComponent getDescription() {
        return new ChatComponentText(this.cellItem.getDisplayName());
    }

    @Override
    public CellState getStatus() {
        if (!this.contents.isWritable()) return CellState.FULL;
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
        return this.cellType.storableInStorageCell() || this.contents.isWritable() && this.contents.size() == 0;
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
        if (delta != 0) markChanged(key);
    }

    private boolean canStore(AEKey what) {
        return this.getKeyType() == what.getType();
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
        return canHoldNewItem(contents.total(), contents.size());
    }

    private boolean canHoldNewItem(long total, long types) {
        if (!this.contents.isWritable()) return false;
        final long bytesFree = this.getFreeBytes(total, types);

        return (bytesFree > this.getBytesPerType()
                || (bytesFree == this.getBytesPerType() && this.getUnusedItemCount(total, types) > 0))
                && (restrictionLong <= 0 || restrictionLong > total)
                && this.getRemainingItemTypes(total, types) > 0;
    }

    @Override
    public long getTotalBytes() {
        return this.cellType.getBytesLong(this.cellItem);
    }

    @Override
    public long getFreeBytes() {
        return getFreeBytes(contents.total(), contents.size());
    }

    private long getFreeBytes(long total, long types) {
        return this.getTotalBytes() - this.getUsedBytes(total, types);
    }

    @Override
    public long getUsedBytes() {
        return getUsedBytes(contents.total(), contents.size());
    }

    private long getUsedBytes(long total, long types) {
        final long count = total;
        final long bytesForItemCount = count / this.typeWeight + (count % this.typeWeight == 0 ? 0 : 1);

        return types * this.getBytesPerType() + bytesForItemCount;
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
        return this.contents.total();
    }

    @Override
    public long getStoredItemTypes() {
        return this.contents.size();
    }

    @Override
    public long getRemainingItemTypes() {
        return getRemainingItemTypes(contents.total(), contents.size());
    }

    private long getRemainingItemTypes(long total, long types) {
        final long bytesPerType = this.getBytesPerType();

        final long basedOnStorage = bytesPerType > 0 ? this.getFreeBytes(total, types) / bytesPerType
                : this.getMaxTypes();
        final long baseOnTotal = this.getTotalItemTypes() - types;

        return Math.min(basedOnStorage, baseOnTotal);
    }

    private long getRemainingInsertableAmount(long currentAmount, long total, long types) {
        if (currentAmount > 0) {
            return cardDistribution ? this.getRemainingItemsForExistingDistributedType(currentAmount, total, types)
                    : this.getRemainingItemCount(total, types);
        }

        if (!this.canHoldNewItem(total, types)) {
            return 0;
        }

        if (cardDistribution) {
            return this.getRemainingItemsForNewDistributedType();
        }

        if (restrictionLong > 0) {
            return this.getRemainingItemCount(total, types);
        }

        final long remaining = this.getRemainingItemCount(total, types)
                - this.getBytesPerType() * (long) this.typeWeight;
        return remaining > 0 ? remaining : 0;
    }

    private boolean shouldVoidOverflow(long currentAmount, long inserted) {
        return cardVoidOverflow && (currentAmount > 0 || inserted > 0);
    }

    private long getRemainingItemsForExistingDistributedType(long currentAmount, long total, long types) {
        long remaining;

        if (restrictionLong > 0) {
            remaining = Math
                    .min((restrictionLong / this.distTypesCount) - currentAmount, getRemainingItemCount(total, types));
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
        return getRemainingItemCount(contents.total(), contents.size());
    }

    private long getRemainingItemCount(long total, long types) {
        if (restrictionLong > 0) {
            return Math.min(
                    restrictionLong - total,
                    this.getFreeBytes(total, types) * this.typeWeight + this.getUnusedItemCount(total, types));
        }
        final long remaining = this.getFreeBytes(total, types) * this.typeWeight
                + this.getUnusedItemCount(total, types);

        return remaining > 0 ? remaining : 0;
    }

    @Override
    public int getUnusedItemCount() {
        return getUnusedItemCount(contents.total(), contents.size());
    }

    private int getUnusedItemCount(long total, long types) {
        final long div = total % this.typeWeight;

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
