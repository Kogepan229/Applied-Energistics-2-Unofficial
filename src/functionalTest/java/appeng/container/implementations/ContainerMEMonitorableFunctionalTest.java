package appeng.container.implementations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.CraftingAllow;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridStorage;
import appeng.api.networking.crafting.ICraftingCPU;
import appeng.api.networking.crafting.ICraftingCPUListener;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.networking.storage.IStorageAmountWatcher;
import appeng.api.networking.storage.IStorageAmountWatcherHost;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.CraftingIndex;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.TerminalInventoryEntry;
import appeng.me.storage.StorageAmounts;

@NullMarked
public class ContainerMEMonitorableFunctionalTest {

    private static final AEItemKey STICK = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey DIAMOND = AEItemKey.of(new ItemStack(Items.diamond));

    @Test
    public void terminalSessionUsesCachedStorageForIdleNetworkPolls() {
        CountingStorage backing = new CountingStorage();
        FakeStorageGrid storageGrid = new FakeStorageGrid(backing);
        storageGrid.setCached(STICK, 4);

        TerminalSession index = new TerminalSession(backing, key -> true);
        index.attachToStorageGrid(storageGrid);

        Update fullUpdate = poll(index, CraftingIndex.EMPTY);
        assertNotNull(fullUpdate);
        assertTrue(fullUpdate.fullUpdate());
        assertEquals(1, fullUpdate.entries().size());
        assertEquals(0, backing.availableStackScans);

        Update idleUpdate = poll(index, CraftingIndex.EMPTY);
        assertNull(idleUpdate);
        assertEquals(0, backing.availableStackScans);
    }

    @Test
    public void terminalSessionEmitsNetworkDirtyKeyUpdatesFromCachedStorage() {
        CountingStorage backing = new CountingStorage();
        FakeStorageGrid storageGrid = new FakeStorageGrid(backing);
        storageGrid.setCached(STICK, 4);

        TerminalSession index = new TerminalSession(backing, key -> true);
        index.attachToStorageGrid(storageGrid);
        poll(index, CraftingIndex.EMPTY);

        storageGrid.changeCached(STICK, 7);

        Update update = poll(index, CraftingIndex.EMPTY);
        assertNotNull(update);
        assertFalse(update.fullUpdate());
        assertEquals(0, backing.availableStackScans);

        List<TerminalInventoryEntry> entries = update.entries();
        assertEquals(1, entries.size());
        assertNull(entries.get(0).what());
        assertEquals(7, entries.get(0).storedAmount());
        assertFalse(entries.get(0).craftable());
    }

    @Test
    public void terminalDeltaCapturesOnlyChangedKeysBeforeSinkMutatesStorage() {
        CountingStorage backing = new CountingStorage();
        FakeStorageGrid storageGrid = new FakeStorageGrid(backing);
        storageGrid.setCached(STICK, 4);
        storageGrid.setCached(DIAMOND, 20);
        TerminalSession session = new TerminalSession(backing, key -> true);
        session.attachToStorageGrid(storageGrid);
        poll(session, CraftingIndex.EMPTY);
        assertEquals(1, storageGrid.snapshotCopies);

        storageGrid.changeCached(STICK, 7);
        List<TerminalInventoryEntry> entries = new java.util.ArrayList<>();
        assertTrue(session.emitUpdate(CraftingIndex.EMPTY, new TerminalSession.EntrySink() {

            @Override
            public void begin(boolean full) {
                assertFalse(full);
                storageGrid.changeCached(STICK, 9);
            }

            @Override
            public void accept(TerminalInventoryEntry entry) {
                entries.add(entry);
            }

            @Override
            public void finish() {}
        }));
        assertEquals(1, entries.size());
        assertEquals(7, entries.get(0).storedAmount());
        assertEquals(1, storageGrid.snapshotCopies, "Delta packets must not copy the complete inventory");
        assertEquals(0, backing.availableStackScans);

        Update next = poll(session, CraftingIndex.EMPTY);
        assertNotNull(next);
        assertEquals(9, next.entries().get(0).storedAmount());
        assertEquals(1, storageGrid.snapshotCopies);
    }

    @Test
    public void terminalFullUpdateFreezesQuantitiesAndCraftabilityBeforeSending() {
        CountingStorage backing = new CountingStorage();
        backing.setStored(STICK, 4);
        TerminalSession session = new TerminalSession(backing, key -> true);
        CraftingIndex crafting = new CraftingIndex();
        crafting.replace(Collections.singleton(DIAMOND), Collections.emptySet());
        List<TerminalInventoryEntry> entries = new ArrayList<>();
        assertTrue(session.emitUpdate(crafting.snapshot(), new TerminalSession.EntrySink() {

            @Override
            public void begin(boolean fullUpdate) {
                assertTrue(fullUpdate);
                backing.setStored(STICK, 9);
                crafting.replace(Collections.emptySet(), Collections.emptySet());
            }

            @Override
            public void accept(TerminalInventoryEntry entry) {
                entries.add(entry);
            }

            @Override
            public void finish() {}
        }));
        assertEquals(2, entries.size());
        assertEquals(4, entries.stream().filter(entry -> STICK.equals(entry.what())).findFirst().get().storedAmount());
        assertTrue(entries.stream().filter(entry -> DIAMOND.equals(entry.what())).findFirst().get().craftable());
        Update next = poll(session, crafting.snapshot());
        assertNotNull(next);
        assertEquals(2, next.entries().size());
        assertTrue(next.entries().stream().anyMatch(entry -> entry.storedAmount() == 9));
        assertTrue(next.entries().stream().noneMatch(TerminalInventoryEntry::craftable));
    }

    @Test
    public void terminalSessionEmitsCraftableOnlyChanges() {
        CountingStorage backing = new CountingStorage();
        FakeStorageGrid storageGrid = new FakeStorageGrid(backing);

        TerminalSession index = new TerminalSession(backing, key -> true);
        index.attachToStorageGrid(storageGrid);
        poll(index, CraftingIndex.EMPTY);

        Update craftableUpdate = poll(index, craftables(STICK));
        assertNotNull(craftableUpdate);
        assertFalse(craftableUpdate.fullUpdate());
        assertEquals(1, craftableUpdate.entries().size());
        TerminalInventoryEntry craftableEntry = craftableUpdate.entries().get(0);
        assertEquals(STICK, craftableEntry.what());
        assertEquals(0, craftableEntry.storedAmount());
        assertTrue(craftableEntry.craftable());

        Update removalUpdate = poll(index, CraftingIndex.EMPTY);
        assertNotNull(removalUpdate);
        assertFalse(removalUpdate.fullUpdate());
        assertEquals(1, removalUpdate.entries().size());
        TerminalInventoryEntry removalEntry = removalUpdate.entries().get(0);
        assertNull(removalEntry.what());
        assertEquals(0, removalEntry.storedAmount());
        assertFalse(removalEntry.craftable());
    }

    @Test
    public void terminalSessionFallbackKeepsSnapshotDiffBehavior() {
        CountingStorage backing = new CountingStorage();
        backing.setStored(STICK, 2);

        TerminalSession index = new TerminalSession(backing, key -> true);

        Update fullUpdate = poll(index, CraftingIndex.EMPTY);
        assertNotNull(fullUpdate);
        assertTrue(fullUpdate.fullUpdate());
        assertEquals(1, backing.availableStackScans);

        Update idleUpdate = poll(index, CraftingIndex.EMPTY);
        assertNull(idleUpdate);
        assertEquals(2, backing.availableStackScans);

        backing.setStored(STICK, 5);

        Update update = poll(index, CraftingIndex.EMPTY);
        assertNotNull(update);
        assertFalse(update.fullUpdate());
        assertEquals(3, backing.availableStackScans);
        assertEquals(1, update.entries().size());
        assertEquals(5, update.entries().get(0).storedAmount());
    }

    @Test
    public void terminalSessionReattachesToChangedStorageGrid() {
        CountingStorage backing = new CountingStorage();
        FakeStorageGrid firstGrid = new FakeStorageGrid(backing);
        FakeStorageGrid secondGrid = new FakeStorageGrid(backing);
        firstGrid.setCached(STICK, 2);
        secondGrid.setCached(DIAMOND, 3);

        TerminalSession index = new TerminalSession(backing, key -> true);
        index.attachToStorageGrid(firstGrid);
        poll(index, CraftingIndex.EMPTY);

        assertNotNull(firstGrid.watcher);
        index.attachToStorageGrid(secondGrid);

        assertNull(firstGrid.watcher);
        assertNotNull(secondGrid.watcher);

        Update update = poll(index, CraftingIndex.EMPTY);
        assertNotNull(update);
        assertTrue(update.fullUpdate());
        assertEquals(1, update.entries().size());
        TerminalInventoryEntry entry = update.entries().get(0);
        assertEquals(DIAMOND, entry.what());
        assertEquals(3, entry.storedAmount());
        assertEquals(0, backing.availableStackScans);
    }

    @Test
    public void terminalSessionEmitUpdateDoesNotStartSinkForIncrementalNoop() {
        CountingStorage backing = new CountingStorage();
        FakeStorageGrid storageGrid = new FakeStorageGrid(backing);
        storageGrid.setCached(STICK, 1);

        TerminalSession index = new TerminalSession(backing, key -> true);
        index.attachToStorageGrid(storageGrid);
        poll(index, CraftingIndex.EMPTY);

        RecordingSink sink = new RecordingSink();
        assertFalse(index.emitUpdate(CraftingIndex.EMPTY, sink));
        assertEquals(0, sink.beginCount);
        assertEquals(0, sink.finishCount);
        assertEquals(0, sink.entries.size());
    }

    @Test
    public void storageAmountsUsesIndexedExactKeyLookupWithoutFullScan() {
        IndexedCountingStorage backing = new IndexedCountingStorage();
        backing.setStored(STICK, 8);

        assertEquals(8, StorageAmounts.getStoredAmount(backing, STICK));
        assertEquals(0, backing.availableStackScans);
    }

    @Test
    public void terminalEntryBatcherChunksFullUpdatesAtBoundary() {
        List<RecordedChunk> chunks = new ArrayList<>();
        TerminalEntryBatcher batcher = new TerminalEntryBatcher(
                2,
                (fullUpdate, entries) -> chunks.add(new RecordedChunk(fullUpdate, entries.size())));

        batcher.begin(true);
        batcher.accept(new TerminalInventoryEntry(1, STICK, 1, false));
        batcher.accept(new TerminalInventoryEntry(2, DIAMOND, 1, false));
        batcher.accept(new TerminalInventoryEntry(3, STICK, 2, false));
        batcher.finish();

        assertEquals(2, chunks.size());
        assertTrue(chunks.get(0).fullUpdate);
        assertEquals(2, chunks.get(0).size);
        assertFalse(chunks.get(1).fullUpdate);
        assertEquals(1, chunks.get(1).size);
    }

    @Test
    public void terminalEntryBatcherSendsEmptyFullUpdate() {
        List<RecordedChunk> chunks = new ArrayList<>();
        TerminalEntryBatcher batcher = new TerminalEntryBatcher(
                2,
                (fullUpdate, entries) -> chunks.add(new RecordedChunk(fullUpdate, entries.size())));

        batcher.begin(true);
        batcher.finish();

        assertEquals(1, chunks.size());
        assertTrue(chunks.get(0).fullUpdate);
        assertEquals(0, chunks.get(0).size);
    }

    @Test
    public void unpinningIgnoresUnrelatedBusyCpuAndResetsOnlyMatchingOutput() {
        FakeCpu matchingIdleCpu = new FakeCpu(STICK.toAEStack(1), false);
        FakeCpu unrelatedBusyCpu = new FakeCpu(DIAMOND.toAEStack(1), true);

        assertTrue(
                ContainerMEMonitorable
                        .resetFinalOutputForUnpinnedKey(Arrays.asList(matchingIdleCpu, unrelatedBusyCpu), STICK));
        assertTrue(matchingIdleCpu.reset);
        assertFalse(unrelatedBusyCpu.reset);
    }

    @Test
    public void unpinningMatchingBusyCpuStopsBeforeLaterIdleCpu() {
        FakeCpu matchingIdleCpu = new FakeCpu(STICK.toAEStack(1), false);
        FakeCpu matchingBusyCpu = new FakeCpu(STICK.toAEStack(1), true);

        assertFalse(
                ContainerMEMonitorable
                        .resetFinalOutputForUnpinnedKey(Arrays.asList(matchingBusyCpu, matchingIdleCpu), STICK));
        assertFalse(matchingIdleCpu.reset);
        assertFalse(matchingBusyCpu.reset);
    }

    @Test
    public void unpinningPreservesImmediateResetBeforeMatchingBusyCpu() {
        FakeCpu matchingIdleCpu = new FakeCpu(STICK.toAEStack(1), false);
        FakeCpu matchingBusyCpu = new FakeCpu(STICK.toAEStack(1), true);

        assertFalse(
                ContainerMEMonitorable
                        .resetFinalOutputForUnpinnedKey(Arrays.asList(matchingIdleCpu, matchingBusyCpu), STICK));
        assertTrue(matchingIdleCpu.reset);
        assertFalse(matchingBusyCpu.reset);
    }

    @Test
    public void unpinningIgnoresOnlyNonplayerCpu() {
        FakeCpu onlyNonplayerCpu = new FakeCpu(STICK.toAEStack(1), false);
        onlyNonplayerCpu.mode = CraftingAllow.ONLY_NONPLAYER;

        assertTrue(
                ContainerMEMonitorable
                        .resetFinalOutputForUnpinnedKey(Collections.singletonList(onlyNonplayerCpu), STICK));
        assertFalse(onlyNonplayerCpu.reset);
    }

    private static CraftingIndex.Snapshot craftables(AEKey... keys) {
        CraftingIndex index = new CraftingIndex();
        index.replace(Arrays.asList(keys), Collections.emptySet());
        return index.snapshot();
    }

    private static @Nullable Update poll(TerminalSession session, CraftingIndex.Snapshot craftables) {
        RecordingSink sink = new RecordingSink();
        return session.emitUpdate(craftables, sink) ? new Update(sink.fullUpdate, sink.entries) : null;
    }

    private static final class Update {

        private final boolean fullUpdate;
        private final List<TerminalInventoryEntry> entries;

        private Update(boolean fullUpdate, List<TerminalInventoryEntry> entries) {
            this.fullUpdate = fullUpdate;
            this.entries = entries;
        }

        boolean fullUpdate() {
            return fullUpdate;
        }

        List<TerminalInventoryEntry> entries() {
            return entries;
        }
    }

    private static final class RecordingSink implements TerminalSession.EntrySink {

        private boolean fullUpdate;
        private int beginCount;
        private int finishCount;
        private final List<TerminalInventoryEntry> entries = new ArrayList<>();

        @Override
        public void begin(boolean fullUpdate) {
            this.fullUpdate = fullUpdate;
            this.beginCount++;
        }

        @Override
        public void accept(TerminalInventoryEntry entry) {
            this.entries.add(entry);
        }

        @Override
        public void finish() {
            this.finishCount++;
        }
    }

    private static final class RecordedChunk {

        private final boolean fullUpdate;
        private final int size;

        private RecordedChunk(boolean fullUpdate, int size) {
            this.fullUpdate = fullUpdate;
            this.size = size;
        }
    }

    private static class CountingStorage implements appeng.api.storage.MountableStorage {

        @Override
        public void setChangeSink(appeng.api.storage.@org.jspecify.annotations.Nullable StorageChangeSink sink) {}

        @Override
        public long insert(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(key, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(key, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(appeng.api.stacks.AEKey key, long amount, appeng.api.config.Actionable mode,
                appeng.api.networking.security.BaseActionSource source) {
            return 0;
        }

        @Override
        public long extract(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(key, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateExtract(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(key, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long extractInternal(appeng.api.stacks.AEKey key, long amount, appeng.api.config.Actionable mode,
                appeng.api.networking.security.BaseActionSource source) {
            return 0;
        }

        protected final KeyCounter stored = new KeyCounter();
        protected int availableStackScans;

        protected void setStored(AEKey key, long amount) {
            if (amount <= 0) {
                this.stored.remove(key);
            } else {
                this.stored.set(key, amount);
            }
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.availableStackScans++;
            for (var entry : this.stored) {
                if (!out.visit(entry.getKey(), entry.getLongValue())) return;
            }
        }

        @Override
        public long readAmount(AEKey key) {
            return this.stored.get(key);
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("counting");
        }
    }

    private static final class IndexedCountingStorage extends CountingStorage {
    }

    private static final class FakeStorageGrid implements IStorageGrid {

        @Override
        public appeng.api.storage.StorageConnection getStorageAccess() {
            throw new UnsupportedOperationException("This terminal fixture does not expose a network");
        }

        @Override
        public void refresh() {}

        private final MEStorage backing;
        private final KeyCounter cached = new KeyCounter();
        private FakeWatcher watcher;
        private int snapshotCopies;

        private FakeStorageGrid(MEStorage backing) {
            this.backing = backing;
        }

        private void setCached(AEKey key, long amount) {
            if (amount <= 0) {
                this.cached.remove(key);
            } else {
                this.cached.set(key, amount);
            }
        }

        private void changeCached(AEKey key, long amount) {
            this.setCached(key, amount);
            if (this.watcher != null) {
                this.watcher.notifyChange(key, amount);
            }
        }

        @Override
        public MEStorage getInventory() {
            return this.backing;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor consumer) {
            for (var entry : this.cached) {
                if (!consumer.visit(entry.getKey(), entry.getLongValue())) return;
            }
        }

        @Override
        public appeng.api.storage.InventorySnapshot copySnapshot() {
            snapshotCopies++;
            return new appeng.api.storage.InventorySnapshot(this.cached);
        }

        @Override
        public long readAmount(AEKey key) {
            return this.cached.get(key);
        }

        @Override
        public long getFuzzyStoredAmount(AEKey key, appeng.api.config.FuzzyMode mode, long stopAfter) {
            long amount = 0;
            for (var entry : this.cached.findFuzzy(key, mode)) {
                amount += entry.getLongValue();
                if (amount > stopAfter) {
                    break;
                }
            }
            return amount;
        }

        @Override
        public long getTypeStoredAmount(appeng.api.stacks.AEKeyTypeFilter types, long stopAfter) {
            long amount = 0;
            for (var entry : this.cached) {
                if (types.isEnabled(entry.getKey().getType())) {
                    amount += entry.getLongValue();
                    if (amount > stopAfter) {
                        break;
                    }
                }
            }
            return amount;
        }

        @Override
        public void forEachStoredCandidate(appeng.api.storage.StorageCandidateQuery query,
                appeng.api.storage.AmountVisitor sink) {
            AEKey fuzzyKey = query.fuzzyKey();
            appeng.api.config.FuzzyMode fuzzyMode = query.fuzzyMode();
            Iterable<it.unimi.dsi.fastutil.objects.Object2LongMap.Entry<AEKey>> entries = fuzzyKey != null
                    && fuzzyMode != null ? this.cached.findFuzzy(fuzzyKey, fuzzyMode) : this.cached;
            for (var entry : entries) {
                if (query.matches(entry.getKey()) && !sink.visit(entry.getKey(), entry.getLongValue())) {
                    break;
                }
            }
        }

        @Override
        public IStackWatcher createStackWatcher(IStackWatcherHost host) {
            this.watcher = new FakeWatcher(host);
            host.updateWatcher(this.watcher);
            return this.watcher;
        }

        @Override
        public void destroyStackWatcher(IStackWatcher watcher) {
            watcher.clear();
            if (this.watcher == watcher) {
                this.watcher = null;
            }
        }

        @Override
        public IStorageAmountWatcher createAmountWatcher(IStorageAmountWatcherHost host) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void destroyAmountWatcher(IStorageAmountWatcher watcher) {
            watcher.clear();
        }

        @Override
        public void invalidateCache() {}

        @Override
        public void setCraftingOutputStorage(MEStorage storage) {}

        @Override
        public void addCraftingOutputStorage(MEStorage storage) {}

        @Override
        public void removeCraftingOutputStorage(MEStorage storage) {}

        @Override
        public void addGlobalStorageProvider(IStorageProvider provider) {}

        @Override
        public void removeGlobalStorageProvider(IStorageProvider provider) {}

        @Override
        public void refreshNodeStorageProvider(IGridNode node) {}

        @Override
        public void refreshGlobalStorageProvider(IStorageProvider provider) {}

        @Override
        public void onUpdateTick() {}

        @Override
        public void removeNode(IGridNode gridNode, IGridHost machine) {}

        @Override
        public void addNode(IGridNode gridNode, IGridHost machine) {}

        @Override
        public void onSplit(IGridStorage destinationStorage) {}

        @Override
        public void onJoin(IGridStorage sourceStorage) {}

        @Override
        public void populateGridStorage(IGridStorage destinationStorage) {}
    }

    private static final class FakeWatcher implements IStackWatcher {

        private final IStackWatcherHost host;
        private boolean watchAll;

        private FakeWatcher(IStackWatcherHost host) {
            this.host = host;
        }

        @Override
        public void watchAll(boolean watchAll) {
            this.watchAll = watchAll;
        }

        @Override
        public void watch(AEKey key) {}

        @Override
        public void unwatch(AEKey key) {}

        @Override
        public void clear() {
            this.watchAll = false;
        }

        private void notifyChange(AEKey key, long amount) {
            if (this.watchAll) {
                this.host.onStackChange(key, amount);
            }
        }
    }

    private static final class FakeCpu implements ICraftingCPU {

        private final IAEStack<?> output;
        private final boolean busy;
        private CraftingAllow mode = CraftingAllow.ALLOW_ALL;
        private boolean reset;

        private FakeCpu(IAEStack<?> output, boolean busy) {
            this.output = output;
            this.busy = busy;
        }

        @Override
        public boolean isBusy() {
            return this.busy;
        }

        @Override
        public BaseActionSource getActionSource() {
            return new BaseActionSource();
        }

        @Override
        public void addListener(ICraftingCPUListener listener) {}

        @Override
        public void removeListener(ICraftingCPUListener listener) {}

        @Override
        public long getAvailableStorage() {
            return 0;
        }

        @Override
        public int getCoProcessors() {
            return 0;
        }

        @Override
        public String getName() {
            return "";
        }

        @Override
        public IAEStack<?> getFinalMultiOutput() {
            return this.output;
        }

        @Override
        public CraftingAllow getCraftingAllowMode() {
            return this.mode;
        }

        @Override
        public void resetFinalOutput() {
            this.reset = true;
        }
    }
}
