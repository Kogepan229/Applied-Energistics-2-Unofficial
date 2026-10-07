package appeng.test.stacks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap;
import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;

import net.minecraft.init.Items;

import org.junit.jupiter.api.Test;

import com.google.common.collect.ImmutableMap;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.util.item.AESharedNBT;

public class KeyCounterVariantsFunctionalTest {

    private static AEItemKey variant(int metadata, int tag) {
        // Already canonical tags isolate counter behavior from the shared NBT cache.
        return AEItemKey.ofInternal(Items.spawn_egg, metadata, tag == 0 ? null : new AESharedNBT(tag));
    }

    @Test
    public void testLiveEntriesAcrossPromotionAndClear() {
        KeyCounter counter = new KeyCounter();
        AEItemKey first = variant(1, 1);
        AEItemKey second = variant(1, 2);
        counter.add(first, 7);
        var view = counter.findFuzzy(first, FuzzyMode.IGNORE_ALL);
        var entry = view.iterator().next();
        assertEquals(7, entry.setValue(11));
        assertEquals(11, counter.get(first));
        var expected = new AbstractMap.SimpleImmutableEntry<>(first, 11L);
        assertEquals(expected, entry);
        assertEquals(entry, expected);
        assertEquals(expected.hashCode(), entry.hashCode());

        counter.add(second, -3);
        assertEquals(2, view.size());
        assertEquals(ImmutableMap.of(first, 11L, second, -3L), entries(view));
        entry = view.stream().filter(candidate -> candidate.getKey().equals(first)).findFirst().get();
        assertEquals(11, entry.setValue(13));
        assertEquals(13, counter.get(first));
        counter.clear();
        assertTrue(view.isEmpty());
        counter.add(second, 19);
        assertEquals(ImmutableMap.of(second, 19L), entries(view));
        view.clear();
        assertTrue(counter.isEmpty());
    }

    @Test
    public void testSingletonAndPromotedIteratorRemoval() {
        for (int variants : new int[] { 1, 8 }) {
            KeyCounter counter = new KeyCounter();
            AEItemKey first = variant(1, 0);
            counter.add(first, 0);
            for (int i = 1; i < variants; i++) {
                counter.add(variant(1, i), -i);
            }
            var iterator = counter.findFuzzy(first, FuzzyMode.IGNORE_ALL).iterator();
            assertThrows(IllegalStateException.class, iterator::remove);
            int removed = 0;
            while (iterator.hasNext()) {
                var entry = iterator.next();
                long amount = entry.getLongValue();
                assertEquals(amount, entry.setValue(amount + 5));
                assertEquals(amount + 5, counter.get(entry.getKey()));
                iterator.remove();
                assertThrows(IllegalStateException.class, iterator::remove);
                removed++;
            }
            assertEquals(variants, removed);
            assertThrows(NoSuchElementException.class, iterator::next);
            counter.removeEmptySubmaps();
            assertTrue(counter.isEmpty());
            counter.add(first, 9);
            var outer = counter.iterator();
            assertEquals(first, outer.next().getKey());
            outer.remove();
            assertFalse(outer.hasNext());
            assertTrue(counter.isEmpty());
        }
    }

    @Test
    public void testCopiesSelfMergeAndReset() {
        for (int variants : new int[] { 1, 8 }) {
            KeyCounter source = new KeyCounter();
            for (int i = 0; i < variants; i++) {
                source.set(variant(1, i), i + 1);
            }
            var initial = entries(source);
            KeyCounter copy = new KeyCounter();
            copy.addAll(source);
            source.addAll(source);
            initial.forEach((key, amount) -> assertEquals(amount * 2, source.get(key)));
            assertEquals(initial, entries(copy));
            KeyCounter negative = new KeyCounter();
            negative.removeAll(copy);
            initial.forEach((key, amount) -> assertEquals(-amount, negative.get(key)));
            copy.reset();
            assertEquals(variants, copy.size());
            assertTrue(entries(copy).values().stream().allMatch(amount -> amount == 0));
            copy.removeZeros();
            assertTrue(copy.isEmpty());
            source.removeAll(source);
            source.removeZeros();
            assertTrue(source.isEmpty());
        }
    }

    @Test
    public void testZeroCleanupAcrossMetadataDurabilityAndFluid() {
        KeyCounter counter = new KeyCounter();
        AEItemKey keep = variant(1, 0);
        counter.set(keep, -5);
        counter.set(variant(1, 1), 0);
        counter.set(variant(2, 0), 0);
        counter.set(variant(3, 0), 0);
        AEItemKey sword = AEItemKey.ofInternal(Items.diamond_sword, 10, null);
        counter.set(sword, 0);
        counter.set(AEItemKey.ofInternal(Items.diamond_sword, 100, null), 0);
        AEFluidKey fluid = AEFluidKey.of(net.minecraftforge.fluids.FluidRegistry.WATER);
        counter.set(fluid, 0);
        counter.removeZeros();
        assertEquals(ImmutableMap.of(keep, -5L), entries(counter));
        assertEquals(ImmutableMap.of(keep, -5L), entries(counter.findFuzzy(keep, FuzzyMode.IGNORE_ALL)));
        counter.add(sword, 3);
        counter.add(fluid, 4);
        counter.set(keep, 0);
        counter.removeZeros();
        assertEquals(ImmutableMap.of(sword, 3L, fluid, 4L), entries(counter));
        counter.reset();
        counter.removeEmptySubmaps();
        assertEquals(2, counter.size()); // Zero entries are not empty entries.
        counter.removeZeros();
        assertTrue(counter.isEmpty());
    }

    @Test
    public void testVariantChurnAgainstReferenceMap() {
        AEKey[] keys = new AEKey[32];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = variant(i / 8, i % 8);
        }
        KeyCounter counter = new KeyCounter();
        Map<AEKey, Long> reference = new HashMap<>();
        Random random = new Random(14657);
        for (int step = 0; step < 10000; step++) {
            AEKey key = keys[random.nextInt(keys.length)];
            long value = random.nextInt(9) - 4;
            switch (random.nextInt(9)) {
                case 0, 1 -> {
                    counter.add(key, value);
                    reference.merge(key, value, Long::sum);
                }
                case 2 -> {
                    counter.set(key, value);
                    reference.put(key, value);
                }
                case 3 -> {
                    assertEquals(reference.getOrDefault(key, 0L).longValue(), counter.remove(key));
                    reference.remove(key);
                }
                case 4 -> {
                    counter.removeZeros();
                    reference.values().removeIf(amount -> amount == 0);
                }
                case 5 -> {
                    counter.reset();
                    reference.replaceAll((ignored, amount) -> 0L);
                }
                case 6 -> {
                    counter.clear();
                    reference.clear();
                }
                case 7 -> {
                    KeyCounter copy = new KeyCounter();
                    copy.addAll(counter);
                    assertEquals(reference, entries(copy));
                }
                case 8 -> {
                    var iterator = counter.iterator();
                    while (iterator.hasNext()) {
                        var entry = iterator.next();
                        if (entry.getLongValue() < 0) {
                            reference.remove(entry.getKey());
                            iterator.remove();
                        }
                    }
                    counter.removeEmptySubmaps();
                }
            }
            assertEquals(reference, entries(counter));
            assertEquals(reference.size(), counter.size());
            for (AEKey query : keys) {
                assertEquals(reference.getOrDefault(query, 0L).longValue(), counter.get(query));
            }
        }
    }

    private static Map<AEKey, Long> entries(
            Iterable<it.unimi.dsi.fastutil.objects.Object2LongMap.Entry<AEKey>> entries) {
        Map<AEKey, Long> result = new HashMap<>();
        for (var entry : entries) {
            assertTrue(result.put(entry.getKey(), entry.getLongValue()) == null);
        }
        return result;
    }
}
