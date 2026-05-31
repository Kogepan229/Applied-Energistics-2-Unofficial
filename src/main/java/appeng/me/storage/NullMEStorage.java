package appeng.me.storage;

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import appeng.api.storage.MEStorage;

@NullMarked
public final class NullMEStorage implements MEStorage {

    public static final NullMEStorage INSTANCE = new NullMEStorage();

    private NullMEStorage() {}

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("No Storage");
    }
}
