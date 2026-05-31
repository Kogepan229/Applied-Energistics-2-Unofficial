package appeng.me.storage;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import appeng.api.AEApi;
import appeng.api.config.FuzzyMode;
import appeng.api.exceptions.AppEngException;
import appeng.api.storage.ISaveProvider;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.tile.inventory.IAEStackInventory;
import appeng.util.item.AEItemStack;
import appeng.util.prioitylist.FuzzyPriorityList;
import appeng.util.prioitylist.IPartitionList;
import appeng.util.prioitylist.OreFilteredList;
import appeng.util.prioitylist.PrecisePriorityList;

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
    protected IPartitionList<IAEItemStack> createPartitionList(boolean hasFuzzy, IAEStackInventory config,
            FuzzyMode fzMode, boolean hasOreFilter, String filter) {
        if (hasOreFilter && !filter.isEmpty()) {
            return new OreFilteredList(filter);
        }

        final IItemList<IAEItemStack> priorityList = AEApi.instance().storage().createItemList();
        for (int x = 0; x < config.getSizeInventory(); x++) {
            final IAEStack<?> stack = config.getAEStackInSlot(x);
            if (stack instanceof IAEItemStack itemStack) {
                priorityList.add(itemStack);
            }
        }

        if (priorityList.isEmpty()) {
            return super.createPartitionList(hasFuzzy, config, fzMode, hasOreFilter, filter);
        }

        return hasFuzzy ? new FuzzyPriorityList<>(priorityList, fzMode) : new PrecisePriorityList<>(priorityList);
    }
}
