package appeng.me.storage;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.config.IncludeExclude;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageChangeListener;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageFullChangeReason;
import appeng.core.AELog;
import appeng.util.prioritylist.DefaultPriorityList;
import appeng.util.prioritylist.IPartitionList;
import appeng.util.prioritylist.KeyFilter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

@NullMarked
public class StorageBusStorage extends DelegatingMEStorage implements NetworkBridge {

    private AccessRestriction access = AccessRestriction.READ_WRITE;
    private IncludeExclude partitionMode = IncludeExclude.WHITELIST;
    private KeyFilter storageFilter = KeyFilter.empty();
    private IPartitionList insertFilter = DefaultPriorityList.INSTANCE;
    private IPartitionList extractFilter = DefaultPriorityList.INSTANCE;
    private boolean filterAvailableContents;
    private boolean voidOverflow;
    private boolean visibleWithoutReadAccess;
    private String debugSource = getClass().getName();
    private @Nullable NetworkStorage linkedNetwork;
    private @Nullable NetworkStorage parentNetwork;
    private @Nullable StorageChangeSink changeSink;
    private boolean networkLinkDelegate;
    private final StorageChangeListener linkedNetworkChangeListener = new LinkedNetworkChangeListener();
    private final StorageChangeSink delegateChangeSink = new FilteredDelegateChangeSink();
    private final StorageChangeSink pollChangeSink = new FilteredPollChangeSink();

    public StorageBusStorage() {
        super(NullMEStorage.INSTANCE);
    }

    public void setDebugSource(String debugSource) {
        this.debugSource = Objects.requireNonNull(debugSource, "debugSource");
    }

    public String getDebugSource() {
        return this.debugSource;
    }

    public void setConnectedStorage(AmountIndexedStorage delegate, @Nullable NetworkStorage linkedNetwork) {
        AmountIndexedStorage normalizedDelegate = Objects.requireNonNull(delegate, "delegate");
        if (this.getDelegate() == normalizedDelegate && this.linkedNetwork == linkedNetwork) {
            return;
        }
        detachLinkedNetworkListener();
        setDelegate(normalizedDelegate);
        this.linkedNetwork = linkedNetwork;
        this.networkLinkDelegate = linkedNetwork != null;
        attachLinkedNetworkListener();
        reportSettingsChanged("connectedStorage");
    }

    void setParentNetwork(@Nullable NetworkStorage parentNetwork) {
        if (this.parentNetwork == parentNetwork) {
            return;
        }
        detachLinkedNetworkListener();
        this.parentNetwork = parentNetwork;
        attachLinkedNetworkListener();
    }

    public void setAccessRestriction(@Nullable AccessRestriction access) {
        AccessRestriction normalizedAccess = access == null ? AccessRestriction.NO_ACCESS : access;
        if (this.access == normalizedAccess) {
            return;
        }
        this.access = normalizedAccess;
        reportSettingsChanged("access");
    }

    public void setPartitionMode(@Nullable IncludeExclude partitionMode) {
        IncludeExclude normalizedPartitionMode = partitionMode == null ? IncludeExclude.WHITELIST : partitionMode;
        if (this.partitionMode == normalizedPartitionMode) {
            return;
        }
        this.partitionMode = normalizedPartitionMode;
        reportSettingsChanged("partitionMode");
    }

    public void setStorageFilter(@Nullable KeyFilter storageFilter) {
        KeyFilter normalizedStorageFilter = storageFilter == null ? KeyFilter.empty() : storageFilter;
        if (Objects.equals(this.storageFilter, normalizedStorageFilter)) {
            return;
        }
        this.storageFilter = normalizedStorageFilter;
        reportSettingsChanged("storageFilter");
    }

    public void setInsertFilter(@Nullable IPartitionList insertFilter) {
        IPartitionList normalizedInsertFilter = insertFilter == null ? DefaultPriorityList.INSTANCE : insertFilter;
        if (Objects.equals(this.insertFilter, normalizedInsertFilter)) {
            return;
        }
        this.insertFilter = normalizedInsertFilter;
        reportSettingsChanged("insertFilter");
    }

    public void setInsertFilter(@Nullable KeyFilter insertFilter) {
        setInsertFilter(insertFilter == null ? DefaultPriorityList.INSTANCE : new KeyFilterPartitionList(insertFilter));
    }

    public void setExtractFilter(@Nullable IPartitionList extractFilter) {
        IPartitionList normalizedExtractFilter = extractFilter == null ? DefaultPriorityList.INSTANCE : extractFilter;
        if (Objects.equals(this.extractFilter, normalizedExtractFilter)) {
            return;
        }
        this.extractFilter = normalizedExtractFilter;
        reportSettingsChanged("extractFilter");
    }

    public void setExtractFilter(@Nullable KeyFilter extractFilter) {
        setExtractFilter(
                extractFilter == null ? DefaultPriorityList.INSTANCE : new KeyFilterPartitionList(extractFilter));
    }

    public void setFilterAvailableContents(boolean filterAvailableContents) {
        if (this.filterAvailableContents == filterAvailableContents) {
            return;
        }
        this.filterAvailableContents = filterAvailableContents;
        reportSettingsChanged("filterAvailableContents");
    }

    public void setVisibleWithoutReadAccess(boolean visibleWithoutReadAccess) {
        if (this.visibleWithoutReadAccess == visibleWithoutReadAccess) {
            return;
        }
        this.visibleWithoutReadAccess = visibleWithoutReadAccess;
        reportSettingsChanged("visibleWithoutReadAccess");
    }

    public void setVoidOverflow(boolean voidOverflow) {
        this.voidOverflow = voidOverflow;
    }

    public void reportPolledExternalStorageChanged() {
        reportFullDirty(StorageFullChangeReason.STORAGE_BUS_POLL_CHANGE, this.debugSource);
    }

    public StorageChangeSink getPollChangeSink() {
        return this.pollChangeSink;
    }

    public boolean validatePolledExternalStorageSnapshot(MEStorage polledStorage) {
        if (!(polledStorage instanceof DebugPolledExternalStorage debugPolledStorage)) {
            return true;
        }

        KeyCounter visible = new KeyCounter();
        getAvailableStacks(visible);
        visible.removeEmptySubmaps();

        KeyCounter fresh = new KeyCounter();
        if (this.canListAvailableContents()) {
            KeyCounter unfilteredFresh = new KeyCounter();
            debugPolledStorage.debugCollectFreshAvailableStacks(unfilteredFresh);
            for (Object2LongMap.Entry<AEKey> entry : unfilteredFresh) {
                AEKey key = entry.getKey();
                if (passesAvailableContentsFilter(key)) {
                    fresh.add(key, entry.getLongValue());
                }
            }
            fresh.removeEmptySubmaps();
        }

        if (hasSameStacks(visible, fresh)) {
            return true;
        }

        AELog.warn(
                "Storage Bus polled external storage snapshot mismatch for %s. visible keys=%d fresh keys=%d",
                polledStorage.getDescription().getUnformattedText(),
                visible.size(),
                fresh.size());
        reportFullDirty(
                StorageFullChangeReason.STORAGE_BUS_SNAPSHOT_MISMATCH,
                this.debugSource + " polledSource=" + polledStorage.getClass().getName());
        return false;
    }

    @Override
    public @Nullable NetworkStorage getLinkedNetwork() {
        return this.linkedNetwork;
    }

    @Override
    public void projectAvailableStacks(StorageGraphProjection projection, StorageGraphProjection.Branch branch,
            Optional<Predicate<AEKey>> filter) {
        NetworkStorage externalNetwork = this.linkedNetwork;
        if (externalNetwork != null && this.canListAvailableContents()) {
            projection.projectAvailableStacks(externalNetwork, branch, this.applyAvailableContentsFilter(filter));
        }
    }

    @Override
    public void projectAvailableStacksByPriority(StorageGraphProjection projection, NetworkStorage parentNetwork,
            StorageGraphProjection.Branch branch, int parentPriority, Optional<Predicate<AEKey>> filter) {
        NetworkStorage externalNetwork = this.linkedNetwork;
        if (externalNetwork != null && this.canListAvailableContents()) {
            projection.projectAvailableStacksByPriority(
                    externalNetwork,
                    branch,
                    this.applyAvailableContentsFilter(filter));
        }
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {
        detachLinkedNetworkListener();
        this.changeSink = sink;
        super.setChangeSink(sink);
        attachLinkedNetworkListener();
    }

    @Override
    protected @Nullable StorageChangeSink decorateDelegateChangeSink(@Nullable StorageChangeSink sink) {
        return sink == null ? null : this.delegateChangeSink;
    }

    @Override
    public long getStoredAmount(AEKey key) {
        NetworkStorage externalNetwork = this.linkedNetwork;
        if (externalNetwork == null && !this.networkLinkDelegate) {
            if (!this.canListAvailableContents() || !this.passesAvailableContentsFilter(key)) {
                return 0;
            }
            return super.getStoredAmount(key);
        }
        if (!this.canListAvailableContents() || !this.passesAvailableContentsFilter(key)) {
            return 0;
        }
        return externalNetwork == null ? 0 : externalNetwork.getStoredAmount(key);
    }

    @Override
    public long getStoredAmount(AEKey key, StorageAmountQueryContext context) {
        NetworkStorage externalNetwork = this.linkedNetwork;
        if (externalNetwork == null && !this.networkLinkDelegate) {
            return this.getStoredAmount(key);
        }
        if (!this.canListAvailableContents() || !this.passesAvailableContentsFilter(key)) {
            return 0;
        }
        return externalNetwork == null ? 0 : externalNetwork.getStoredAmount(key, context);
    }

    @Override
    public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
        Objects.requireNonNull(what, "what");
        Objects.requireNonNull(source, "source");
        if (!passesStorageFilter(what) || !this.access.hasPermission(AccessRestriction.WRITE)
                || !passesInsertFilter(what)) {
            return false;
        }
        if (this.networkLinkDelegate && this.linkedNetwork == null) {
            return false;
        }
        if (this.partitionMode == IncludeExclude.WHITELIST && !this.insertFilter.isEmpty()
                && this.insertFilter.isListed(what)) {
            return true;
        }
        return super.isPreferredStorageFor(what, source) || this.extract(what, 1, Actionable.SIMULATE, source) > 0;
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (!passesStorageFilter(what) || !this.access.hasPermission(AccessRestriction.WRITE)
                || !passesInsertFilter(what)) {
            return 0;
        }
        if (this.networkLinkDelegate && this.linkedNetwork == null) {
            return 0;
        }

        long inserted = super.insert(what, amount, mode, source);
        return this.voidOverflow ? amount : inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (!passesStorageFilter(what) || !this.access.hasPermission(AccessRestriction.READ)
                || !passesExtractFilter(what)) {
            return 0;
        }
        if (this.networkLinkDelegate && this.linkedNetwork == null) {
            return 0;
        }

        return super.extract(what, amount, mode, source);
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        if (!this.access.hasPermission(AccessRestriction.READ) && !this.visibleWithoutReadAccess) {
            return;
        }

        NetworkStorage externalNetwork = this.linkedNetwork;
        if (this.networkLinkDelegate) {
            if (externalNetwork != null) {
                StorageGraphProjection.projectAvailableStacks(externalNetwork, out, this.availableContentsFilter());
            }
            return;
        }

        if (!this.shouldApplyAvailableContentsFilter()) {
            super.getAvailableStacks(out);
            return;
        }

        KeyCounter unfiltered = new KeyCounter();
        super.getAvailableStacks(unfiltered);
        for (Object2LongMap.Entry<AEKey> entry : unfiltered) {
            if (passesAvailableContentsFilter(entry.getKey())) {
                out.add(entry.getKey(), entry.getLongValue());
            }
        }
    }

    private Optional<Predicate<AEKey>> availableContentsFilter() {
        return this.shouldApplyAvailableContentsFilter() ? Optional.of(this::passesAvailableContentsFilter)
                : Optional.empty();
    }

    protected AccessRestriction getAccessRestriction() {
        return this.access;
    }

    protected boolean isVisibleWithoutReadAccess() {
        return this.visibleWithoutReadAccess;
    }

    protected boolean shouldFilterAvailableContents() {
        return this.filterAvailableContents;
    }

    protected boolean shouldApplyAvailableContentsFilter() {
        return this.shouldFilterAvailableContents() || !this.storageFilter.isEmpty();
    }

    private void attachLinkedNetworkListener() {
        NetworkStorage externalNetwork = this.linkedNetwork;
        if (this.changeSink != null && externalNetwork != null && externalNetwork != this.parentNetwork) {
            externalNetwork.addChangeListener(this.linkedNetworkChangeListener);
        }
    }

    private void detachLinkedNetworkListener() {
        NetworkStorage externalNetwork = this.linkedNetwork;
        if (this.changeSink != null && externalNetwork != null && externalNetwork != this.parentNetwork) {
            externalNetwork.removeChangeListener(this.linkedNetworkChangeListener);
        }
    }

    private void reportFullDirty() {
        reportFullDirty(StorageFullChangeReason.UNSPECIFIED, this.debugSource);
    }

    private void reportSettingsChanged(String setting) {
        reportFullDirty(StorageFullChangeReason.STORAGE_BUS_SETTINGS_CHANGED, this.debugSource + " setting=" + setting);
    }

    private void reportFullDirty(StorageFullChangeReason reason, String source) {
        StorageChangeSink sink = this.changeSink;
        if (sink != null) {
            sink.recordFullDirty(reason, source);
        }
    }

    private void reportLinkedDirtyKey(AEKey key) {
        StorageChangeSink sink = this.changeSink;
        if (sink != null && this.canListAvailableContents() && this.passesAvailableContentsFilter(key)) {
            sink.recordDirtyKey(key);
        }
    }

    private boolean canListAvailableContents() {
        return this.access.hasPermission(AccessRestriction.READ) || this.visibleWithoutReadAccess;
    }

    private Optional<Predicate<AEKey>> applyAvailableContentsFilter(Optional<Predicate<AEKey>> filter) {
        if (!this.shouldApplyAvailableContentsFilter()) {
            return filter;
        }

        return Optional.of(
                filter.map(existing -> existing.and(this::passesAvailableContentsFilter))
                        .orElse(this::passesAvailableContentsFilter));
    }

    protected boolean passesInsertFilter(AEKey what) {
        if (this.insertFilter.isEmpty()) {
            return true;
        }
        return this.insertFilter.matchesFilter(what, this.partitionMode);
    }

    protected boolean passesExtractFilter(AEKey what) {
        if (this.extractFilter.isEmpty()) {
            return true;
        }
        return this.extractFilter.matchesFilter(what, this.partitionMode);
    }

    private boolean passesStorageFilter(AEKey what) {
        return this.storageFilter.isEmpty() || this.storageFilter.matches(what);
    }

    private boolean passesAvailableContentsFilter(AEKey what) {
        return passesStorageFilter(what) && (!this.shouldFilterAvailableContents() || passesExtractFilter(what));
    }

    private static boolean hasSameStacks(KeyCounter left, KeyCounter right) {
        if (left.size() != right.size()) {
            return false;
        }

        for (Object2LongMap.Entry<AEKey> entry : left) {
            if (right.get(entry.getKey()) != entry.getLongValue()) {
                return false;
            }
        }
        return true;
    }

    private final class LinkedNetworkChangeListener implements StorageChangeListener {

        @Override
        public void onExactChange(AEKey key, long delta) {
            if (delta != 0) {
                reportLinkedDirtyKey(key);
            }
        }

        @Override
        public void onDirtyKey(AEKey key) {
            reportLinkedDirtyKey(key);
        }

        @Override
        public void onFullChange() {
            reportFullDirty(
                    StorageFullChangeReason.STORAGE_BUS_LINKED_NETWORK_FULL_DIRTY,
                    StorageBusStorage.this.debugSource);
        }

        @Override
        public void onFullChange(StorageFullChangeReason reason, String source) {
            reportFullDirty(
                    StorageFullChangeReason.STORAGE_BUS_LINKED_NETWORK_FULL_DIRTY,
                    StorageBusStorage.this.debugSource + " linkedSource=" + source);
        }
    }

    private final class FilteredDelegateChangeSink implements StorageChangeSink {

        @Override
        public void recordExactDelta(AEKey key, long delta) {
            StorageChangeSink sink = StorageBusStorage.this.changeSink;
            if (sink != null && delta != 0
                    && StorageBusStorage.this.canListAvailableContents()
                    && StorageBusStorage.this.passesAvailableContentsFilter(key)) {
                sink.recordExactDelta(key, delta);
            }
        }

        @Override
        public void recordDirtyKey(AEKey key) {
            StorageChangeSink sink = StorageBusStorage.this.changeSink;
            if (sink != null && StorageBusStorage.this.canListAvailableContents()
                    && StorageBusStorage.this.passesAvailableContentsFilter(key)) {
                sink.recordDirtyKey(key);
            }
        }

        @Override
        public void recordFullDirty() {
            recordFullDirty(
                    StorageFullChangeReason.STORAGE_BUS_DELEGATE_FULL_DIRTY,
                    StorageBusStorage.this.debugSource);
        }

        @Override
        public void recordFullDirty(StorageFullChangeReason reason, String source) {
            StorageChangeSink sink = StorageBusStorage.this.changeSink;
            if (sink != null && StorageBusStorage.this.canListAvailableContents()) {
                sink.recordFullDirty(
                        reason == StorageFullChangeReason.UNSPECIFIED
                                ? StorageFullChangeReason.STORAGE_BUS_DELEGATE_FULL_DIRTY
                                : reason,
                        source);
            }
        }
    }

    private final class FilteredPollChangeSink implements StorageChangeSink {

        @Override
        public void recordExactDelta(AEKey key, long delta) {
            StorageChangeSink sink = StorageBusStorage.this.changeSink;
            if (sink != null && delta != 0
                    && StorageBusStorage.this.canListAvailableContents()
                    && StorageBusStorage.this.passesAvailableContentsFilter(key)) {
                sink.recordExactDelta(key, delta);
            }
        }

        @Override
        public void recordDirtyKey(AEKey key) {
            StorageChangeSink sink = StorageBusStorage.this.changeSink;
            if (sink != null && StorageBusStorage.this.canListAvailableContents()
                    && StorageBusStorage.this.passesAvailableContentsFilter(key)) {
                sink.recordDirtyKey(key);
            }
        }

        @Override
        public void recordFullDirty() {
            recordFullDirty(StorageFullChangeReason.STORAGE_BUS_POLL_CHANGE, StorageBusStorage.this.debugSource);
        }

        @Override
        public void recordFullDirty(StorageFullChangeReason reason, String source) {
            StorageChangeSink sink = StorageBusStorage.this.changeSink;
            if (sink != null && StorageBusStorage.this.canListAvailableContents()) {
                sink.recordFullDirty(
                        reason == StorageFullChangeReason.UNSPECIFIED ? StorageFullChangeReason.STORAGE_BUS_POLL_CHANGE
                                : reason,
                        StorageBusStorage.this.debugSource + " pollSource=" + source);
            }
        }
    }

    private static final class KeyFilterPartitionList implements IPartitionList {

        private final KeyFilter filter;

        private KeyFilterPartitionList(KeyFilter filter) {
            this.filter = filter;
        }

        @Override
        public boolean isListed(AEKey input) {
            return this.filter.matches(input);
        }

        @Override
        public boolean isEmpty() {
            return this.filter.isEmpty();
        }

        @Override
        public Iterable<AEKey> getItems() {
            return this.filter.getKeys();
        }

        @Override
        public boolean equals(Object obj) {
            return obj instanceof KeyFilterPartitionList other && Objects.equals(this.filter, other.filter);
        }

        @Override
        public int hashCode() {
            return this.filter.hashCode();
        }
    }
}
