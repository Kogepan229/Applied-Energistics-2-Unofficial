package appeng.me.storage;

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.storage.ObservableStorage;
import appeng.api.storage.StorageChangeSink;

@NullMarked
public final class NullMEStorage implements ObservableStorage {

    public static final NullMEStorage INSTANCE = new NullMEStorage();

    private NullMEStorage() {}

    @Override
    public long getStoredAmount(AEKey key) {
        return 0;
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {}

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("No Storage");
    }
}
