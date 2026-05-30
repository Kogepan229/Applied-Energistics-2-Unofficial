package appeng.util.item;

import java.util.ArrayList;
import java.util.List;

import com.google.common.collect.ImmutableList;

import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.data.IAEItemStack;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntSet;

public class OreListMultiMap<T> {

    private Int2ObjectOpenHashMap<List<T>> builder = new Int2ObjectOpenHashMap<>();
    private Int2ObjectOpenHashMap<ImmutableList<T>> map;
    private final Int2ObjectOpenHashMap<List<ICraftingPatternDetails>> patternBuilder = new Int2ObjectOpenHashMap<>();
    private Int2ObjectOpenHashMap<ImmutableList<ICraftingPatternDetails>> patternMap;

    private static IntSet getAEEquivalents(IAEItemStack stack) {
        OreReference ore = OreHelper.INSTANCE.getReference(stack);
        return ore == null ? null : ore.getOres();
    }

    public boolean isPopulated() {
        return patternMap != null;
    }

    public void put(IAEItemStack key, ICraftingPatternDetails val) {
        AEKey stackKey = key.getKey();
        if (stackKey instanceof AEItemKey aeKey) {
            this.patternBuilder.computeIfAbsent(aeKey.hashCode(), ignored -> new ArrayList<>()).add(val);
        }

        IntSet ids = getAEEquivalents(key);
        if (ids == null) {
            return;
        }

        for (IntIterator it = ids.iterator(); it.hasNext();) {
            this.builder.computeIfAbsent(it.nextInt(), ignored -> new ArrayList<>()).add((T) val);
        }
    }

    public void freeze() {
        this.map = freezeMap(this.builder);
        this.builder = new Int2ObjectOpenHashMap<>();
        this.patternMap = freezeMap(this.patternBuilder);
    }

    public ImmutableList<T> get(IAEItemStack key) {
        IntSet ids = getAEEquivalents(key);
        if (ids == null || ids.isEmpty()) return ImmutableList.of();
        else if (ids.size() == 1) {
            return getOrEmpty(this.map, ids.iterator().nextInt());
        } else {
            ImmutableList.Builder<T> b = ImmutableList.builder();
            for (IntIterator it = ids.iterator(); it.hasNext();) {
                b.addAll(getOrEmpty(this.map, it.nextInt()));
            }
            return b.build();
        }
    }

    public ImmutableList<ICraftingPatternDetails> getBeSubstitutePattern(IAEItemStack ias) {
        if (ias == null) return ImmutableList.of();
        AEKey key = ias.getKey();
        if (!(key instanceof AEItemKey itemKey)) return ImmutableList.of();
        return getOrEmpty(this.patternMap, itemKey.hashCode());
    }

    public void clear() {
        map = null;
        patternMap = null;
        patternBuilder.clear();
        builder.clear();
    }

    private static <T> Int2ObjectOpenHashMap<ImmutableList<T>> freezeMap(Int2ObjectOpenHashMap<List<T>> input) {
        Int2ObjectOpenHashMap<ImmutableList<T>> output = new Int2ObjectOpenHashMap<>(input.size());
        for (Int2ObjectMap.Entry<List<T>> entry : input.int2ObjectEntrySet()) {
            output.put(entry.getIntKey(), ImmutableList.copyOf(entry.getValue()));
        }
        return output;
    }

    private static <T> ImmutableList<T> getOrEmpty(Int2ObjectOpenHashMap<ImmutableList<T>> map, int key) {
        if (map == null) {
            return ImmutableList.of();
        }

        ImmutableList<T> result = map.get(key);
        return result == null ? ImmutableList.of() : result;
    }
}
