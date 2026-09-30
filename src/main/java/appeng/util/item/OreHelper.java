/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.util.item;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.data.IAEItemStack;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntSet;

public class OreHelper {

    public static final OreHelper INSTANCE = new OreHelper();

    /**
     * A local cache to speed up OreDictionary lookups.
     */
    private final LoadingCache<String, List<ItemStack>> oreDictCache = CacheBuilder.newBuilder()
            .build(new CacheLoader<>() {

                @Override
                public List<ItemStack> load(final String oreName) {
                    return OreDictionary.getOres(oreName);
                }
            });

    private final Map<ItemRef, OreReference> references = new HashMap<>();
    private long revision;

    public long getRevision() {
        return revision;
    }

    public void invalidate() {
        references.clear();
        oreDictCache.invalidateAll();
        revision++;
    }

    /**
     * Test if the passed {@link ItemStack} is an ore.
     *
     * @param itemStack the itemstack to test
     * @return true if an ore entry exists, false otherwise
     */
    public OreReference isOre(final ItemStack itemStack) {
        return this.getReference(AEItemKey.of(itemStack));
    }

    public OreReference getReference(final AEItemKey key) {
        if (key == null) {
            return null;
        }

        final ItemRef ir = new ItemRef(key);

        if (!this.references.containsKey(ir)) {
            final OreReference ref = new OreReference();
            final IntSet ores = ref.getOres();
            final Collection<String> set = ref.getEquivalents();

            final ItemStack stack = new ItemStack(key.getItem(), 1, key.getItemDamage());
            for (final int id : OreDictionary.getOreIDs(stack)) {
                ores.add(id);
                set.add(OreDictionary.getOreName(id));
            }

            if (!set.isEmpty()) {
                this.references.put(ir, ref);
            } else {
                this.references.put(ir, null);
            }
        }

        return this.references.get(ir);
    }

    OreReference getReference(final IAEItemStack stack) {
        if (stack == null) {
            return null;
        }

        AEKey key = stack.getKey();
        if (key instanceof AEItemKey itemKey) {
            return this.getReference(itemKey);
        }

        return this.getReference(AEItemKey.of(stack.getItemStack()));
    }

    boolean sameOre(final AEItemStack aeItemStack, final IAEItemStack is) {
        return this.sameOre(this.getReference(aeItemStack.getKey()), this.getReference(is));
    }

    boolean sameOre(final AEItemKey a, final AEItemKey b) {
        return this.sameOre(this.getReference(a), this.getReference(b));
    }

    public boolean sameOre(final OreReference a, final OreReference b) {
        if (a == null || b == null) {
            return false;
        }

        if (a == b) {
            return true;
        }

        return this.hasOverlap(a.getOres(), b.getOres());
    }

    boolean sameOre(final AEItemStack aeItemStack, final ItemStack o) {
        final OreReference a = this.getReference(aeItemStack.getKey());
        if (a == null) {
            return false;
        }

        for (final int id : OreDictionary.getOreIDs(o)) {
            if (a.getOres().contains(id)) {
                return true;
            }
        }

        return false;
    }

    List<ItemStack> getCachedOres(final String oreName) {
        return this.oreDictCache.getUnchecked(oreName);
    }

    private boolean hasOverlap(final IntSet a, final IntSet b) {
        final IntSet smaller = a.size() <= b.size() ? a : b;
        final IntSet larger = smaller == a ? b : a;

        for (final IntIterator it = smaller.iterator(); it.hasNext();) {
            if (larger.contains(it.nextInt())) {
                return true;
            }
        }

        return false;
    }

    private static class ItemRef {

        private final Item ref;
        private final int damage;
        private final int hash;

        ItemRef(final AEItemKey key) {
            this.ref = key.getItem();

            if (this.ref.isDamageable()) {
                this.damage = 0; // IGNORED
            } else {
                this.damage = key.getItemDamage(); // might be important...
            }

            this.hash = this.ref.hashCode() ^ this.damage;
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(final Object obj) {
            if (obj == null) {
                return false;
            }
            if (this.getClass() != obj.getClass()) {
                return false;
            }
            final ItemRef other = (ItemRef) obj;
            return this.damage == other.damage && this.ref == other.ref;
        }

        @Override
        public String toString() {
            return "ItemRef [ref=" + this.ref
                    .getUnlocalizedName() + ", damage=" + this.damage + ", hash=" + this.hash + ']';
        }
    }
}
