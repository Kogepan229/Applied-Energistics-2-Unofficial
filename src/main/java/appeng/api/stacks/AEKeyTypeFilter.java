package appeng.api.stacks;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants.NBT;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import cpw.mods.fml.common.network.ByteBufUtils;
import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.objects.Reference2BooleanMap;
import it.unimi.dsi.fastutil.objects.Reference2BooleanMaps;
import it.unimi.dsi.fastutil.objects.Reference2BooleanOpenHashMap;

/**
 * Key-type selection used by storage queries. Persisted IDs and field names match the legacy stack-type filter. Copy
 * before retaining a mutable selection as a query identity.
 */
@NullMarked
public class AEKeyTypeFilter {

    public static final String NBT_FILTERS = "typeFilters";
    private static final String NBT_TYPE_ID = "typeId";
    private static final String NBT_VALUE = "value";

    private final Reference2BooleanMap<AEKeyType> filters;

    public AEKeyTypeFilter() {
        this.filters = createDefaultMap();
    }

    public AEKeyTypeFilter(final AEKeyTypeFilter other) {
        this.filters = new Reference2BooleanOpenHashMap<>();
        for (Reference2BooleanMap.Entry<AEKeyType> entry : other.filters.reference2BooleanEntrySet()) {
            this.filters.put(entry.getKey(), entry.getBooleanValue());
        }
    }

    // Full GUI packet representation; IDs use the same strings as NBT.
    public AEKeyTypeFilter(final ByteBuf buf) {
        this.filters = createDefaultMap();

        final int size = buf.readInt();
        for (int i = 0; i < size; i++) {
            final String typeId = ByteBufUtils.readUTF8String(buf);
            final boolean value = buf.readBoolean();
            final AEKeyType type = AEKeyTypeRegistry.get(typeId);
            if (type != null) {
                this.filters.put(type, value);
            }
        }
    }

    private static Reference2BooleanMap<AEKeyType> createDefaultMap() {
        final Reference2BooleanMap<AEKeyType> map = new Reference2BooleanOpenHashMap<>();
        for (AEKeyType type : AEKeyTypeRegistry.getAllTypes()) {
            map.put(type, true);
        }
        return map;
    }

    public void readFromNBT(final NBTTagCompound tag) {
        if (!tag.hasKey(NBT_FILTERS)) {
            return;
        }

        this.filters.clear();
        this.filters.putAll(createDefaultMap());

        final NBTTagList list = tag.getTagList(NBT_FILTERS, NBT.TAG_COMPOUND);
        for (int i = 0; i < list.tagCount(); i++) {
            final NBTTagCompound entryTag = list.getCompoundTagAt(i);
            final String typeId = entryTag.getString(NBT_TYPE_ID);
            final boolean value = entryTag.getBoolean(NBT_VALUE);
            final AEKeyType type = AEKeyTypeRegistry.get(typeId);
            if (type != null) {
                this.filters.put(type, value);
            }
        }
    }

    public void writeToNBT(final NBTTagCompound tag) {
        final NBTTagList list = new NBTTagList();
        for (Reference2BooleanMap.Entry<AEKeyType> entry : this.filters.reference2BooleanEntrySet()) {
            final boolean value = entry.getBooleanValue();
            if (value) {
                continue; // Skip default
            }

            final NBTTagCompound entryTag = new NBTTagCompound();
            entryTag.setString(NBT_TYPE_ID, entry.getKey().getId());
            entryTag.setBoolean(NBT_VALUE, value);
            list.appendTag(entryTag);
        }

        tag.setTag(NBT_FILTERS, list);
    }

    public boolean isEnabled(final AEKeyType type) {
        return this.filters.getBoolean(type);
    }

    public void copyFrom(final AEKeyTypeFilter other) {
        this.filters.clear();
        this.filters.putAll(createDefaultMap());
        for (Reference2BooleanMap.Entry<AEKeyType> entry : other.filters.reference2BooleanEntrySet()) {
            this.filters.put(entry.getKey(), entry.getBooleanValue());
        }
    }

    public Reference2BooleanMap<AEKeyType> getKeyTypeFilters() {
        return Reference2BooleanMaps.unmodifiable(new Reference2BooleanOpenHashMap<>(this.filters));
    }

    public void setEnabled(final AEKeyType type, final boolean enabled) {
        this.filters.put(type, enabled);
    }

    public boolean toggle(final AEKeyType type) {
        final boolean next = !this.filters.getBoolean(type);
        this.filters.put(type, next);
        return next;
    }

    public void setOnlyEnabled(final AEKeyType targetType) {
        for (AEKeyType type : AEKeyTypeRegistry.getAllTypes()) {
            this.filters.put(type, type == targetType);
        }
    }

    public void setAllEnabled(final boolean enabled) {
        for (AEKeyType type : AEKeyTypeRegistry.getAllTypes()) {
            this.filters.put(type, enabled);
        }
    }

    public Iterable<AEKeyType> getEnabledKeyTypes() {
        final List<AEKeyType> enabledTypes = new ArrayList<>();
        for (Reference2BooleanMap.Entry<AEKeyType> entry : this.filters.reference2BooleanEntrySet()) {
            if (entry.getBooleanValue()) {
                enabledTypes.add(entry.getKey());
            }
        }
        return enabledTypes;
    }

    public void writeToPacket(final ByteBuf buf) {
        buf.writeInt(this.filters.size());
        for (Reference2BooleanMap.Entry<AEKeyType> entry : this.filters.reference2BooleanEntrySet()) {
            ByteBufUtils.writeUTF8String(buf, entry.getKey().getId());
            buf.writeBoolean(entry.getBooleanValue());
        }
    }

    @Override
    public boolean equals(final @Nullable Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof AEKeyTypeFilter other)) {
            return false;
        }
        return this.filters.equals(other.filters);
    }

    @Override
    public int hashCode() {
        return this.filters.hashCode();
    }
}
