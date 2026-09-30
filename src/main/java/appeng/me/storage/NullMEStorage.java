package appeng.me.storage;

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;

@NullMarked
public final class NullMEStorage implements MountableStorage {

    @Override
    public void visitAmounts(appeng.api.storage.AmountVisitor out) {
        // This destination does not expose stored quantities.
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source) {
        return false;
    }

    @Override
    public long insert(AEKey key, long amount, BaseActionSource source) {
        return insertInternal(key, amount, source);
    }

    @Override
    public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
        return insertInternal(key, amount, source);
    }

    private long insertInternal(AEKey key, long amount, BaseActionSource source) {
        MEStorage.checkPreconditions(key, amount, source);
        return 0;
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

    public static final NullMEStorage INSTANCE = new NullMEStorage();

    private NullMEStorage() {}

    @Override
    public long readAmount(AEKey key) {
        return 0;
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {}

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("No Storage");
    }
}
