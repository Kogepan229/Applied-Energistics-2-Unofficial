package appeng.core.features.registries.entries;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.IFluidHandler;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.IExternalStorageHandler;
import appeng.me.storage.ExternalFluidStorage;

// This handler is too generic, so it will overlap other mods' fluid handler.
// Make sure it is executed at last.
public class AEFluidTankHandler implements IExternalStorageHandler {

    public static final AEFluidTankHandler INSTANCE = new AEFluidTankHandler();

    @Override
    public boolean canHandle(TileEntity te, ForgeDirection d, AEKeyType keyType, BaseActionSource mySrc) {
        return keyType == AEKeyType.fluids() && te instanceof IFluidHandler;
    }

    @Override
    @SuppressWarnings("rawtypes")
    public AmountIndexedStorage getStorage(TileEntity te, ForgeDirection d, AEKeyType keyType, BaseActionSource src) {
        if (keyType == AEKeyType.fluids()) {
            return new ExternalFluidStorage((IFluidHandler) te, d);
        }
        return null;
    }
}
