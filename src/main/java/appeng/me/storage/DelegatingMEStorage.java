package appeng.me.storage;

import java.util.Objects;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.ExactDeltaStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageChangeSink;

@NullMarked
public class DelegatingMEStorage implements MEStorage, AmountIndexedStorage, ExactDeltaStorage {

    private AmountIndexedStorage delegate;
    private @Nullable StorageChangeSink changeSink;

    public DelegatingMEStorage(AmountIndexedStorage delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    protected AmountIndexedStorage getDelegate() {
        return this.delegate;
    }

    protected void setDelegate(AmountIndexedStorage delegate) {
        if (this.delegate instanceof ExactDeltaStorage exactDeltaStorage) {
            exactDeltaStorage.setChangeSink(null);
        }
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        if (this.delegate instanceof ExactDeltaStorage exactDeltaStorage) {
            exactDeltaStorage.setChangeSink(decorateDelegateChangeSink(this.changeSink));
        }
    }

    protected @Nullable StorageChangeSink decorateDelegateChangeSink(@Nullable StorageChangeSink sink) {
        return sink;
    }

    @Override
    public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
        return this.delegate.isPreferredStorageFor(what, source);
    }

    @Override
    public long getStoredAmount(AEKey key) {
        return this.delegate.getStoredAmount(key);
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {
        this.changeSink = sink;
        MEStorage storage = this.delegate;
        if (storage instanceof ExactDeltaStorage exactDeltaStorage) {
            exactDeltaStorage.setChangeSink(decorateDelegateChangeSink(sink));
        }
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        return this.delegate.insert(what, amount, mode, source);
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        return this.delegate.extract(what, amount, mode, source);
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        this.delegate.getAvailableStacks(out);
    }

    @Override
    public IChatComponent getDescription() {
        return this.delegate.getDescription();
    }
}
