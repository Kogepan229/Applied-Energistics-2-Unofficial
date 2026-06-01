package appeng.api.stacks;

import java.util.Collection;
import java.util.Iterator;

import org.jetbrains.annotations.NotNull;

import appeng.api.config.FuzzyMode;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMaps;

/**
 * Tallies a negative or positive amount for sub-variants of an {@link AEKey}.
 */
abstract class VariantCounter implements Iterable<Object2LongMap.Entry<AEKey>> {

    public long get(@NotNull AEKey key) {
        return this.getRecords().getOrDefault(key, 0L);
    }

    public void add(@NotNull AEKey key, long amount) {
        this.getRecords().addTo(key, amount);
    }

    public void set(@NotNull AEKey key, long amount) {
        this.getRecords().put(key, amount);
    }

    public long remove(@NotNull AEKey key) {
        return this.getRecords().removeLong(key);
    }

    public void addAll(@NotNull VariantCounter other) {
        Iterator<Object2LongMap.Entry<AEKey>> iterator = Object2LongMaps.fastIterator(other.getRecords());
        while (iterator.hasNext()) {
            Object2LongMap.Entry<AEKey> entry = iterator.next();
            add(entry.getKey(), entry.getLongValue());
        }
    }

    public void removeAll(@NotNull VariantCounter other) {
        Iterator<Object2LongMap.Entry<AEKey>> iterator = Object2LongMaps.fastIterator(other.getRecords());
        while (iterator.hasNext()) {
            Object2LongMap.Entry<AEKey> entry = iterator.next();
            add(entry.getKey(), -entry.getLongValue());
        }
    }

    public void forEachEntry(@NotNull KeyCounter.EntryConsumer consumer) {
        Iterator<Object2LongMap.Entry<AEKey>> iterator = Object2LongMaps.fastIterator(this.getRecords());
        while (iterator.hasNext()) {
            Object2LongMap.Entry<AEKey> entry = iterator.next();
            consumer.accept(entry.getKey(), entry.getLongValue());
        }
    }

    public abstract Collection<Object2LongMap.Entry<AEKey>> findFuzzy(@NotNull AEKey filter, @NotNull FuzzyMode fuzzy);

    public int size() {
        return this.getRecords().size();
    }

    public boolean isEmpty() {
        return this.getRecords().isEmpty();
    }

    @Override
    @NotNull
    public Iterator<Object2LongMap.Entry<AEKey>> iterator() {
        return Object2LongMaps.fastIterator(this.getRecords());
    }

    abstract AEKey2LongMap getRecords();

    public void reset() {
        this.getRecords().replaceAll((key, value) -> 0L);
    }

    public void clear() {
        this.getRecords().clear();
    }

    public abstract VariantCounter copy();

    public void invert() {
        Iterator<Object2LongMap.Entry<AEKey>> iterator = Object2LongMaps.fastIterator(this.getRecords());
        while (iterator.hasNext()) {
            Object2LongMap.Entry<AEKey> entry = iterator.next();
            entry.setValue(-entry.getLongValue());
        }
    }

    public void removeZeros() {
        this.getRecords().values().removeIf(aLong -> aLong == 0L);
    }

    static final class UnorderedVariantMap extends VariantCounter {

        private final AEKey2LongMap records;

        UnorderedVariantMap() {
            this.records = new AEKey2LongMap.OpenHashMap();
        }

        UnorderedVariantMap(int expected) {
            this.records = new AEKey2LongMap.OpenHashMap(expected);
        }

        @Override
        public Collection<Object2LongMap.Entry<AEKey>> findFuzzy(@NotNull AEKey filter, @NotNull FuzzyMode fuzzy) {
            return this.records.object2LongEntrySet();
        }

        @Override
        AEKey2LongMap getRecords() {
            return this.records;
        }

        @Override
        public VariantCounter copy() {
            UnorderedVariantMap result = new UnorderedVariantMap(this.records.size());
            result.records.putAll(this.records);
            return result;
        }
    }

    static final class FuzzyVariantMap extends VariantCounter {

        private final AEKey2LongMap.AVLTreeMap records = FuzzySearch.createMap2Long();

        @Override
        public Collection<Object2LongMap.Entry<AEKey>> findFuzzy(@NotNull AEKey key, @NotNull FuzzyMode fuzzy) {
            return FuzzySearch.findFuzzy(this.records, key, fuzzy).object2LongEntrySet();
        }

        @Override
        AEKey2LongMap getRecords() {
            return this.records;
        }

        @Override
        public VariantCounter copy() {
            FuzzyVariantMap result = new FuzzyVariantMap();
            result.records.putAll(this.records);
            return result;
        }
    }
}
