package appeng.me.storage;

import java.util.Objects;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;

@NullMarked
public class DelegatingMEStorage implements MEStorage {

    private MEStorage delegate;

    public DelegatingMEStorage(MEStorage delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    protected MEStorage getDelegate() {
        return this.delegate;
    }

    protected void setDelegate(MEStorage delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
        return this.delegate.isPreferredStorageFor(what, source);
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
