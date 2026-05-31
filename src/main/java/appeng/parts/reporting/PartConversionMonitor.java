/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.parts.reporting;

import static appeng.server.ServerHelper.CONTAINER_INTERACTION_KEY;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Vec3;

import appeng.api.config.Actionable;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.security.PlayerSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.client.texture.CableBusTextures;
import appeng.core.AELog;
import appeng.helpers.Reflected;
import appeng.me.GridAccessException;
import appeng.util.Platform;
import appeng.util.item.AEItemStack;
import it.unimi.dsi.fastutil.objects.ObjectLongPair;

public class PartConversionMonitor extends AbstractPartMonitor {

    private static final CableBusTextures FRONT_BRIGHT_ICON = CableBusTextures.PartConversionMonitor_Bright;
    private static final CableBusTextures FRONT_DARK_ICON = CableBusTextures.PartConversionMonitor_Dark;
    private static final CableBusTextures FRONT_DARK_ICON_LOCKED = CableBusTextures.PartConversionMonitor_Dark_Locked;
    private static final CableBusTextures FRONT_COLORED_ICON = CableBusTextures.PartConversionMonitor_Colored;

    @Reflected
    public PartConversionMonitor(final ItemStack is) {
        super(is);
    }

    @Override
    public boolean onPartShiftActivate(final EntityPlayer player, final Vec3 pos) {
        if (player.worldObj.isRemote) {
            return true;
        }

        if (!this.getProxy().isActive()) {
            return false;
        }

        if (!Platform.hasPermissions(this.getLocation(), player)) {
            return false;
        }

        IAEStack<?> displayed = this.getDisplayed();
        if (displayed == null) {
            if (!CONTAINER_INTERACTION_KEY.isKeyDown(player)) {
                this.injectItemToMonitor(player);
            } else {
                this.injectExtraToMonitor(player);
            }
        } else {
            if (displayed instanceof IAEItemStack) {
                this.injectItemToMonitor(player);
            } else if (displayed.getStackType().isContainerItemForType(player.getCurrentEquippedItem())) {
                this.injectExtraToMonitor(player);
            }
        }

        return true;
    }

    @Override
    protected void onLockedInteraction(EntityPlayer player, boolean isShiftDown) {
        IAEStack<?> displayed = getDisplayed();
        if (displayed == null) return;

        if (displayed instanceof IAEItemStack) {
            this.extractItemFromMonitor(player);
        } else {
            this.extractExtraFromMonitor(player);
        }
    }

    protected void injectItemToMonitor(final EntityPlayer player) {
        boolean injectFromInventory = false;

        ItemStack item = player.getCurrentEquippedItem();
        if (item == null && this.getDisplayed() != null) {
            injectFromInventory = true;
            item = ((IAEItemStack) this.getDisplayed()).getItemStack();
        }

        if (item != null) {
            try {
                if (!this.getProxy().isActive()) {
                    return;
                }

                final IEnergySource energy = this.getProxy().getEnergy();
                final MEStorage storage = this.getProxy().getStorage().getInventory();
                final IAEItemStack input = AEItemStack.create(item);
                final AEItemKey inputKey = AEItemKey.of(item);
                if (input == null || inputKey == null) {
                    return;
                }

                if (injectFromInventory) { // From player inventory
                    for (int x = 0; x < player.inventory.getSizeInventory(); x++) {
                        final ItemStack targetStack = player.inventory.getStackInSlot(x);
                        if (input.equals(targetStack)) {
                            final long inserted = Platform.poweredInsert(
                                    energy,
                                    storage,
                                    inputKey,
                                    targetStack.stackSize,
                                    new PlayerSource(player, this));
                            player.inventory.setInventorySlotContents(
                                    x,
                                    inserted >= targetStack.stackSize ? null
                                            : inputKey.toStack(targetStack.stackSize - inserted));
                        }
                    }
                } else { // From player hand
                    final long inserted = Platform.poweredInsert(
                            energy,
                            storage,
                            inputKey,
                            input.getStackSize(),
                            new PlayerSource(player, this));
                    player.inventory.setInventorySlotContents(
                            player.inventory.currentItem,
                            inserted >= input.getStackSize() ? null
                                    : inputKey.toStack(input.getStackSize() - inserted));
                }
            } catch (final GridAccessException e) {
                AELog.debug(e);
            }
        }
    }

    protected void extractItemFromMonitor(final EntityPlayer player) {
        if (this.getDisplayed() instanceof IAEItemStack input) {
            try {
                if (!this.getProxy().isActive()) {
                    return;
                }

                final IEnergySource energy = this.getProxy().getEnergy();
                final MEStorage storage = this.getProxy().getStorage().getInventory();

                final ItemStack is = input.getItemStack();
                final AEKey key = input.getKey();

                final long retrieved = Platform
                        .poweredExtraction(energy, storage, key, is.getMaxStackSize(), new PlayerSource(player, this));
                if (retrieved > 0) {
                    ItemStack newItems = key.wrapForDisplayOrFilter(retrieved);
                    if (newItems == null) {
                        return;
                    }
                    Platform.addToPlayerInvOrDrop(player, newItems);

                    if (player.openContainer != null) {
                        player.openContainer.detectAndSendChanges();
                    }
                }
            } catch (final GridAccessException e) {
                AELog.debug(e);
            }
        }
    }

    private void injectExtraToMonitor(final EntityPlayer player) {
        ItemStack hand = player.getCurrentEquippedItem();
        if (hand == null) return;

        for (IAEStackType type : AEStackTypeRegistry.getAllTypes()) {
            if (!type.isContainerItemForType(hand)) continue;

            final int stackSize = hand.stackSize;
            hand = hand.copy();
            hand.stackSize = 1;

            IAEStack<?> stack = type.getStackFromContainerItem(hand);
            if (stack == null || stack.getStackSize() <= 0
                    || (this.getDisplayed() != null && !this.getDisplayed().isSameType(stack)))
                return;

            try {
                final IEnergySource energy = this.getProxy().getEnergy();
                final MEStorage storage = this.getProxy().getStorage().getInventory();
                final AEKey key = stack.getKey();

                final PlayerSource source = new PlayerSource(player, this);
                final long amountToInject = Platform
                        .poweredInsert(energy, storage, key, stack.getStackSize(), source, Actionable.SIMULATE);
                if (amountToInject <= 0) return;

                ObjectLongPair<ItemStack> drained = type
                        .drainStackFromContainer(hand, stack.setStackSize(amountToInject));
                if (drained.rightLong() == 0 || drained.left() == null) return;
                ItemStack result = drained.left();

                final long inserted = Platform.poweredInsert(energy, storage, key, drained.rightLong(), source);

                if (inserted < drained.rightLong()) {
                    if (inserted <= 0) return;

                    final IAEStack<?> modulateLeftover = key.toAEStack(drained.rightLong() - inserted);
                    ObjectLongPair<ItemStack> filled = type.fillContainer(result, modulateLeftover);
                    if (filled.left() != null) result = filled.left();

                    final long leftoverAmount = modulateLeftover.getStackSize() - filled.rightLong();
                    if (leftoverAmount != 0)
                        Platform.handleLeftover(player, modulateLeftover.copy().setStackSize(leftoverAmount));
                }

                if (stackSize == 1) {
                    player.inventory.setInventorySlotContents(player.inventory.currentItem, result);
                } else {
                    player.getCurrentEquippedItem().stackSize -= 1;
                    Platform.addToPlayerInvOrDrop(player, result);
                }
            } catch (GridAccessException e) {
                AELog.error(e);
            }

            return;
        }
    }

    private void extractExtraFromMonitor(final EntityPlayer player) {
        IAEStack<?> displayed = getDisplayed();
        if (displayed == null) return;

        final ItemStack hand = player.getCurrentEquippedItem();
        if (hand == null) return;

        for (IAEStackType type : AEStackTypeRegistry.getAllTypes()) {
            if (!type.isContainerItemForType(hand)) continue;
            if (displayed.getStackType() != type) continue;

            try {
                final IEnergySource energy = this.getProxy().getEnergy();
                final MEStorage storage = this.getProxy().getStorage().getInventory();
                final PlayerSource src = new PlayerSource(player, this);
                final AEKey key = displayed.getKey();

                final long storedAmount = storage.extract(key, displayed.getStackSize(), Actionable.SIMULATE, src);
                if (storedAmount <= 0) return;
                final IAEStack<?> stored = key.toAEStack(storedAmount);

                long amountToFill = type.fillContainer(Platform.copyStackWithSizeOne(hand), stored).rightLong();

                final long extractedAmount = Platform.poweredExtraction(energy, storage, key, amountToFill, src);
                if (extractedAmount <= 0) return;
                final IAEStack<?> extracted = key.toAEStack(extractedAmount);

                ObjectLongPair<ItemStack> filled = type.fillContainer(Platform.copyStackWithSizeOne(hand), extracted);

                ItemStack result = filled.left();

                final long leftoverAmount = extracted.getStackSize() - filled.rightLong();
                if (leftoverAmount != 0) {
                    final long inserted = storage.insert(key, leftoverAmount, Actionable.MODULATE, src);
                    if (inserted < leftoverAmount) {
                        Platform.handleLeftover(player, key.toAEStack(leftoverAmount - inserted));
                    }
                }

                if (result == null || filled.rightLong() == 0) return;

                if (hand.stackSize == 1) {
                    player.inventory.setInventorySlotContents(player.inventory.currentItem, result);
                } else {
                    hand.stackSize--;
                    Platform.addToPlayerInvOrDrop(player, result);
                }
            } catch (final GridAccessException e) {
                AELog.error(e);
            }

            return;
        }
    }

    @Override
    public CableBusTextures getFrontBright() {
        return FRONT_BRIGHT_ICON;
    }

    @Override
    public CableBusTextures getFrontColored() {
        return FRONT_COLORED_ICON;
    }

    @Override
    public CableBusTextures getFrontDark() {
        return this.isLocked() ? FRONT_DARK_ICON_LOCKED : FRONT_DARK_ICON;
    }
}
