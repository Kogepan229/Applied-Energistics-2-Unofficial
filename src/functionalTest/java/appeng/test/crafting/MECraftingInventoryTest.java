package appeng.test.crafting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Collection;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants.NBT;

import org.junit.jupiter.api.Test;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.data.IAEStack;
import appeng.crafting.MECraftingInventory;
import appeng.util.item.AEItemStack;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

class MECraftingInventoryTest {

    @Test
    void keyNativeInsertExtractStillSupportsStackApi() {
        final MECraftingInventory inventory = new MECraftingInventory();
        final AEKey key = AEItemKey.of(new ItemStack(Items.diamond));

        inventory.inject(key, 8, Actionable.MODULATE);

        assertEquals(8, inventory.getAmount(key));
        assertEquals(3, inventory.extract(key, 3, Actionable.SIMULATE));
        assertEquals(8, inventory.getAmount(key));
        assertEquals(5, inventory.extractItems(key.toAEStack(5), Actionable.MODULATE).getStackSize());
        assertEquals(3, inventory.getAmount(key));
        assertEquals(3, inventory.extractItems(key.toAEStack(4), Actionable.SIMULATE).getStackSize());
    }

    @Test
    void fuzzyLookupReturnsKeyAmounts() {
        final MECraftingInventory inventory = new MECraftingInventory();
        final AEKey oakPlanks = AEItemKey.of(new ItemStack(Blocks.planks, 1, 0));
        final AEKey sprucePlanks = AEItemKey.of(new ItemStack(Blocks.planks, 1, 1));

        inventory.inject(oakPlanks, 4, Actionable.MODULATE);
        inventory.inject(sprucePlanks, 6, Actionable.MODULATE);

        final Collection<Object2LongMap.Entry<AEKey>> fuzzy = inventory.findFuzzy(oakPlanks, FuzzyMode.IGNORE_ALL);

        assertEquals(2, fuzzy.size());
        assertEquals(10, fuzzy.stream().mapToLong(Object2LongMap.Entry::getLongValue).sum());
    }

    @Test
    void writeInventoryKeepsLegacyAeStackListShape() {
        final MECraftingInventory inventory = new MECraftingInventory();
        inventory.inject(AEItemKey.of(new ItemStack(Items.gold_ingot)), 12, Actionable.MODULATE);

        final NBTTagList written = inventory.writeInventory();

        assertEquals(1, written.tagCount());
        final NBTTagCompound entry = written.getCompoundTagAt(0);
        assertFalse(entry.hasKey("key", NBT.TAG_COMPOUND));
        assertFalse(entry.hasKey("amount", NBT.TAG_LONG));
        assertNotNull(AEItemStack.loadItemStackFromNBT(entry));
    }

    @Test
    void readInventoryAcceptsLegacyItemStackEntries() {
        final NBTTagList legacyList = new NBTTagList();
        final NBTTagCompound legacyEntry = new NBTTagCompound();
        AEItemStack.create(new ItemStack(Items.iron_ingot, 7)).writeToNBT(legacyEntry);
        legacyList.appendTag(legacyEntry);

        final MECraftingInventory inventory = new MECraftingInventory();
        inventory.readInventory(legacyList);

        final IAEStack<?> restored = inventory.findPrecise(AEItemStack.create(new ItemStack(Items.iron_ingot)));
        assertNotNull(restored);
        assertEquals(7, restored.getStackSize());
    }
}
