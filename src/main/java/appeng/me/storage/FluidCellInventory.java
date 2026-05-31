package appeng.me.storage;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.glodblock.github.util.Util;

import appeng.api.config.FuzzyMode;
import appeng.api.exceptions.AppEngException;
import appeng.api.storage.ISaveProvider;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.tile.inventory.IAEStackInventory;
import appeng.util.item.AEFluidStack;
import appeng.util.prioritylist.IPartitionList;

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
    protected IPartitionList createPartitionList(boolean hasFuzzy, IAEStackInventory config, FuzzyMode fzMode,
            boolean hasOreFilter, String filter) {
        final IPartitionList.Builder builder = IPartitionList.builder();
        for (int x = 0; x < config.getSizeInventory(); x++) {
            final IAEStack<?> stack = config.getAEStackInSlot(x);
            final IAEFluidStack fluid = stack instanceof IAEFluidStack fluidStack ? fluidStack
                    : stack instanceof IAEItemStack itemStack
                            ? AEFluidStack.create(Util.getFluidFromItem(itemStack.getItemStack()))
                            : null;
            if (fluid != null) {
                fluid.setStackSize(1);
                builder.add(fluid.getKey());

                if (stack instanceof IAEItemStack) {
                    config.putAEStackInSlot(x, fluid);
                    config.markDirty();
                }
            }
        }

        return builder.build();
    }
}
