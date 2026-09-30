package appeng.me.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;

/** A managed source exposes its observed quantities without flushing views or publishing callbacks. */
@NullMarked
public abstract class AbstractMountableStorage implements MountableStorage {

    private @Nullable StorageChangeSink changeSink;

    protected abstract long observedAmount(AEKey key);

    /** Emit each positive key once. Called only by framework consumers that do not mutate storage. */
    protected abstract void visitObserved(appeng.api.storage.AmountVisitor consumer);

    protected void prepareObserved() {}

    @Override
    public final long readAmount(AEKey key) {
        prepareObserved();
        return observedAmount(key);
    }

    @Override
    public final void visitAmounts(appeng.api.storage.AmountVisitor consumer) {
        prepareObserved();
        visitObserved(consumer);
    }

    @Override
    public final void setChangeSink(@Nullable StorageChangeSink sink) {
        this.changeSink = sink;
        onDemandChanged(sink != null);
    }

    protected void onDemandChanged(boolean active) {}

    /** Call from the owning inventory's mutation path, including changes outside MEStorage. */
    protected final void markChanged(AEKey key) {
        StorageChangeSink sink = changeSink;
        if (sink != null) sink.recordDirtyKey(key);
    }

    protected final void markAllChanged() {
        StorageChangeSink sink = changeSink;
        if (sink != null) sink.recordFullDirty();
    }
}
