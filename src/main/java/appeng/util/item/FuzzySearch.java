package appeng.util.item;

import net.minecraft.nbt.NBTTagCompound;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;

/**
 * NavigableSet sentinel stacks for {@link ItemList} fuzzy search. Numeric bounds live on {@link AEKey}
 * ({@link AEKey#makeFuzzyLowerBound}, {@link AEKey#makeFuzzyUpperBound}) for KeyCounter-style reuse.
 */
final class FuzzySearch {

    static final AESharedNBT LOW_TAG = new AESharedNBT(Integer.MIN_VALUE);
    static final AESharedNBT HIGH_TAG = new AESharedNBT(Integer.MAX_VALUE);

    private FuzzySearch() {}

    /**
     * Inclusive lower endpoint for {@link ItemList} fuzzy {@link java.util.NavigableSet#subSet} (same
     * {@link AEKey#getPrimaryKey()} as {@code filter}).
     */
    static AEItemStack createSubSetLowSentinel(AEItemStack filter, FuzzyMode fuzzy, boolean ignoreMeta) {
        final AEItemStack bottom = new AEItemStack(filter);
        final AEKey filterKey = filter.getKey();
        final NBTTagCompound identityTag = filterKey instanceof AEItemKey itemKey ? itemKey.getInternalTag() : null;

        if (ignoreMeta) {
            bottom.displayDamage = 0;
            bottom.key = AEItemKey.ofInternal(filter.getItem(), 0, identityTag);
            return bottom;
        }

        if (bottom.getItem().isDamageable()) {
            bottom.displayDamage = AEKey.makeFuzzyLowerBound(filterKey, fuzzy);
            bottom.key = AEItemKey.ofInternal(filter.getItem(), bottom.displayDamage, LOW_TAG);
        } else {
            bottom.key = AEItemKey.ofInternal(filter.getItem(), filter.getItemDamage(), LOW_TAG);
        }

        return bottom;
    }

    /**
     * Inclusive upper endpoint for {@link ItemList} fuzzy {@link java.util.NavigableSet#subSet}.
     */
    static AEItemStack createSubSetHighSentinel(AEItemStack filter, FuzzyMode fuzzy, boolean ignoreMeta) {
        final AEItemStack top = new AEItemStack(filter);
        final AEKey filterKey = filter.getKey();
        final NBTTagCompound identityTag = filterKey instanceof AEItemKey itemKey ? itemKey.getInternalTag() : null;

        if (ignoreMeta) {
            top.displayDamage = Integer.MAX_VALUE;
            top.key = AEItemKey.ofInternal(filter.getItem(), Integer.MAX_VALUE, identityTag);
            return top;
        }

        if (top.getItem().isDamageable()) {
            top.displayDamage = AEKey.makeFuzzyUpperBound(filterKey, fuzzy);
            top.key = AEItemKey.ofInternal(filter.getItem(), top.displayDamage, HIGH_TAG);
        } else {
            top.key = AEItemKey.ofInternal(filter.getItem(), filter.getItemDamage(), HIGH_TAG);
        }

        return top;
    }
}
