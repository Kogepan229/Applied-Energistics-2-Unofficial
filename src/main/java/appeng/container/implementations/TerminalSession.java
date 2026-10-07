package appeng.container.implementations;

import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.CraftingIndex;
import appeng.api.storage.InventorySnapshot;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.TerminalInventoryEntry;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

@NullMarked
final class TerminalSession implements IStackWatcherHost {

    private final MEStorage inventory;
    private final Predicate<AEKey> isVisible;
    private final IncrementalUpdateHelper updateHelper = new IncrementalUpdateHelper();
    private final ObjectOpenHashSet<AEKey> dirtyKeys = new ObjectOpenHashSet<>();

    private @Nullable IStorageGrid storageGrid;
    private CraftingIndex.Snapshot lastCraftingSnapshot = CraftingIndex.EMPTY;
    private @Nullable IStackWatcher watcher;
    private InventorySnapshot previousAvailableStacks = InventorySnapshot.empty();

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
        this.lastCraftingSnapshot = CraftingIndex.EMPTY;
        this.previousAvailableStacks = InventorySnapshot.empty();
        this.dirtyKeys.clear();
    }

    boolean emitUpdate(CraftingIndex.Snapshot snapshot, EntrySink sink) {
        boolean fullUpdate = this.updateHelper.isFullUpdate();
        Set<AEKey> craftables = snapshot.keys();

        if (this.storageGrid == null) {
            InventorySnapshot current = this.inventory.copySnapshot();
            if (!fullUpdate) {
                this.queueCounterChanges(current, this.previousAvailableStacks);
                this.queueCounterChanges(this.previousAvailableStacks, current);
            }
            this.previousAvailableStacks = current;
        } else if (!fullUpdate) {
            this.queueDirtyKeyChanges();
        }
        if (!fullUpdate && this.lastCraftingSnapshot != snapshot) {
            this.queueSetChanges(craftables, this.lastCraftingSnapshot.keys());
            this.queueSetChanges(this.lastCraftingSnapshot.keys(), craftables);
        }
        this.dirtyKeys.clear();
        this.lastCraftingSnapshot = snapshot;
        if (!fullUpdate && !this.updateHelper.hasChanges()) return false;

        InventorySnapshot amounts = this.storageGrid == null ? this.previousAvailableStacks
                : this.captureNetworkAmounts(this.storageGrid, fullUpdate);
        this.emitBatch(fullUpdate, amounts, craftables, sink);
        this.updateHelper.commitChanges();
        return true;
    }

    void emitFullEntries(CraftingIndex.Snapshot snapshot, EntrySink sink) {
        InventorySnapshot amounts = this.storageGrid == null ? this.inventory.copySnapshot()
                : this.storageGrid.copySnapshot();
        this.emitBatch(true, amounts, snapshot.keys(), sink);
    }

    private InventorySnapshot captureNetworkAmounts(IStorageGrid grid, boolean fullUpdate) {
        if (fullUpdate) return grid.copySnapshot();
        KeyCounter changed = new KeyCounter();
        for (AEKey key : this.updateHelper) {
            if (this.isVisible.test(key)) changed.set(key, grid.readAmount(key));
        }
        return new InventorySnapshot(changed);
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

    private void queueDirtyKeyChanges() {
        for (AEKey key : this.dirtyKeys) {
            if (this.isVisible.test(key)) {
                this.updateHelper.addChange(key);
            }
        }
    }

    private void queueCounterChanges(InventorySnapshot left, InventorySnapshot right) {
        left.visitAmounts(
                (key, amount) -> {
                    if (this.isVisible.test(key) && amount != right.getAmount(key)) this.updateHelper.addChange(key);
                });
    }

    private void queueSetChanges(Set<AEKey> left, Set<AEKey> right) {
        for (AEKey key : left) {
            if (this.isVisible.test(key) && !right.contains(key)) {
                this.updateHelper.addChange(key);
            }
        }
    }

    private void emitBatch(boolean fullUpdate, InventorySnapshot availableStacks, Set<AEKey> craftables,
            EntrySink sink) {
        // Quantities and craftability are frozen before the sink can mutate storage or the crafting index.
        sink.begin(fullUpdate);
        emitTerminalEntries(fullUpdate, availableStacks, craftables, sink);
        sink.finish();
    }

    private void emitTerminalEntries(boolean fullUpdate, InventorySnapshot availableStacks, Set<AEKey> craftables,
            EntrySink sink) {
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

    private TerminalInventoryEntry createTerminalEntry(AEKey key, InventorySnapshot availableStacks,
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

    interface EntrySink {

        void begin(boolean fullUpdate);

        void accept(TerminalInventoryEntry entry);

        void finish();
    }

}
