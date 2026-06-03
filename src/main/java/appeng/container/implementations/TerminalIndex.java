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
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.TerminalInventoryEntry;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

@NullMarked
final class TerminalIndex implements IStackWatcherHost {

    private final MEStorage inventory;
    private final Predicate<AEKey> isVisible;
    private final IncrementalUpdateHelper updateHelper = new IncrementalUpdateHelper();
    private final ObjectOpenHashSet<AEKey> dirtyKeys = new ObjectOpenHashSet<>();
    private final ObjectOpenHashSet<AEKey> previousCraftables = new ObjectOpenHashSet<>();

    private @Nullable IStorageGrid storageGrid;
    private @Nullable IStackWatcher watcher;
    private KeyCounter previousAvailableStacks = new KeyCounter();

    TerminalIndex(MEStorage inventory, Predicate<AEKey> isVisible) {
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
    }

    void reset() {
        this.updateHelper.reset();
        this.previousAvailableStacks = new KeyCounter();
        this.previousCraftables.clear();
        this.dirtyKeys.clear();
    }

    @Nullable
    Update poll(Set<AEKey> craftables) {
        TerminalEntryCollector collector = new TerminalEntryCollector();
        return this.emitUpdate(craftables, collector) ? new Update(collector.fullUpdate, collector.entries) : null;
    }

    boolean emitUpdate(Set<AEKey> craftables, EntrySink sink) {
        boolean fullUpdate = this.updateHelper.isFullUpdate();
        KeyCounter availableStacks = null;

        if (fullUpdate) {
            availableStacks = this.getAvailableStacks();
        } else if (this.usesCachedInventory()) {
            this.queueDirtyKeyChanges();
            this.queueCraftableChanges(craftables);
            if (this.updateHelper.hasChanges()) {
                availableStacks = this.getAvailableStacks();
            }
        } else {
            availableStacks = this.getAvailableStacks();
            this.queueCounterChanges(availableStacks, this.previousAvailableStacks);
            this.queueCounterChanges(this.previousAvailableStacks, availableStacks);
            this.queueCraftableChanges(craftables);
        }

        this.dirtyKeys.clear();
        if (!fullUpdate && !this.updateHelper.hasChanges()) {
            this.copyCraftables(craftables);
            if (!this.usesCachedInventory() && availableStacks != null) {
                this.previousAvailableStacks = copyCounter(availableStacks);
            }
            return false;
        }

        if (availableStacks == null) {
            availableStacks = this.getAvailableStacks();
        }

        sink.begin(fullUpdate);
        this.emitTerminalEntries(fullUpdate, availableStacks, craftables, sink);
        sink.finish();
        this.updateHelper.commitChanges();
        this.copyCraftables(craftables);
        if (!this.usesCachedInventory()) {
            this.previousAvailableStacks = copyCounter(availableStacks);
        }
        return true;
    }

    List<TerminalInventoryEntry> createFullEntries(Set<AEKey> craftables) {
        TerminalEntryCollector collector = new TerminalEntryCollector();
        this.emitFullEntries(craftables, collector);
        return collector.entries;
    }

    void emitFullEntries(Set<AEKey> craftables, EntrySink sink) {
        sink.begin(true);
        this.emitTerminalEntries(true, this.getAvailableStacks(), craftables, sink);
        sink.finish();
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

    private KeyCounter getAvailableStacks() {
        IStorageGrid storageGrid = this.storageGrid;
        if (storageGrid != null) {
            return storageGrid.getCachedInventory();
        }

        KeyCounter availableStacks = new KeyCounter();
        this.inventory.getAvailableStacks(availableStacks);
        availableStacks.removeZeros();
        return availableStacks;
    }

    private void queueDirtyKeyChanges() {
        for (AEKey key : this.dirtyKeys) {
            if (this.isVisible.test(key)) {
                this.updateHelper.addChange(key);
            }
        }
    }

    private void queueCounterChanges(KeyCounter left, KeyCounter right) {
        for (Object2LongMap.Entry<AEKey> entry : left) {
            AEKey key = entry.getKey();
            if (this.isVisible.test(key) && entry.getLongValue() != right.get(key)) {
                this.updateHelper.addChange(key);
            }
        }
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

    private void emitTerminalEntries(boolean fullUpdate, KeyCounter availableStacks, Set<AEKey> craftables,
            EntrySink sink) {
        if (fullUpdate) {
            for (Object2LongMap.Entry<AEKey> entry : availableStacks) {
                AEKey key = entry.getKey();
                if (this.isVisible.test(key)) {
                    sink.accept(this.createTerminalEntry(key, availableStacks, craftables, true));
                }
            }
            for (AEKey key : craftables) {
                if (this.isVisible.test(key) && availableStacks.get(key) <= 0) {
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

    private TerminalInventoryEntry createTerminalEntry(AEKey key, KeyCounter availableStacks, Set<AEKey> craftables,
            boolean forceKey) {
        long storedAmount = availableStacks.get(key);
        boolean craftable = craftables.contains(key);
        long existingSerial = this.updateHelper.getSerial(key);
        long serial = existingSerial == 0 ? this.updateHelper.getOrAssignSerial(key) : existingSerial;
        AEKey sentKey = forceKey || existingSerial == 0 ? key : null;
        if (storedAmount <= 0 && !craftable) {
            this.updateHelper.removeSerial(serial);
        }
        return new TerminalInventoryEntry(serial, sentKey, Math.max(0, storedAmount), craftable);
    }

    private void copyCraftables(Set<AEKey> craftables) {
        this.previousCraftables.clear();
        this.previousCraftables.addAll(craftables);
    }

    private static KeyCounter copyCounter(KeyCounter stacks) {
        KeyCounter copy = new KeyCounter();
        copy.addAll(stacks);
        return copy;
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
