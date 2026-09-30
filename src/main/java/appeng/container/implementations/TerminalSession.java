package appeng.container.implementations;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.TerminalInventoryEntry;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

@NullMarked
final class TerminalSession implements IStackWatcherHost {

    private final MEStorage inventory;
    private final Predicate<AEKey> isVisible;
    private final IncrementalUpdateHelper updateHelper = new IncrementalUpdateHelper();
    private final ObjectOpenHashSet<AEKey> dirtyKeys = new ObjectOpenHashSet<>();
    private Set<AEKey> previousCraftables = java.util.Collections.emptySet();

    private @Nullable IStorageGrid storageGrid;
    private appeng.api.storage.CraftingIndex.@Nullable Snapshot lastCraftingSnapshot;
    private @Nullable IStackWatcher watcher;
    private appeng.api.storage.InventorySnapshot previousAvailableStacks = appeng.api.storage.InventorySnapshot.empty();

    TerminalSession(MEStorage inventory, Predicate<AEKey> isVisible) {
        this.inventory = inventory;
        this.isVisible = isVisible;
    }

    void attachToStorageGrid(@Nullable IStorageGrid storageGrid) {
        if (this.storageGrid == storageGrid) {
            return;
        }

        this.destroyStackWatcher();
        this.storageGrid = storageGrid;
        if (storageGrid != null) {
            storageGrid.createStackWatcher(this).watchAll(true);
        }
        this.reset();
    }

    void close() {
        this.destroyStackWatcher();
        this.reset();
    }

    void reset() {
        this.updateHelper.reset();
        this.lastCraftingSnapshot = null;
        this.previousAvailableStacks = appeng.api.storage.InventorySnapshot.empty();
        this.previousCraftables = java.util.Collections.emptySet();
        this.dirtyKeys.clear();
    }

    @Nullable
    Update poll(Set<AEKey> craftables) {
        TerminalEntryCollector collector = new TerminalEntryCollector();
        return this.emitUpdate(craftables, collector) ? new Update(collector.fullUpdate, collector.entries) : null;
    }

    boolean emitUpdate(appeng.api.storage.CraftingIndex.Snapshot snapshot, EntrySink sink) {
        boolean changed = this.lastCraftingSnapshot != snapshot;
        boolean emitted = emitUpdate(snapshot.keys(), sink, changed, true);
        this.lastCraftingSnapshot = snapshot;
        return emitted;
    }

    boolean emitUpdate(Set<AEKey> craftables, EntrySink sink) {
        this.lastCraftingSnapshot = null;
        return emitUpdate(craftables, sink, true, false);
    }

    private boolean emitUpdate(Set<AEKey> craftables, EntrySink sink, boolean craftingChanged,
            boolean immutableCraftables) {
        boolean fullUpdate = this.updateHelper.isFullUpdate();
        appeng.api.storage.InventorySnapshot availableStacks = null;

        if (fullUpdate) {
            availableStacks = this.usesCachedInventory() ? null : this.inventory.copySnapshot();
        } else if (this.usesCachedInventory()) {
            this.queueDirtyKeyChanges();
            if (craftingChanged) this.queueCraftableChanges(craftables);
            if (this.updateHelper.hasChanges()) {
                availableStacks = this.usesCachedInventory() ? null : this.inventory.copySnapshot();
            }
        } else {
            availableStacks = this.usesCachedInventory() ? null : this.inventory.copySnapshot();
            this.queueCounterChanges(availableStacks, this.previousAvailableStacks);
            this.queueCounterChanges(this.previousAvailableStacks, availableStacks);
            if (craftingChanged) this.queueCraftableChanges(craftables);
        }

        this.dirtyKeys.clear();
        if (!fullUpdate && !this.updateHelper.hasChanges()) {
            if (craftingChanged) this.rememberCraftables(craftables, immutableCraftables);
            if (!this.usesCachedInventory() && availableStacks != null) {
                this.previousAvailableStacks = availableStacks;
            }
            return false;
        }

        if (availableStacks == null) {
            availableStacks = this.usesCachedInventory() ? null : this.inventory.copySnapshot();
        }

        this.emitBatch(fullUpdate, availableStacks, craftables, sink);
        this.updateHelper.commitChanges();
        if (craftingChanged) this.rememberCraftables(craftables, immutableCraftables);
        if (!this.usesCachedInventory()) {
            this.previousAvailableStacks = availableStacks;
        }
        return true;
    }

    List<TerminalInventoryEntry> createFullEntries(Set<AEKey> craftables) {
        TerminalEntryCollector collector = new TerminalEntryCollector();
        this.emitFullEntries(craftables, collector);
        return collector.entries;
    }

    void emitFullEntries(appeng.api.storage.CraftingIndex.Snapshot snapshot, EntrySink sink) {
        emitFullEntries(snapshot.keys(), sink);
    }

    void emitFullEntries(Set<AEKey> craftables, EntrySink sink) {
        this.emitBatch(true, this.getAvailableStacks(), craftables, sink);
    }

    @Override
    public void updateWatcher(IStackWatcher newWatcher) {
        this.watcher = newWatcher;
    }

    @Override
    public void onStackChange(AEKey what, long amount) {
        this.dirtyKeys.add(what);
    }

    private void destroyStackWatcher() {
        IStackWatcher watcher = this.watcher;
        IStorageGrid storageGrid = this.storageGrid;
        this.watcher = null;
        if (watcher != null && storageGrid != null) {
            storageGrid.destroyStackWatcher(watcher);
        }
    }

    private boolean usesCachedInventory() {
        return this.storageGrid != null;
    }

    private appeng.api.storage.@Nullable InventorySnapshot getAvailableStacks() {
        return usesCachedInventory() ? null : inventory.copySnapshot();
    }

    private void queueDirtyKeyChanges() {
        for (AEKey key : this.dirtyKeys) {
            if (this.isVisible.test(key)) {
                this.updateHelper.addChange(key);
            }
        }
    }

    private void queueCounterChanges(appeng.api.storage.InventorySnapshot left,
            appeng.api.storage.InventorySnapshot right) {
        left.visitAmounts(
                (key, amount) -> {
                    if (this.isVisible.test(key) && amount != right.getAmount(key)) this.updateHelper.addChange(key);
                });
    }

    private void queueCraftableChanges(Set<AEKey> craftables) {
        this.queueSetChanges(craftables, this.previousCraftables);
        this.queueSetChanges(this.previousCraftables, craftables);
    }

    private void queueSetChanges(Set<AEKey> left, Set<AEKey> right) {
        for (AEKey key : left) {
            if (this.isVisible.test(key) && !right.contains(key)) {
                this.updateHelper.addChange(key);
            }
        }
    }

    private void emitBatch(boolean fullUpdate, appeng.api.storage.@Nullable InventorySnapshot availableStacks,
            Set<AEKey> craftables, EntrySink sink) {
        // Capture quantities before invoking the sink, which may itself change storage.
        if (availableStacks == null) {
            IStorageGrid grid = java.util.Objects.requireNonNull(storageGrid);
            if (fullUpdate) availableStacks = grid.copySnapshot();
            else {
                appeng.api.stacks.KeyCounter changed = new appeng.api.stacks.KeyCounter();
                for (AEKey key : this.updateHelper) {
                    if (this.isVisible.test(key)) changed.set(key, grid.readAmount(key));
                }
                availableStacks = new appeng.api.storage.InventorySnapshot(changed);
            }
        }
        sink.begin(fullUpdate);
        emitTerminalEntries(fullUpdate, availableStacks, craftables, sink);
        sink.finish();
    }

    private void emitTerminalEntries(boolean fullUpdate, appeng.api.storage.InventorySnapshot availableStacks,
            Set<AEKey> craftables, EntrySink sink) {
        if (fullUpdate) {
            availableStacks.visitAmounts(
                    (key, amount) -> {
                        if (this.isVisible.test(key))
                            sink.accept(this.createTerminalEntry(key, availableStacks, craftables, true));
                    });
            for (AEKey key : craftables) {
                if (this.isVisible.test(key) && availableStacks.getAmount(key) <= 0) {
                    sink.accept(this.createTerminalEntry(key, availableStacks, craftables, true));
                }
            }
        } else {
            for (AEKey key : this.updateHelper) {
                if (this.isVisible.test(key)) {
                    sink.accept(this.createTerminalEntry(key, availableStacks, craftables, false));
                }
            }
        }
    }

    private TerminalInventoryEntry createTerminalEntry(AEKey key, appeng.api.storage.InventorySnapshot availableStacks,
            Set<AEKey> craftables, boolean forceKey) {
        long storedAmount = availableStacks.getAmount(key);
        boolean craftable = craftables.contains(key);
        long existingSerial = this.updateHelper.getSerial(key);
        long serial = existingSerial == 0 ? this.updateHelper.getOrAssignSerial(key) : existingSerial;
        AEKey sentKey = forceKey || existingSerial == 0 ? key : null;
        if (storedAmount <= 0 && !craftable) {
            this.updateHelper.removeSerial(serial);
        }
        return new TerminalInventoryEntry(serial, sentKey, Math.max(0, storedAmount), craftable);
    }

    private void rememberCraftables(Set<AEKey> craftables, boolean immutable) {
        this.previousCraftables = immutable ? craftables : new ObjectOpenHashSet<>(craftables);
    }

    static final class Update {

        private final boolean fullUpdate;
        private final List<TerminalInventoryEntry> entries;

        private Update(boolean fullUpdate, List<TerminalInventoryEntry> entries) {
            this.fullUpdate = fullUpdate;
            this.entries = entries;
        }

        boolean fullUpdate() {
            return this.fullUpdate;
        }

        List<TerminalInventoryEntry> entries() {
            return this.entries;
        }
    }

    interface EntrySink {

        void begin(boolean fullUpdate);

        void accept(TerminalInventoryEntry entry);

        void finish();
    }

    private static final class TerminalEntryCollector implements EntrySink {

        private boolean fullUpdate;
        private final List<TerminalInventoryEntry> entries = new ArrayList<>();

        @Override
        public void begin(boolean fullUpdate) {
            this.fullUpdate = fullUpdate;
        }

        @Override
        public void accept(TerminalInventoryEntry entry) {
            this.entries.add(entry);
        }

        @Override
        public void finish() {}
    }
}
