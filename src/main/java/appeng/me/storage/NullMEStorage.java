package appeng.me.storage;

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import appeng.api.storage.AmountIndexedStorage;

@NullMarked
public final class NullMEStorage implements AmountIndexedStorage {

    public static final NullMEStorage INSTANCE = new NullMEStorage();

    private NullMEStorage() {}

    @Override
    public long getStoredAmount(AEKey key) {
        return 0;
    }

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("No Storage");
    }
}
