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

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.Nullable;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.ObservableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.tile.misc.TileCondenser;

public class VoidItemStorage implements MEStorage, ObservableStorage {

    private final TileCondenser target;

    public VoidItemStorage(final TileCondenser te) {
        this.target = te;
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (!(what instanceof AEItemKey)) {
            return 0;
        }

        if (mode == Actionable.MODULATE) {
            this.target.addPower(amount);
        }
        return amount;
    }

    @Override
    public long getStoredAmount(AEKey key) {
        return 0;
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {}

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("Condenser Item Storage");
    }
}
