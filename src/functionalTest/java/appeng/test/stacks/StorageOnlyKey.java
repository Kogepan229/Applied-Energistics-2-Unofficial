package appeng.test.stacks;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypeRegistry;
import appeng.api.storage.data.IAEStack;
import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.objects.ObjectLongPair;

/** A registered storage key with deliberately no legacy stack adapter. */
@NullMarked
public final class StorageOnlyKey extends AEKey {

    public static final AEKeyType TYPE = new Type();
    public static final StorageOnlyKey INSTANCE = new StorageOnlyKey();

    static {
        AEKeyTypeRegistry.register(TYPE);
    }

    private StorageOnlyKey() {}

    @Override
    public AEKeyType getType() {
        return TYPE;
    }

    @Override
    public AEKey dropSecondary() {
        return this;
    }

    @Override
    public Object getPrimaryKey() {
        return this;
    }

    @Override
    protected void writeIdentityToNBT(NBTTagCompound out) {}

    @Override
    protected void writeIdentityToPacket(ByteBuf out) {}

    @Override
    public IAEStack<?> toAEStack(long amount) {
        throw new AssertionError("A storage query must not create a legacy stack");
    }

    @Override
    public String getId() {
        return TYPE.getId();
    }

    @Override
    public String getModId() {
        return "appeng-tests";
    }

    @Override
    public String getDisplayName() {
        return "Storage-only key";
    }

    @Override
    public IChatComponent getDisplayComponent() {
        return new ChatComponentText(getDisplayName());
    }

    @Override
    public @Nullable ItemStack wrapForDisplayOrFilter() {
        return null;
    }

    @Override
    public @Nullable ItemStack wrapForDisplayOrFilter(long amount) {
        return null;
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other == this;
    }

    @Override
    public int hashCode() {
        return 173;
    }

    private static final class Type extends AEKeyType {

        Type() {
            super("ae2-test-storage-only", StorageOnlyKey.class);
        }

        @Override
        public int getAmountPerOperation() {
            return 1;
        }

        @Override
        public int getAmountPerByte() {
            return 1;
        }

        @Override
        public int getAmountPerUnit() {
            return 1;
        }

        @Override
        public @Nullable String getUnitSymbol() {
            return null;
        }

        @Override
        public AEKey readFromNBT(NBTTagCompound input) {
            return INSTANCE;
        }

        @Override
        public AEKey readFromPacket(ByteBuf input) {
            return INSTANCE;
        }

        @Override
        public boolean isContainerItemForType(@Nullable ItemStack container) {
            return false;
        }

        @Override
        public @Nullable ObjectLongPair<AEKey> getStackFromContainerItem(ItemStack container) {
            return null;
        }

        @Override
        public @Nullable ObjectLongPair<AEKey> convertStackFromItem(ItemStack stack) {
            return null;
        }

        @Override
        public long getContainerItemCapacity(ItemStack container, AEKey key) {
            return 0;
        }

        @Override
        public ObjectLongPair<ItemStack> drainStackFromContainer(ItemStack container, AEKey key, long amount) {
            throw new UnsupportedOperationException();
        }

        @Override
        public @Nullable ItemStack clearFilledContainer(ItemStack container) {
            return null;
        }

        @Override
        public ObjectLongPair<ItemStack> fillContainer(ItemStack container, AEKey key, long amount) {
            throw new UnsupportedOperationException();
        }
    }
}
