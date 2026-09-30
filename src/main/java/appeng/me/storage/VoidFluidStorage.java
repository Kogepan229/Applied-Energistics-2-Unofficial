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

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.tile.misc.TileCondenser;

public class VoidFluidStorage implements MEStorage, MountableStorage {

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

    private final TileCondenser target;

    public VoidFluidStorage(final TileCondenser te) {
        this.target = te;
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
        if (!(what instanceof AEFluidKey)) {
            return 0;
        }

        if (!simulate) {
            this.target.addPower(amount / 1000.0);
        }
        return amount;
    }

    @Override
    public long readAmount(AEKey key) {
        return 0;
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {}

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("Condenser Fluid Storage");
    }
}
