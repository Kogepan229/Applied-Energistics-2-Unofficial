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

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemFirework;
import net.minecraft.item.ItemReed;
import net.minecraft.item.ItemSkull;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.IIcon;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.IPlantable;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.world.BlockEvent;

import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.config.IncludeExclude;
import appeng.api.config.Settings;
import appeng.api.config.Upgrades;
import appeng.api.config.YesNo;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.StorageMounts;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.client.texture.CableBusTextures;
import appeng.core.AEConfig;
import appeng.util.Platform;
import appeng.util.prioritylist.DefaultPriorityList;
import appeng.util.prioritylist.IPartitionList;

public class PartFormationPlane extends PartBaseFormationPlane implements IStorageProvider {

    private final MountableStorage storage = new InWorldStorage();
    private IncludeExclude partitionMode = IncludeExclude.WHITELIST;
    private IPartitionList partitionList = DefaultPriorityList.INSTANCE;
    private EntityPlayer owner = null;

    public PartFormationPlane(final ItemStack is) {
        super(is);

        this.getConfigManager().registerSetting(Settings.FUZZY_MODE, FuzzyMode.IGNORE_ALL);
        this.getConfigManager().registerSetting(Settings.PLACE_BLOCK, YesNo.YES);
        this.updateHandler();
    }

    @Override
    public void onPlacement(EntityPlayer player, ItemStack held, ForgeDirection side) {
        super.onPlacement(player, held, side);
        this.owner = player;
    }

    protected void updateHandler() {
        this.partitionMode = this.getInstalledUpgrades(Upgrades.INVERTER) > 0 ? IncludeExclude.BLACKLIST
                : IncludeExclude.WHITELIST;

        final IPartitionList.Builder builder = IPartitionList.builder();
        if (this.getInstalledUpgrades(Upgrades.FUZZY) > 0) {
            builder.fuzzyMode((FuzzyMode) this.getConfigManager().getSetting(Settings.FUZZY_MODE));
        }

        final int slotsToUse = 18 + this.getInstalledUpgrades(Upgrades.CAPACITY) * 9;
        for (int x = 0; x < this.Config.getSizeInventory() && x < slotsToUse; x++) {
            if (!(this.Config.getAEStackInSlot(x) instanceof IAEItemStack ais)) continue;
            builder.add(ais.getKey());
        }

        this.partitionList = builder.build();

        IStorageProvider.requestUpdate(this.getProxy().getNode());
    }

    @Override
    public void mountInventories(StorageMounts storageMounts) {
        if (this.getProxy().isActive()) {
            storageMounts.mount(this.storage, StorageMountOptions.priority(this.priority));
        }
    }

    private boolean canAccept(final AEKey input) {
        if (input == null) {
            return false;
        }

        return this.partitionList.matchesFilter(input, this.partitionMode);
    }

    private boolean isPrioritized(final AEKey input) {
        return this.partitionMode == IncludeExclude.WHITELIST && this.partitionList.isListed(input);
    }

    private long placeInWorld(final IAEItemStack input, final Actionable type) {
        if (this.blocked || input == null || input.getStackSize() <= 0) {
            return 0;
        }

        final YesNo placeBlock = (YesNo) this.getConfigManager().getSetting(Settings.PLACE_BLOCK);

        final ItemStack is = input.getItemStack();
        final Item i = is.getItem();

        long maxStorage = Math.min(input.getStackSize(), is.getMaxStackSize());
        boolean worked = false;

        final TileEntity te = this.getHost().getTile();
        final World w = te.getWorldObj();
        final ForgeDirection side = this.getSide();

        final int x = te.xCoord + side.offsetX;
        final int y = te.yCoord + side.offsetY;
        final int z = te.zCoord + side.offsetZ;

        if (w.getBlock(x, y, z).isReplaceable(w, x, y, z)) {
            if (placeBlock == YesNo.YES && (i instanceof ItemBlock || i instanceof IPlantable
                    || i instanceof ItemSkull
                    || i instanceof ItemFirework
                    || i instanceof ItemReed)) {
                final EntityPlayer player = Platform.getPlayer((WorldServer) w);
                Platform.configurePlayer(player, side, this.getTile());

                if (i instanceof ItemFirework) {
                    final Chunk c = w.getChunkFromBlockCoords(x, z);
                    int sum = 0;
                    for (final List Z : c.entityLists) {
                        sum += Z.size();
                    }
                    if (sum > 32) {
                        return 0;
                    }
                }
                maxStorage = is.stackSize;
                worked = true;
                if (type == Actionable.MODULATE) {
                    if (i instanceof IPlantable || i instanceof ItemSkull || i instanceof ItemReed) {
                        boolean Worked = false;

                        if (side.offsetX == 0 && side.offsetZ == 0) {
                            Worked = i.onItemUse(
                                    is,
                                    player,
                                    w,
                                    x + side.offsetX,
                                    y + side.offsetY,
                                    z + side.offsetZ,
                                    side.getOpposite().ordinal(),
                                    side.offsetX,
                                    side.offsetY,
                                    side.offsetZ);
                        }

                        if (!Worked && side.offsetX == 0 && side.offsetZ == 0) {
                            Worked = i.onItemUse(
                                    is,
                                    player,
                                    w,
                                    x - side.offsetX,
                                    y - side.offsetY,
                                    z - side.offsetZ,
                                    side.ordinal(),
                                    side.offsetX,
                                    side.offsetY,
                                    side.offsetZ);
                        }

                        if (!Worked && side.offsetY == 0) {
                            Worked = i.onItemUse(
                                    is,
                                    player,
                                    w,
                                    x,
                                    y - 1,
                                    z,
                                    ForgeDirection.UP.ordinal(),
                                    side.offsetX,
                                    side.offsetY,
                                    side.offsetZ);
                        }

                        if (!Worked) {
                            i.onItemUse(
                                    is,
                                    player,
                                    w,
                                    x,
                                    y,
                                    z,
                                    side.getOpposite().ordinal(),
                                    side.offsetX,
                                    side.offsetY,
                                    side.offsetZ);
                        }

                        maxStorage -= is.stackSize;
                    } else if (i instanceof ItemFirework) {
                        i.onItemUse(
                                is,
                                player,
                                w,
                                x,
                                y,
                                z,
                                side.getOpposite().ordinal(),
                                side.offsetX,
                                side.offsetY,
                                side.offsetZ);
                        maxStorage -= is.stackSize;
                    } else {
                        player.setCurrentItemOrArmor(0, is.copy());
                        BlockSnapshot blockSnapshot = new BlockSnapshot(
                                w,
                                x,
                                y,
                                z,
                                ((ItemBlock) i).field_150939_a,
                                i.getMetadata(is.getItemDamage()));
                        BlockEvent.PlaceEvent event = new BlockEvent.PlaceEvent(
                                blockSnapshot,
                                w.getBlock(x, y, z),
                                owner == null ? player : owner);
                        MinecraftForge.EVENT_BUS.post(event);
                        if (!event.isCanceled()) {
                            i.onItemUse(
                                    is,
                                    player,
                                    w,
                                    x,
                                    y,
                                    z,
                                    side.getOpposite().ordinal(),
                                    side.offsetX,
                                    side.offsetY,
                                    side.offsetZ);
                            maxStorage -= is.stackSize;
                        } else {
                            worked = false;
                        }
                    }
                } else {
                    maxStorage = 1;
                }
            } else {
                worked = true;
                final Chunk c = w.getChunkFromBlockCoords(x, z);
                int sum = 0;
                for (final List Z : c.entityLists) {
                    sum += Z.size();
                }

                if (sum < AEConfig.instance.formationPlaneEntityLimit) {
                    if (type == Actionable.MODULATE) {

                        is.stackSize = (int) maxStorage;
                        final EntityItem ei = new EntityItem(
                                w,
                                ((side.offsetX != 0 ? 0.0 : 0.7) * (Platform.getRandomFloat() - 0.5f)) + 0.5
                                        + side.offsetX * -0.3
                                        + x,
                                ((side.offsetY != 0 ? 0.0 : 0.7) * (Platform.getRandomFloat() - 0.5f)) + 0.5
                                        + side.offsetY * -0.3
                                        + y,
                                ((side.offsetZ != 0 ? 0.0 : 0.7) * (Platform.getRandomFloat() - 0.5f)) + 0.5
                                        + side.offsetZ * -0.3
                                        + z,
                                is.copy());

                        Entity result = ei;

                        ei.motionX = side.offsetX * 0.2;
                        ei.motionY = side.offsetY * 0.2;
                        ei.motionZ = side.offsetZ * 0.2;

                        if (is.getItem().hasCustomEntity(is)) {
                            result = is.getItem().createEntity(w, ei, is);
                            if (result != null) {
                                ei.setDead();
                            } else {
                                result = ei;
                            }
                        }

                        if (!w.spawnEntityInWorld(result)) {
                            if (((EntityItem) result).getEntityItem().getItem()
                                    == Item.getItemFromBlock(Blocks.dragon_egg)) { // Ducttape fix for HEE replacing the
                                                                                   // Dragon Egg
                                // HEE does cancel the event but does not mark passed entity as dead
                                worked = true;
                            } else {
                                // e.g. ExU item collector cancels item spawn, but takes the item inside
                                worked = result.isDead;
                                result.setDead();
                            }
                        }
                    }
                } else {
                    worked = false;
                }
            }
        }

        this.blocked = !w.getBlock(x, y, z).isReplaceable(w, x, y, z);

        if (worked) {
            return maxStorage;
        }

        return 0;
    }

    @Override
    public @NotNull IAEStackType<?> getStackType() {
        return ITEM_STACK_TYPE;
    }

    @Override
    public boolean supportItemDrop() {
        return true;
    }

    @Override
    public boolean supportFuzzy() {
        return true;
    }

    @Override
    public IIcon getActiveIcon() {
        return CableBusTextures.BlockFormPlaneOn.getIcon();
    }

    @NullMarked
    private class InWorldStorage implements MountableStorage {

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            // This destination does not expose stored quantities.
        }

        @Override
        public long extract(AEKey key, long amount, BaseActionSource source) {
            MEStorage.checkPreconditions(key, amount, source);
            return 0;
        }

        @Override
        public long simulateExtract(AEKey key, long amount, BaseActionSource source) {
            MEStorage.checkPreconditions(key, amount, source);
            return 0;
        }

        @Override
        public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
            final IAEItemStack stack = this.toItemStack(what, 1);
            return stack != null && PartFormationPlane.this.canAccept(what)
                    && PartFormationPlane.this.isPrioritized(what);
        }

        @Override
        public boolean canExtract(AEKey key, BaseActionSource source) {
            return false;
        }

        @Override
        public long insert(AEKey what, long amount, BaseActionSource source) {
            return insertInternal(what, amount, Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(AEKey what, long amount, BaseActionSource source) {
            return insertInternal(what, amount, Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            MEStorage.checkPreconditions(what, amount, mode, source);
            if (amount == 0) {
                return 0;
            }

            final IAEItemStack stack = this.toItemStack(what, amount);
            if (stack == null || !PartFormationPlane.this.canAccept(what)) {
                return 0;
            }

            return PartFormationPlane.this.placeInWorld(stack, mode);
        }

        @Override
        public long readAmount(AEKey key) {
            return 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText(PartFormationPlane.this.getItemStack().getDisplayName());
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {}

        private @Nullable IAEItemStack toItemStack(AEKey what, long amount) {
            final IAEStack<?> stack = what.toAEStack(amount);
            if (stack.getStackType() != ITEM_STACK_TYPE || !(stack instanceof IAEItemStack itemStack)) {
                return null;
            }
            return itemStack;
        }
    }
}
