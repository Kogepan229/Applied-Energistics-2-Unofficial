package appeng.api.stacks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;

import javax.annotation.Nullable;

import net.minecraft.item.Item;
import net.minecraftforge.oredict.OreDictionary;

import org.jetbrains.annotations.NotNull;

import appeng.api.config.FuzzyMode;
import appeng.util.item.OreHelper;
import appeng.util.item.OreReference;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

/**
 * Counts amounts by {@link AEKey} and supports 1.7.10 ItemList-style fuzzy lookups.
 */
public final class KeyCounter implements Iterable<Object2LongMap.Entry<AEKey>> {

    @FunctionalInterface
    public interface EntryConsumer {

        void accept(@NotNull AEKey key, long amount);
    }

    private final Reference2ObjectMap<Item, ItemCounter> itemCounters = new Reference2ObjectOpenHashMap<>();
    /**
     * Counters for non-item keys whose primary key is reference-stable, such as registry singleton fluids.
     */
    private final Reference2ObjectMap<Object, VariantCounter> simpleCounters = new Reference2ObjectOpenHashMap<>();

    public Collection<Object2LongMap.Entry<AEKey>> findFuzzy(@NotNull AEKey key, @NotNull FuzzyMode fuzzy) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(fuzzy, "fuzzy");

        if (key instanceof AEItemKey itemKey) {
            return this.findFuzzyItem(itemKey, fuzzy);
        }

        VariantCounter counter = this.getSubIndexOrNull(key);
        return counter == null ? Collections.emptyList() : counter.findFuzzy(key, fuzzy);
    }

    /**
     * Whether {@link #findFuzzy} with this filter would return {@code candidate} from a counter that holds it. Follows
     * the same OreDictionary, metadata and durability rules without building a counter.
     */
    public static boolean matchesFuzzy(@NotNull AEKey filter, @NotNull FuzzyMode fuzzy, @NotNull AEKey candidate) {
        Objects.requireNonNull(filter, "filter");
        Objects.requireNonNull(fuzzy, "fuzzy");
        Objects.requireNonNull(candidate, "candidate");

        if (!(filter instanceof AEItemKey itemFilter)) {
            // Non-item keys share one counter per primary key, and every entry of that counter matches.
            return !(candidate instanceof AEItemKey) && candidate.getPrimaryKey() == filter.getPrimaryKey();
        }
        if (!(candidate instanceof AEItemKey itemCandidate)) {
            return false;
        }

        OreReference oreReference = OreHelper.INSTANCE.getReference(itemFilter);
        if (oreReference == null) {
            return matchesFuzzyItem(itemFilter, fuzzy, false, itemCandidate);
        }
        for (AEItemKey equivalentKey : oreReference.getAEEquivalentKeys()) {
            boolean ignoreMeta = equivalentKey.getItemDamage() == OreDictionary.WILDCARD_VALUE;
            if (matchesFuzzyItem(equivalentKey, fuzzy, ignoreMeta, itemCandidate)) {
                return true;
            }
        }
        return false;
    }

    /** The per-candidate form of {@link ItemCounter#findFuzzy}. */
    private static boolean matchesFuzzyItem(AEItemKey filter, FuzzyMode fuzzy, boolean ignoreMeta,
            AEItemKey candidate) {
        Item item = filter.getItem();
        if (candidate.getItem() != item) {
            return false;
        }
        if (item.isDamageable()) {
            if (filter.getFuzzySearchMaxValue() <= 0) {
                return candidate.getItemDamage() == filter.getItemDamage();
            }
            if (ignoreMeta) {
                return true;
            }
            int value = candidate.getFuzzySearchValue();
            return value >= AEKey.makeFuzzyLowerBound(filter, fuzzy)
                    && value <= AEKey.makeFuzzyUpperBound(filter, fuzzy);
        }
        return ignoreMeta || candidate.getItemDamage() == filter.getItemDamage();
    }

    public void removeZeros() {
        removeEmptySubmaps(true);
    }

    public void removeEmptySubmaps() {
        removeEmptySubmaps(false);
    }

    private void removeEmptySubmaps(boolean removeZeros) {
        Iterator<ItemCounter> itemIterator = this.itemCounters.values().iterator();
        while (itemIterator.hasNext()) {
            ItemCounter counter = itemIterator.next();
            counter.removeEmptySubmaps(removeZeros);
            if (counter.isEmpty()) {
                itemIterator.remove();
            }
        }

        Iterator<VariantCounter> simpleIterator = this.simpleCounters.values().iterator();
        while (simpleIterator.hasNext()) {
            VariantCounter counter = simpleIterator.next();
            if (removeZeros) {
                counter.removeZeros();
            }
            if (counter.isEmpty()) {
                simpleIterator.remove();
            }
        }
    }

    public void addAll(@NotNull KeyCounter other) {
        Objects.requireNonNull(other, "other");
        for (Reference2ObjectMap.Entry<Item, ItemCounter> entry : other.itemCounters.reference2ObjectEntrySet()) {
            ItemCounter counter = this.itemCounters.get(entry.getKey());
            if (counter == null) {
                this.itemCounters.put(entry.getKey(), entry.getValue().copy());
            } else {
                counter.addAll(entry.getValue());
            }
        }
        for (Reference2ObjectMap.Entry<Object, VariantCounter> entry : other.simpleCounters
                .reference2ObjectEntrySet()) {
            VariantCounter counter = this.simpleCounters.get(entry.getKey());
            if (counter == null) {
                this.simpleCounters.put(entry.getKey(), entry.getValue().copy());
            } else {
                counter.addAll(entry.getValue());
            }
        }
    }

    public void removeAll(@NotNull KeyCounter other) {
        Objects.requireNonNull(other, "other");
        for (Reference2ObjectMap.Entry<Item, ItemCounter> entry : other.itemCounters.reference2ObjectEntrySet()) {
            ItemCounter counter = this.itemCounters.get(entry.getKey());
            if (counter == null) {
                ItemCounter copy = entry.getValue().copy();
                copy.invert();
                this.itemCounters.put(entry.getKey(), copy);
            } else {
                counter.removeAll(entry.getValue());
            }
        }
        for (Reference2ObjectMap.Entry<Object, VariantCounter> entry : other.simpleCounters
                .reference2ObjectEntrySet()) {
            VariantCounter counter = this.simpleCounters.get(entry.getKey());
            if (counter == null) {
                VariantCounter copy = entry.getValue().copy();
                copy.invert();
                this.simpleCounters.put(entry.getKey(), copy);
            } else {
                counter.removeAll(entry.getValue());
            }
        }
    }

    public void add(@NotNull AEKey key, long amount) {
        Objects.requireNonNull(key, "key");
        VariantCounter counter = getSubIndex(key);
        counter.add(key, amount);
    }

    public void remove(@NotNull AEKey key, long amount) {
        add(key, -amount);
    }

    public long remove(@NotNull AEKey key) {
        Objects.requireNonNull(key, "key");
        VariantCounter counter = getSubIndexOrNull(key);
        if (counter == null) {
            return 0L;
        }

        long removed = counter.remove(key);
        if (counter.isEmpty()) {
            removeEmptyCounter(key);
        }
        return removed;
    }

    public void set(@NotNull AEKey key, long amount) {
        Objects.requireNonNull(key, "key");
        getSubIndex(key).set(key, amount);
    }

    public long get(@NotNull AEKey key) {
        Objects.requireNonNull(key, "key");
        VariantCounter counter = getSubIndexOrNull(key);
        return counter == null ? 0L : counter.get(key);
    }

    public void reset() {
        for (ItemCounter counter : this.itemCounters.values()) {
            counter.reset();
        }
        for (VariantCounter counter : this.simpleCounters.values()) {
            counter.reset();
        }
    }

    /**
     * Clears entries but keeps existing buckets for reuse, matching Modern AE2's allocation behavior.
     */
    public void clear() {
        for (ItemCounter counter : this.itemCounters.values()) {
            counter.clear();
        }
        for (VariantCounter counter : this.simpleCounters.values()) {
            counter.clear();
        }
    }

    public boolean isEmpty() {
        for (ItemCounter counter : this.itemCounters.values()) {
            if (!counter.isEmpty()) {
                return false;
            }
        }
        for (VariantCounter counter : this.simpleCounters.values()) {
            if (!counter.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    public int size() {
        int total = 0;
        for (ItemCounter counter : this.itemCounters.values()) {
            total += counter.size();
        }
        for (VariantCounter counter : this.simpleCounters.values()) {
            total += counter.size();
        }
        return total;
    }

    @Override
    @NotNull
    public Iterator<Object2LongMap.Entry<AEKey>> iterator() {
        return new CounterIterator(true, true);
    }

    /**
     * Entries whose key may be of {@code type}. Items are visited without the other key types and vice versa; entries
     * of other non-item types may still be returned, so callers check each key's type.
     */
    public Iterable<Object2LongMap.Entry<AEKey>> entriesOfType(@NotNull AEKeyType type) {
        boolean items = Objects.requireNonNull(type, "type") == AEKeyType.items();
        return () -> new CounterIterator(items, !items);
    }

    public void forEachEntry(@NotNull EntryConsumer consumer) {
        Objects.requireNonNull(consumer, "consumer");
        for (ItemCounter counter : this.itemCounters.values()) {
            counter.forEachEntry(consumer);
        }
        for (VariantCounter counter : this.simpleCounters.values()) {
            counter.forEachEntry(consumer);
        }
    }

    @Nullable
    public AEKey getFirstKey() {
        Object2LongMap.Entry<AEKey> entry = getFirstEntry();
        return entry == null ? null : entry.getKey();
    }

    @Nullable
    public <T extends AEKey> T getFirstKey(@NotNull Class<T> keyClass) {
        Object2LongMap.Entry<AEKey> entry = getFirstEntry(keyClass);
        return entry == null ? null : keyClass.cast(entry.getKey());
    }

    @Nullable
    public Object2LongMap.Entry<AEKey> getFirstEntry() {
        Iterator<Object2LongMap.Entry<AEKey>> iterator = iterator();
        return iterator.hasNext() ? iterator.next() : null;
    }

    @Nullable
    public <T extends AEKey> Object2LongMap.Entry<AEKey> getFirstEntry(@NotNull Class<T> keyClass) {
        Objects.requireNonNull(keyClass, "keyClass");
        for (Object2LongMap.Entry<AEKey> entry : this) {
            if (keyClass.isInstance(entry.getKey())) {
                return entry;
            }
        }
        return null;
    }

    public Set<AEKey> keySet() {
        Set<AEKey> keys = new HashSet<>(size());
        this.forEachEntry((key, amount) -> keys.add(key));
        return keys;
    }

    private Collection<Object2LongMap.Entry<AEKey>> findFuzzyItem(@NotNull AEItemKey key, @NotNull FuzzyMode fuzzy) {
        OreReference oreReference = OreHelper.INSTANCE.getReference(key);
        if (oreReference == null) {
            return findFuzzyItem(key, fuzzy, false);
        }

        Collection<AEItemKey> equivalentKeys = oreReference.getAEEquivalentKeys();
        if (equivalentKeys.size() == 1) {
            AEItemKey equivalentKey = equivalentKeys.iterator().next();
            return findFuzzyItem(equivalentKey, fuzzy, equivalentKey.getItemDamage() == OreDictionary.WILDCARD_VALUE);
        }

        ArrayList<Object2LongMap.Entry<AEKey>> output = new ArrayList<>();
        ObjectOpenHashSet<AEKey> seen = new ObjectOpenHashSet<>();
        for (AEItemKey equivalentKey : equivalentKeys) {
            boolean ignoreMeta = equivalentKey.getItemDamage() == OreDictionary.WILDCARD_VALUE;
            for (Object2LongMap.Entry<AEKey> entry : findFuzzyItem(equivalentKey, fuzzy, ignoreMeta)) {
                if (seen.add(entry.getKey())) {
                    output.add(entry);
                }
            }
        }
        return output;
    }

    private Collection<Object2LongMap.Entry<AEKey>> findFuzzyItem(@NotNull AEItemKey key, @NotNull FuzzyMode fuzzy,
            boolean ignoreMeta) {
        ItemCounter counter = this.itemCounters.get(key.getItem());
        return counter == null ? Collections.emptyList() : counter.findFuzzy(key, fuzzy, ignoreMeta);
    }

    private VariantCounter getSubIndex(@NotNull AEKey key) {
        if (key instanceof AEItemKey itemKey) {
            Item item = itemKey.getItem();
            ItemCounter counter = this.itemCounters.get(item);
            if (counter == null) {
                counter = new ItemCounter(item);
                this.itemCounters.put(item, counter);
            }
            return counter.getSubIndex(itemKey);
        }

        Object primaryKey = key.getPrimaryKey();
        VariantCounter counter = this.simpleCounters.get(primaryKey);
        if (counter == null) {
            counter = createUnorderedVariantCounter();
            this.simpleCounters.put(primaryKey, counter);
        }
        return counter;
    }

    @Nullable
    private VariantCounter getSubIndexOrNull(@NotNull AEKey key) {
        if (key instanceof AEItemKey itemKey) {
            ItemCounter counter = this.itemCounters.get(itemKey.getItem());
            return counter == null ? null : counter.getSubIndexOrNull(itemKey);
        }

        return this.simpleCounters.get(key.getPrimaryKey());
    }

    private void removeEmptyCounter(@NotNull AEKey key) {
        if (key instanceof AEItemKey itemKey) {
            ItemCounter counter = this.itemCounters.get(itemKey.getItem());
            if (counter != null) {
                counter.removeEmptySubmaps();
                if (counter.isEmpty()) {
                    this.itemCounters.remove(itemKey.getItem());
                }
            }
        } else {
            Object primaryKey = key.getPrimaryKey();
            VariantCounter counter = this.simpleCounters.get(primaryKey);
            if (counter != null && counter.isEmpty()) {
                this.simpleCounters.remove(primaryKey);
            }
        }
    }

    private VariantCounter createUnorderedVariantCounter() {
        return new VariantCounter.UnorderedVariantMap();
    }

    private VariantCounter createFuzzyVariantCounter() {
        return new VariantCounter.FuzzyVariantMap();
    }

    private final class ItemCounter implements Iterable<Object2LongMap.Entry<AEKey>> {

        private final boolean damageable;
        private final Item item;
        private VariantCounter damageableCounter;
        private int singleMetadata;
        private VariantCounter singleMetadataCounter;
        private Int2ObjectMap<VariantCounter> metadataCounters;

        private ItemCounter(@NotNull Item item) {
            this.item = item;
            this.damageable = item.isDamageable();
        }

        private ItemCounter copy() {
            ItemCounter result = new ItemCounter(this.item);
            result.singleMetadata = this.singleMetadata;
            if (this.damageableCounter != null) {
                result.damageableCounter = this.damageableCounter.copy();
            }
            if (this.singleMetadataCounter != null) {
                result.singleMetadataCounter = this.singleMetadataCounter.copy();
            }
            if (this.metadataCounters != null) {
                result.metadataCounters = new Int2ObjectOpenHashMap<>(this.metadataCounters.size());
                for (Int2ObjectMap.Entry<VariantCounter> entry : this.metadataCounters.int2ObjectEntrySet()) {
                    result.metadataCounters.put(entry.getIntKey(), entry.getValue().copy());
                }
            }
            return result;
        }

        private void addAll(ItemCounter other) {
            merge(other, false);
        }

        private void removeAll(ItemCounter other) {
            merge(other, true);
        }

        private void merge(ItemCounter other, boolean subtract) {
            if (other.damageableCounter != null) {
                VariantCounter counter = getDamageableSubIndex();
                if (subtract) {
                    counter.removeAll(other.damageableCounter);
                } else {
                    counter.addAll(other.damageableCounter);
                }
            }
            if (other.singleMetadataCounter != null) {
                VariantCounter counter = getMetadataSubIndex(other.singleMetadata);
                if (subtract) {
                    counter.removeAll(other.singleMetadataCounter);
                } else {
                    counter.addAll(other.singleMetadataCounter);
                }
            }
            if (other.metadataCounters != null) {
                for (Int2ObjectMap.Entry<VariantCounter> entry : other.metadataCounters.int2ObjectEntrySet()) {
                    VariantCounter counter = getMetadataSubIndex(entry.getIntKey());
                    if (subtract) {
                        counter.removeAll(entry.getValue());
                    } else {
                        counter.addAll(entry.getValue());
                    }
                }
            }
        }

        private void invert() {
            if (this.damageableCounter != null) {
                this.damageableCounter.invert();
            }
            if (this.singleMetadataCounter != null) {
                this.singleMetadataCounter.invert();
            }
            if (this.metadataCounters != null) {
                for (VariantCounter counter : this.metadataCounters.values()) {
                    counter.invert();
                }
            }
        }

        private VariantCounter getSubIndex(@NotNull AEItemKey key) {
            if (this.damageable) {
                return getDamageableSubIndex();
            }

            return getMetadataSubIndex(key.getItemDamage());
        }

        private VariantCounter getDamageableSubIndex() {
            if (this.damageableCounter == null) {
                this.damageableCounter = createFuzzyVariantCounter();
            }
            return this.damageableCounter;
        }

        private VariantCounter getMetadataSubIndex(int metadata) {
            if (this.metadataCounters != null) {
                VariantCounter counter = this.metadataCounters.get(metadata);
                if (counter == null) {
                    counter = createUnorderedVariantCounter();
                    this.metadataCounters.put(metadata, counter);
                }
                return counter;
            }

            if (this.singleMetadataCounter == null) {
                this.singleMetadata = metadata;
                this.singleMetadataCounter = createUnorderedVariantCounter();
                return this.singleMetadataCounter;
            }

            if (this.singleMetadata == metadata) {
                return this.singleMetadataCounter;
            }

            this.metadataCounters = new Int2ObjectOpenHashMap<>();
            this.metadataCounters.put(this.singleMetadata, this.singleMetadataCounter);
            this.singleMetadataCounter = null;

            VariantCounter counter = createUnorderedVariantCounter();
            this.metadataCounters.put(metadata, counter);
            return counter;
        }

        @Nullable
        private VariantCounter getSubIndexOrNull(@NotNull AEItemKey key) {
            if (this.damageable) {
                return this.damageableCounter;
            }
            if (this.metadataCounters == null) {
                return this.singleMetadataCounter != null && this.singleMetadata == key.getItemDamage()
                        ? this.singleMetadataCounter
                        : null;
            }
            return this.metadataCounters == null ? null : this.metadataCounters.get(key.getItemDamage());
        }

        private Collection<Object2LongMap.Entry<AEKey>> findFuzzy(@NotNull AEItemKey key, @NotNull FuzzyMode fuzzy,
                boolean ignoreMeta) {
            if (this.damageable) {
                if (this.damageableCounter == null) {
                    return Collections.emptyList();
                }
                if (key.getFuzzySearchMaxValue() <= 0) {
                    return findSameDamage(this.damageableCounter, key);
                }
                return ignoreMeta ? this.damageableCounter.entries() : this.damageableCounter.findFuzzy(key, fuzzy);
            }

            if (ignoreMeta) {
                return combineAllMetadataEntries();
            }

            VariantCounter counter = getSubIndexOrNull(key);
            return counter == null ? Collections.emptyList() : counter.findFuzzy(key, fuzzy);
        }

        private Collection<Object2LongMap.Entry<AEKey>> findSameDamage(VariantCounter counter, AEItemKey key) {
            ArrayList<Object2LongMap.Entry<AEKey>> output = new ArrayList<>();
            int damage = key.getItemDamage();
            for (Object2LongMap.Entry<AEKey> entry : counter.entries()) {
                if (entry.getKey() instanceof AEItemKey itemKey && itemKey.getItemDamage() == damage) {
                    output.add(entry);
                }
            }
            return output;
        }

        private Collection<Object2LongMap.Entry<AEKey>> combineAllMetadataEntries() {
            if (this.singleMetadataCounter != null) {
                return this.singleMetadataCounter.entries();
            }
            if (this.metadataCounters == null || this.metadataCounters.isEmpty()) {
                return Collections.emptyList();
            }
            if (this.metadataCounters.size() == 1) {
                return this.metadataCounters.values().iterator().next().entries();
            }

            ArrayList<Object2LongMap.Entry<AEKey>> output = new ArrayList<>();
            for (VariantCounter counter : this.metadataCounters.values()) {
                output.addAll(counter.entries());
            }
            return output;
        }

        private void removeEmptySubmaps() {
            removeEmptySubmaps(false);
        }

        private void removeEmptySubmaps(boolean removeZeros) {
            if (this.damageableCounter != null) {
                if (removeZeros) {
                    this.damageableCounter.removeZeros();
                }
                if (this.damageableCounter.isEmpty()) {
                    this.damageableCounter = null;
                }
            }
            if (this.singleMetadataCounter != null) {
                if (removeZeros) {
                    this.singleMetadataCounter.removeZeros();
                }
                if (this.singleMetadataCounter.isEmpty()) {
                    this.singleMetadataCounter = null;
                }
            }
            if (this.metadataCounters != null) {
                Iterator<VariantCounter> iterator = this.metadataCounters.values().iterator();
                while (iterator.hasNext()) {
                    VariantCounter counter = iterator.next();
                    if (removeZeros) {
                        counter.removeZeros();
                    }
                    if (counter.isEmpty()) {
                        iterator.remove();
                    }
                }
                if (this.metadataCounters.isEmpty()) {
                    this.metadataCounters = null;
                } else if (this.metadataCounters.size() == 1) {
                    Int2ObjectMap.Entry<VariantCounter> entry = this.metadataCounters.int2ObjectEntrySet().iterator()
                            .next();
                    this.singleMetadata = entry.getIntKey();
                    this.singleMetadataCounter = entry.getValue();
                    this.metadataCounters = null;
                }
            }
        }

        private void reset() {
            if (this.damageableCounter != null) {
                this.damageableCounter.reset();
            }
            if (this.singleMetadataCounter != null) {
                this.singleMetadataCounter.reset();
            }
            if (this.metadataCounters != null) {
                for (VariantCounter counter : this.metadataCounters.values()) {
                    counter.reset();
                }
            }
        }

        private void clear() {
            if (this.damageableCounter != null) {
                this.damageableCounter.clear();
            }
            if (this.singleMetadataCounter != null) {
                this.singleMetadataCounter.clear();
            }
            if (this.metadataCounters != null) {
                for (VariantCounter counter : this.metadataCounters.values()) {
                    counter.clear();
                }
            }
        }

        private boolean isEmpty() {
            if (this.damageableCounter != null && !this.damageableCounter.isEmpty()) {
                return false;
            }
            if (this.singleMetadataCounter != null && !this.singleMetadataCounter.isEmpty()) {
                return false;
            }
            if (this.metadataCounters != null) {
                for (VariantCounter counter : this.metadataCounters.values()) {
                    if (!counter.isEmpty()) {
                        return false;
                    }
                }
            }
            return true;
        }

        private int size() {
            int size = this.damageableCounter == null ? 0 : this.damageableCounter.size();
            if (this.singleMetadataCounter != null) {
                size += this.singleMetadataCounter.size();
            }
            if (this.metadataCounters != null) {
                for (VariantCounter counter : this.metadataCounters.values()) {
                    size += counter.size();
                }
            }
            return size;
        }

        @Override
        @NotNull
        public Iterator<Object2LongMap.Entry<AEKey>> iterator() {
            return new ItemCounterIterator();
        }

        private void forEachEntry(EntryConsumer consumer) {
            if (this.damageableCounter != null) {
                this.damageableCounter.forEachEntry(consumer);
            }
            if (this.singleMetadataCounter != null) {
                this.singleMetadataCounter.forEachEntry(consumer);
            }
            if (this.metadataCounters != null) {
                for (VariantCounter counter : this.metadataCounters.values()) {
                    counter.forEachEntry(consumer);
                }
            }
        }

        private final class ItemCounterIterator implements Iterator<Object2LongMap.Entry<AEKey>> {

            private boolean damageableVisited;
            private boolean singleMetadataVisited;
            private final Iterator<VariantCounter> metadataIterator = ItemCounter.this.metadataCounters == null
                    ? Collections.emptyIterator()
                    : ItemCounter.this.metadataCounters.values().iterator();
            private Iterator<Object2LongMap.Entry<AEKey>> current = Collections.emptyIterator();

            @Override
            public boolean hasNext() {
                while (!this.current.hasNext()) {
                    if (!this.damageableVisited) {
                        this.damageableVisited = true;
                        if (ItemCounter.this.damageableCounter != null) {
                            this.current = ItemCounter.this.damageableCounter.iterator();
                            continue;
                        }
                    }
                    if (!this.singleMetadataVisited) {
                        this.singleMetadataVisited = true;
                        if (ItemCounter.this.singleMetadataCounter != null) {
                            this.current = ItemCounter.this.singleMetadataCounter.iterator();
                            continue;
                        }
                    }
                    if (!this.metadataIterator.hasNext()) {
                        return false;
                    }
                    this.current = this.metadataIterator.next().iterator();
                }
                return true;
            }

            @Override
            public Object2LongMap.Entry<AEKey> next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return this.current.next();
            }

            @Override
            public void remove() {
                this.current.remove();
            }
        }
    }

    private final class CounterIterator implements Iterator<Object2LongMap.Entry<AEKey>> {

        private final Iterator<ItemCounter> itemIterator = KeyCounter.this.itemCounters.values().iterator();
        private final Iterator<VariantCounter> simpleIterator = KeyCounter.this.simpleCounters.values().iterator();
        private Iterator<Object2LongMap.Entry<AEKey>> current = Collections.emptyIterator();
        private final boolean simple;
        private int phase;

        private CounterIterator(boolean items, boolean simple) {
            this.simple = simple;
            this.phase = items ? 0 : simple ? 1 : 2;
        }

        @Override
        public boolean hasNext() {
            while (!this.current.hasNext()) {
                if (this.phase == 0) {
                    if (this.itemIterator.hasNext()) {
                        this.current = this.itemIterator.next().iterator();
                        continue;
                    }
                    this.phase = this.simple ? 1 : 2;
                }
                if (this.phase == 1) {
                    if (this.simpleIterator.hasNext()) {
                        this.current = this.simpleIterator.next().iterator();
                        continue;
                    }
                    this.phase = 2;
                }
                return false;
            }
            return true;
        }

        @Override
        public Object2LongMap.Entry<AEKey> next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return this.current.next();
        }

        @Override
        public void remove() {
            this.current.remove();
        }
    }
}
