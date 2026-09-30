/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.parts.misc;

import static appeng.util.Platform.readAEStackListNBT;
import static appeng.util.Platform.writeAEStackListNBT;

import java.util.HashSet;
import java.util.List;
import java.util.Map.Entry;
import java.util.Set;

import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.IIcon;
import net.minecraft.util.Vec3;
import net.minecraftforge.common.util.ForgeDirection;

import org.jspecify.annotations.Nullable;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingMedium;
import appeng.api.networking.crafting.ICraftingPatternDetails;
import appeng.api.networking.crafting.ICraftingPostPatternChangeListener;
import appeng.api.networking.crafting.ICraftingProvider;
import appeng.api.networking.crafting.ICraftingProviderHelper;
import appeng.api.networking.events.MENetworkChannelsChanged;
import appeng.api.networking.events.MENetworkCraftingPatternChange;
import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.MachineSource;
import appeng.api.parts.IPartCollisionHelper;
import appeng.api.parts.IPartRenderHelper;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.api.util.DimensionalCoord;
import appeng.client.texture.CableBusTextures;
import appeng.core.localization.PlayerMessages;
import appeng.helpers.Reflected;
import appeng.me.GridAccessException;
import appeng.me.cache.CraftingGridCache;
import appeng.me.helpers.AENetworkProxy;
import appeng.parts.PartBasicState;
import appeng.tile.networking.TileCableBus;
import appeng.util.Platform;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

public class PartPatternRepeater extends PartBasicState
        implements ICraftingProvider, ICraftingPostPatternChangeListener {

    private final Set<ICraftingPatternDetails> craftingList = new HashSet<>();
    private final KeyCounter waitingStacks = new KeyCounter();
    private final MEStorage forwardingStorage = new ForwardingStorage();
    private CraftingGridCache targetCraftingGrid = null;
    private CraftingGridCache currentCraftingGrid = null;
    private AENetworkProxy targetNetworkProxy = null;
    private boolean provider = false;
    private PartPatternRepeater pairPatternRepeater = null;
    private final MachineSource actionSource;

    @Reflected
    public PartPatternRepeater(final ItemStack is) {
        super(is);

        this.actionSource = new MachineSource(this);
    }

    @Override
    public void getBoxes(final IPartCollisionHelper bch) {
        bch.addBox(2, 2, 14, 14, 14, 16);
        bch.addBox(5, 5, 12, 11, 11, 14);
    }

    @MENetworkEventSubscribe
    public void stateChange(final MENetworkChannelsChanged c) {
        gridChanged();
    }

    @MENetworkEventSubscribe
    public void stateChange(final MENetworkPowerStatusChange c) {
        gridChanged();
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void renderInventory(final IPartRenderHelper rh, final RenderBlocks renderer) {
        rh.setTexture(
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorBack.getIcon(),
                this.getItemStack().getIconIndex(),
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorSides.getIcon());

        rh.setBounds(2, 2, 14, 14, 14, 16);
        rh.renderInventoryBox(renderer);

        rh.setBounds(5, 5, 12, 11, 11, 13);
        rh.renderInventoryBox(renderer);

        rh.setBounds(5, 5, 13, 11, 11, 14);
        rh.renderInventoryBox(renderer);
    }

    @Override
    public void gridChanged() {
        this.init();

        if (!this.provider && this.pairPatternRepeater != null) {
            this.pairPatternRepeater.addInterception();
        }
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void renderStatic(final int x, final int y, final int z, final IPartRenderHelper rh,
            final RenderBlocks renderer) {
        this.setRenderCache(rh.useSimplifiedRendering(x, y, z, this, this.getRenderCache()));
        rh.setTexture(
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorBack.getIcon(),
                this.getItemStack().getIconIndex(),
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorSides.getIcon());

        rh.setBounds(2, 2, 14, 14, 14, 16);
        rh.renderBlock(x, y, z, renderer);

        rh.setTexture(
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorBack.getIcon(),
                this.getItemStack().getIconIndex(),
                CableBusTextures.PartMonitorSides.getIcon(),
                CableBusTextures.PartMonitorSides.getIcon());

        rh.setBounds(5, 5, 12, 11, 11, 13);
        rh.renderBlock(x, y, z, renderer);

        rh.setTexture(
                CableBusTextures.PartMonitorSidesStatus.getIcon(),
                CableBusTextures.PartMonitorSidesStatus.getIcon(),
                CableBusTextures.PartMonitorBack.getIcon(),
                this.getItemStack().getIconIndex(),
                CableBusTextures.PartMonitorSidesStatus.getIcon(),
                CableBusTextures.PartMonitorSidesStatus.getIcon());

        rh.setBounds(5, 5, 13, 11, 11, 14);
        rh.renderBlock(x, y, z, renderer);

        this.renderLights(x, y, z, rh, renderer);
    }

    @Override
    public int cableConnectionRenderTo() {
        return 4;
    }

    @Override
    public void onNeighborChanged() {
        this.init();
    }

    @Override
    public IIcon getBreakingTexture() {
        return this.getItemStack().getIconIndex();
    }

    @Override
    public void writeToNBT(NBTTagCompound data) {
        data.setTag("waitingStacks", writeAEStackListNBT(this.getWaitingStacks()));
        data.setBoolean("provider", this.provider);
    }

    @Override
    public void readFromNBT(NBTTagCompound data) {
        this.waitingStacks.clear();
        Platform.addAEStackListToKeyCounter(
                readAEStackListNBT((NBTTagList) data.getTag("waitingStacks")),
                waitingStacks);
        this.provider = data.getBoolean("provider");
    }

    @Override
    public boolean pushPattern(final ICraftingPatternDetails patternDetails, final InventoryCrafting table) {
        if (this.targetCraftingGrid != null) {
            for (ICraftingMedium medium : this.targetCraftingGrid.getMediums(patternDetails)) {
                if (medium.pushPattern(patternDetails, table)) {
                    for (IAEStack<?> outputStack : patternDetails.getCondensedAEOutputs()) {
                        final AEKey key = outputStack.getKey();
                        this.waitingStacks.add(key, outputStack.getStackSize());
                    }

                    this.addInterception();

                    return true;
                }
            }
        }

        return false;
    }

    @Override
    public boolean isBusy() {
        return false;
    }

    @Override
    public void provideCrafting(final ICraftingProviderHelper craftingTracker) {
        if (this.provider && this.getProxy().isActive()) {
            for (final ICraftingPatternDetails details : this.craftingList) {
                craftingTracker.addCraftingOption(this, details);
            }
        }
    }

    private boolean duringFletchPatterns = false;

    public void init() {
        if (this.duringFletchPatterns) return;
        this.unregisterPostPatternChangeListener();
        this.removeInterception();
        this.craftingList.clear();
        this.targetCraftingGrid = null;
        this.targetNetworkProxy = null;
        this.pairPatternRepeater = null;

        final TileEntity self = this.getHost().getTile();
        final TileEntity target = self.getWorldObj().getTileEntity(
                self.xCoord + this.getSide().offsetX,
                self.yCoord + this.getSide().offsetY,
                self.zCoord + this.getSide().offsetZ);

        if (target instanceof TileCableBus tcb
                && tcb.getPart(this.getSide().getOpposite()) instanceof PartPatternRepeater ppr) {
            this.pairPatternRepeater = ppr;
            this.targetNetworkProxy = ppr.getProxy();

            if (this.provider) {
                if (ppr.provider) return;
                final CraftingGridCache targetGrid = this.getCraftingGrid(tcb.getGridNode(ForgeDirection.UNKNOWN));
                if (targetGrid == null) return;

                this.duringFletchPatterns = true;

                try {
                    // drop patterns from this
                    this.triggerPatternUpdate();

                    this.targetCraftingGrid = targetGrid;

                    final ImmutableSet<Entry<IAEStack<?>, ImmutableList<ICraftingPatternDetails>>> tempPatterns = this.targetCraftingGrid
                            .getCraftingMultiPatterns().entrySet();

                    tempPatterns.forEach((entry) -> this.craftingList.addAll(entry.getValue()));

                    this.triggerPatternUpdate();

                    this.addInterception();
                } finally {
                    this.duringFletchPatterns = false;
                }
            } else {
                final CraftingGridCache currentGrid = this.getCraftingGrid(this.getGridNode(ForgeDirection.UNKNOWN));
                if (currentGrid == null) return;

                this.currentCraftingGrid = currentGrid;
                this.currentCraftingGrid.addPostPatternChangeListeners(this);
            }
        }
    }

    private @Nullable CraftingGridCache getCraftingGrid(@Nullable final IGridNode node) {
        if (node == null) return null;

        final IGrid grid = node.getGrid();
        if (grid == null) return null;

        return grid.getCache(ICraftingGrid.class);
    }

    private void triggerPatternUpdate() {
        try {
            this.getProxy().getGrid().postEvent(new MENetworkCraftingPatternChange(this, this.getProxy().getNode()));
        } catch (final GridAccessException e) {
            // :P
        }
    }

    @Override
    public boolean onPartActivate(EntityPlayer player, Vec3 pos) {
        if (Platform.isClient()) return true;

        if (player.isSneaking()) {
            this.waitingStacks.clear();
            this.removeInterception();
            return true;
        }

        final DimensionalCoord dc = this.getLocation();
        if (Platform.isWrench(player, player.getHeldItem(), dc.x, dc.y, dc.z)) {
            this.provider = !this.provider;

            if (this.provider) player.addChatMessage(PlayerMessages.PatternRepeaterProvider.toChat());
            else {
                try {
                    this.getProxy().getGrid()
                            .postEvent(new MENetworkCraftingPatternChange(this, this.getProxy().getNode()));
                } catch (final GridAccessException ignored) {}

                player.addChatMessage(PlayerMessages.PatternRepeaterAccessor.toChat());
            }

            this.gridChanged();

            return true;
        }

        return false;
    }

    private void addInterception() {
        if (waitingStacks.isEmpty() || this.targetNetworkProxy == null) return;

        try {
            this.targetNetworkProxy.getStorage().addCraftingOutputStorage(this.forwardingStorage);
        } catch (GridAccessException ignored) {}
    }

    private void removeInterception() {
        if (this.targetNetworkProxy == null) return;

        try {
            this.targetNetworkProxy.getStorage().removeCraftingOutputStorage(this.forwardingStorage);
        } catch (GridAccessException ignored) {}
    }

    @Override
    public void onPostPatternChange() {
        if (!this.provider && this.pairPatternRepeater != null) this.pairPatternRepeater.init();
    }

    @Override
    public void getDrops(List<ItemStack> drops, boolean wrenched) {
        this.unregisterPostPatternChangeListener();
        this.removeInterception();

        super.getDrops(drops, wrenched);
    }

    private void unregisterPostPatternChangeListener() {
        if (this.currentCraftingGrid != null) {
            this.currentCraftingGrid.removePostPatternChangeListeners(this);
            this.currentCraftingGrid = null;
        }
    }

    public boolean isProvider() {
        return this.provider;
    }

    public IItemList<IAEStack<?>> getWaitingStacks() {
        return Platform.aeStackListFromKeyCounter(this.waitingStacks);
    }

    public PartPatternRepeater getPair() {
        return this.pairPatternRepeater;
    }

    private class ForwardingStorage implements MEStorage {

        @Override
        public long readAmount(AEKey key) {
            return 0;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor consumer) {}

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
        public boolean canExtract(AEKey key, BaseActionSource source) {
            return false;
        }

        @Override
        public long insert(AEKey what, long amount, BaseActionSource source) {
            return insertInternal(what, amount, source, false);
        }

        @Override
        public long simulateInsert(AEKey what, long amount, BaseActionSource source) {
            return insertInternal(what, amount, source, true);
        }

        private long insertInternal(AEKey what, long amount, BaseActionSource source, boolean simulate) {
            MEStorage.checkPreconditions(what, amount, source);
            final long waitingAmount = waitingStacks.get(what);
            if (waitingAmount <= 0) {
                return 0;
            }

            final long toForward = Math.min(amount, waitingAmount);
            final long forwarded;
            try {
                forwarded = simulate
                        ? getProxy().getStorage().getInventory().simulateInsert(what, toForward, actionSource)
                        : getProxy().getStorage().getInventory().insert(what, toForward, actionSource);
            } catch (GridAccessException ignored) {
                return 0;
            }

            if (!simulate && forwarded > 0) {
                waitingStacks.remove(what, forwarded);
                waitingStacks.removeZeros();
                if (waitingStacks.isEmpty()) {
                    removeInterception();
                }
            }

            return forwarded;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Pattern Repeater Forwarding");
        }
    }
}
