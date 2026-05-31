package appeng.me.storage;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import appeng.api.config.FuzzyMode;
import appeng.api.exceptions.AppEngException;
import appeng.api.storage.ISaveProvider;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.tile.inventory.IAEStackInventory;
import appeng.util.item.AEItemStack;
import appeng.util.prioritylist.IPartitionList;
import appeng.util.prioritylist.OreKeyFilter;

public class ItemCellInventory extends CellInventory<IAEItemStack> {

    public ItemCellInventory(ItemStack o, ISaveProvider container2) throws AppEngException {
        super(o, container2);
    }

    @Override
    protected IAEItemStack readStack(NBTTagCompound tag) {
        return AEItemStack.loadItemStackFromNBT(tag);
    }

    @Override
    protected String getStackTypeTag() {
        return "it";
    }

    @Override
    protected String getStackCountTag() {
        return "ic";
    }

    @Override
    protected IPartitionList createPartitionList(boolean hasFuzzy, IAEStackInventory config, FuzzyMode fzMode,
            boolean hasOreFilter, String filter) {
        if (hasOreFilter && !filter.isEmpty()) {
            return new OreKeyFilter(filter);
        }

        final IPartitionList.Builder builder = IPartitionList.builder();
        if (hasFuzzy) {
            builder.fuzzyMode(fzMode);
        }

        for (int x = 0; x < config.getSizeInventory(); x++) {
            final IAEStack<?> stack = config.getAEStackInSlot(x);
            if (stack instanceof IAEItemStack itemStack) {
                builder.add(itemStack.getKey());
            }
        }

        return builder.build();
    }
}
