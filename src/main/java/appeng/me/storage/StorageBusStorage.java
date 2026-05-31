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
import appeng.api.storage.MEStorage;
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
    private @Nullable NetworkStorage linkedNetwork;

    public StorageBusStorage() {
        super(NullMEStorage.INSTANCE);
    }

    public void setDelegateStorage(@Nullable MEStorage delegate) {
        setDelegate(delegate == null ? NullMEStorage.INSTANCE : delegate);
    }

    public void setLinkedNetwork(@Nullable NetworkStorage linkedNetwork) {
        this.linkedNetwork = linkedNetwork;
    }

    public void setAccessRestriction(@Nullable AccessRestriction access) {
        this.access = access == null ? AccessRestriction.NO_ACCESS : access;
    }

    public void setPartitionMode(@Nullable IncludeExclude partitionMode) {
        this.partitionMode = partitionMode == null ? IncludeExclude.WHITELIST : partitionMode;
    }

    public void setStorageFilter(@Nullable KeyFilter storageFilter) {
        this.storageFilter = storageFilter == null ? KeyFilter.empty() : storageFilter;
    }

    public void setInsertFilter(@Nullable IPartitionList insertFilter) {
        this.insertFilter = insertFilter == null ? DefaultPriorityList.INSTANCE : insertFilter;
    }

    public void setInsertFilter(@Nullable KeyFilter insertFilter) {
        this.insertFilter = insertFilter == null ? DefaultPriorityList.INSTANCE
                : new KeyFilterPartitionList(insertFilter);
    }

    public void setExtractFilter(@Nullable IPartitionList extractFilter) {
        this.extractFilter = extractFilter == null ? DefaultPriorityList.INSTANCE : extractFilter;
    }

    public void setExtractFilter(@Nullable KeyFilter extractFilter) {
        this.extractFilter = extractFilter == null ? DefaultPriorityList.INSTANCE
                : new KeyFilterPartitionList(extractFilter);
    }

    public void setFilterAvailableContents(boolean filterAvailableContents) {
        this.filterAvailableContents = filterAvailableContents;
    }

    public void setVisibleWithoutReadAccess(boolean visibleWithoutReadAccess) {
        this.visibleWithoutReadAccess = visibleWithoutReadAccess;
    }

    public void setVoidOverflow(boolean voidOverflow) {
        this.voidOverflow = voidOverflow;
    }

    @Override
    public @Nullable NetworkStorage getLinkedNetwork() {
        return this.linkedNetwork;
    }

    @Override
    public NetworkKeyCounter getAvailableStacksTree(StorageScanContext context, Optional<Predicate<AEKey>> filter) {
        NetworkStorage externalNetwork = this.getRequiredLinkedNetwork();
        if (!this.canListAvailableContents()) {
            return new NetworkKeyCounter(externalNetwork);
        }

        return externalNetwork.buildAvailableStacksTree(context, this.applyAvailableContentsFilter(filter));
    }

    @Override
    public PrioritizedNetworkKeyCounter getAvailableStacksByPriority(StorageScanContext context) {
        NetworkStorage externalNetwork = this.getRequiredLinkedNetwork();
        if (!this.canListAvailableContents()) {
            return new PrioritizedNetworkKeyCounter(externalNetwork);
        }

        PrioritizedNetworkKeyCounter result = externalNetwork.buildAvailableStacksByPriority(context);
        if (this.shouldApplyAvailableContentsFilter()) {
            return result.createFilteredView(this::passesAvailableContentsFilter);
        }
        return result;
    }

    @Override
    public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
        Objects.requireNonNull(what, "what");
        Objects.requireNonNull(source, "source");
        if (!passesStorageFilter(what) || !this.access.hasPermission(AccessRestriction.WRITE)
                || !passesInsertFilter(what)) {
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

        return super.extract(what, amount, mode, source);
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        if (!this.access.hasPermission(AccessRestriction.READ) && !this.visibleWithoutReadAccess) {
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

    private NetworkStorage getRequiredLinkedNetwork() {
        NetworkStorage linkedNetwork = this.linkedNetwork;
        if (linkedNetwork == null) {
            throw new IllegalStateException("Network bridge does not expose a linked network");
        }
        return linkedNetwork;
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
    }
}
