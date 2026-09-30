/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.crafting;

import static appeng.util.Platform.writeAEStackListNBT;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;

import javax.annotation.Nonnull;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.PlayerSource;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.IStorageMonitorable;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.storage.data.IItemList;
import appeng.core.AELog;
import appeng.core.localization.PlayerMessages;
import appeng.util.Platform;
import it.unimi.dsi.fastutil.objects.AbstractObject2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

public class MECraftingInventory {

    private final MECraftingInventory par;

    private final MEStorage target;
    private final KeyCounter inventory = new KeyCounter();

    private final boolean logExtracted;
    private final KeyCounter extractedCache;

    private final boolean logInjections;
    private final KeyCounter injectedCache;

    private final boolean logMissing;
    private final KeyCounter missingCache;

    private final KeyCounter failedToExtract = new KeyCounter();
    private MECraftingInventory cpuinv;
    private boolean isMissingMode;

    public MECraftingInventory() {
        this.extractedCache = null;
        this.injectedCache = null;
        this.missingCache = null;
        this.logExtracted = false;
        this.logInjections = false;
        this.logMissing = false;
        this.target = null;
        this.par = null;
    }

    public MECraftingInventory(final MECraftingInventory parent) {
        this.target = parent.target;
        this.logExtracted = parent.logExtracted;
        this.logInjections = parent.logInjections;
        this.logMissing = parent.logMissing;

        if (this.logMissing) {
            this.missingCache = new KeyCounter();
        } else {
            this.missingCache = null;
        }

        if (this.logExtracted) {
            this.extractedCache = new KeyCounter();
        } else {
            this.extractedCache = null;
        }

        if (this.logInjections) {
            this.injectedCache = new KeyCounter();
        } else {
            this.injectedCache = null;
        }

        this.inventory.addAll(parent.inventory);

        this.par = parent;
    }

    public MECraftingInventory(final MECraftingInventory target, final boolean logExtracted,
            final boolean logInjections, final boolean logMissing) {
        this(target.target, logExtracted, logInjections, logMissing);
    }

    public MECraftingInventory(final IStorageMonitorable target, final boolean logExtracted,
            final boolean logInjections, final boolean logMissing) {
        this(target.getInventory(), logExtracted, logInjections, logMissing);
    }

    public MECraftingInventory(final IStorageGrid target, final boolean logExtracted, final boolean logInjections,
            final boolean logMissing) {
        this(target.getInventory(), getAvailableStacks(target), logExtracted, logInjections, logMissing);
    }

    public MECraftingInventory(final IStorageGrid target, final BaseActionSource actionSource,
            final boolean logExtracted, final boolean logInjections, final boolean logMissing) {
        this(target, getAvailableStacks(target, actionSource), logExtracted, logInjections, logMissing);
    }

    public MECraftingInventory(final IStorageGrid target, final KeyCounter availableStacks, final boolean logExtracted,
            final boolean logInjections, final boolean logMissing) {
        this(target.getInventory(), availableStacks, logExtracted, logInjections, logMissing);
    }

    /** Captures observed quantities; use the IStorageGrid overload to refresh external network contents first. */
    public MECraftingInventory(final MEStorage target, final boolean logExtracted, final boolean logInjections,
            final boolean logMissing) {
        this(target, getAvailableStacks(target), logExtracted, logInjections, logMissing);
    }

    public MECraftingInventory(final MEStorage target, final KeyCounter availableStacks, final boolean logExtracted,
            final boolean logInjections, final boolean logMissing) {
        this.target = target;
        this.logExtracted = logExtracted;
        this.logInjections = logInjections;
        this.logMissing = logMissing;

        if (logMissing) {
            this.missingCache = new KeyCounter();
        } else {
            this.missingCache = null;
        }

        if (logExtracted) {
            this.extractedCache = new KeyCounter();
        } else {
            this.extractedCache = null;
        }

        if (logInjections) {
            this.injectedCache = new KeyCounter();
        } else {
            this.injectedCache = null;
        }

        this.inventory.addAll(availableStacks);

        this.par = null;
    }

    private static KeyCounter getAvailableStacks(final MEStorage target) {
        final KeyCounter availableStacks = new KeyCounter();
        target.visitAmounts(availableStacks::add);
        return availableStacks;
    }

    public static KeyCounter getAvailableStacks(final IStorageGrid target, final BaseActionSource actionSource) {
        return getAvailableStacks(target);
    }

    private static KeyCounter getAvailableStacks(final IStorageGrid target) {
        // Refresh at the network boundary; child models reuse the captured quantities.
        target.refresh();
        return getAvailableStacks(target.getInventory());
    }

    public void injectItems(final IAEStack<?> input, final Actionable mode) {
        if (input != null) {
            this.inject(input.getKey(), input.getStackSize(), mode);
        }
    }

    public void inject(final AEKey what, final long amount, final Actionable mode) {
        if (what != null && mode == Actionable.MODULATE) {
            this.inventory.add(what, amount);
            if (this.logInjections) {
                this.injectedCache.add(what, amount);
            }
        }
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public <StackType extends IAEStack> StackType extractItems(final StackType request, final Actionable mode) {
        if (request == null) return null;

        final long extracted = this.extract(request.getKey(), request.getStackSize(), mode);
        if (extracted <= 0) return null;

        if (extracted >= request.getStackSize()) {
            return request;
        }

        final StackType ret = (StackType) request.copy();
        ret.setStackSize(extracted);

        return ret;
    }

    public long extract(final AEKey what, final long amount, final Actionable mode) {
        if (what == null) return 0;

        final long available = this.inventory.get(what);
        if (available <= 0) return 0;

        final long extracted = Math.min(available, amount);
        if (mode == Actionable.MODULATE) {
            this.inventory.remove(what, extracted);
            if (this.logExtracted) {
                this.extractedCache.add(what, extracted);
            }
        }

        return extracted;
    }

    public IItemList getAvailableItems(final IItemList out) {
        IAEStackType<?> listType = out.getStackType();

        for (Object2LongMap.Entry<AEKey> entry : this.inventory) {
            if (entry.getLongValue() > 0) {
                final IAEStack<?> stack = entry.getKey().toAEStack(entry.getLongValue());
                if (listType == null || listType == stack.getStackType()) {
                    out.add(stack);
                }
            }
        }

        return out;
    }

    @SuppressWarnings({ "rawtypes" })
    public IAEStack getAvailableItem(@Nonnull IAEStack request) {
        return this.getAvailableItem(request.getKey());
    }

    @SuppressWarnings({ "rawtypes" })
    public IAEStack getAvailableItem(@Nonnull AEKey request) {
        final long amount = this.inventory.get(request);
        return amount > 0 ? request.toAEStack(amount) : null;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public <StackType extends IAEStack<StackType>> Collection<StackType> findFuzzy(final StackType filter,
            final FuzzyMode fuzzy) {
        if (filter == null) return null;

        final Collection<StackType> result = new ArrayList<>();
        for (Object2LongMap.Entry<AEKey> entry : this.findFuzzy(filter.getKey(), fuzzy)) {
            result.add((StackType) entry.getKey().toAEStack(entry.getLongValue()));
        }
        return result;
    }

    public Collection<Object2LongMap.Entry<AEKey>> findFuzzy(final AEKey filter, final FuzzyMode fuzzy) {
        if (filter == null) return null;

        final Collection<Object2LongMap.Entry<AEKey>> result = new ArrayList<>();
        for (Object2LongMap.Entry<AEKey> entry : this.inventory.findFuzzy(filter, fuzzy)) {
            if (entry.getLongValue() > 0) {
                result.add(new AbstractObject2LongMap.BasicEntry<>(entry.getKey(), entry.getLongValue()));
            }
        }
        return result;
    }

    @SuppressWarnings({ "unchecked" })
    public <StackType extends IAEStack<StackType>> StackType findPrecise(final StackType is) {
        if (is == null) return null;

        final long amount = this.inventory.get(is.getKey());
        return amount > 0 ? (StackType) is.getKey().toAEStack(amount) : null;
    }

    public IItemList<IAEStack<?>> getExtractFailedList() {
        return Platform.aeStackListFromKeyCounter(this.failedToExtract);
    }

    public long getAmount(final AEKey what) {
        return what == null ? 0 : this.inventory.get(what);
    }

    public void setAmount(final AEKey what, final long amount) {
        if (what != null) {
            this.inventory.set(what, amount);
            this.inventory.removeZeros();
        }
    }

    public KeyCounter getKeyCounterSnapshot() {
        final KeyCounter snapshot = new KeyCounter();
        snapshot.addAll(this.inventory);
        return snapshot;
    }

    public void setMissingMode(boolean b) {
        this.isMissingMode = b;
    }

    public void setCpuInventory(MECraftingInventory cp) {
        this.cpuinv = cp;
    }

    @Deprecated
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public Map<IAEStackType<?>, IItemList<IAEStack>> getInventoryMap() {
        final Map<IAEStackType<?>, IItemList<IAEStack>> inventoryMap = new IdentityHashMap<>();
        for (IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
            inventoryMap.put(type, (IItemList) type.createList());
        }
        for (Object2LongMap.Entry<AEKey> entry : this.inventory) {
            if (entry.getLongValue() > 0) {
                final IAEStack<?> stack = entry.getKey().toAEStack(entry.getLongValue());
                inventoryMap.get(stack.getStackType()).add(stack);
            }
        }
        return inventoryMap;
    }

    public boolean isEmpty() {
        for (Object2LongMap.Entry<AEKey> entry : this.inventory) {
            if (entry.getLongValue() > 0) return false;
        }
        return true;
    }

    public void resetStatus() {
        this.inventory.reset();
        this.inventory.removeZeros();
    }

    public NBTTagList writeInventory() {
        NBTTagList tag = new NBTTagList();
        writeAEStackListNBT(this.getAvailableItems(AEApi.instance().storage().createAEStackList()), tag);
        return tag;
    }

    public void readInventory(NBTTagList tag) {
        IItemList<IAEStack<?>> list = Platform.readAEStackListNBT(tag, true);
        for (IAEStack<?> i : list) {
            injectItems(i, Actionable.MODULATE);
        }
    }

    public boolean commit(final BaseActionSource src) {
        final KeyCounter added = new KeyCounter();
        final KeyCounter pulled = new KeyCounter();
        failedToExtract.clear();
        boolean failed = false;

        if (this.logInjections) {
            for (final Object2LongMap.Entry<AEKey> inject : this.injectedCache) {
                final AEKey key = inject.getKey();
                final long amount = inject.getLongValue();

                MEStorage storage = this.target;
                long inserted = storage.insert(key, amount, src);

                if (inserted > 0) {
                    added.add(key, inserted);
                }

                if (inserted < amount) {
                    failed = true;
                    break;
                }
            }
        }

        if (failed) {
            for (final Object2LongMap.Entry<AEKey> is : added) {
                this.target.extract(is.getKey(), is.getLongValue(), src);
            }

            return false;
        }

        if (this.logExtracted) {
            for (final Object2LongMap.Entry<AEKey> extra : this.extractedCache) {
                final AEKey key = extra.getKey();
                long expectedAmount = extra.getLongValue();

                long extracted = this.target.extract(key, expectedAmount, src);
                IAEStack<?> result = extracted <= 0 ? null : key.toAEStack(extracted);

                if (extracted > 0) {
                    pulled.add(key, extracted);
                }

                if (extracted != expectedAmount) {
                    final IAEStack<?> expected = key.toAEStack(expectedAmount);
                    if (isMissingMode) {
                        if (extracted <= 0) {
                            failedToExtract.add(key, expectedAmount);

                            if (this.cpuinv != null) {
                                this.cpuinv.setAmount(key, 0);
                            }

                            expectedAmount = 0;
                        } else {
                            failedToExtract.add(key, expectedAmount - extracted);

                            expectedAmount = extracted;
                        }
                    } else {
                        failed = true;
                        handleCraftExtractFailure(expected, result, src);
                        break;
                    }
                }
            }
        }

        if (failed) {
            for (final Object2LongMap.Entry<AEKey> is : added) {
                this.target.extract(is.getKey(), is.getLongValue(), src);
            }

            for (final Object2LongMap.Entry<AEKey> is : pulled) {
                this.target.insert(is.getKey(), is.getLongValue(), src);
            }

            return false;
        }

        if (this.logMissing && this.par != null) {
            for (final Object2LongMap.Entry<AEKey> extra : this.missingCache) {
                this.par.addMissing(extra.getKey(), extra.getLongValue());
            }
        }

        return true;
    }

    private void addMissing(final IAEStack<?> extra) {
        this.addMissing(extra.getKey(), extra.getStackSize());
    }

    private void addMissing(final AEKey key, final long amount) {
        this.missingCache.add(key, amount);
    }

    public void ignore(final IAEStack<?> what) {
        if (what != null) {
            this.setAmount(what.getKey(), 0);
        }
    }

    private void handleCraftExtractFailure(final IAEStack<?> expected, final IAEStack<?> extracted,
            final BaseActionSource src) {
        if (!(src instanceof PlayerSource)) {
            return;
        }

        try {
            EntityPlayer player = ((PlayerSource) src).player;
            if (player == null || expected == null) return;

            IChatComponent missingItem = expected.getChatComponent();

            missingItem.getChatStyle().setColor(EnumChatFormatting.GOLD);
            String expectedCount = EnumChatFormatting.RED
                    + NumberFormat.getNumberInstance(Locale.getDefault()).format(expected.getStackSize())
                    + EnumChatFormatting.RESET;
            long extractedAmount = extracted == null ? 0 : extracted.getStackSize();
            String extractedCount = EnumChatFormatting.RED
                    + NumberFormat.getNumberInstance(Locale.getDefault()).format(extractedAmount)
                    + EnumChatFormatting.RESET;

            player.addChatMessage(
                    new ChatComponentTranslation(
                            PlayerMessages.CraftingCantExtract.getUnlocalized(),
                            extractedCount,
                            expectedCount,
                            missingItem));

        } catch (Exception ex) {
            AELog.error(ex, "Could not notify player of crafting failure");
        }
    }

}
