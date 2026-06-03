/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.integration.modules.helpers;

import static appeng.util.item.AEItemStackType.ITEM_STACK_TYPE;

import net.mcft.copy.betterstorage.api.crate.ICrateStorage;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.IExternalStorageHandler;
import appeng.me.storage.IMEInventoryStorageAdapter;

public class BSCrateHandler implements IExternalStorageHandler {

    @Override
    public boolean canHandle(final TileEntity te, final ForgeDirection d, final AEKeyType keyType,
            final BaseActionSource mySrc) {
        return keyType == AEKeyType.items() && te instanceof ICrateStorage;
    }

    @Override
    public AmountIndexedStorage getStorage(final TileEntity te, final ForgeDirection d, final AEKeyType keyType,
            final BaseActionSource src) {
        if (keyType == AEKeyType.items()) {
            return new IMEInventoryStorageAdapter(new BSCrate(te), ITEM_STACK_TYPE, new ChatComponentText("BS Crate"));
        }
        return null;
    }
}
