package appeng.api.storage;

import java.util.Objects;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;

/** Single-type read/transfer view. Does not claim a mountable source or a change subscription. */
@NullMarked
public final class KeyTypeFilteredStorage extends DelegatingMEStorage {

    private final AEKeyType type;

    public KeyTypeFilteredStorage(MEStorage delegate, AEKeyType type) {
        super(delegate);
        this.type = Objects.requireNonNull(type);
    }

    @Override
    public long routeInsert(AEKey key, long amount, BaseActionSource source, TransferContext context) {
        return key.getType() == type ? super.routeInsert(key, amount, source, context) : 0;
    }

    @Override
    public long routeExtract(AEKey key, long amount, BaseActionSource source, TransferContext context) {
        return key.getType() == type ? super.routeExtract(key, amount, source, context) : 0;
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source, @Nullable TransferContext context) {
        return key.getType() == type && super.canExtract(key, source, context);
    }

    @Override
    public boolean isPreferredStorageFor(AEKey key, BaseActionSource source, @Nullable TransferContext context) {
        return key.getType() == type && super.isPreferredStorageFor(key, source, context);
    }

    @Override
    public long readAmount(AEKey key) {
        return key.getType() == type ? getDelegate().readAmount(key) : 0;
    }

    @Override
    public void visitAmounts(AmountVisitor visitor) {
        getDelegate().visitAmounts((key, amount) -> key.getType() != type || visitor.visit(key, amount));
    }
}
