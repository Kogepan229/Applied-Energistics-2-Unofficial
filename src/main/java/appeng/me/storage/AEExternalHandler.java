/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.me.storage;

import static appeng.util.item.AEFluidStackType.FLUID_STACK_TYPE;
import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.implementations.tiles.ITileStorageMonitorable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.IExternalStorageHandler;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.IStorageMonitorable;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEStackType;
import appeng.tile.misc.TileCondenser;

public class AEExternalHandler implements IExternalStorageHandler {

    @Override
    public boolean canHandle(TileEntity te, ForgeDirection d, AEKeyType keyType, BaseActionSource mySrc) {
        if (te instanceof ITileStorageMonitorable)
            return ((ITileStorageMonitorable) te).getMonitorable(d, mySrc) != null;
        else return te instanceof TileCondenser && this.toStackType(keyType) != null;
    }

    @Override
    public MEStorage getStorage(TileEntity te, ForgeDirection d, AEKeyType keyType, BaseActionSource src) {
        IAEStackType<?> type = this.toStackType(keyType);
        if (type == null) {
            return null;
        }

        MEStorage storage = null;
        IMEInventory inventory = null;
        if (te instanceof TileCondenser) {
            if (type == ITEM_STACK_TYPE) {
                inventory = new VoidItemInventory((TileCondenser) te);
            } else if (type == FLUID_STACK_TYPE) {
                inventory = new VoidFluidInventory((TileCondenser) te);
            }
        } else if (te instanceof ITileStorageMonitorable iface) {
            IStorageMonitorable monitorable = iface.getMonitorable(d, src);
            if (monitorable != null) {
                storage = monitorable.getInventory();
            }
        }

        if (storage != null) {
            return storage;
        }
        return inventory == null ? null
                : new IMEInventoryStorageAdapter(inventory, type, new ChatComponentText("External ME Storage"));
    }

    private IAEStackType<?> toStackType(AEKeyType keyType) {
        if (keyType == AEKeyType.items()) {
            return ITEM_STACK_TYPE;
        }
        if (keyType == AEKeyType.fluids()) {
            return FLUID_STACK_TYPE;
        }
        return null;
    }
}
