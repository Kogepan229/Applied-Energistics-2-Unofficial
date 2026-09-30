package appeng.test.stacks;

import static org.junit.jupiter.api.Assertions.*;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import org.junit.jupiter.api.Test;

import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypeFilter;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.util.AEStackTypeFilter;
import appeng.util.item.AEFluidStackType;
import appeng.util.item.AEItemStackType;
import io.netty.buffer.Unpooled;

public class AEKeyTypeFilterFunctionalTest {

    @Test
    void readsLegacyNbtAndWritesTheSameDisabledTypeIds() {
        NBTTagCompound saved = new NBTTagCompound();
        NBTTagCompound item = new NBTTagCompound();
        item.setString("typeId", "item");
        item.setBoolean("value", false);
        NBTTagList list = new NBTTagList();
        list.appendTag(item);
        saved.setTag("typeFilters", list);
        AEKeyTypeFilter filter = new AEKeyTypeFilter();
        filter.readFromNBT(saved);
        assertFalse(filter.isEnabled(AEKeyType.items()));
        assertTrue(filter.isEnabled(AEKeyType.fluids()));
        NBTTagCompound written = new NBTTagCompound();
        filter.writeToNBT(written);
        assertEquals(saved, written);
        AEStackTypeFilter legacy = new AEStackTypeFilter();
        legacy.readFromNBT(written);
        assertFalse(legacy.isEnabled(AEItemStackType.ITEM_STACK_TYPE));
        assertTrue(legacy.isEnabled(AEFluidStackType.FLUID_STACK_TYPE));
        assertEquals(filter, legacy);
        assertEquals(legacy, filter);
        assertEquals(filter.hashCode(), legacy.hashCode());
    }

    @Test
    void storageOnlyTypesSurviveCopiesAndFullPacketsWithoutLegacyRegistration() {
        AEKeyType type = StorageOnlyKey.TYPE;
        assertNull(AEStackTypeRegistry.getType(type.getId()));
        AEKeyTypeFilter filter = new AEKeyTypeFilter();
        filter.setOnlyEnabled(type);
        AEKeyTypeFilter copy = new AEKeyTypeFilter(filter);
        filter.setEnabled(type, false);
        assertTrue(copy.isEnabled(type));
        assertFalse(copy.isEnabled(AEKeyType.items()));
        var buffer = Unpooled.buffer();
        try {
            copy.writeToPacket(buffer);
            assertEquals(copy, new AEKeyTypeFilter(buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
    }

    @Test
    void pairedRegistrationRejectsMismatchedAdaptersBeforeChangingRegistries() {
        assertThrows(
                IllegalArgumentException.class,
                () -> AEStackTypeRegistry.register(AEKeyType.items(), AEFluidStackType.FLUID_STACK_TYPE));
        assertSame(AEItemStackType.ITEM_STACK_TYPE, AEStackTypeRegistry.getType("item"));
        assertSame(AEFluidStackType.FLUID_STACK_TYPE, AEStackTypeRegistry.getType("fluid"));
        assertSame(AEKeyType.items(), AEItemStackType.ITEM_STACK_TYPE.getKeyType());
        assertSame(AEKeyType.fluids(), AEFluidStackType.FLUID_STACK_TYPE.getKeyType());
    }
}
