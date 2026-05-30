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

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import appeng.api.AEApi;
import appeng.api.features.IItemComparison;
import appeng.api.storage.data.IAETagCompound;

/*
 * this is used for the shared NBT Cache.
 */
public class AESharedNBT extends NBTTagCompound implements IAETagCompound {

    /*
     * Shared Tag Compound Cache.
     */
    private static final Map<SharedTagKey, List<SharedTagReference>> SHARED_TAG_COMPOUND = new HashMap<>();
    private static final ReferenceQueue<AESharedNBT> STALE_SHARED_TAGS = new ReferenceQueue<>();
    private final Item item;
    private final int meta;
    private int hash;
    private IItemComparison comp;

    private AESharedNBT(final Item itemID, final int damageValue) {
        this.item = itemID;
        this.meta = damageValue;
    }

    public AESharedNBT(final int fakeValue) {
        this.item = null;
        this.meta = 0;
        this.hash = fakeValue;
    }

    /*
     * Debug purposes.
     */
    public static synchronized int sharedTagLoad() {
        cleanupStaleTags();
        int size = 0;
        for (List<SharedTagReference> refs : SHARED_TAG_COMPOUND.values()) {
            size += refs.size();
        }
        return size;
    }

    /*
     * Returns an NBT Compound that is used for accelerating comparisons.
     */
    public static synchronized NBTTagCompound getSharedTagCompound(final NBTTagCompound tagCompound,
            final ItemStack s) {
        if (tagCompound.hasNoTags()) {
            return null;
        }

        final Item item = s.getItem();
        int meta = -1;
        if (s.getItem() != null && s.isItemStackDamageable() && s.getHasSubtypes()) {
            meta = s.getItemDamage();
        }

        return getSharedTagCompoundByMeta(tagCompound, item, meta);
    }

    private static NBTTagCompound getSharedTagCompoundByMeta(final NBTTagCompound tagCompound, final Item item,
            final int meta) {

        if (isShared(tagCompound)) {
            return tagCompound;
        }

        cleanupStaleTags();

        final int hash = tagCompound.hashCode();
        final SharedTagKey key = new SharedTagKey(item, meta, hash);
        final List<SharedTagReference> refs = SHARED_TAG_COMPOUND.get(key);
        if (refs != null) {
            for (Iterator<SharedTagReference> it = refs.iterator(); it.hasNext();) {
                final AESharedNBT shared = it.next().get();
                if (shared == null) {
                    it.remove();
                } else if (shared.equals(tagCompound)) {
                    return shared;
                }
            }
            if (refs.isEmpty()) {
                SHARED_TAG_COMPOUND.remove(key);
            }
        }

        final AESharedNBT clone = AESharedNBT.createFromCompound(item, meta, tagCompound, hash);
        SHARED_TAG_COMPOUND.computeIfAbsent(key, ignored -> new ArrayList<>())
                .add(new SharedTagReference(key, clone, STALE_SHARED_TAGS));

        return clone;
    }

    /*
     * returns true if the compound is part of the shared compound system ( and can thus be compared directly ).
     */
    public static boolean isShared(final NBTTagCompound ta) {
        return ta instanceof AESharedNBT;
    }

    private static AESharedNBT createFromCompound(final Item itemID, final int damageValue, final NBTTagCompound c,
            final int hash) {
        final AESharedNBT x = new AESharedNBT(itemID, damageValue);

        // c.getTags()
        for (final Object o : c.func_150296_c()) {
            final String name = (String) o;
            x.setTag(name, c.getTag(name).copy());
        }

        x.hash = hash;

        final ItemStack isc = new ItemStack(itemID, 1, damageValue);
        isc.setTagCompound(c);
        x.comp = AEApi.instance().registries().specialComparison().getSpecialComparison(isc);

        return x;
    }

    int getHash() {
        return this.hash;
    }

    @Override
    public NBTTagCompound getNBTTagCompoundCopy() {
        return (NBTTagCompound) this.copy();
    }

    @Override
    public IItemComparison getSpecialComparison() {
        return this.comp;
    }

    @Override
    public boolean equals(final Object par1Obj) {
        if (par1Obj instanceof AESharedNBT) {
            return this == par1Obj;
        }
        return super.equals(par1Obj);
    }

    public boolean matches(final Item item, final int meta, final int hash) {
        return item == this.item && this.meta == meta && this.hash == hash;
    }

    public boolean comparePreciseWithRegistry(final AESharedNBT tagCompound) {
        if (this == tagCompound) {
            return true;
        }

        if (this.comp != null && tagCompound.comp != null) {
            return this.comp.sameAsPrecise(tagCompound.comp);
        }

        return false;
    }

    public boolean compareFuzzyWithRegistry(final AESharedNBT tagCompound) {
        if (this == tagCompound) {
            return true;
        }
        if (tagCompound == null) {
            return false;
        }

        if (this.comp == tagCompound.comp) {
            return true;
        }

        if (this.comp != null) {
            return this.comp.sameAsFuzzy(tagCompound.comp);
        }

        return false;
    }

    private static void cleanupStaleTags() {
        SharedTagReference ref;
        while ((ref = (SharedTagReference) STALE_SHARED_TAGS.poll()) != null) {
            final List<SharedTagReference> refs = SHARED_TAG_COMPOUND.get(ref.key);
            if (refs == null) {
                continue;
            }

            refs.remove(ref);
            if (refs.isEmpty()) {
                SHARED_TAG_COMPOUND.remove(ref.key);
            }
        }
    }

    private static final class SharedTagReference extends WeakReference<AESharedNBT> {

        private final SharedTagKey key;

        private SharedTagReference(final SharedTagKey key, final AESharedNBT shared,
                final ReferenceQueue<AESharedNBT> queue) {
            super(shared, queue);
            this.key = key;
        }
    }

    private static final class SharedTagKey {

        private final Item item;
        private final int meta;
        private final int hash;

        private SharedTagKey(final Item item, final int meta, final int hash) {
            this.item = item;
            this.meta = meta;
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            int result = System.identityHashCode(this.item);
            result = 31 * result + this.meta;
            result = 31 * result + this.hash;
            return result;
        }

        @Override
        public boolean equals(final Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof SharedTagKey other)) {
                return false;
            }
            return this.item == other.item && this.meta == other.meta && this.hash == other.hash;
        }
    }
}
