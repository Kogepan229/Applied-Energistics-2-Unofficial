package appeng.api.stacks;

import java.io.IOException;

import javax.annotation.Nullable;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;

import org.jetbrains.annotations.NotNull;

import appeng.util.FluidUtils;
import codechicken.nei.recipe.StackInfo;
import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.objects.ObjectLongImmutablePair;
import it.unimi.dsi.fastutil.objects.ObjectLongPair;

final class FluidKeyType extends AEKeyType {

    FluidKeyType() {
        super("fluid", AEFluidKey.class);
    }

    @Override
    public int getAmountPerOperation() {
        return 1000;
    }

    @Override
    public int getAmountPerByte() {
        return 8000;
    }

    @Override
    public int getAmountPerUnit() {
        return 1000;
    }

    @Override
    public String getUnitSymbol() {
        return "mB";
    }

    @Nullable
    @Override
    public AEKey readFromNBT(NBTTagCompound input) {
        return AEFluidKey.fromNBT(input);
    }

    @Nullable
    @Override
    public AEKey readFromPacket(ByteBuf input) throws IOException {
        return AEFluidKey.fromPacket(input);
    }

    @Override
    public boolean isContainerItemForType(@Nullable ItemStack container) {
        return FluidUtils.isFluidContainer(container);
    }

    @Nullable
    @Override
    public ObjectLongPair<AEKey> getStackFromContainerItem(@NotNull ItemStack container) {
        if (container.stackSize != 1) {
            throw new IllegalArgumentException("Container item stack size must be 1");
        }

        FluidStack fluidStack = FluidUtils.getFluidFromContainer(container);
        if (fluidStack == null) return null;

        AEFluidKey key = AEFluidKey.of(fluidStack);
        return key == null ? null : new ObjectLongImmutablePair<>(key, fluidStack.amount);
    }

    @Nullable
    @Override
    public ObjectLongPair<AEKey> convertStackFromItem(@NotNull ItemStack itemStack) {
        if (itemStack.stackSize != 1) {
            throw new IllegalArgumentException("Item stack size must be 1");
        }
        if (FluidUtils.isFluidContainer(itemStack)) return null;

        itemStack = itemStack.copy();

        FluidStack fluidStack = StackInfo.getFluid(itemStack);
        if (fluidStack == null) return null;

        AEFluidKey key = AEFluidKey.of(fluidStack);
        return key == null ? null : new ObjectLongImmutablePair<>(key, fluidStack.amount);
    }

    @Override
    public long getContainerItemCapacity(@NotNull ItemStack container, @NotNull AEKey key) {
        if (!(key instanceof AEFluidKey fluidKey)) return 0;

        return FluidUtils.getFluidContainerCapacity(container, fluidKey.toStack());
    }

    @Override
    public @NotNull ObjectLongPair<ItemStack> drainStackFromContainer(@NotNull ItemStack itemStack, @NotNull AEKey key,
            long amount) {
        if (!(key instanceof AEFluidKey fluidKey)) {
            throw new IllegalArgumentException("Cannot drain a non-fluid key from a fluid container");
        }
        if (itemStack.stackSize != 1) {
            throw new IllegalArgumentException("Container item stack size must be 1");
        }

        ItemStack workingCopy = itemStack.copy();
        FluidStack requestedFluid = fluidKey.toStack();
        if (workingCopy.getItem() instanceof IFluidContainerItem container) {
            FluidStack fluid = container.getFluid(workingCopy);
            if (fluid == null || !requestedFluid.isFluidEqual(fluid)) {
                return new ObjectLongImmutablePair<>(workingCopy, 0);
            }

            FluidStack drained = container.drain(workingCopy, (int) Math.min(amount, Integer.MAX_VALUE), true);
            if (drained == null) {
                return new ObjectLongImmutablePair<>(workingCopy, 0);
            }

            return new ObjectLongImmutablePair<>(workingCopy, drained.amount);
        } else if (FluidContainerRegistry.isContainer(workingCopy)) {
            FluidStack fluid = FluidContainerRegistry.getFluidForFilledItem(workingCopy);
            if (fluid == null || !requestedFluid.isFluidEqual(fluid) || fluid.amount > amount) {
                return new ObjectLongImmutablePair<>(workingCopy, 0);
            }

            ItemStack empty = FluidContainerRegistry.drainFluidContainer(workingCopy);
            if (empty == null) return new ObjectLongImmutablePair<>(workingCopy, 0);

            return new ObjectLongImmutablePair<>(empty, fluid.amount);
        }

        return new ObjectLongImmutablePair<>(workingCopy, 0);
    }

    @Nullable
    @Override
    public ItemStack clearFilledContainer(@NotNull ItemStack container) {
        return FluidUtils.clearFluidContainer(container);
    }

    @Override
    public @NotNull ObjectLongPair<ItemStack> fillContainer(@NotNull ItemStack container, @NotNull AEKey key,
            long amount) {
        if (!(key instanceof AEFluidKey fluidKey)) {
            throw new IllegalArgumentException("Cannot fill a fluid container with a non-fluid key");
        }
        if (container.stackSize != 1) {
            throw new IllegalArgumentException("Container item stack size must be 1");
        }

        return FluidUtils.fillFluidContainer(container.copy(), fluidKey.toStack(amount));
    }
}
