package appeng.test.stacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.oredict.OreDictionary;

import org.junit.jupiter.api.Test;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

public class KeyCounterFunctionalTest {

    @Test
    public void testAddSetRemoveAndRemoveZeros() {
        KeyCounter counter = new KeyCounter();
        AEItemKey key = itemKey(Items.diamond, 0);

        counter.add(key, 1);
        counter.add(key, 2);
        assertEquals(3, counter.get(key));
        assertEquals(1, counter.size());

        counter.set(key, 5);
        assertEquals(5, counter.remove(key));
        assertEquals(0, counter.get(key));
        assertEquals(0, counter.size());

        counter.add(key, 1);
        counter.remove(key, 1);
        assertEquals(1, counter.size());

        counter.removeZeros();
        assertEquals(0, counter.size());
    }

    @Test
    public void testAddAllAndRemoveAllMergeAmounts() {
        KeyCounter base = new KeyCounter();
        KeyCounter delta = new KeyCounter();
        AEItemKey itemA = itemKey(Items.spawn_egg, 1, "a");
        AEItemKey itemB = itemKey(Items.spawn_egg, 2, "b");
        AEFluidKey fluid = fluidKey("tagged");

        base.add(itemA, 5);
        delta.add(itemA, 2);
        delta.add(itemB, 3);
        delta.add(fluid, 1000);

        base.addAll(delta);
        assertEquals(7, base.get(itemA));
        assertEquals(3, base.get(itemB));
        assertEquals(1000, base.get(fluid));

        base.removeAll(delta);
        assertEquals(5, base.get(itemA));
        assertEquals(0, base.get(itemB));
        assertEquals(0, base.get(fluid));
    }

    @Test
    public void testDamageableItemFuzzySearchUsesLegacyDamageRanges() {
        KeyCounter counter = new KeyCounter();
        AEItemKey undamaged = sword(0);
        AEItemKey barelyDamaged = sword(1);
        AEItemKey lightlyDamaged = sword(10);
        AEItemKey heavilyDamaged = sword(1000);

        counter.add(undamaged, 1);
        counter.add(barelyDamaged, 1);
        counter.add(lightlyDamaged, 1);
        counter.add(heavilyDamaged, 1);

        assertKeys(counter.findFuzzy(undamaged, FuzzyMode.PERCENT_99), undamaged, barelyDamaged);
        assertKeys(counter.findFuzzy(lightlyDamaged, FuzzyMode.PERCENT_99), lightlyDamaged, heavilyDamaged);
        assertKeys(counter.findFuzzy(undamaged, FuzzyMode.PERCENT_50), undamaged, barelyDamaged, lightlyDamaged);
        assertKeys(counter.findFuzzy(heavilyDamaged, FuzzyMode.PERCENT_50), heavilyDamaged);
        assertKeys(
                counter.findFuzzy(undamaged, FuzzyMode.IGNORE_ALL),
                undamaged,
                barelyDamaged,
                lightlyDamaged,
                heavilyDamaged);
    }

    @Test
    public void testNonDamageableFuzzySearchIsSplitByMetadataAndIgnoresNbt() {
        KeyCounter counter = new KeyCounter();
        AEItemKey metaOneA = itemKey(Items.spawn_egg, 1, "a");
        AEItemKey metaOneB = itemKey(Items.spawn_egg, 1, "b");
        AEItemKey metaTwo = itemKey(Items.spawn_egg, 2, "a");

        counter.add(metaOneA, 1);
        counter.add(metaOneB, 1);
        counter.add(metaTwo, 1);

        assertKeys(counter.findFuzzy(itemKey(Items.spawn_egg, 1), FuzzyMode.IGNORE_ALL), metaOneA, metaOneB);
        assertKeys(counter.findFuzzy(itemKey(Items.spawn_egg, 2), FuzzyMode.IGNORE_ALL), metaTwo);
    }

    @Test
    public void testFluidFuzzySearchIgnoresNbtForSameFluid() {
        KeyCounter counter = new KeyCounter();
        AEFluidKey plainWater = fluidKey(null);
        AEFluidKey taggedWater = fluidKey("tagged");

        counter.add(plainWater, 1000);
        counter.add(taggedWater, 2000);

        assertKeys(counter.findFuzzy(plainWater, FuzzyMode.IGNORE_ALL), plainWater, taggedWater);
    }

    @Test
    public void testOreDictionaryWildcardEquivalentSearchesAllMetadata() {
        KeyCounter counter = new KeyCounter();
        String oreName = "keyCounterFunctionalTestOre";
        AEItemKey metaOne = itemKey(Items.dye, 1);
        AEItemKey metaTwo = itemKey(Items.dye, 2);

        OreDictionary.registerOre(oreName, new ItemStack(Items.dye, 1, 0));
        OreDictionary.registerOre(oreName, new ItemStack(Items.dye, 1, OreDictionary.WILDCARD_VALUE));

        counter.add(metaOne, 1);
        counter.add(metaTwo, 1);

        assertKeys(counter.findFuzzy(itemKey(Items.dye, 0), FuzzyMode.IGNORE_ALL), metaOne, metaTwo);
    }

    @Test
    public void testNullArgumentsMatchModernKeyCounter() {
        KeyCounter counter = new KeyCounter();

        assertThrows(NullPointerException.class, () -> counter.add(null, 1));
        assertThrows(NullPointerException.class, () -> counter.get(null));
        assertThrows(NullPointerException.class, () -> counter.findFuzzy(null, FuzzyMode.IGNORE_ALL));
    }

    private static AEItemKey sword(int damage) {
        return AEItemKey.of(new ItemStack(Items.diamond_sword, 1, damage));
    }

    private static AEItemKey itemKey(net.minecraft.item.Item item, int damage) {
        return itemKey(item, damage, null);
    }

    private static AEItemKey itemKey(net.minecraft.item.Item item, int damage, String tagValue) {
        ItemStack stack = new ItemStack(item, 1, damage);
        if (tagValue != null) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("key-counter-test", tagValue);
            stack.setTagCompound(tag);
        }
        return AEItemKey.of(stack);
    }

    private static AEFluidKey fluidKey(String tagValue) {
        FluidStack stack = new FluidStack(FluidRegistry.WATER, 1000);
        if (tagValue != null) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("key-counter-test", tagValue);
            stack.tag = tag;
        }
        return AEFluidKey.of(stack);
    }

    private static void assertKeys(Collection<Object2LongMap.Entry<AEKey>> entries, AEKey... expectedKeys) {
        Set<AEKey> actual = entries.stream().map(Object2LongMap.Entry::getKey).collect(Collectors.toSet());
        Set<AEKey> expected = new HashSet<>();
        Collections.addAll(expected, expectedKeys);
        assertEquals(expected, actual);
    }
}
