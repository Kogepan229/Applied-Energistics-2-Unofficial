package appeng.me.storage;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants.NBT;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;

/** The existing cell format. Slot payloads are retained when only their quantities change. */
@NullMarked
final class CellNbtCodec implements appeng.api.storage.CellContentsCodec {

    private final NBTTagCompound tag;
    private final String typeId;
    private final String typesTag;
    private final String countTag;

    CellNbtCodec(NBTTagCompound tag, String typeId, String typesTag, String countTag) {
        this.tag = tag;
        this.typeId = typeId;
        this.typesTag = typesTag;
        this.countTag = countTag;
    }

    public int size() {
        return tag.getShort(typesTag);
    }

    @Nullable
    public AEKey key(int slot) {
        NBTTagCompound payload = tag.getCompoundTag("#" + slot);
        if (!payload.hasKey(AEKey.TYPE_FIELD, NBT.TAG_STRING)) {
            payload = (NBTTagCompound) payload.copy();
            payload.setString(AEKey.TYPE_FIELD, typeId);
        }
        AEKey key = AEKey.fromNBT(payload);
        return key != null && typeId.equals(key.getType().getId()) ? key : null;
    }

    public long amount(int slot) {
        long amount = tag.getLong("@" + slot);
        return amount > 0 ? amount : tag.getCompoundTag("#" + slot).getLong("Cnt");
    }

    public void append(int slot, AEKey key, long amount) {
        tag.setTag("#" + slot, key.toNBT());
        quantity(slot, amount);
    }

    public void quantity(int slot, long amount) {
        tag.setLong("@" + slot, amount);
        NBTTagCompound payload = tag.getCompoundTag("#" + slot);
        if (payload.hasKey("Cnt")) {
            payload.setLong("Cnt", amount);
        }
    }

    public void remove(int slot, int last) {
        if (slot != last) {
            tag.setTag("#" + slot, tag.getCompoundTag("#" + last));
            tag.setLong("@" + slot, amount(last));
        }
        tag.removeTag("#" + last);
        tag.removeTag("@" + last);
    }

    public void totals(int size, long amount) {
        if (size == 0) {
            tag.removeTag(typesTag);
            tag.removeTag(countTag);
        } else {
            tag.setShort(typesTag, (short) size);
            tag.setLong(countTag, amount);
        }
    }
}
