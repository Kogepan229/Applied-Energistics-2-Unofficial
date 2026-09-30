package addon.storage;

import java.util.Objects;
import java.util.function.Predicate;

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.AbstractRoutedStorage;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.StorageNetwork;
import appeng.api.storage.StorageObservation;
import appeng.api.storage.Subscription;
import appeng.api.storage.TransferContext;

/** A third-party bus: intentionally uses only appeng.api, never AE2's bus, part or implementation classes. */
@NullMarked
public final class ExampleStorageBus extends AbstractRoutedStorage implements StorageConnection {

    private MountableStorage target;
    private @Nullable StorageChangeSink sink;
    private @Nullable Subscription localSubscription;
    private Predicate<AEKey> insertFilter = key -> true;
    private Predicate<AEKey> extractFilter = key -> true;
    private Predicate<AEKey> visibleFilter = key -> true;
    private Predicate<BaseActionSource> sources = source -> true;
    private boolean readOnly;

    public ExampleStorageBus(MountableStorage target) {
        this.target = target;
    }

    public void connect(MountableStorage target) {
        this.target = Objects.requireNonNull(target);
        subscribeLocal();
        changed();
    }

    public void filters(Predicate<AEKey> insert, Predicate<AEKey> extract, Predicate<AEKey> visible) {
        insertFilter = insert;
        extractFilter = extract;
        visibleFilter = visible;
        changed();
    }

    public void readOnly(boolean value) {
        readOnly = value;
        changed();
    }

    public void sources(Predicate<BaseActionSource> filter) {
        sources = filter;
        changed();
    }

    private void changed() {
        if (sink != null) sink.recordFullDirty();
    }

    @Override
    public @Nullable StorageNetwork getLinkedNetwork() {
        return target instanceof StorageConnection connection ? connection.getLinkedNetwork() : null;
    }

    @Override
    public MEStorage getConnectedStorage() {
        return target;
    }

    @Override
    public boolean hasVisibilityFilter() {
        return true;
    }

    @Override
    public boolean isVisible(AEKey key) {
        return visibleFilter.test(key) && (!(target instanceof StorageConnection connection)
                || connection.canListAvailableContents() && connection.isVisible(key));
    }

    @Override
    public long readAmount(AEKey key) {
        return isVisible(key) ? target.readAmount(key) : 0;
    }

    @Override
    public void visitAmounts(AmountVisitor visitor) {
        target.visitAmounts((key, amount) -> !isVisible(key) || visitor.visit(key, amount));
    }

    @Override
    public long routeInsert(AEKey key, long amount, BaseActionSource source, TransferContext context) {
        return !readOnly && sources.test(source) && insertFilter.test(key) ? context.transfer(target, amount) : 0;
    }

    @Override
    public long routeExtract(AEKey key, long amount, BaseActionSource source, TransferContext context) {
        return sources.test(source) && extractFilter.test(key) ? context.transfer(target, amount) : 0;
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source, @Nullable TransferContext context) {
        return sources.test(source) && extractFilter.test(key)
                && (context == null ? target.canExtract(key, source) : context.canExtract(target));
    }

    @Override
    public boolean isPreferredStorageFor(AEKey key, BaseActionSource source, @Nullable TransferContext context) {
        return !readOnly && sources.test(source)
                && insertFilter.test(key)
                && ((context == null ? target.isPreferredStorageFor(key, source) : context.isPreferred(target))
                        || canExtract(key, source, context));
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {
        this.sink = sink;
        subscribeLocal();
    }

    private void subscribeLocal() {
        if (localSubscription != null) localSubscription.close();
        localSubscription = null;
        if (sink != null) {
            localSubscription = StorageObservation.subscribeSource(target, new StorageChangeSink() {

                @Override
                public void recordExactDelta(AEKey key, long delta) {
                    recordDirtyKey(key);
                }

                @Override
                public void recordDirtyKey(AEKey key) {
                    if (sink != null && isVisible(key)) sink.recordDirtyKey(key);
                }

                @Override
                public void recordFullDirty() {
                    changed();
                }
            });
        }
    }

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("Third-party storage bus");
    }
}
