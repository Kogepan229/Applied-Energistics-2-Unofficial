package appeng.api.storage;

import java.util.Objects;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;

@NullMarked
public class DelegatingMEStorage extends AbstractRoutedStorage {

    private MEStorage delegate;

    public DelegatingMEStorage(MEStorage delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    public MEStorage getDelegate() {
        return this.delegate;
    }

    protected void setDelegate(MEStorage delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public boolean isPreferredStorageFor(AEKey key, BaseActionSource source, @Nullable TransferContext simulation) {
        return simulation == null ? delegate.isPreferredStorageFor(key, source) : simulation.isPreferred(delegate);
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source, @Nullable TransferContext simulation) {
        return simulation == null ? delegate.canExtract(key, source) : simulation.canExtract(delegate);
    }

    @Override
    public long routeInsert(AEKey what, long amount, BaseActionSource source, TransferContext context) {
        return context.transfer(this.delegate, amount);
    }

    @Override
    public long routeExtract(AEKey what, long amount, BaseActionSource source, TransferContext context) {
        return context.transfer(this.delegate, amount);
    }

    @Override
    public long readAmount(AEKey key) {
        return delegate.readAmount(key);
    }

    @Override
    public void visitAmounts(AmountVisitor sink) {
        delegate.visitAmounts(sink);
    }

    @Override
    public IChatComponent getDescription() {
        return this.delegate.getDescription();
    }
}
