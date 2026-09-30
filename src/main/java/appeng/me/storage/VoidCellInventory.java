package appeng.me.storage;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.FuzzyMode;
import appeng.api.config.IncludeExclude;
import appeng.api.config.Upgrades;
import appeng.api.implementations.items.IUpgradeModule;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.CellState;
import appeng.api.storage.ICellInventory;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCell;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.items.storage.ItemVoidStorageCell;
import appeng.tile.inventory.IAEStackInventory;
import appeng.util.prioritylist.IPartitionList;
import appeng.util.prioritylist.OreKeyFilter;

public class VoidCellInventory implements ICellInventory {

    private final ItemStack cellItem;
    private final ItemVoidStorageCell cellType;
    private final IncludeExclude partitionMode;
    private final IPartitionList partitionFilter;
    private final boolean sticky;
    private final boolean fuzzy;

    protected VoidCellInventory(ItemStack is) {
        super();

        this.cellItem = is;
        if (this.cellItem.getItem() instanceof ItemVoidStorageCell type) {
            this.cellType = type;
        } else this.cellType = null;

        IncludeExclude mode = IncludeExclude.WHITELIST;
        boolean hasFuzzy = false;
        boolean hasOreFilter = false;
        boolean hasSticky = false;
        IInventory upgrades = this.getUpgradesInventory();
        for (int i = 0; i < upgrades.getSizeInventory(); i++) {
            ItemStack upgrade = upgrades.getStackInSlot(i);
            if (upgrade != null && upgrade.getItem() instanceof IUpgradeModule module) {
                Upgrades type = module.getType(upgrade);
                if (type == Upgrades.INVERTER) {
                    mode = IncludeExclude.BLACKLIST;
                } else if (type == Upgrades.FUZZY) {
                    hasFuzzy = true;
                } else if (type == Upgrades.ORE_FILTER) {
                    hasOreFilter = true;
                } else if (type == Upgrades.STICKY) {
                    hasSticky = true;
                }
            }
        }
        this.partitionMode = mode;
        this.fuzzy = hasFuzzy;
        this.sticky = hasSticky;
        this.partitionFilter = this.createPartitionFilter(hasFuzzy, hasOreFilter);
    }

    public static StorageCell getCell(final ItemStack o, final IAEStackType<?> type) {
        if (o != null && o.getItem() instanceof ItemVoidStorageCell cell && cell.getStackType() == type) {
            return new VoidCellInventory(o);
        }
        return null;
    }

    @Override
    @NullMarked
    public long readAmount(AEKey key) {
        return 0;
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source) {
        return false;
    }

    @Override
    public long insert(AEKey what, long amount, BaseActionSource source) {
        return insertInternal(what, amount, source);
    }

    @Override
    public long simulateInsert(AEKey what, long amount, BaseActionSource source) {
        return insertInternal(what, amount, source);
    }

    @NullMarked
    private long insertInternal(AEKey what, long amount, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, source);
        if (!this.getStackType().getId().equals(what.getType().getId())) {
            return 0;
        }
        if (!this.passesPartitionFilter(what)) {
            return 0;
        }
        return amount;
    }

    @Override
    public long extract(AEKey what, long amount, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, source);
        return 0;
    }

    @Override
    public long simulateExtract(AEKey what, long amount, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, source);
        return 0;
    }

    @Override
    @NullMarked
    public void visitAmounts(appeng.api.storage.AmountVisitor out) {}

    @Override
    @NullMarked
    public IChatComponent getDescription() {
        return new ChatComponentText(this.cellItem.getDisplayName());
    }

    @Override
    public CellState getStatus() {
        return CellState.EMPTY;
    }

    @Override
    public void persist() {}

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {}

    @Override
    @NotNull
    public IAEStackType<?> getStackType() {
        return cellType.getStackType();
    }

    @Override
    public ItemStack getItemStack() {
        return this.cellItem;
    }

    @Override
    public double getIdleDrain() {
        return 0;
    }

    @Override
    public FuzzyMode getFuzzyMode() {
        return this.cellType.getFuzzyMode(this.cellItem);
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
        return 0;
    }

    @Override
    public boolean canHoldNewItem() {
        return true;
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
        return Long.MAX_VALUE;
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
        return Long.MAX_VALUE;
    }

    @Override
    public long getRemainingItemCount() {
        return 0;
    }

    public int getUnusedItemCount() {
        return 0;
    }

    @Override
    public String getOreFilter() {
        return this.cellType.getOreFilter(this.cellItem);
    }

    @Override
    public boolean isSticky() {
        return this.sticky;
    }

    public boolean isPreformatted() {
        return !this.partitionFilter.isEmpty();
    }

    public boolean isFuzzy() {
        return this.fuzzy;
    }

    public IncludeExclude getIncludeExcludeMode() {
        return this.partitionMode;
    }

    private boolean passesPartitionFilter(AEKey what) {
        if (this.partitionFilter.isEmpty()) {
            return true;
        }
        return this.partitionFilter.matchesFilter(what, this.partitionMode);
    }

    private IPartitionList createPartitionFilter(boolean hasFuzzy, boolean hasOreFilter) {
        String oreFilter = this.getOreFilter();
        if (hasOreFilter && !oreFilter.isEmpty()) {
            return new OreKeyFilter(oreFilter);
        }

        IPartitionList.Builder builder = IPartitionList.builder();
        if (hasFuzzy) {
            builder.fuzzyMode(this.getFuzzyMode());
        }

        IAEStackInventory config = this.getConfigAEInventory();
        for (int i = 0; i < config.getSizeInventory(); i++) {
            IAEStack<?> stack = config.getAEStackInSlot(i);
            if (stack != null) {
                builder.add(stack.getKey());
            }
        }

        return builder.build();
    }
}
