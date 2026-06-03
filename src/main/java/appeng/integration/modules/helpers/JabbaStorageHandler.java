package appeng.integration.modules.helpers;

import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.IExternalStorageHandler;
import appeng.integration.modules.Jabba;
import appeng.me.storage.ExternalItemStorage;
import appeng.util.inv.IMEAdaptor;

public class JabbaStorageHandler implements IExternalStorageHandler {

    @Override
    public boolean canHandle(final TileEntity te, final ForgeDirection d, final AEKeyType keyType,
            final BaseActionSource mySrc) {
        return keyType == AEKeyType.items() && Jabba.instance.isBarrel(te);
    }

    @Override
    public AmountIndexedStorage getStorage(final TileEntity te, final ForgeDirection d, final AEKeyType keyType,
            final BaseActionSource src) {
        if (keyType == AEKeyType.items()) {
            return new ExternalItemStorage(new IMEAdaptor(Jabba.instance.getBarrel(te), src));
        }

        return null;
    }
}
