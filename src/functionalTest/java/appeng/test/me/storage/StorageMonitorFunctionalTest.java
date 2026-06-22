package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.init.Items;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.Actionable;
import appeng.api.config.Upgrades;
import appeng.api.implementations.items.IUpgradeModule;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.networking.storage.IStorageAmountWatcher;
import appeng.api.networking.storage.IStorageAmountWatcherHost;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.ObservableStorage;
import appeng.api.storage.StorageCell;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageFullChangeReason;
import appeng.api.storage.StorageMonitor;
import appeng.api.storage.StorageMountOptions;
import appeng.items.contents.CellConfig;
import appeng.items.storage.ItemCreativeStorageCell;
import appeng.items.storage.ItemExtremeStorageCell;
import appeng.items.storage.ItemVoidStorageCell;
import appeng.me.storage.CellInventory;
import appeng.me.storage.CreativeCellInventory;
import appeng.me.storage.DelegatingMEStorage;
import appeng.me.storage.NetworkBridge;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.NullMEStorage;
import appeng.me.storage.StorageBusStorage;
import appeng.me.storage.VoidCellInventory;
import appeng.test.mockme.MockGrid;
import appeng.util.item.AEItemStackType;

@NullMarked
public class StorageMonitorFunctionalTest {

    private static final AEItemKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey OTHER_KEY = AEItemKey.of(new ItemStack(Items.diamond));
    private static final BaseActionSource SOURCE = new BaseActionSource();

    @Test
    public void exactDeltasDoNotRescanStorageForWatchedKeys() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        assertEquals(1, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void exactDeltasAreCoalescedWithinATick() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(10, network.insert(KEY, 10, Actionable.MODULATE, SOURCE));
        assertEquals(4, network.extract(KEY, 4, Actionable.MODULATE, SOURCE));
        assertEquals(1, network.insert(KEY, 1, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(17, host.lastAmount);
        assertEquals(1, host.notifications);
    }

    @Test
    public void watchedIdleTicksDoNotRescanStorage() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        monitor.onTick();
        monitor.onTick();
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(0, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getFullDirtyCount(StorageFullChangeReason.INITIAL_CACHE));
        assertEquals(StorageFullChangeReason.INITIAL_CACHE, monitor.getLastFullDirtyReason());
        assertEquals(0, monitor.getExactFlushCount());
    }

    @Test
    public void activeStoragePollConsumersFollowWatcherInterest() {
        StorageMonitor monitor = new StorageMonitor(new MutableStorage(10));
        RecordingWatcherHost host = new RecordingWatcherHost();
        IStackWatcher watcher = monitor.createStackWatcher(host);

        assertEquals(false, monitor.hasActiveStoragePollConsumers());

        watcher.watch(KEY);
        assertEquals(true, monitor.hasActiveStoragePollConsumers());

        watcher.clear();
        assertEquals(false, monitor.hasActiveStoragePollConsumers());

        watcher.watchAll(true);
        assertEquals(true, monitor.hasActiveStoragePollConsumers());

        monitor.destroyStackWatcher(watcher);
        assertEquals(false, monitor.hasActiveStoragePollConsumers());
    }

    @Test
    public void activeStoragePollConsumersFollowAmountWatcherInterest() {
        StorageMonitor monitor = new StorageMonitor(new MutableStorage(10));
        RecordingAmountWatcherHost host = new RecordingAmountWatcherHost();
        IStorageAmountWatcher watcher = monitor.createAmountWatcher(host);

        assertEquals(false, monitor.hasActiveStoragePollConsumers());

        watcher.watchExactAmount(KEY);
        assertEquals(true, monitor.hasActiveStoragePollConsumers());

        watcher.clear();
        assertEquals(false, monitor.hasActiveStoragePollConsumers());

        watcher.watchTypeAmount(new appeng.util.AEStackTypeFilter(), Long.MAX_VALUE);
        assertEquals(true, monitor.hasActiveStoragePollConsumers());

        monitor.destroyAmountWatcher(watcher);
        assertEquals(false, monitor.hasActiveStoragePollConsumers());
    }

    @Test
    public void singleWatcherCanWatchMultipleStackKeys() {
        StorageMonitor monitor = new StorageMonitor(new MutableStorage(0));
        RecordingWatcherHost host = new RecordingWatcherHost();
        IStackWatcher watcher = monitor.createStackWatcher(host);
        watcher.watch(KEY);
        watcher.watch(OTHER_KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        monitor.onExactChange(KEY, 2);
        monitor.onExactChange(OTHER_KEY, 3);
        monitor.onTick();

        assertEquals(2, host.notifications);
        assertEquals(true, host.notifiedKeys.contains(KEY));
        assertEquals(true, host.notifiedKeys.contains(OTHER_KEY));
    }

    @Test
    public void unwatchRemovesOnlyThatKeySubscription() {
        StorageMonitor monitor = new StorageMonitor(new MutableStorage(0));
        RecordingWatcherHost host = new RecordingWatcherHost();
        IStackWatcher watcher = monitor.createStackWatcher(host);
        watcher.watch(KEY);
        watcher.watch(OTHER_KEY);
        watcher.unwatch(OTHER_KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        monitor.onExactChange(KEY, 2);
        monitor.onExactChange(OTHER_KEY, 3);
        monitor.onTick();

        assertEquals(1, host.notifications);
        assertEquals(true, host.notifiedKeys.contains(KEY));
        assertEquals(false, host.notifiedKeys.contains(OTHER_KEY));
    }

    @Test
    public void fullDirtyKeyedWatcherInitialTickResolvesIndexedStorageWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.onTick();

        assertEquals(0, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(0, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());

        host.resetNotifications();
        monitor.onTick();

        assertEquals(0, backingStorage.scans);
        assertEquals(0, host.notifications);
        assertEquals(0, monitor.getFullRebuildCount());
    }

    @Test
    public void fullDirtyKeyedWatcherDemandReadStillBuildsCompleteList() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.onTick();
        host.resetNotifications();

        assertEquals(10, monitor.getCachedStacks().get(KEY));

        assertEquals(1, backingStorage.scans);
        assertEquals(0, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastFullRebuildKeyCount());
    }

    @Test
    public void fullDirtyExactAmountDemandReadResolvesOnlyRequestedKey() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);

        assertEquals(10, monitor.getStoredAmount(KEY));

        assertEquals(0, backingStorage.scans);
        assertEquals(0, monitor.getFullRebuildCount());
    }

    @Test
    public void fullDirtyKeyedWatcherOnIndexedStorageResolvesWatchedKey() {
        NonIndexedMutableStorage backingStorage = new NonIndexedMutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.onTick();

        assertEquals(0, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(0, monitor.getFullRebuildCount());
    }

    @Test
    public void fullDirtyExactAmountWatcherResolvesIndexedStorageWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingAmountWatcherHost host = new RecordingAmountWatcherHost();
        IStorageAmountWatcher watcher = monitor.createAmountWatcher(host);
        watcher.watchExactAmount(KEY);

        monitor.onTick();

        assertEquals(0, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(0, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
    }

    @Test
    public void exactAmountWatcherUsesExactDeltasWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingAmountWatcherHost host = new RecordingAmountWatcherHost();
        IStorageAmountWatcher watcher = monitor.createAmountWatcher(host);
        watcher.watchExactAmount(KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void fullDirtyAmountWatcherRebuildsCompleteIndex() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingAmountWatcherHost host = new RecordingAmountWatcherHost();
        IStorageAmountWatcher watcher = monitor.createAmountWatcher(host);
        watcher.watchTypeAmount(new appeng.util.AEStackTypeFilter(), Long.MAX_VALUE);

        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getWatchAllWatcherCount());

        host.resetNotifications();
        backingStorage.amount = 12;
        monitor.invalidateCache();
        monitor.onTick();

        assertEquals(2, backingStorage.scans);
        assertEquals(12, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(2, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getWatchAllWatcherCount());
    }

    @Test
    public void amountSubscriptionOverwriteRemovesOldAggregateWatch() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingAmountWatcherHost host = new RecordingAmountWatcherHost();
        IStorageAmountWatcher watcher = monitor.createAmountWatcher(host);
        watcher.watchTypeAmount(new appeng.util.AEStackTypeFilter(), Long.MAX_VALUE);

        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());

        host.resetNotifications();
        watcher.watchExactAmount(KEY);
        backingStorage.amount = 12;
        monitor.invalidateCache();
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(12, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void fullDirtyExactChangeReprobesWatchedKeyWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        backingStorage.amount = 12;
        monitor.onExactChange(KEY, 2);
        monitor.onTick();

        assertEquals(0, backingStorage.scans);
        assertEquals(12, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(0, monitor.getFullRebuildCount());
    }

    @Test
    public void monitorStatisticsTrackWatchersAndReset() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost keyedHost = new RecordingWatcherHost();
        IStackWatcher keyedWatcher = monitor.createStackWatcher(keyedHost);
        RecordingWatcherHost watchAllHost = new RecordingWatcherHost();
        IStackWatcher watchAllWatcher = monitor.createStackWatcher(watchAllHost);

        keyedWatcher.watch(KEY);
        watchAllWatcher.watchAll(true);

        assertEquals(1, monitor.getKeyedWatcherCount());
        assertEquals(1, monitor.getWatchAllWatcherCount());
        assertEquals(1, monitor.getWatchedKeyCount());

        watchAllWatcher.watchAll(false);
        keyedWatcher.clear();

        assertEquals(0, monitor.getKeyedWatcherCount());
        assertEquals(0, monitor.getWatchAllWatcherCount());
        assertEquals(0, monitor.getWatchedKeyCount());

        keyedWatcher.watch(KEY);
        watchAllWatcher.watchAll(true);

        monitor.destroyStackWatcher(keyedWatcher);
        monitor.destroyStackWatcher(watchAllWatcher);

        assertEquals(0, monitor.getKeyedWatcherCount());
        assertEquals(0, monitor.getWatchAllWatcherCount());
        assertEquals(0, monitor.getWatchedKeyCount());
    }

    @Test
    public void monitorStatisticsTrackExactDeltaFlush() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));

        assertEquals(1, monitor.getPendingExactDeltaKeyCount());
        monitor.onTick();

        assertEquals(0, monitor.getPendingExactDeltaKeyCount());
        assertEquals(1, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(1, monitor.getLastExactFlushChangedKeyCount());
        assertEquals(1, monitor.getExactFlushCount());
        assertEquals(1, host.notifications);
    }

    @Test
    public void monitorStatisticsIgnoreZeroNetExactDeltaFlushChanges() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        assertEquals(5, network.extract(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(0, monitor.getLastExactFlushChangedKeyCount());
        assertEquals(1, monitor.getExactFlushCount());
        assertEquals(0, host.notifications);
    }

    @Test
    public void monitorStatisticsTrackFullRebuildKeyCount() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        watchAll(monitor);

        assertEquals(10, monitor.getCachedStacks().get(KEY));

        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastFullRebuildKeyCount());

        assertEquals(10, network.extract(KEY, 10, Actionable.MODULATE, SOURCE));
        monitor.invalidateCache();
        monitor.onTick();

        assertEquals(2, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getLastFullRebuildKeyCount());
        assertEquals(0, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(0, monitor.getLastExactFlushChangedKeyCount());
    }

    @Test
    public void dirtyKeyResolvesIndexedStorageWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        assertEquals(1, backingStorage.scans);
        host.resetNotifications();

        backingStorage.amount = 15;
        monitor.onDirtyKey(KEY);

        assertEquals(1, monitor.getPendingDirtyKeyCount());
        assertEquals(0, monitor.getPendingExactDeltaKeyCount());
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(15, monitor.getCachedStacks().get(KEY));
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void dirtyKeySupersedesPendingExactDeltaForSameKey() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        backingStorage.amount = 20;
        monitor.onExactChange(KEY, 5);
        monitor.onDirtyKey(KEY);

        assertEquals(0, monitor.getPendingExactDeltaKeyCount());
        assertEquals(1, monitor.getPendingDirtyKeyCount());
        monitor.onTick();

        assertEquals(20, monitor.getCachedStacks().get(KEY));
        assertEquals(20, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
        assertEquals(0, monitor.getExactFlushCount());
    }

    @Test
    public void dirtyKeyOnIndexedStorageResolvesWithoutFullRebuild() {
        NonIndexedMutableStorage backingStorage = new NonIndexedMutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(backingStorage);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        assertEquals(1, backingStorage.scans);
        host.resetNotifications();

        backingStorage.amount = 14;
        monitor.onDirtyKey(KEY);
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(14, monitor.getCachedStacks().get(KEY));
        assertEquals(14, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getPendingDirtyKeyCount());
    }

    @Test
    public void networkDirtyKeyResolvesDirectIndexedMountsWithoutFullRescan() {
        MutableStorage first = new MutableStorage(10);
        MutableStorage second = new MutableStorage(7);
        NetworkStorage network = networkWith(first);
        network.mount(second, StorageMountOptions.priority(0));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(17, monitor.getCachedStacks().get(KEY));
        assertEquals(1, first.scans);
        assertEquals(1, second.scans);
        host.resetNotifications();

        first.amount = 12;
        second.amount = 8;
        network.notifyDirtyKeyChanged(KEY);

        assertEquals(1, monitor.getPendingDirtyKeyCount());
        monitor.onTick();

        assertEquals(1, first.scans);
        assertEquals(1, second.scans);
        assertEquals(20, monitor.getCachedStacks().get(KEY));
        assertEquals(20, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void networkDirtyKeyResolvesAllDirectIndexedMountsWithoutFullRescan() {
        MutableStorage indexed = new MutableStorage(10);
        NonIndexedMutableStorage nonIndexed = new NonIndexedMutableStorage(7);
        NetworkStorage network = networkWith(indexed);
        network.mount(nonIndexed, StorageMountOptions.priority(0));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(17, monitor.getCachedStacks().get(KEY));
        assertEquals(1, indexed.scans);
        assertEquals(1, nonIndexed.scans);
        host.resetNotifications();

        indexed.amount = 12;
        nonIndexed.amount = 8;
        network.notifyDirtyKeyChanged(KEY);
        monitor.onTick();

        assertEquals(1, indexed.scans);
        assertEquals(1, nonIndexed.scans);
        assertEquals(20, monitor.getCachedStacks().get(KEY));
        assertEquals(20, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getPendingDirtyKeyCount());
    }

    @Test
    public void networkDirtyKeyResolvesIndexedStorageBusEdgeWithoutFullRescan() {
        MutableStorage rootStorage = new MutableStorage(10);
        MutableStorage childStorage = new MutableStorage(7);
        NetworkStorage child = networkWith(childStorage);
        LinkedNetworkBridgeStorage bridgeStorage = new LinkedNetworkBridgeStorage(child);
        NetworkStorage root = networkWith(rootStorage);
        root.mount(bridgeStorage, StorageMountOptions.builder().bridge(bridgeStorage).build());
        StorageMonitor monitor = monitorFor(root);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(17, monitor.getCachedStacks().get(KEY));
        assertEquals(1, rootStorage.scans);
        assertEquals(1, childStorage.scans);
        host.resetNotifications();

        rootStorage.amount = 12;
        childStorage.amount = 8;
        root.notifyDirtyKeyChanged(KEY);
        monitor.onTick();

        assertEquals(1, rootStorage.scans);
        assertEquals(1, childStorage.scans);
        assertEquals(20, monitor.getCachedStacks().get(KEY));
        assertEquals(20, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
    }

    @Test
    public void childStorageBusExactChangePropagatesDirtyKeyToParentWithoutFullRescan() {
        MutableStorage rootStorage = new MutableStorage(10);
        MutableStorage childStorage = new MutableStorage(7);
        NetworkStorage child = networkWith(childStorage);
        StorageBusStorage storageBus = new StorageBusStorage();
        storageBus.setConnectedStorage(NullMEStorage.INSTANCE, child);
        NetworkStorage root = networkWith(rootStorage);
        root.mount(storageBus, StorageMountOptions.builder().bridge(storageBus).build());
        StorageMonitor monitor = monitorFor(root);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(17, monitor.getCachedStacks().get(KEY));
        assertEquals(1, rootStorage.scans);
        assertEquals(1, childStorage.scans);
        host.resetNotifications();

        assertEquals(3, child.insert(KEY, 3, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, rootStorage.scans);
        assertEquals(1, childStorage.scans);
        assertEquals(20, monitor.getCachedStacks().get(KEY));
        assertEquals(20, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
    }

    @Test
    public void storageBusLinkedNetworkSwapUpdatesParentDirtyPropagation() {
        MutableStorage rootStorage = new MutableStorage(10);
        MutableStorage oldChildStorage = new MutableStorage(7);
        MutableStorage newChildStorage = new MutableStorage(11);
        NetworkStorage oldChild = networkWith(oldChildStorage);
        NetworkStorage newChild = networkWith(newChildStorage);
        StorageBusStorage storageBus = new StorageBusStorage();
        storageBus.setConnectedStorage(NullMEStorage.INSTANCE, oldChild);
        NetworkStorage root = networkWith(rootStorage);
        root.mount(storageBus, StorageMountOptions.builder().bridge(storageBus).build());
        StorageMonitor monitor = monitorFor(root);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(17, monitor.getCachedStacks().get(KEY));
        assertEquals(1, rootStorage.scans);
        assertEquals(1, oldChildStorage.scans);
        assertEquals(0, newChildStorage.scans);
        host.resetNotifications();

        storageBus.setConnectedStorage(NullMEStorage.INSTANCE, newChild);
        monitor.onTick();

        assertEquals(21, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, rootStorage.scans);
        assertEquals(1, oldChildStorage.scans);
        assertEquals(0, newChildStorage.scans);
        host.resetNotifications();

        assertEquals(3, oldChild.insert(KEY, 3, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(0, host.notifications);

        assertEquals(2, newChild.insert(KEY, 2, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(23, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, rootStorage.scans);
        assertEquals(1, oldChildStorage.scans);
        assertEquals(0, newChildStorage.scans);
    }

    @Test
    public void mountedReportingStorageDirtyKeyUpdatesNetworkWithoutFullRescan() {
        ReportingStorage reportingStorage = new ReportingStorage(10, false);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        assertEquals(1, reportingStorage.scans);
        host.resetNotifications();

        reportingStorage.setAmountAndReportDirty(15);
        monitor.onTick();

        assertEquals(1, reportingStorage.scans);
        assertEquals(15, monitor.getCachedStacks().get(KEY));
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void mountedReportingStorageExactDeltaDuringNetworkMutationIsNotDoubleCounted() {
        ReportingStorage reportingStorage = new ReportingStorage(10, true);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(15, reportingStorage.amount);
        assertEquals(15, monitor.getCachedStacks().get(KEY));
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
        assertEquals(1, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(1, monitor.getLastExactFlushChangedKeyCount());
    }

    @Test
    public void mountedStorageCanReportDifferentChangedKeyDuringNetworkMutation() {
        MultiKeyReportingStorage reportingStorage = new MultiKeyReportingStorage(10, 20);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost keyHost = watchKey(monitor, KEY);
        RecordingWatcherHost otherHost = watchKey(monitor, OTHER_KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        assertEquals(20, monitor.getCachedStacks().get(OTHER_KEY));
        keyHost.resetNotifications();
        otherHost.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(15, keyHost.lastAmount);
        assertEquals(23, otherHost.lastAmount);
        assertEquals(1, keyHost.notifications);
        assertEquals(1, otherHost.notifications);
    }

    @Test
    public void mountedReportingStorageFullDirtyWithWatchAllTriggersFullRebuild() {
        ReportingStorage reportingStorage = new ReportingStorage(10, false);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchAll(monitor);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        assertEquals(1, reportingStorage.scans);
        host.resetNotifications();

        reportingStorage.amount = 15;
        reportingStorage.reportFullDirty();
        monitor.onTick();

        assertEquals(2, reportingStorage.scans);
        assertEquals(15, monitor.getCachedStacks().get(KEY));
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(2, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getFullDirtyCount(StorageFullChangeReason.MOUNTED_STORAGE_FULL_DIRTY));
        assertEquals(StorageFullChangeReason.MOUNTED_STORAGE_FULL_DIRTY, monitor.getLastFullDirtyReason());
        assertEquals(ReportingStorage.class.getName(), monitor.getLastFullDirtySource());
    }

    @Test
    public void unmountClearsReportingStorageSink() {
        ReportingStorage reportingStorage = new ReportingStorage(10, false);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        host.resetNotifications();

        network.unmount(reportingStorage);
        monitor.onTick();

        assertEquals(0, monitor.getCachedStacks().get(KEY));
        assertEquals(1, host.notifications);
        host.resetNotifications();

        reportingStorage.setAmountAndReportDirty(15);
        monitor.onTick();

        assertEquals(0, monitor.getPendingDirtyKeyCount());
        assertEquals(0, monitor.getCachedStacks().get(KEY));
        assertEquals(0, host.notifications);
    }

    @Test
    public void exactExtractToZeroNotifiesWatchers() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(10, network.extract(KEY, 10, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(0, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(0, monitor.getCachedStacks().get(KEY));
    }

    @Test
    public void exactInsertAcrossMultipleMountsCoalescesVisibleDelta() {
        CapacityStorage first = new CapacityStorage(0, 4, false);
        CapacityStorage second = new CapacityStorage(0, 10, false);
        NetworkStorage network = networkWith(first);
        network.mount(second, StorageMountOptions.priority(0));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(9, network.insert(KEY, 9, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(4, first.amount);
        assertEquals(5, second.amount);
        assertEquals(1, first.scans);
        assertEquals(1, second.scans);
        assertEquals(9, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void exactExtractAcrossPrioritiesCoalescesVisibleDelta() {
        CapacityStorage highPriority = new CapacityStorage(4, 10, false);
        CapacityStorage lowPriority = new CapacityStorage(7, 10, false);
        NetworkStorage network = networkWith(highPriority);
        network.mount(lowPriority, StorageMountOptions.priority(-10));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(11, monitor.getCachedStacks().get(KEY));
        host.resetNotifications();

        assertEquals(9, network.extract(KEY, 9, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(2, highPriority.amount);
        assertEquals(0, lowPriority.amount);
        assertEquals(1, highPriority.scans);
        assertEquals(1, lowPriority.scans);
        assertEquals(2, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void stickyPreferredInsertReportsOnlyAcceptedVisibleDelta() {
        CapacityStorage sticky = new CapacityStorage(0, 5, true);
        CapacityStorage normal = new CapacityStorage(0, 10, false);
        NetworkStorage network = networkWith(sticky, StorageMountOptions.builder().sticky(true).build());
        network.mount(normal, StorageMountOptions.priority(0));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 8, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(5, sticky.amount);
        assertEquals(0, normal.amount);
        assertEquals(1, sticky.scans);
        assertEquals(1, normal.scans);
        assertEquals(5, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void stickyNonPreferredFallsBackAndReportsFallbackVisibleDelta() {
        CapacityStorage sticky = new CapacityStorage(0, 10, false);
        CapacityStorage normal = new CapacityStorage(0, 10, false);
        NetworkStorage network = networkWith(sticky, StorageMountOptions.builder().sticky(true).build());
        network.mount(normal, StorageMountOptions.priority(0));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(8, network.insert(KEY, 8, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(0, sticky.amount);
        assertEquals(8, normal.amount);
        assertEquals(1, sticky.scans);
        assertEquals(1, normal.scans);
        assertEquals(8, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void mixedIndexedMountsReportExactVisibleDeltaWithoutFullRebuild() {
        CapacityStorage indexed = new CapacityStorage(0, 3, true);
        NonIndexedMutableStorage nonIndexed = new NonIndexedMutableStorage(0);
        NetworkStorage network = networkWith(indexed);
        network.mount(nonIndexed, StorageMountOptions.priority(0));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(8, network.insert(KEY, 8, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(3, indexed.amount);
        assertEquals(1, indexed.scans);
        assertEquals(1, nonIndexed.scans);
        assertEquals(8, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void watchAllReceivesCoalescedFinalAmount() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchAll(monitor);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(10, network.insert(KEY, 10, Actionable.MODULATE, SOURCE));
        assertEquals(4, network.extract(KEY, 4, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(KEY, host.lastKey);
        assertEquals(16, host.lastAmount);
        assertEquals(1, host.notifications);
    }

    @Test
    public void watcherRemovalDuringNotificationDoesNotSkipRemainingWatchers() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        SelfRemovingWatcherHost removingHost = new SelfRemovingWatcherHost();
        IStackWatcher removingWatcher = monitor.createStackWatcher(removingHost);
        removingHost.setWatcher(removingWatcher);
        removingWatcher.watch(KEY);
        RecordingWatcherHost remainingHost = watchKey(monitor, KEY);

        monitor.getCachedStacks();

        assertEquals(1, removingHost.notifications);
        assertEquals(1, remainingHost.notifications);
        remainingHost.resetNotifications();

        assertEquals(1, network.insert(KEY, 1, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, removingHost.notifications);
        assertEquals(11, remainingHost.lastAmount);
        assertEquals(1, remainingHost.notifications);
    }

    @Test
    public void watcherCanReadCachedStacksDuringExactDeltaNotification() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        CachedStacksReadingWatcherHost host = new CachedStacksReadingWatcherHost(monitor);
        IStackWatcher watcher = monitor.createStackWatcher(host);
        watcher.watch(KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(15, host.lastAmount);
        assertEquals(15, host.cachedAmountDuringNotification);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void getAvailableStacksDemandFlushesPendingDeltas() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);

        monitor.getCachedStacks();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        KeyCounter available = new KeyCounter();
        monitor.getAvailableStacks(available);

        assertEquals(1, backingStorage.scans);
        assertEquals(15, available.get(KEY));
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void simulatedOperationsDoNotDirtyTheMonitor() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.SIMULATE, SOURCE));
        assertEquals(5, network.extract(KEY, 5, Actionable.SIMULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(0, host.notifications);
        assertEquals(0, monitor.getExactFlushCount());
    }

    @Test
    public void fullDirtyWithWatchAllFallsBackToOneFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchAll(monitor);

        monitor.getCachedStacks();
        host.resetNotifications();

        monitor.invalidateCache();
        assertEquals(2, network.insert(KEY, 2, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(2, backingStorage.scans);
        assertEquals(12, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(2, monitor.getFullRebuildCount());
    }

    @Test
    public void mountKeyedWatcherResolvesWatchedKeyWithoutFullRebuild() {
        MutableStorage backingStorage = new MutableStorage(10);
        MutableStorage mountedStorage = new MutableStorage(7);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        network.mount(mountedStorage, StorageMountOptions.priority(0));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(0, mountedStorage.scans);
        assertEquals(17, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void indexedStorageMutationsReportExactDeltaWithoutFullRescan() {
        NonIndexedMutableStorage backingStorage = new NonIndexedMutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(3, network.insert(KEY, 3, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(13, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void acceptedMutationWithZeroVisibleDeltaDoesNotNotifyWatchers() {
        VoidLikeStorage backingStorage = new VoidLikeStorage();
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(3, network.insert(KEY, 3, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(1, backingStorage.scans);
        assertEquals(0, host.notifications);
    }

    @Test
    public void actualCreativeCellAcceptedInsertDoesNotChangeVisibleAmount() {
        ItemStack cellStack = new ItemStack(new ItemCreativeStorageCell());
        new CellConfig(cellStack).putAEStackInSlot(0, KEY.toAEStack());
        CreativeCellInventory creativeCell = new CreativeCellInventory(cellStack);
        NetworkStorage network = networkWith(creativeCell);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);
        long creativeAmount = creativeCell.getStoredAmount(KEY);

        assertEquals(creativeAmount, monitor.getCachedStacks().get(KEY));
        host.resetNotifications();

        assertEquals(3, network.insert(KEY, 3, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(creativeAmount, monitor.getCachedStacks().get(KEY));
        assertEquals(0, host.notifications);
        assertEquals(0, monitor.getExactFlushCount());
    }

    @Test
    public void actualVoidCellAcceptedInsertDoesNotChangeVisibleAmount() {
        StorageCell voidCell = VoidCellInventory
                .getCell(new ItemStack(new ItemVoidStorageCell()), AEItemStackType.ITEM_STACK_TYPE);
        NetworkStorage network = networkWith(voidCell);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(3, network.insert(KEY, 3, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(0, monitor.getCachedStacks().get(KEY));
        assertEquals(0, host.notifications);
        assertEquals(0, monitor.getExactFlushCount());
    }

    @Test
    public void actualOverflowCellReportsOnlyStoredVisibleDelta() {
        ItemExtremeStorageCell cellItem = new ItemExtremeStorageCell("test_overflow", 100, 1, 8, 0);
        ItemStack cellStack = new ItemStack(cellItem);
        IInventory upgrades = cellItem.getUpgradesInventory(cellStack);
        upgrades.setInventorySlotContents(0, new ItemStack(new TestUpgradeModule(Upgrades.VOID_OVERFLOW)));
        StorageCell overflowCell = CellInventory.getCell(cellStack, null, AEItemStackType.ITEM_STACK_TYPE);
        NetworkStorage network = networkWith(overflowCell);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(1000, network.insert(KEY, 1000, Actionable.MODULATE, SOURCE));
        long storedAmount = ((AmountIndexedStorage) overflowCell).getStoredAmount(KEY);
        monitor.onTick();

        assertEquals(storedAmount, monitor.getCachedStacks().get(KEY));
        assertEquals(storedAmount, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void actualCellDirectInsertReportsExactDeltaThroughMountedSink() {
        ItemExtremeStorageCell cellItem = new ItemExtremeStorageCell("test_direct_sink", 100, 1, 8, 0);
        StorageCell cell = CellInventory.getCell(new ItemStack(cellItem), null, AEItemStackType.ITEM_STACK_TYPE);
        NetworkStorage network = networkWith(cell);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(5, cell.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(5, monitor.getCachedStacks().get(KEY));
        assertEquals(5, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void actualCellNetworkInsertReportedBySinkIsNotDoubleCounted() {
        ItemExtremeStorageCell cellItem = new ItemExtremeStorageCell("test_network_sink", 100, 1, 8, 0);
        StorageCell cell = CellInventory.getCell(new ItemStack(cellItem), null, AEItemStackType.ITEM_STACK_TYPE);
        NetworkStorage network = networkWith(cell);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        monitor.getCachedStacks();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, Actionable.MODULATE, SOURCE));
        monitor.onTick();

        assertEquals(5, monitor.getCachedStacks().get(KEY));
        assertEquals(5, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
        assertEquals(1, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(1, monitor.getLastExactFlushChangedKeyCount());
    }

    @Test
    public void delegatingStorageForwardsSinkAndClearsOldDelegateSink() {
        ReportingStorage oldDelegate = new ReportingStorage(10, false);
        ReportingStorage newDelegate = new ReportingStorage(7, false);
        TestDelegatingStorage delegatingStorage = new TestDelegatingStorage(oldDelegate);
        NetworkStorage network = networkWith(delegatingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        host.resetNotifications();

        delegatingStorage.swapDelegate(newDelegate);
        oldDelegate.setAmountAndReportDirty(20);
        monitor.onTick();

        assertEquals(10, monitor.getCachedStacks().get(KEY));
        assertEquals(0, host.notifications);

        newDelegate.setAmountAndReportDirty(9);
        monitor.onTick();

        assertEquals(9, monitor.getCachedStacks().get(KEY));
        assertEquals(9, host.lastAmount);
        assertEquals(1, host.notifications);
    }

    private static NetworkStorage networkWith(ObservableStorage storage) {
        return networkWith(storage, StorageMountOptions.priority(0));
    }

    private static NetworkStorage networkWith(ObservableStorage storage, StorageMountOptions options) {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        network.mount(storage, options);
        return network;
    }

    private static StorageMonitor monitorFor(NetworkStorage network) {
        StorageMonitor monitor = new StorageMonitor(network);
        network.addChangeListener(monitor);
        return monitor;
    }

    private static RecordingWatcherHost watchKey(StorageMonitor monitor, AEKey key) {
        RecordingWatcherHost host = new RecordingWatcherHost();
        IStackWatcher watcher = monitor.createStackWatcher(host);
        watcher.watch(key);
        return host;
    }

    private static RecordingWatcherHost watchAll(StorageMonitor monitor) {
        RecordingWatcherHost host = new RecordingWatcherHost();
        IStackWatcher watcher = monitor.createStackWatcher(host);
        watcher.watchAll(true);
        return host;
    }

    private static final class MutableStorage implements MEStorage, ObservableStorage {

        private long amount;
        private int scans;
        private @Nullable StorageChangeSink sink;

        private MutableStorage(long amount) {
            this.amount = amount;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            if (mode == Actionable.MODULATE) {
                this.amount += amount;
                if (this.sink != null) {
                    this.sink.recordExactDelta(what, amount);
                }
            }
            return amount;
        }

        @Override
        public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            long extracted = Math.min(this.amount, amount);
            if (mode == Actionable.MODULATE) {
                this.amount -= extracted;
                if (this.sink != null) {
                    this.sink.recordExactDelta(what, -extracted);
                }
            }
            return extracted;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            this.scans++;
            if (this.amount > 0) {
                out.add(KEY, this.amount);
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Mutable Storage");
        }
    }

    private static final class CapacityStorage implements MEStorage, ObservableStorage {

        private long amount;
        private final long capacity;
        private final boolean preferred;
        private int scans;
        private @Nullable StorageChangeSink sink;

        private CapacityStorage(long amount, long capacity, boolean preferred) {
            this.amount = amount;
            this.capacity = capacity;
            this.preferred = preferred;
        }

        @Override
        public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
            return KEY.equals(what) && this.preferred;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            long inserted = Math.min(amount, this.capacity - this.amount);
            if (mode == Actionable.MODULATE) {
                this.amount += inserted;
                if (this.sink != null) {
                    this.sink.recordExactDelta(what, inserted);
                }
            }
            return inserted;
        }

        @Override
        public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            long extracted = Math.min(this.amount, amount);
            if (mode == Actionable.MODULATE) {
                this.amount -= extracted;
                if (this.sink != null) {
                    this.sink.recordExactDelta(what, -extracted);
                }
            }
            return extracted;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            this.scans++;
            if (this.amount > 0) {
                out.add(KEY, this.amount);
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Capacity Storage");
        }
    }

    private static final class NonIndexedMutableStorage implements ObservableStorage {

        private long amount;
        private int scans;
        private @Nullable StorageChangeSink sink;

        private NonIndexedMutableStorage(long amount) {
            this.amount = amount;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            if (mode == Actionable.MODULATE) {
                this.amount += amount;
                if (this.sink != null) {
                    this.sink.recordDirtyKey(what);
                }
            }
            return amount;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            this.scans++;
            if (this.amount > 0) {
                out.add(KEY, this.amount);
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Non Indexed Mutable Storage");
        }
    }

    private static final class ReportingStorage implements MEStorage, ObservableStorage {

        private long amount;
        private final boolean reportExactDeltaDuringMutation;
        private int scans;
        private @Nullable StorageChangeSink sink;

        private ReportingStorage(long amount, boolean reportExactDeltaDuringMutation) {
            this.amount = amount;
            this.reportExactDeltaDuringMutation = reportExactDeltaDuringMutation;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            if (mode == Actionable.MODULATE) {
                this.amount += amount;
                if (this.reportExactDeltaDuringMutation && this.sink != null) {
                    this.sink.recordExactDelta(what, amount);
                }
            }
            return amount;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            this.scans++;
            if (this.amount > 0) {
                out.add(KEY, this.amount);
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Reporting Storage");
        }

        private void setAmountAndReportDirty(long amount) {
            this.amount = amount;
            if (this.sink != null) {
                this.sink.recordDirtyKey(KEY);
            }
        }

        private void reportFullDirty() {
            if (this.sink != null) {
                this.sink.recordFullDirty();
            }
        }
    }

    private static final class MultiKeyReportingStorage implements MEStorage, ObservableStorage {

        private long keyAmount;
        private long otherAmount;
        private @Nullable StorageChangeSink sink;

        private MultiKeyReportingStorage(long keyAmount, long otherAmount) {
            this.keyAmount = keyAmount;
            this.otherAmount = otherAmount;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            if (KEY.equals(key)) {
                return this.keyAmount;
            }
            if (OTHER_KEY.equals(key)) {
                return this.otherAmount;
            }
            return 0;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            if (mode == Actionable.MODULATE) {
                this.keyAmount += amount;
                this.otherAmount += 3;
                if (this.sink != null) {
                    this.sink.recordExactDelta(KEY, amount);
                    this.sink.recordExactDelta(OTHER_KEY, 3);
                }
            }
            return amount;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            if (this.keyAmount > 0) {
                out.add(KEY, this.keyAmount);
            }
            if (this.otherAmount > 0) {
                out.add(OTHER_KEY, this.otherAmount);
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Multi Key Reporting Storage");
        }
    }

    private static final class TestDelegatingStorage extends DelegatingMEStorage {

        private TestDelegatingStorage(AmountIndexedStorage delegate) {
            super(delegate);
        }

        private void swapDelegate(AmountIndexedStorage delegate) {
            this.setDelegate(delegate);
        }
    }

    private static final class VoidLikeStorage implements MEStorage, ObservableStorage {

        private int scans;
        private @Nullable StorageChangeSink sink;

        @Override
        public long getStoredAmount(AEKey key) {
            return 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            long inserted = KEY.equals(what) ? amount : 0;
            if (mode == Actionable.MODULATE && inserted > 0 && this.sink != null) {
                this.sink.recordDirtyKey(what);
            }
            return inserted;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            this.scans++;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Void Like Storage");
        }
    }

    private static final class LinkedNetworkBridgeStorage implements ObservableStorage, NetworkBridge {

        private final NetworkStorage linkedNetwork;
        private @Nullable StorageChangeSink sink;

        private LinkedNetworkBridgeStorage(NetworkStorage linkedNetwork) {
            this.linkedNetwork = linkedNetwork;
        }

        @Override
        public NetworkStorage getLinkedNetwork() {
            return this.linkedNetwork;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return this.linkedNetwork.getStoredAmount(key);
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Linked Network Bridge Storage");
        }
    }

    private static final class TestUpgradeModule extends Item implements IUpgradeModule {

        private final Upgrades type;

        private TestUpgradeModule(Upgrades type) {
            this.type = type;
        }

        @Override
        public Upgrades getType(ItemStack itemstack) {
            return this.type;
        }
    }

    private static final class SelfRemovingWatcherHost implements IStackWatcherHost {

        private @Nullable IStackWatcher watcher;
        private int notifications;

        private void setWatcher(IStackWatcher watcher) {
            this.watcher = watcher;
        }

        @Override
        public void updateWatcher(IStackWatcher newWatcher) {}

        @Override
        public void onStackChange(AEKey what, long amount) {
            this.notifications++;
            IStackWatcher currentWatcher = this.watcher;
            if (currentWatcher != null) {
                currentWatcher.clear();
                this.watcher = null;
            }
        }
    }

    private static final class RecordingWatcherHost implements IStackWatcherHost {

        private @Nullable AEKey lastKey;
        private final Set<AEKey> notifiedKeys = new HashSet<>();
        private long lastAmount = -1;
        private int notifications;

        @Override
        public void updateWatcher(IStackWatcher newWatcher) {}

        @Override
        public void onStackChange(AEKey what, long amount) {
            this.lastKey = what;
            this.notifiedKeys.add(what);
            this.lastAmount = amount;
            this.notifications++;
        }

        private void resetNotifications() {
            this.notifications = 0;
            this.notifiedKeys.clear();
        }
    }

    private static final class RecordingAmountWatcherHost implements IStorageAmountWatcherHost {

        private long lastAmount = -1;
        private int notifications;

        @Override
        public void updateWatcher(IStorageAmountWatcher newWatcher) {}

        @Override
        public void onAmountChange(long amount) {
            this.lastAmount = amount;
            this.notifications++;
        }

        private void resetNotifications() {
            this.notifications = 0;
        }
    }

    private static final class CachedStacksReadingWatcherHost implements IStackWatcherHost {

        private final StorageMonitor monitor;
        private long lastAmount = -1;
        private long cachedAmountDuringNotification = -1;
        private int notifications;

        private CachedStacksReadingWatcherHost(StorageMonitor monitor) {
            this.monitor = monitor;
        }

        @Override
        public void updateWatcher(IStackWatcher newWatcher) {}

        @Override
        public void onStackChange(AEKey what, long amount) {
            this.lastAmount = amount;
            this.cachedAmountDuringNotification = this.monitor.getCachedStacks().get(what);
            this.notifications++;
        }

        private void resetNotifications() {
            this.notifications = 0;
        }
    }
}
