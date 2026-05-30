package appeng.api.stacks;

import java.util.Comparator;

import javax.annotation.Nullable;

import net.minecraft.nbt.NBTTagCompound;

import org.jetbrains.annotations.NotNull;

import appeng.api.config.FuzzyMode;
import it.unimi.dsi.fastutil.objects.Object2LongSortedMap;

final class FuzzySearch {

    private static final KeyComparator COMPARATOR = new KeyComparator();

    private FuzzySearch() {}

    static AEKey2LongMap.AVLTreeMap createMap2Long() {
        return new AEKey2LongMap.AVLTreeMap(COMPARATOR);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    static Object2LongSortedMap<AEKey> findFuzzy(@NotNull Object2LongSortedMap<AEKey> map, @NotNull AEKey key,
            @NotNull FuzzyMode fuzzy) {
        int lowerBound = AEKey.makeFuzzyLowerBound(key, fuzzy);
        int upperBoundExclusive = AEKey.makeFuzzyUpperBound(key, fuzzy) + 1;

        return (Object2LongSortedMap<AEKey>) ((Object2LongSortedMap) map)
                .subMap(new FuzzyBound(lowerBound), new FuzzyBound(upperBoundExclusive));
    }

    private static final class FuzzyBound {

        private final int itemDamage;

        private FuzzyBound(int itemDamage) {
            this.itemDamage = itemDamage;
        }
    }

    /**
     * Comparator for keys with the same primary item. It also accepts {@link FuzzyBound} sentinels so sorted maps can
     * expose 1.7.10 ItemList-style damage ranges through {@code subMap}.
     */
    private static final class KeyComparator implements Comparator<Object> {

        @Override
        public int compare(@NotNull Object a, @NotNull Object b) {
            FuzzyBound boundA = a instanceof FuzzyBound ? (FuzzyBound) a : null;
            FuzzyBound boundB = b instanceof FuzzyBound ? (FuzzyBound) b : null;

            int damageA = boundA != null ? boundA.itemDamage : ((AEKey) a).getFuzzySearchValue();
            int damageB = boundB != null ? boundB.itemDamage : ((AEKey) b).getFuzzySearchValue();

            int damageCompare = Integer.compare(damageA, damageB);
            if (damageCompare != 0 || boundA != null || boundB != null) {
                return damageCompare;
            }

            AEKey keyA = (AEKey) a;
            AEKey keyB = (AEKey) b;
            if (keyA.equals(keyB)) {
                return 0;
            }

            int hashCompare = Integer.compare(keyA.hashCode(), keyB.hashCode());
            if (hashCompare != 0) {
                return hashCompare;
            }

            int tagCompare = Integer.compare(identityHash(getInternalTag(keyA)), identityHash(getInternalTag(keyB)));
            if (tagCompare != 0) {
                return tagCompare;
            }

            return Integer.compare(System.identityHashCode(keyA), System.identityHashCode(keyB));
        }

        @Nullable
        private NBTTagCompound getInternalTag(AEKey key) {
            if (key instanceof AEItemKey itemKey) {
                return itemKey.getInternalTag();
            }
            if (key instanceof AEFluidKey fluidKey) {
                return fluidKey.getInternalTag();
            }
            return null;
        }

        private int identityHash(@Nullable Object value) {
            return value == null ? 0 : System.identityHashCode(value);
        }
    }
}
