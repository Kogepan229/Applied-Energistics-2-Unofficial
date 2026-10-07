package appeng.test.stacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidRegistry;

import org.junit.jupiter.api.Test;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

public class KeyCounterFuzzyMatchFunctionalTest {

    @Test
    void predicateMatchesTheCounterLookupForEveryPair() {
        List<AEKey> keys = new ArrayList<>();
        int maxDamage = Items.diamond_sword.getMaxDamage();
        for (int damage : new int[] { 0, 1, 2, maxDamage / 4, maxDamage / 2, maxDamage - 1, maxDamage }) {
            keys.add(AEItemKey.of(new ItemStack(Items.diamond_sword, 1, damage)));
        }
        keys.add(AEItemKey.of(new ItemStack(Items.iron_sword)));
        for (int meta = 0; meta < 4; meta++) {
            keys.add(AEItemKey.of(new ItemStack(Items.dye, 1, meta)));
            // Planks are registered in the OreDictionary with wildcard metadata.
            keys.add(AEItemKey.of(new ItemStack(Blocks.planks, 1, meta)));
        }
        keys.add(AEItemKey.of(new ItemStack(Items.iron_ingot)));
        keys.add(AEItemKey.of(new ItemStack(Items.stick)));
        keys.add(AEFluidKey.of(FluidRegistry.WATER));
        keys.add(AEFluidKey.of(FluidRegistry.LAVA));
        keys.add(StorageOnlyKey.INSTANCE);

        int matches = 0;
        for (FuzzyMode mode : FuzzyMode.values()) {
            for (AEKey filter : keys) {
                for (AEKey candidate : keys) {
                    KeyCounter single = new KeyCounter();
                    single.set(candidate, 1);
                    boolean expected = !single.findFuzzy(filter, mode).isEmpty();
                    assertEquals(
                            expected,
                            KeyCounter.matchesFuzzy(filter, mode, candidate),
                            () -> "filter=" + filter + " candidate=" + candidate + " mode=" + mode);
                    if (expected) matches++;
                }
            }
        }
        // Guard against a matrix that only exercises trivial cases.
        assertTrue(matches > keys.size() * FuzzyMode.values().length);
    }
}
