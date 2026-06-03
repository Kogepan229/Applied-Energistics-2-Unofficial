/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.parts.automation;

import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;

import net.minecraft.item.ItemStack;

import appeng.api.config.FuzzyMode;
import appeng.api.config.Settings;
import appeng.api.config.Upgrades;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCandidateQuery;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStackType;
import appeng.helpers.Reflected;
import appeng.me.GridAccessException;
import appeng.util.InventoryAdaptor;
import appeng.util.prioritylist.OreKeyFilter;

public class PartExportBus extends PartBaseExportBus<IAEItemStack> implements ICraftingRequester {

    @Reflected
    public PartExportBus(final ItemStack is) {
        super(is);

        this.getConfigManager().registerSetting(Settings.FUZZY_MODE, FuzzyMode.IGNORE_ALL);
    }

    @Override
    public int calculateAmountToSend() {
        int toSend = switch (this.getInstalledUpgrades(Upgrades.SPEED)) {
            case 1 -> 8;
            case 2 -> 32;
            case 3 -> 64;
            case 4 -> 96;
            default -> 1;
        };

        switch (this.getInstalledUpgrades(Upgrades.SUPERSPEED)) {
            case 1 -> toSend += 16;
            case 2 -> toSend += 16 * 8;
            case 3 -> toSend += 16 * 8 * 8;
            case 4 -> toSend += 16 * 8 * 8 * 8;
        }

        switch (this.getInstalledUpgrades(Upgrades.SUPERLUMINALSPEED)) {
            case 1 -> toSend += 131_072;
            case 2 -> toSend += 131_072 * 8;
            case 3 -> toSend += 131_072 * 8 * 8;
            case 4 -> toSend += 131_072 * 8 * 8 * 8;
        }

        return toSend;
    }

    @Override
    protected boolean supportFuzzy() {
        return true;
    }

    @Override
    protected boolean supportOreDict() {
        return true;
    }

    @Override
    protected AmountIndexedStorage getInventory() {
        try {
            return this.getProxy().getStorage().getInventory();
        } catch (final GridAccessException e) {
            return null;
        }
    }

    @Override
    protected void doFuzzy(IAEItemStack aes, FuzzyMode fzMode, IEnergyGrid energy, MEStorage gridInv) {
        AEKey key = aes.getKey();

        try {
            this.getProxy().getStorage()
                    .forEachStoredCandidate(StorageCandidateQuery.fuzzy(key, fzMode), (candidate, amount) -> {
                        if (candidate.toAEStack(amount) instanceof IAEItemStack stack) {
                            this.pushItemIntoTarget(energy, gridInv, stack);
                        }
                        return this.itemToSend > 0;
                    });
        } catch (final GridAccessException e) {
            // :P
        }
    }

    @Override
    protected void doOreDict(IEnergyGrid energy, MEStorage gridInv) {
        if (!oreFilterString.isEmpty()) {
            if (filterPredicate == null) filterPredicate = OreKeyFilter.makeFilter(oreFilterString);
            final var predicate = this.filterPredicate;
            if (predicate == null) {
                return;
            }

            try {
                this.getProxy().getStorage().forEachStoredCandidate(
                        StorageCandidateQuery
                                .filter(candidate -> candidate instanceof AEItemKey itemKey && predicate.test(itemKey)),
                        (candidate, amount) -> {
                            if (candidate.toAEStack(amount) instanceof IAEItemStack stack) {
                                this.pushItemIntoTarget(energy, gridInv, stack);
                            }
                            return this.itemToSend > 0;
                        });
            } catch (final GridAccessException e) {
                // :P
            }
        }
    }

    @Override
    protected int getAdaptorFlags() {
        return InventoryAdaptor.ALLOW_ITEMS | InventoryAdaptor.FOR_INSERTS;
    }

    @Override
    public IAEStackType<IAEItemStack> getStackType() {
        return ITEM_STACK_TYPE;
    }
}
