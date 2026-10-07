/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.container.implementations;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map.Entry;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.AEApi;
import appeng.api.config.CellType;
import appeng.api.config.PowerMultiplier;
import appeng.api.implementations.guiobjects.INetworkTool;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridBlock;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergyGrid;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.CellState;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import appeng.api.util.NamedDimensionalCoord;
import appeng.container.AEBaseContainer;
import appeng.container.guisync.GuiSync;
import appeng.core.AEConfig;
import appeng.core.sync.GuiBridge;
import appeng.core.sync.network.NetworkHandler;
import appeng.core.sync.packets.PacketMEInventoryUpdate;
import appeng.helpers.ICustomNameObject;
import appeng.me.cache.GridStorageCache;
import appeng.tile.misc.TileStorageReshuffle;
import appeng.util.Platform;
import appeng.util.item.AEItemStack;

public class ContainerNetworkStatus extends AEBaseContainer {

    @GuiSync(0)
    public long avgAddition;

    @GuiSync(1)
    public long powerUsage;

    @GuiSync(2)
    public long currentPower;

    @GuiSync(3)
    public long maxPower;

    @GuiSync(4)
    public long itemBytesTotal;

    @GuiSync(5)
    public long itemBytesUsed;

    @GuiSync(6)
    public long itemTypesTotal;

    @GuiSync(7)
    public long itemTypesUsed;

    @GuiSync(8)
    public long itemCellG;

    @GuiSync(9)
    public long itemCellB;

    @GuiSync(10)
    public long itemCellO;

    @GuiSync(11)
    public long itemCellR;

    @GuiSync(12)
    public long fluidBytesTotal;

    @GuiSync(13)
    public long fluidBytesUsed;

    @GuiSync(14)
    public long fluidTypesTotal;

    @GuiSync(15)
    public long fluidTypesUsed;

    @GuiSync(16)
    public long fluidCellG;

    @GuiSync(17)
    public long fluidCellB;

    @GuiSync(18)
    public long fluidCellO;

    @GuiSync(19)
    public long fluidCellR;

    @GuiSync(20)
    public long essentiaBytesTotal;

    @GuiSync(21)
    public long essentiaBytesUsed;

    @GuiSync(22)
    public long essentiaTypesTotal;

    @GuiSync(23)
    public long essentiaTypesUsed;

    @GuiSync(24)
    public long essentiaCellG;

    @GuiSync(25)
    public long essentiaCellB;

    @GuiSync(26)
    public long essentiaCellO;

    @GuiSync(27)
    public long essentiaCellR;

    @GuiSync(28)
    public long itemCellCount;

    @GuiSync(29)
    public long fluidCellCount;

    @GuiSync(30)
    public long essentiaCellCount;

    @GuiSync(31)
    public boolean powerInfinite;

    @GuiSync(32)
    public boolean reshufflePresent;

    private IGrid network;
    private int delay = 40;
    private boolean isConsume = true;

    public ContainerNetworkStatus(final InventoryPlayer ip, final INetworkTool te) {
        super(ip, te);
        final IGridHost host = te.getGridHost();

        if (host != null) {
            this.findNode(host, ForgeDirection.UNKNOWN);
            for (final ForgeDirection d : ForgeDirection.VALID_DIRECTIONS) {
                this.findNode(host, d);
            }
        }

        if (this.network == null && Platform.isServer()) {
            this.setValidContainer(false);
        }
    }

    private void findNode(final IGridHost host, final ForgeDirection d) {
        if (this.network == null) {
            final IGridNode node = host.getGridNode(d);
            if (node != null) {
                this.network = node.getGrid();
            }
        }
    }

    @Override
    public void detectAndSendChanges() {
        this.delay++;
        if (Platform.isServer() && this.delay > 15 && this.network != null) {
            this.delay = 0;

            final IEnergyGrid eg = this.network.getCache(IEnergyGrid.class);
            if (eg != null) {
                this.setAverageAddition((long) (100.0 * eg.getAvgPowerInjection()));
                this.setPowerUsage((long) (100.0 * eg.getAvgPowerUsage()));
                this.setCurrentPower((long) (100.0 * eg.getStoredPower()));
                this.setMaxPower((long) (100.0 * eg.getMaxStoredPower()));
                this.setPowerInfinite(eg.getHasInfiniteStore());
            }

            try {
                final PacketMEInventoryUpdate piu = new PacketMEInventoryUpdate();
                final IItemList<IAEItemStack> list = AEApi.instance().storage().createPrimitiveItemList();
                final HashMap<IAEItemStack, ArrayList<NamedDimensionalCoord>> dcMap = new HashMap<>();

                // Network machine
                if (this.isConsume) {
                    for (final Class<? extends IGridHost> machineClass : this.network.getMachinesClasses()) {
                        for (final IGridNode machine : this.network.getMachines(machineClass)) {
                            final IGridBlock blk = machine.getGridBlock();
                            final ItemStack is = blk.getMachineRepresentation();
                            if (is == null || is.getItem() == null) continue;

                            final IAEItemStack ais = AEItemStack.create(is);
                            ais.setStackSize(1);
                            ais.setCountRequestable(
                                    (long) PowerMultiplier.CONFIG.multiply(blk.getIdlePowerUsage() * 100.0));
                            list.add(ais);
                            String customName = "";
                            if (blk.getMachine() instanceof ICustomNameObject ico && ico.hasCustomName())
                                customName = ico.getCustomName();
                            if (dcMap.containsKey(ais)) {
                                ArrayList<NamedDimensionalCoord> dcList = dcMap.get(ais);
                                dcList.add(new NamedDimensionalCoord(blk.getLocation(), customName));
                            } else {
                                ArrayList<NamedDimensionalCoord> dcList = new ArrayList<>();
                                dcList.add(new NamedDimensionalCoord(blk.getLocation(), customName));
                                dcMap.put(ais, dcList);
                            }
                        }
                    }

                } else {
                    // Network cells
                    final GridStorageCache sg = this.network.getCache(IStorageGrid.class);
                    CellType selectedCellType = AEConfig.instance.selectedCellType();
                    AEKeyType type = switch (selectedCellType) {
                        case ITEM -> AEKeyType.items();
                        case FLUID -> AEKeyType.fluids();
                        case ESSENTIA -> AEKeyType.fromId("essentia");
                    };
                    var cells = sg.getCellStatistics(type).cells();

                    for (Entry<ItemStack, Integer> set : cells.entrySet()) {
                        final IAEItemStack ais = AEItemStack.create(set.getKey());
                        ais.setStackSize(set.getValue());
                        list.add(ais);
                    }
                }

                for (final IAEItemStack ais : list) {
                    ArrayList<NamedDimensionalCoord> dcl = dcMap.get(ais);
                    if (dcl != null) {
                        ItemStack is = ais.getItemStack();
                        NBTTagCompound tag = new NBTTagCompound();
                        NamedDimensionalCoord.writeListToNBTNamed(tag, dcl);
                        is.setTagCompound(tag);
                        piu.appendItem(AEItemStack.create(is).setCountRequestable(ais.getCountRequestable()));
                    } else {
                        piu.appendItem(ais);
                    }
                }

                // Send packet
                for (final Object c : this.crafters) {
                    if (c instanceof EntityPlayer) {
                        NetworkHandler.instance.sendTo(piu, (EntityPlayerMP) c);
                    }
                }
            } catch (final IOException e) {
                // :P
            }

            final GridStorageCache sg = this.network.getCache(IStorageGrid.class);
            if (sg != null) {
                var item = sg.getCellStatistics(AEKeyType.items());
                this.itemBytesUsed = Double.doubleToLongBits(item.bytesUsed());
                this.itemBytesTotal = Double.doubleToLongBits(item.bytesTotal());
                this.itemCellG = item.cellCount(CellState.EMPTY);
                this.itemCellB = item.cellCount(CellState.NOT_EMPTY);
                this.itemCellO = item.cellCount(CellState.TYPES_FULL);
                this.itemCellR = item.cellCount(CellState.FULL);
                this.itemCellCount = item.cellCount();
                this.itemTypesUsed = item.typesUsed();
                this.itemTypesTotal = item.typesTotal();

                var fluid = sg.getCellStatistics(AEKeyType.fluids());
                this.fluidBytesUsed = Double.doubleToLongBits(fluid.bytesUsed());
                this.fluidBytesTotal = Double.doubleToLongBits(fluid.bytesTotal());
                this.fluidCellG = fluid.cellCount(CellState.EMPTY);
                this.fluidCellB = fluid.cellCount(CellState.NOT_EMPTY);
                this.fluidCellO = fluid.cellCount(CellState.TYPES_FULL);
                this.fluidCellR = fluid.cellCount(CellState.FULL);
                this.fluidCellCount = fluid.cellCount();
                this.fluidTypesUsed = fluid.typesUsed();
                this.fluidTypesTotal = fluid.typesTotal();

                var essentia = sg.getCellStatistics(AEKeyType.fromId("essentia"));
                this.essentiaBytesUsed = Double.doubleToLongBits(essentia.bytesUsed());
                this.essentiaBytesTotal = Double.doubleToLongBits(essentia.bytesTotal());
                this.essentiaCellG = essentia.cellCount(CellState.EMPTY);
                this.essentiaCellB = essentia.cellCount(CellState.NOT_EMPTY);
                this.essentiaCellO = essentia.cellCount(CellState.TYPES_FULL);
                this.essentiaCellR = essentia.cellCount(CellState.FULL);
                this.essentiaCellCount = essentia.cellCount();
                this.essentiaTypesUsed = essentia.typesUsed();
                this.essentiaTypesTotal = essentia.typesTotal();
            }

            this.reshufflePresent = this.network.getMachines(TileStorageReshuffle.class).iterator().hasNext();
        }
        super.detectAndSendChanges();
    }

    public void openReshuffle(final EntityPlayer player) {
        if (this.network == null) return;
        for (final IGridNode node : this.network.getMachines(TileStorageReshuffle.class)) {
            final TileStorageReshuffle tile = (TileStorageReshuffle) node.getMachine();
            if (tile.getProxy().isActive()) {
                Platform.openGUI(player, tile, ForgeDirection.UNKNOWN, GuiBridge.GUI_STORAGE_RESHUFFLE);
                return;
            }
        }
    }

    public void setConsume(boolean isConsume) {
        this.isConsume = isConsume;
    }

    public long getCurrentPower() {
        return this.currentPower;
    }

    private void setCurrentPower(final long currentPower) {
        this.currentPower = currentPower;
    }

    public long getMaxPower() {
        return this.maxPower;
    }

    private void setMaxPower(final long maxPower) {
        this.maxPower = maxPower;
    }

    public long getAverageAddition() {
        return this.avgAddition;
    }

    private void setAverageAddition(final long avgAddition) {
        this.avgAddition = avgAddition;
    }

    public long getPowerUsage() {
        return this.powerUsage;
    }

    private void setPowerUsage(final long powerUsage) {
        this.powerUsage = powerUsage;
    }

    public long getItemBytesTotal() {
        return itemBytesTotal;
    }

    public long getItemBytesUsed() {
        return itemBytesUsed;
    }

    public long getItemTypesTotal() {
        return itemTypesTotal;
    }

    public long getItemTypesUsed() {
        return itemTypesUsed;
    }

    public long getItemCellG() {
        return itemCellG;
    }

    public long getItemCellB() {
        return itemCellB;
    }

    public long getItemCellO() {
        return itemCellO;
    }

    public long getItemCellR() {
        return itemCellR;
    }

    public long getFluidBytesTotal() {
        return fluidBytesTotal;
    }

    public long getFluidBytesUsed() {
        return fluidBytesUsed;
    }

    public long getFluidTypesTotal() {
        return fluidTypesTotal;
    }

    public long getFluidTypesUsed() {
        return fluidTypesUsed;
    }

    public long getFluidCellG() {
        return fluidCellG;
    }

    public long getFluidCellB() {
        return fluidCellB;
    }

    public long getFluidCellO() {
        return fluidCellO;
    }

    public long getFluidCellR() {
        return fluidCellR;
    }

    public long getEssentiaBytesTotal() {
        return essentiaBytesTotal;
    }

    public long getEssentiaBytesUsed() {
        return essentiaBytesUsed;
    }

    public long getEssentiaTypesTotal() {
        return essentiaTypesTotal;
    }

    public long getEssentiaTypesUsed() {
        return essentiaTypesUsed;
    }

    public long getEssentiaCellG() {
        return essentiaCellG;
    }

    public long getEssentiaCellB() {
        return essentiaCellB;
    }

    public long getEssentiaCellO() {
        return essentiaCellO;
    }

    public long getEssentiaCellR() {
        return essentiaCellR;
    }

    public long getItemCellCount() {
        return itemCellCount;
    }

    public long getFluidCellCount() {
        return fluidCellCount;
    }

    public long getEssentiaCellCount() {
        return essentiaCellCount;
    }

    public boolean isPowerInfinite() {
        return powerInfinite;
    }

    public void setPowerInfinite(boolean powerInfinite) {
        this.powerInfinite = powerInfinite;
    }
}
