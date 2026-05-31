package appeng.me.storage;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.glodblock.github.util.Util;

import appeng.api.AEApi;
import appeng.api.config.FuzzyMode;
import appeng.api.exceptions.AppEngException;
import appeng.api.storage.ISaveProvider;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.tile.inventory.IAEStackInventory;
import appeng.util.item.AEFluidStack;
import appeng.util.prioitylist.IPartitionList;
import appeng.util.prioitylist.PrecisePriorityList;

public class FluidCellInventory extends CellInventory<IAEFluidStack> {

    public FluidCellInventory(ItemStack o, ISaveProvider container2) throws AppEngException {
        super(o, container2);
    }

    @Override
    protected IAEFluidStack readStack(NBTTagCompound tag) {
        return AEFluidStack.loadFluidStackFromNBT(tag);
    }

    @Override
    protected String getStackTypeTag() {
        return "ft";
    }

    @Override
    protected String getStackCountTag() {
        return "fc";
    }

    @Override
    protected IPartitionList<IAEFluidStack> createPartitionList(boolean hasFuzzy, IAEStackInventory config,
            FuzzyMode fzMode, boolean hasOreFilter, String filter) {
        final IItemList<IAEFluidStack> priorityList = AEApi.instance().storage().createFluidList();
        for (int x = 0; x < config.getSizeInventory(); x++) {
            final IAEStack<?> stack = config.getAEStackInSlot(x);
            final IAEFluidStack fluid = stack instanceof IAEFluidStack fluidStack ? fluidStack
                    : stack instanceof IAEItemStack itemStack
                            ? AEFluidStack.create(Util.getFluidFromItem(itemStack.getItemStack()))
                            : null;
            if (fluid != null) {
                fluid.setStackSize(1);
                priorityList.add(fluid);

                if (stack instanceof IAEItemStack) {
                    config.putAEStackInSlot(x, fluid);
                    config.markDirty();
                }
            }
        }

        return priorityList.isEmpty() ? super.createPartitionList(hasFuzzy, config, fzMode, hasOreFilter, filter)
                : new PrecisePriorityList<>(priorityList);
    }
}
