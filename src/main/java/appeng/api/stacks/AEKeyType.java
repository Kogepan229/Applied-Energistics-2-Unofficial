package appeng.api.stacks;

import java.io.IOException;

import javax.annotation.Nullable;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.jetbrains.annotations.NotNull;

import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.objects.ObjectLongPair;

public abstract class AEKeyType {

    private static final AEKeyType ITEMS = new ItemKeyType();
    private static final AEKeyType FLUIDS = new FluidKeyType();

    private final String id;
    private final Class<? extends AEKey> keyClass;

    protected AEKeyType(String id, Class<? extends AEKey> keyClass) {
        this.id = id;
        this.keyClass = keyClass;
    }

    public static AEKeyType items() {
        return ITEMS;
    }

    public static AEKeyType fluids() {
        return FLUIDS;
    }

    @Nullable
    public static AEKeyType fromId(String id) {
        return AEKeyTypeRegistry.get(id);
    }

    public final String getId() {
        return this.id;
    }

    public final Class<? extends AEKey> getKeyClass() {
        return this.keyClass;
    }

    public final boolean contains(AEKey key) {
        return this.keyClass.isInstance(key);
    }

    @Nullable
    public final AEKey tryCast(AEKey key) {
        return this.keyClass.isInstance(key) ? this.keyClass.cast(key) : null;
    }

    public abstract int getAmountPerOperation();

    public abstract int getAmountPerByte();

    public abstract int getAmountPerUnit();

    @Nullable
    public abstract String getUnitSymbol();

    public boolean supportsFuzzyRangeSearch() {
        return false;
    }

    @Nullable
    public abstract AEKey readFromNBT(NBTTagCompound input);

    @Nullable
    public abstract AEKey readFromPacket(ByteBuf input) throws IOException;

    @Override
    public String toString() {
        return this.id;
    }

    public abstract boolean isContainerItemForType(@Nullable ItemStack container);

    /**
     * Only accepts a single container item ({@code stackSize == 1}). Implementations must not mutate the passed
     * {@link ItemStack}.
     *
     * @param container container item for this type
     * @return key and contained amount, or null if the container does not hold this type
     */
    @Nullable
    public abstract ObjectLongPair<AEKey> getStackFromContainerItem(@NotNull ItemStack container);

    /**
     * Only accepts a single item ({@code stackSize == 1}). Implementations must not mutate the passed
     * {@link ItemStack}.
     *
     * mainly used for GT Fluid Display and TC4 aspect item
     *
     * @param itemStack should not be container
     * @return key and amount
     */
    @Nullable
    public abstract ObjectLongPair<AEKey> convertStackFromItem(@NotNull ItemStack itemStack);

    /**
     * @param container container item for this type
     * @param key       type for capacity. For containers that only accept certain types.
     * @return capacity for key
     */
    public abstract long getContainerItemCapacity(@NotNull ItemStack container, @NotNull AEKey key);

    /**
     * Only accepts a single container item ({@code stackSize == 1}). Implementations must not mutate the passed
     * {@link ItemStack}.
     *
     * @param key    to drain
     * @param amount to drain
     * @return drained container and drained amount, or null if not drained
     */
    @NotNull
    public abstract ObjectLongPair<ItemStack> drainStackFromContainer(@NotNull ItemStack container, @NotNull AEKey key,
            long amount);

    /**
     * @param container filled container
     * @return empty container
     */
    @Nullable
    public abstract ItemStack clearFilledContainer(@NotNull ItemStack container);

    /**
     * Only accepts a single container item ({@code stackSize == 1}). Implementations must not mutate the passed
     * {@link ItemStack}.
     *
     * @return filled container and amount
     */
    @NotNull
    public abstract ObjectLongPair<ItemStack> fillContainer(@NotNull ItemStack container, @NotNull AEKey key,
            long amount);
}
