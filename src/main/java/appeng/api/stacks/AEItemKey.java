package appeng.api.stacks;

import java.io.IOException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.IChatComponent;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

import appeng.api.config.FuzzyMode;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.Platform;
import appeng.util.item.AEItemStack;
import appeng.util.item.AESharedNBT;
import cpw.mods.fml.common.registry.GameRegistry;
import cpw.mods.fml.common.registry.GameRegistry.UniqueIdentifier;
import io.netty.buffer.ByteBuf;

public final class AEItemKey extends AEKey {

    private final Item item;
    private final int damage;
    private final ItemStack stack;
    private final NBTTagCompound tag;
    private String modId;
    private final int hashCode;

    private AEItemKey(@NotNull ItemStack stack, @Nullable NBTTagCompound tag) {
        if (stack.getItem() == null) {
            throw new IllegalArgumentException("item is null");
        }
        this.stack = stack;
        this.item = stack.getItem();
        this.damage = getDamageHack(this.stack);
        this.tag = hasIdentityTag(tag) ? tag : null;
        this.stack.stackSize = 1;
        this.stack.setTagCompound(this.tag == null ? null : (NBTTagCompound) this.tag.copy());
        this.hashCode = (Item.getIdFromItem(item) << Platform.DEF_OFFSET | damage)
                ^ (this.tag == null ? 0 : System.identityHashCode(this.tag));
    }

    // Preserve legacy damage behavior by asking a neutral Item for the stack damage.
    private static int getDamageHack(@NotNull ItemStack stack) {
        return Items.blaze_rod.getDamage(stack);
    }

    @Nullable
    public static AEItemKey of(@Nullable ItemStack stack) {
        if (stack == null || stack.getItem() == null) {
            return null;
        }

        return ofInternal(stack.getItem(), getDamageHack(stack), stack.getTagCompound());
    }

    public static AEItemKey of(Item item) {
        return ofInternal(item, 0, null);
    }

    @ApiStatus.Internal
    public static AEItemKey ofInternal(Item item, int damage, @Nullable NBTTagCompound tag) {
        ItemStack stack = new ItemStack(item, 1, damage);
        stack.setTagCompound(tag);
        return ofInternal(stack);
    }

    private static AEItemKey ofInternal(@NotNull ItemStack stack) {
        NBTTagCompound normalizedTag = normalizeTag(stack, stack.getTagCompound());
        return new AEItemKey(stack, normalizedTag);
    }

    @Nullable
    private static NBTTagCompound normalizeTag(ItemStack stack, @Nullable NBTTagCompound tag) {
        if (tag == null) {
            return null;
        }
        if (AESharedNBT.isShared(tag)) {
            return tag;
        }
        if (tag.hasNoTags()) {
            return null;
        }

        return AESharedNBT.getSharedTagCompound(tag, stack);
    }

    private static boolean hasIdentityTag(@Nullable NBTTagCompound tag) {
        return tag != null && (AESharedNBT.isShared(tag) || !tag.hasNoTags());
    }

    private static String getModName(@Nullable UniqueIdentifier uniqueIdentifier) {
        if (uniqueIdentifier == null) {
            return "** Null";
        }

        return uniqueIdentifier.modId == null ? "** Null" : uniqueIdentifier.modId;
    }

    @Nullable
    public static AEItemKey fromNBT(@Nullable NBTTagCompound input) {
        if (input == null || input.hasNoTags()) {
            return null;
        }

        ItemStack stack = ItemStack.loadItemStackFromNBT(input);
        if (stack == null || stack.getItem() == null) return null;

        stack.stackSize = 1;
        return ofInternal(stack);
    }

    @Nullable
    public static AEItemKey fromPacket(ByteBuf input) throws IOException {
        PacketBuffer pb = new PacketBuffer(input);
        int id = pb.readVarIntFromBuffer();
        if (id < 0) return null;

        Item item = Item.getItemById(id);
        int damage = input.readShort();
        NBTTagCompound tag = pb.readNBTTagCompoundFromBuffer();

        if (item == null) {
            return null;
        }

        return ofInternal(item, damage, tag);
    }

    @Override
    public AEKeyType getType() {
        return AEKeyType.items();
    }

    @Override
    public AEItemKey dropSecondary() {
        return this.damage == 0 && this.tag == null ? this : AEItemKey.of(this.item);
    }

    @Override
    public Item getPrimaryKey() {
        return this.item;
    }

    @Override
    protected void writeIdentityToNBT(NBTTagCompound output) {
        stack.writeToNBT(output);
        output.removeTag("Count");
    }

    @Override
    protected void writeIdentityToPacket(ByteBuf output) throws IOException {
        PacketBuffer pb = new PacketBuffer(output);
        pb.writeVarIntToBuffer(Item.getIdFromItem(this.item));
        pb.writeShort(this.damage);
        pb.writeNBTTagCompoundToBuffer(this.tag);
    }

    @NotNull
    public Item getItem() {
        return this.item;
    }

    @NotNull
    public ItemStack getReadonlyStack() {
        return this.stack;
    }

    public int getDamage() {
        return this.damage;
    }

    public int getItemDamage() {
        return this.damage;
    }

    @Override
    public int getFuzzySearchValue() {
        return this.stack.getItemDamageForDisplay();
    }

    @Override
    public int getFuzzySearchMaxValue() {
        return this.stack.getMaxDamage();
    }

    /**
     * 1.7.10 item semantics aligned with {@link appeng.util.item.AEItemStack#fuzzyComparison} (not the generic
     * {@link AEKey#fuzzyEqualsWithRangeSupport} ratio).
     */
    @Override
    protected boolean fuzzyEqualsWithRangeSupport(AEKey other, FuzzyMode mode) {
        AEItemKey o = (AEItemKey) other;
        if (!this.item.isDamageable()) {
            return this.damage == o.damage;
        }
        int maxA = this.getFuzzySearchMaxValue();
        int maxB = o.getFuzzySearchMaxValue();
        if (maxA <= 0 || maxB <= 0) {
            return this.damage == o.damage;
        }
        try {
            if (mode == FuzzyMode.PERCENT_99) {
                return (this.getFuzzySearchValue() > 1) == (o.getFuzzySearchValue() > 1);
            }
            float durabilityA = 1.0f - (float) this.getFuzzySearchValue() / maxA;
            float durabilityB = 1.0f - (float) o.getFuzzySearchValue() / maxB;
            return (durabilityA > mode.breakPoint) == (durabilityB > mode.breakPoint);
        } catch (Throwable e) {
            if (mode == FuzzyMode.PERCENT_99) {
                return (this.damage > 1) == (o.damage > 1);
            }
            float damagedA = (float) this.damage / maxA;
            float damagedB = (float) o.damage / maxB;
            return (damagedA > mode.breakPoint) == (damagedB > mode.breakPoint);
        }
    }

    @Override
    public String getId() {
        return String.valueOf(Item.itemRegistry.getNameForObject(this.item));
    }

    @Override
    public String getModId() {
        if (this.modId == null) {
            this.modId = getModName(GameRegistry.findUniqueIdentifierFor(this.item));
        }

        return this.modId;
    }

    @Override
    @Nonnull
    public String getDisplayName() {
        try {
            String name = this.stack.getDisplayName();
            if (name == null || name.isEmpty()) {
                name = this.getItem().getUnlocalizedName(this.stack);
            }
            return name == null ? "** Null" : name;
        } catch (final Exception errA) {
            try {
                final String n = this.stack.getUnlocalizedName();
                return n == null ? "** Null" : n;
            } catch (final Exception errB) {
                return "** Exception";
            }
        }
    }

    @Override
    @NotNull
    public IChatComponent getDisplayComponent() {
        return this.stack.func_151000_E();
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

    @Nonnull
    public ItemStack toStack() {
        return this.toStack(1);
    }

    @Nonnull
    public ItemStack toStack(long amount) {
        int count = amount > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) amount;
        ItemStack stack = this.stack.copy();
        stack.stackSize = count;
        return stack;
    }

    @Override
    @NotNull
    public IAEItemStack toAEStack(long amount) {
        return AEItemStack.create(this.toStack(amount)).setStackSize(amount);
    }

    @Nullable
    @Override
    public ItemStack wrapForDisplayOrFilter() {
        return wrapForDisplayOrFilter(1L);
    }

    @Nullable
    @Override
    public ItemStack wrapForDisplayOrFilter(long amount) {
        return this.toStack(amount);
    }

    public boolean matches(ItemStack stack) {
        if (stack == null || stack.getItem() != this.item || Items.blaze_rod.getDamage(stack) != this.damage) {
            return false;
        }

        NBTTagCompound otherTag = stack.getTagCompound();
        boolean thisHasTag = hasIdentityTag(this.tag);
        boolean otherHasTag = hasIdentityTag(otherTag);
        if (!thisHasTag && !otherHasTag) {
            return true;
        }

        if (!thisHasTag || !otherHasTag) {
            return false;
        }

        if (AESharedNBT.isShared(otherTag)) {
            return this.tag == otherTag;
        }

        return this.tag.equals(otherTag);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof AEItemKey other)) {
            return false;
        }
        return this.item == other.item && this.damage == other.damage && this.tag == other.tag;
    }

    @Override
    public int hashCode() {
        return this.hashCode;
    }

    @Override
    public String toString() {
        return this.toStack().toString();
    }
}
