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

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import com.gtnewhorizon.gtnhlib.capability.Capabilities;

import appeng.api.implementations.tiles.ITileStorageMonitorable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.IExternalStorageHandler;
import appeng.api.storage.IMEStorageAccess;
import appeng.api.storage.IStorageMonitorable;
import appeng.api.storage.MountableStorage;
import appeng.tile.misc.TileCondenser;

@NullMarked
public class AEExternalHandler implements IExternalStorageHandler {

    @Override
    public boolean canHandle(TileEntity te, ForgeDirection d, AEKeyType keyType, BaseActionSource mySrc) {
        if (Capabilities.getCapability(te, IMEStorageAccess.class, d) != null) return true;
        if (te instanceof ITileStorageMonitorable)
            return ((ITileStorageMonitorable) te).getMonitorable(d, mySrc) != null;
        else return te instanceof TileCondenser && this.isSupportedKeyType(keyType);
    }

    @Override
    public @Nullable MountableStorage getStorage(TileEntity te, ForgeDirection d, AEKeyType keyType,
            BaseActionSource src) {
        IMEStorageAccess access = Capabilities.getCapability(te, IMEStorageAccess.class, d);
        if (access != null) return access.getStorage(keyType, src);
        if (!this.isSupportedKeyType(keyType)) {
            return null;
        }

        if (te instanceof TileCondenser) {
            if (keyType == AEKeyType.items()) {
                return new VoidItemStorage((TileCondenser) te);
            } else if (keyType == AEKeyType.fluids()) {
                return new VoidFluidStorage((TileCondenser) te);
            }
        } else if (te instanceof ITileStorageMonitorable iface) {
            IStorageMonitorable monitorable = iface.getMonitorable(d, src);
            if (monitorable != null && monitorable.getInventory() instanceof MountableStorage storage) {
                return storage;
            }
        }

        return null;
    }

    private boolean isSupportedKeyType(AEKeyType keyType) {
        return keyType == AEKeyType.items() || keyType == AEKeyType.fluids();
    }
}
