package appeng.api.stacks;

import java.io.IOException;
import java.util.Objects;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.IChatComponent;

import org.jetbrains.annotations.NotNull;

import appeng.api.config.FuzzyMode;
import appeng.api.storage.data.IAEStack;
import appeng.core.AELog;
import io.netty.buffer.ByteBuf;

public abstract class AEKey {

    public static final String TYPE_FIELD = "StackType";

    public abstract AEKeyType getType();

    public abstract AEKey dropSecondary();

    public abstract Object getPrimaryKey();

    protected abstract void writeIdentityToNBT(NBTTagCompound output);

    protected abstract void writeIdentityToPacket(ByteBuf output) throws IOException;

    public int getFuzzySearchValue() {
        return 0;
    }

    public int getFuzzySearchMaxValue() {
        return 0;
    }

    /**
     * Whether this key type supports durability-style fuzzy range queries ({@link #makeFuzzyLowerBound},
     * {@link #makeFuzzyUpperBound}), as in Modern AE2.
     */
    public final boolean supportsFuzzyRangeSearch() {
        return this.getType().supportsFuzzyRangeSearch();
    }

    /**
     * Whether this key and {@code other} fall in the same fuzzy partition for {@code mode}.
     * <p>
     * Same class and {@link #getPrimaryKey()} are required. Subclasses with {@link #supportsFuzzyRangeSearch()}
     * implement detail via {@link #fuzzyEqualsWithRangeSupport(AEKey, FuzzyMode)}. Items use 1.7.10
     * {@link appeng.util.item.AEItemStack#fuzzyComparison} semantics in {@link AEItemKey}.
     */
    public boolean fuzzyEquals(@Nullable AEKey other, FuzzyMode mode) {
        if (other == null || this.getClass() != other.getClass()) {
            return false;
        }
        if (this.getPrimaryKey() != other.getPrimaryKey()) {
            return false;
        }
        if (mode == FuzzyMode.IGNORE_ALL) {
            return true;
        }
        if (!this.supportsFuzzyRangeSearch() || !other.supportsFuzzyRangeSearch()) {
            return true;
        }
        return fuzzyEqualsWithRangeSupport(other, mode);
    }

    /**
     * Called when both keys share runtime class and primary, {@code mode} is not {@link FuzzyMode#IGNORE_ALL}, and both
     * {@link #supportsFuzzyRangeSearch()}. Default matches Modern AE2 ({@code getFuzzySearchValue} /
     * {@code getFuzzySearchMaxValue}).
     */
    protected boolean fuzzyEqualsWithRangeSupport(AEKey other, FuzzyMode mode) {
        if (mode == FuzzyMode.PERCENT_99) {
            return this.getFuzzySearchValue() > 0 == other.getFuzzySearchValue() > 0;
        }
        int maxA = this.getFuzzySearchMaxValue();
        int maxB = other.getFuzzySearchMaxValue();
        if (maxA <= 0 || maxB <= 0) {
            return true;
        }
        float percentA = (float) this.getFuzzySearchValue() / maxA;
        float percentB = (float) other.getFuzzySearchValue() / maxB;
        return (percentA > mode.breakPoint) == (percentB > mode.breakPoint);
    }

    /**
     * Lower damage bound for 1.7.10 {@link appeng.util.item.ItemList} fuzzy {@code subSet} (same rules as before;
     * {@link AEItemKey} with {@code getFuzzySearchMaxValue()} &gt; 0 only).
     */
    public static int makeFuzzyLowerBound(@Nonnull AEKey key, FuzzyMode fuzzy) {
        AEItemKey itemKey = requireItemKeyWithDurabilityRange(key);
        if (fuzzy == FuzzyMode.IGNORE_ALL) {
            return 0;
        }
        if (fuzzy == FuzzyMode.PERCENT_99) {
            return itemKey.getFuzzySearchValue() <= 1 ? 0 : 2;
        }
        int breakpoint = fuzzy.calculateBreakPoint(itemKey.getFuzzySearchMaxValue());
        return breakpoint <= itemKey.getFuzzySearchValue() ? breakpoint : 0;
    }

    /**
     * Upper damage bound for 1.7.10 {@link appeng.util.item.ItemList} fuzzy {@code subSet}.
     */
    public static int makeFuzzyUpperBound(@Nonnull AEKey key, FuzzyMode fuzzy) {
        AEItemKey itemKey = requireItemKeyWithDurabilityRange(key);
        int maxValue = itemKey.getFuzzySearchMaxValue();
        if (fuzzy == FuzzyMode.IGNORE_ALL) {
            return maxValue + 1;
        }
        if (fuzzy == FuzzyMode.PERCENT_99) {
            return itemKey.getFuzzySearchValue() <= 1 ? 1 : maxValue + 1;
        }
        int breakpoint = fuzzy.calculateBreakPoint(maxValue);
        return itemKey.getFuzzySearchValue() < breakpoint ? breakpoint - 1 : maxValue + 1;
    }

    private static AEItemKey requireItemKeyWithDurabilityRange(AEKey key) {
        Objects.requireNonNull(key, "key");
        if (!(key instanceof AEItemKey itemKey)) {
            throw new IllegalArgumentException("Fuzzy damage bounds require AEItemKey");
        }
        if (!key.supportsFuzzyRangeSearch()) {
            throw new IllegalArgumentException("Key type does not support fuzzy range search");
        }
        if (itemKey.getFuzzySearchMaxValue() <= 0) {
            throw new IllegalArgumentException("Key has no positive max damage for fuzzy bounds");
        }
        return itemKey;
    }

    public final int getAmountPerOperation() {
        return this.getType().getAmountPerOperation();
    }

    public final int getAmountPerByte() {
        return this.getType().getAmountPerByte();
    }

    public final int getAmountPerUnit() {
        return this.getType().getAmountPerUnit();
    }

    @NotNull
    public final IAEStack<?> toAEStack() {
        return this.toAEStack(this.getAmountPerUnit());
    }

    @NotNull
    public abstract IAEStack<?> toAEStack(long amount);

    public abstract String getId();

    public abstract String getModId();

    @Nonnull
    public abstract String getDisplayName();

    @Nonnull
    public abstract IChatComponent getDisplayComponent();

    @Nullable
    public abstract ItemStack wrapForDisplayOrFilter();

    /**
     * Like {@link #wrapForDisplayOrFilter()} but with a stack size / fluid amount suitable for display or filtering.
     * For items this is {@link ItemStack#stackSize}; default display for fluids uses {@code 1000} via the no-arg
     * overload.
     */
    @Nullable
    public abstract ItemStack wrapForDisplayOrFilter(long amount);

    public boolean hasTag() {
        return false;
    }

    @Nonnull
    public final NBTTagCompound toNBT() {
        NBTTagCompound output = new NBTTagCompound();
        this.writeToNBT(output);
        return output;
    }

    public final void writeToNBT(NBTTagCompound output) {
        output.setString(TYPE_FIELD, this.getType().getId());
        this.writeIdentityToNBT(output);
    }

    public final void writeToPacket(ByteBuf output) throws IOException {
        output.writeByte(AEKeyTypeRegistry.getNetworkId(this.getType()));
        this.writeIdentityToPacket(output);
    }

    @Nullable
    public static AEKey fromNBT(@Nullable NBTTagCompound input) {
        if (input == null || input.hasNoTags()) {
            return null;
        }

        String typeId = input.getString(TYPE_FIELD);
        AEKeyType type = typeId.isEmpty() ? null : AEKeyType.fromId(typeId);
        if (type == null) {
            AELog.warn("Cannot deserialize AEKey from nbt %s because key type is missing.", input);
            return null;
        }

        return type.readFromNBT(input);
    }

    public static void writeKey(ByteBuf output, @Nullable AEKey key) throws IOException {
        if (key == null) {
            output.writeByte(AEKeyTypeRegistry.NULL_NETWORK_ID);
        } else {
            key.writeToPacket(output);
        }
    }

    @Nullable
    public static AEKey readKey(ByteBuf input) throws IOException {
        byte typeId = input.readByte();
        if (typeId == AEKeyTypeRegistry.NULL_NETWORK_ID) {
            return null;
        }

        AEKeyType keyType = AEKeyTypeRegistry.getByNetworkId(typeId);
        if (keyType == null) {
            AELog.warn("Cannot deserialize AEKey from packet because key type %s is missing.", typeId);
            return null;
        }

        return keyType.readFromPacket(input);
    }

    public final boolean matches(@Nullable AEKey key) {
        return this.equals(key);
    }

    @Override
    public abstract boolean equals(Object obj);

    @Override
    public abstract int hashCode();
}
