package appeng.api.storage;

import java.util.Objects;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.config.IncludeExclude;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.me.storage.NullMEStorage;

/**
 * Reusable bus policy for addon parts: owns access, insertion/extraction filters and observation of the connected
 * endpoint. The part owns connection discovery, mounting, priority and polling schedule. Supply network capabilities
 * intact through {@link #setConnectedStorage(MEStorage)}. Subclass route/query hooks to add restrictions shared by
 * simulation and execution.
 */
@NullMarked
public class StorageBusStorage extends DelegatingMountableStorage {

    private AccessRestriction access = AccessRestriction.READ_WRITE;
    private IncludeExclude partitionMode = IncludeExclude.WHITELIST;
    private KeyFilter storageFilter = KeyFilter.empty();
    private KeyFilter insertFilter = KeyFilter.empty();
    private KeyFilter extractFilter = KeyFilter.empty();
    private boolean filterAvailableContents;
    private boolean voidOverflow;
    private boolean visibleWithoutReadAccess;
    private String debugSource = getClass().getName();

    public StorageBusStorage() {
        super(NullMEStorage.INSTANCE);
    }

    public void setDebugSource(String debugSource) {
        this.debugSource = Objects.requireNonNull(debugSource, "debugSource");
    }

    public String getDebugSource() {
        return this.debugSource;
    }

    /** Connect the complete endpoint; its network, visibility and policy notifications stay attached to it. */
    public void setConnectedStorage(MEStorage storage) {
        setDelegate(storage);
    }

    public void disconnect() {
        setDelegate(NullMEStorage.INSTANCE);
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

    public void setInsertFilter(@Nullable KeyFilter insertFilter) {
        KeyFilter normalized = insertFilter == null ? KeyFilter.empty() : insertFilter;
        if (Objects.equals(this.insertFilter, normalized)) return;
        this.insertFilter = normalized;
        reportSettingsChanged("insertFilter");
    }

    public void setExtractFilter(@Nullable KeyFilter extractFilter) {
        KeyFilter normalized = extractFilter == null ? KeyFilter.empty() : extractFilter;
        if (Objects.equals(this.extractFilter, normalized)) return;
        this.extractFilter = normalized;
        reportSettingsChanged("extractFilter");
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

    @Override
    public boolean hasVisibilityFilter() {
        return !canListAvailableContents() || shouldApplyAvailableContentsFilter() || super.hasVisibilityFilter();
    }

    @Override
    public boolean isVisible(AEKey key) {
        return canListAvailableContents() && passesAvailableContentsFilter(key) && super.isVisible(key);
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source, @Nullable TransferContext simulation) {
        MEStorage.checkPreconditions(key, 1, Actionable.SIMULATE, source);
        if (!passesStorageFilter(key) || !access.hasPermission(AccessRestriction.READ) || !passesExtractFilter(key))
            return false;
        return super.canExtract(key, source, simulation);
    }

    @Override
    public boolean isPreferredStorageFor(AEKey what, BaseActionSource source, @Nullable TransferContext simulation) {
        Objects.requireNonNull(what, "what");
        Objects.requireNonNull(source, "source");
        if (!passesStorageFilter(what) || !this.access.hasPermission(AccessRestriction.WRITE)
                || !passesInsertFilter(what)) {
            return false;
        }
        if (this.partitionMode == IncludeExclude.WHITELIST && !this.insertFilter.isEmpty()
                && this.insertFilter.matches(what)) {
            return true;
        }
        return super.isPreferredStorageFor(what, source, simulation) || canExtract(what, source, simulation);
    }

    @Override
    public long routeInsert(AEKey what, long amount, BaseActionSource source, TransferContext context) {
        MEStorage.checkPreconditions(what, amount, source);
        if (!passesStorageFilter(what) || !this.access.hasPermission(AccessRestriction.WRITE)
                || !passesInsertFilter(what)) {
            return 0;
        }

        long inserted = super.routeInsert(what, amount, source, context);
        return this.voidOverflow ? amount : inserted;
    }

    @Override
    public long routeExtract(AEKey what, long amount, BaseActionSource source, TransferContext context) {
        MEStorage.checkPreconditions(what, amount, source);
        if (!passesStorageFilter(what) || !this.access.hasPermission(AccessRestriction.READ)
                || !passesExtractFilter(what)) {
            return 0;
        }

        return super.routeExtract(what, amount, source, context);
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

    private void reportSettingsChanged(String setting) {
        reportFullDirty(StorageFullChangeReason.STORAGE_BUS_SETTINGS_CHANGED, this.debugSource + " setting=" + setting);
    }

    @Override
    public boolean canListAvailableContents() {
        return (this.access.hasPermission(AccessRestriction.READ) || this.visibleWithoutReadAccess)
                && super.canListAvailableContents();
    }

    protected boolean passesInsertFilter(AEKey what) {
        if (this.insertFilter.isEmpty()) {
            return true;
        }
        return (this.partitionMode == IncludeExclude.WHITELIST) == this.insertFilter.matches(what);
    }

    protected boolean passesExtractFilter(AEKey what) {
        if (this.extractFilter.isEmpty()) {
            return true;
        }
        return (this.partitionMode == IncludeExclude.WHITELIST) == this.extractFilter.matches(what);
    }

    private boolean passesStorageFilter(AEKey what) {
        return this.storageFilter.isEmpty() || this.storageFilter.matches(what);
    }

    private boolean passesAvailableContentsFilter(AEKey what) {
        return passesStorageFilter(what) && (!this.shouldFilterAvailableContents() || passesExtractFilter(what));
    }

}
