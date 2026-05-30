package appeng.api.stacks;

import java.io.IOException;

import javax.annotation.Nullable;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.jetbrains.annotations.NotNull;

import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.objects.ObjectLongImmutablePair;
import it.unimi.dsi.fastutil.objects.ObjectLongPair;

final class ItemKeyType extends AEKeyType {

    ItemKeyType() {
        super("item", AEItemKey.class);
    }

    @Override
    public int getAmountPerOperation() {
        return 1;
    }

    @Override
    public int getAmountPerByte() {
        return 8;
    }

    @Override
    public int getAmountPerUnit() {
        return 1;
    }

    @Nullable
    @Override
    public String getUnitSymbol() {
        return null;
    }

    @Override
    public boolean supportsFuzzyRangeSearch() {
        return true;
    }

    @Nullable
    @Override
    public AEKey readFromNBT(NBTTagCompound input) {
        return AEItemKey.fromNBT(input);
    }

    @Nullable
    @Override
    public AEKey readFromPacket(ByteBuf input) throws IOException {
        return AEItemKey.fromPacket(input);
    }

    @Override
    public boolean isContainerItemForType(@Nullable ItemStack container) {
        return false;
    }

    @Nullable
    @Override
    public ObjectLongPair<AEKey> getStackFromContainerItem(@NotNull ItemStack container) {
        return null;
    }

    @Nullable
    @Override
    public ObjectLongPair<AEKey> convertStackFromItem(@NotNull ItemStack itemStack) {
        return null;
    }

    @Override
    public long getContainerItemCapacity(@NotNull ItemStack container, @NotNull AEKey key) {
        return 0;
    }

    @Override
    public @NotNull ObjectLongPair<ItemStack> drainStackFromContainer(@NotNull ItemStack container, @NotNull AEKey key,
            long amount) {
        if (!(key instanceof AEItemKey)) {
            throw new IllegalArgumentException("Cannot drain a non-item key from an item container");
        }

        return new ObjectLongImmutablePair<>(container.copy(), 0);
    }

    @Nullable
    @Override
    public ItemStack clearFilledContainer(@NotNull ItemStack container) {
        return null;
    }

    @Override
    public @NotNull ObjectLongPair<ItemStack> fillContainer(@NotNull ItemStack container, @NotNull AEKey key,
            long amount) {
        if (!(key instanceof AEItemKey)) {
            throw new IllegalArgumentException("Cannot fill an item container with a non-item key");
        }

        return new ObjectLongImmutablePair<>(null, 0);
    }
}
