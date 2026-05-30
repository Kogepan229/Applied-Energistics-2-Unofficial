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

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedList;
import java.util.List;

import net.minecraft.item.ItemStack;

import appeng.api.stacks.AEItemKey;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

public class OreReference {

    private final List<String> otherOptions = new LinkedList<>();
    private final IntSet ores = new IntOpenHashSet();
    private List<AEItemKey> aeOtherOptionKeys = null;

    public Collection<String> getEquivalents() {
        return this.otherOptions;
    }

    public List<AEItemKey> getAEEquivalentKeys() {
        if (this.aeOtherOptionKeys == null) {
            this.aeOtherOptionKeys = new ArrayList<>(this.otherOptions.size());

            for (final String oreName : this.otherOptions) {
                for (final ItemStack is : OreHelper.INSTANCE.getCachedOres(oreName)) {
                    if (is.getItem() != null) {
                        this.aeOtherOptionKeys.add(AEItemKey.of(is));
                    }
                }
            }
        }

        return this.aeOtherOptionKeys;
    }

    IntSet getOres() {
        return this.ores;
    }
}
