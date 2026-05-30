package appeng.api.stacks;

import static appeng.util.Platform.isAE2FCLoaded;

import java.io.IOException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.StatCollector;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import com.glodblock.github.common.item.ItemFluidPacket;

import appeng.api.storage.data.IAEFluidStack;
import appeng.util.item.AEFluidStack;
import codechicken.nei.recipe.StackInfo;
import cpw.mods.fml.common.network.ByteBufUtils;
import io.netty.buffer.ByteBuf;

public final class AEFluidKey extends AEKey {

    private final Fluid fluid;
    private final NBTTagCompound tag;
    private final int hashCode;

    private AEFluidKey(Fluid fluid, @Nullable NBTTagCompound tag) {
        if (fluid == null) {
            throw new IllegalArgumentException("fluid is null");
        }
        this.fluid = fluid;
        this.tag = hasIdentityTag(tag) ? tag : null;
        this.hashCode = fluid.getName().hashCode() ^ (this.tag == null ? 0 : this.tag.hashCode());
    }

    @Nullable
    public static AEFluidKey of(@Nullable FluidStack stack) {
        if (stack == null || stack.getFluid() == null) {
            return null;
        }
        return ofInternal(stack.getFluid(), stack.tag);
    }

    public static AEFluidKey of(Fluid fluid) {
        return ofInternal(fluid, null);
    }

    @ApiStatus.Internal
    public static AEFluidKey ofInternal(Fluid fluid, @Nullable NBTTagCompound tag) {
        return new AEFluidKey(fluid, normalizeTag(tag));
    }

    @Nullable
    private static NBTTagCompound normalizeTag(@Nullable NBTTagCompound tag) {
        if (tag == null) {
            return null;
        }
        if (tag.hasNoTags()) {
            return null;
        }

        return (NBTTagCompound) tag.copy();
    }

    private static boolean hasIdentityTag(@Nullable NBTTagCompound tag) {
        return tag != null && !tag.hasNoTags();
    }

    @Nullable
    public static AEFluidKey fromNBT(@Nullable NBTTagCompound input) {
        if (input == null || input.hasNoTags()) {
            return null;
        }

        Fluid fluid = FluidRegistry.getFluid(input.getString("FluidName"));
        if (fluid == null) {
            fluid = FluidRegistry.getFluid(input.getString("Fluid"));
        }
        return fluid == null ? null : ofInternal(fluid, input.hasKey("tag") ? input.getCompoundTag("tag") : null);
    }

    @Nullable
    public static AEFluidKey fromPacket(ByteBuf input) throws IOException {
        String fluidName = ByteBufUtils.readUTF8String(input);
        Fluid fluid = FluidRegistry.getFluid(fluidName);
        NBTTagCompound tag = new PacketBuffer(input).readNBTTagCompoundFromBuffer();
        return fluid == null ? null : ofInternal(fluid, tag);
    }

    @Override
    public AEKeyType getType() {
        return AEKeyType.fluids();
    }

    @Override
    public AEFluidKey dropSecondary() {
        return this.tag == null ? this : of(this.fluid);
    }

    @Override
    public Fluid getPrimaryKey() {
        return this.fluid;
    }

    @Override
    protected void writeIdentityToNBT(NBTTagCompound output) {
        output.setString("FluidName", this.fluid.getName());
        if (this.tag != null) {
            output.setTag("tag", this.tag.copy());
        }
    }

    @Override
    protected void writeIdentityToPacket(ByteBuf output) throws IOException {
        ByteBufUtils.writeUTF8String(output, this.fluid.getName());
        new PacketBuffer(output).writeNBTTagCompoundToBuffer(this.tag);
    }

    public Fluid getFluid() {
        return this.fluid;
    }

    @Override
    public boolean hasTag() {
        return this.tag != null;
    }

    @Nullable
    public NBTTagCompound getTag() {
        return this.tag == null ? null : (NBTTagCompound) this.tag.copy();
    }

    @Nullable
    @ApiStatus.Internal
    public NBTTagCompound getInternalTag() {
        return this.tag;
    }

    @Override
    public String getId() {
        String name = FluidRegistry.getDefaultFluidName(this.fluid);
        return name == null ? this.fluid.getName() : name;
    }

    @Override
    public String getModId() {
        String name = FluidRegistry.getDefaultFluidName(this.fluid);
        try {
            return name.split(":")[0];
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    @Nonnull
    public String getDisplayName() {
        return this.fluid.getLocalizedName();
    }

    @Override
    public @NotNull IChatComponent getDisplayComponent() {
        if (StatCollector.canTranslate(this.fluid.getUnlocalizedName())) {
            return new ChatComponentTranslation(this.fluid.getUnlocalizedName());
        }

        return new ChatComponentText(this.getDisplayName());
    }

    @Nonnull
    public FluidStack toStack() {
        return this.toStack(1000);
    }

    @Nonnull
    public FluidStack toStack(long amount) {
        int count = amount > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) amount;
        FluidStack stack = new FluidStack(this.fluid, count);
        if (this.tag != null) {
            stack.tag = (NBTTagCompound) this.tag.copy();
        }
        return stack;
    }

    @Override
    @NotNull
    public IAEFluidStack toAEStack(long amount) {
        return AEFluidStack.create(this.toStack(amount)).setStackSize(amount);
    }

    @Nullable
    @Override
    public ItemStack wrapForDisplayOrFilter() {
        return wrapForDisplayOrFilter(1000L);
    }

    @Nullable
    @Override
    public ItemStack wrapForDisplayOrFilter(long amount) {
        if (isAE2FCLoaded) {
            FluidStack fluidStack = this.toStack(amount);
            if (fluidStack.amount <= 0) fluidStack.amount = 1;

            ItemStack packet = ItemFluidPacket.newStack(fluidStack);
            ItemStack view = StackInfo.loadFromNBT(StackInfo.itemStackToNBT(packet));
            if (view != null) {
                view.getTagCompound().setLong("mFluidDisplayAmount", amount);
            }

            return view;
        }

        return null;
    }

    public boolean matches(@Nullable FluidStack stack) {
        if (stack == null || stack.getFluid() != this.fluid) {
            return false;
        }

        NBTTagCompound otherTag = stack.tag;
        boolean thisHasTag = hasIdentityTag(this.tag);
        boolean otherHasTag = hasIdentityTag(otherTag);
        if (!thisHasTag && !otherHasTag) {
            return true;
        }

        if (!thisHasTag || !otherHasTag) {
            return false;
        }

        return this.tag.equals(otherTag);
    }

    public boolean matches(@Nullable Fluid fluid) {
        return fluid == this.fluid;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof AEFluidKey other) || this.fluid != other.fluid) {
            return false;
        }
        if (this.tag == null || other.tag == null) {
            return this.tag == other.tag;
        }
        return this.tag.equals(other.tag);
    }

    @Override
    public int hashCode() {
        return this.hashCode;
    }

    @Override
    public String toString() {
        return this.fluid.getName();
    }
}
