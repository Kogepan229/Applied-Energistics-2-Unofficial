package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;

/** Mountable delegation preserving the target connection, visibility and source-change subscription. */
@NullMarked
public class DelegatingMountableStorage extends DelegatingMEStorage implements StorageConnection {

    private @Nullable StorageChangeSink sink;
    private @Nullable Subscription subscription;

    public DelegatingMountableStorage(MEStorage delegate) {
        super(StorageMounts.asMountableStorage(delegate));
    }

    @Override
    public MountableStorage getDelegate() {
        return (MountableStorage) super.getDelegate();
    }

    @Override
    protected void setDelegate(MEStorage delegate) {
        MountableStorage next = StorageMounts.asMountableStorage(delegate);
        if (getDelegate() == next) return;
        if (subscription != null) subscription.close();
        subscription = null;
        super.setDelegate(next);
        attachSubscription();
        reportFullDirty(StorageFullChangeReason.UNSPECIFIED, getClass().getName());
    }

    @Override
    public MountableStorage getConnectedStorage() {
        return getDelegate();
    }

    @Override
    public @Nullable StorageNetwork getLinkedNetwork() {
        return getDelegate() instanceof StorageConnection connection ? connection.getLinkedNetwork() : null;
    }

    @Override
    public boolean canListAvailableContents() {
        return !(getDelegate() instanceof StorageConnection connection) || connection.canListAvailableContents();
    }

    @Override
    public boolean hasVisibilityFilter() {
        return getDelegate() instanceof StorageConnection connection && connection.hasVisibilityFilter();
    }

    @Override
    public boolean isVisible(AEKey key) {
        return !(getDelegate() instanceof StorageConnection connection) || connection.isVisible(key);
    }

    protected final void reportFullDirty(StorageFullChangeReason reason, String source) {
        if (sink != null) sink.recordFullDirty(reason, source);
    }

    private void attachSubscription() {
        StorageChangeSink target = decorateDelegateChangeSink(sink);
        if (target != null) subscription = StorageObservation.subscribeSource(getDelegate(), target);
    }

    protected @Nullable StorageChangeSink decorateDelegateChangeSink(@Nullable StorageChangeSink sink) {
        return sink == null ? null : new StorageChangeSink() {

            @Override
            public void recordExactDelta(AEKey key, long delta) {
                if (delta != 0 && canListAvailableContents() && isVisible(key)) sink.recordExactDelta(key, delta);
            }

            @Override
            public void recordDirtyKey(AEKey key) {
                if (canListAvailableContents() && isVisible(key)) sink.recordDirtyKey(key);
            }

            @Override
            public void recordFullDirty() {
                sink.recordFullDirty();
            }

            @Override
            public void recordFullDirty(StorageFullChangeReason reason, String source) {
                // A full source change can change the connection itself, even when no contents are currently visible.
                sink.recordFullDirty(reason, source);
            }
        };
    }

    @Override
    public long readAmount(AEKey key) {
        return canListAvailableContents() && isVisible(key) ? getDelegate().readAmount(key) : 0;
    }

    @Override
    public void visitAmounts(AmountVisitor visitor) {
        if (!canListAvailableContents()) return;
        getDelegate().visitAmounts((key, amount) -> !isVisible(key) || visitor.visit(key, amount));
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {
        if (subscription != null) subscription.close();
        subscription = null;
        this.sink = sink;
        attachSubscription();
    }

}
