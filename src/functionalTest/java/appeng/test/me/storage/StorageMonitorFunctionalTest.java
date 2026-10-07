package appeng.test.me.storage;

import static appeng.test.me.storage.MonitorTestSupport.snapshot;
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
import appeng.api.storage.DelegatingMountableStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageCell;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.StorageFullChangeReason;
import appeng.api.storage.StorageMountOptions;
import appeng.items.contents.CellConfig;
import appeng.items.storage.ItemCreativeStorageCell;
import appeng.items.storage.ItemExtremeStorageCell;
import appeng.items.storage.ItemVoidStorageCell;
import appeng.me.storage.CellInventory;
import appeng.me.storage.CreativeCellInventory;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageMonitor;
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

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        assertEquals(1, backingStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(10, host.lastAmount);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(10, network.insert(KEY, 10, SOURCE));
        assertEquals(4, network.extract(KEY, 4, SOURCE));
        assertEquals(1, network.insert(KEY, 1, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(17, host.lastAmount);
        assertEquals(1, host.notifications);
    }

    @Test
    public void cancelledExactDeltasDoNotNotifyAndAllowTheNextUpdate() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingWatcherHost host = watchKey(monitor, KEY);
        RecordingAmountWatcherHost amountHost = new RecordingAmountWatcherHost();
        monitor.createAmountWatcher(amountHost).watchExactAmount(KEY);
        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();
        amountHost.resetNotifications();

        monitor.onExactChange(KEY, 5);
        monitor.onExactChange(KEY, -5);
        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(10, monitor.readAmount(KEY));
        assertEquals(0, host.notifications);
        assertEquals(0, amountHost.notifications);
        assertEquals(0, monitor.getPendingExactDeltaKeyCount());
        assertEquals(1, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(0, monitor.getLastExactFlushChangedKeyCount());

        backingStorage.amount = 12;
        monitor.onExactChange(KEY, 2);
        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(12, monitor.readAmount(KEY));
        assertEquals(12, host.lastAmount);
        assertEquals(12, amountHost.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, amountHost.notifications);
        assertEquals(1, backingStorage.scans);
    }

    @Test
    public void fullInvalidationDuringDirtyKeyReadRebuildsTheCompleteIndex() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor[] monitor = new StorageMonitor[1];
        boolean[] invalidateOnRead = { false };
        monitor[0] = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage) {

            @Override
            public long readAmount(AEKey key) {
                if (invalidateOnRead[0]) {
                    invalidateOnRead[0] = false;
                    monitor[0].onFullChange();
                }
                return super.readAmount(key);
            }
        });
        snapshot(monitor[0]);

        backingStorage.amount = 20;
        monitor[0].onDirtyKey(KEY);
        invalidateOnRead[0] = true;

        assertEquals(20, snapshot(monitor[0]).getAmount(KEY));
        assertEquals(2, backingStorage.scans);
        assertEquals(2, monitor[0].getFullRebuildCount());
        assertEquals(0, monitor[0].getPendingDirtyKeyCount());
    }

    @Test
    public void exactChangeRecordedDuringRebuildSurvivesUntilTheNextRead() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor[] monitor = new StorageMonitor[1];
        boolean[] changeAfterVisit = { false };
        monitor[0] = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage) {

            @Override
            public void visitAmounts(appeng.api.storage.AmountVisitor sink) {
                super.visitAmounts(sink);
                if (changeAfterVisit[0]) {
                    changeAfterVisit[0] = false;
                    backingStorage.amount = 20;
                    monitor[0].onExactChange(KEY, 10);
                }
            }
        });
        snapshot(monitor[0]);
        monitor[0].invalidateCache();
        changeAfterVisit[0] = true;

        assertEquals(10, snapshot(monitor[0]).getAmount(KEY));
        assertEquals(1, monitor[0].getPendingExactDeltaKeyCount());
        assertEquals(20, monitor[0].readAmount(KEY));
        assertEquals(0, monitor[0].getPendingExactDeltaKeyCount());
        assertEquals(2, backingStorage.scans);
    }

    @Test
    public void watchedIdleTicksDoNotRescanStorage() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        appeng.me.storage.StorageUpdateCoordinator.publish();

        appeng.me.storage.StorageUpdateCoordinator.publish();

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(0, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getFullDirtyCount(StorageFullChangeReason.INITIAL_CACHE));
        assertEquals(StorageFullChangeReason.INITIAL_CACHE, monitor.getLastFullDirtyReason());
        assertEquals(0, monitor.getExactFlushCount());
    }

    @Test
    public void singleWatcherCanWatchMultipleStackKeys() {
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(new MutableStorage(0)));
        RecordingWatcherHost host = new RecordingWatcherHost();
        IStackWatcher watcher = monitor.createStackWatcher(host);
        watcher.watch(KEY);
        watcher.watch(OTHER_KEY);

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        monitor.onExactChange(KEY, 2);
        monitor.onExactChange(OTHER_KEY, 3);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(2, host.notifications);
        assertEquals(true, host.notifiedKeys.contains(KEY));
        assertEquals(true, host.notifiedKeys.contains(OTHER_KEY));
    }

    @Test
    public void unwatchRemovesOnlyThatKeySubscription() {
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(new MutableStorage(0)));
        RecordingWatcherHost host = new RecordingWatcherHost();
        IStackWatcher watcher = monitor.createStackWatcher(host);
        watcher.watch(KEY);
        watcher.watch(OTHER_KEY);
        watcher.unwatch(OTHER_KEY);

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        monitor.onExactChange(KEY, 2);
        monitor.onExactChange(OTHER_KEY, 3);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, host.notifications);
        assertEquals(true, host.notifiedKeys.contains(KEY));
        assertEquals(false, host.notifiedKeys.contains(OTHER_KEY));
    }

    @Test
    public void fullDirtyKeyedWatcherInitialTickResolvesIndexedStorageWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingWatcherHost host = watchKey(monitor, KEY);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(0, backingStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(0, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());

        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(0, backingStorage.scans);
        assertEquals(0, host.notifications);
        assertEquals(0, monitor.getFullRebuildCount());
    }

    @Test
    public void fullDirtyKeyedWatcherDemandReadStillBuildsCompleteList() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingWatcherHost host = watchKey(monitor, KEY);

        appeng.me.storage.StorageUpdateCoordinator.publish();
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(10, snapshot(monitor).getAmount(KEY));

        assertEquals(1, backingStorage.scans);
        assertEquals(0, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastFullRebuildKeyCount());
    }

    @Test
    public void fullDirtyExactAmountDemandReadResolvesOnlyRequestedKey() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));

        assertEquals(10, monitor.readAmount(KEY));

        assertEquals(0, backingStorage.scans);
        assertEquals(0, monitor.getFullRebuildCount());
    }

    @Test
    public void fullDirtyKeyedWatcherOnIndexedStorageResolvesWatchedKey() {
        NonIndexedMutableStorage backingStorage = new NonIndexedMutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingWatcherHost host = watchKey(monitor, KEY);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(0, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(0, monitor.getFullRebuildCount());
    }

    @Test
    public void fullDirtyExactAmountWatcherResolvesIndexedStorageWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingAmountWatcherHost host = new RecordingAmountWatcherHost();
        IStorageAmountWatcher watcher = monitor.createAmountWatcher(host);
        watcher.watchExactAmount(KEY);

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getExactFlushCount());
    }

    @Test
    public void fullDirtyAmountWatcherRebuildsCompleteIndex() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingAmountWatcherHost host = new RecordingAmountWatcherHost();
        IStorageAmountWatcher watcher = monitor.createAmountWatcher(host);
        watcher.watchTypeAmount(new appeng.util.AEStackTypeFilter(), Long.MAX_VALUE);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getWatchAllWatcherCount());

        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();
        backingStorage.amount = 12;
        monitor.invalidateCache();

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(2, backingStorage.scans);
        assertEquals(12, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(2, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getWatchAllWatcherCount());
    }

    @Test
    public void amountSubscriptionOverwriteRemovesOldAggregateWatch() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingAmountWatcherHost host = new RecordingAmountWatcherHost();
        IStorageAmountWatcher watcher = monitor.createAmountWatcher(host);
        watcher.watchTypeAmount(new appeng.util.AEStackTypeFilter(), Long.MAX_VALUE);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());

        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();
        watcher.watchExactAmount(KEY);
        backingStorage.amount = 12;
        monitor.invalidateCache();

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(12, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void fullDirtyExactChangeReprobesWatchedKeyWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingWatcherHost host = watchKey(monitor, KEY);

        backingStorage.amount = 12;
        monitor.onExactChange(KEY, 2);

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));

        assertEquals(0, monitor.getPendingExactDeltaKeyCount());
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertEquals(1, monitor.getPendingExactDeltaKeyCount());

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));
        assertEquals(5, network.extract(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(0, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(0, monitor.getLastExactFlushChangedKeyCount());
        assertEquals(0, monitor.getExactFlushCount());
        assertEquals(0, host.notifications);
    }

    @Test
    public void monitorStatisticsTrackFullRebuildKeyCount() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        watchAll(monitor);

        assertEquals(10, snapshot(monitor).getAmount(KEY));

        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastFullRebuildKeyCount());

        assertEquals(10, network.extract(KEY, 10, SOURCE));
        monitor.invalidateCache();

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(2, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getLastFullRebuildKeyCount());
        assertEquals(0, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(0, monitor.getLastExactFlushChangedKeyCount());
    }

    @Test
    public void dirtyKeyResolvesIndexedStorageWithoutFullRescan() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        assertEquals(1, backingStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        backingStorage.amount = 15;
        monitor.onDirtyKey(KEY);

        assertEquals(1, monitor.getPendingDirtyKeyCount());
        assertEquals(0, monitor.getPendingExactDeltaKeyCount());

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(15, snapshot(monitor).getAmount(KEY));
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getLastDirtyKeyFlushPendingKeyCount());
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void dirtyKeySupersedesPendingExactDeltaForSameKey() {
        MutableStorage backingStorage = new MutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingWatcherHost host = watchKey(monitor, KEY);

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        backingStorage.amount = 20;
        monitor.onExactChange(KEY, 5);
        monitor.onDirtyKey(KEY);

        assertEquals(0, monitor.getPendingExactDeltaKeyCount());
        assertEquals(1, monitor.getPendingDirtyKeyCount());

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(20, snapshot(monitor).getAmount(KEY));
        assertEquals(20, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getLastDirtyKeyFlushChangedKeyCount());
        assertEquals(0, monitor.getExactFlushCount());
    }

    @Test
    public void dirtyKeyOnIndexedStorageResolvesWithoutFullRebuild() {
        NonIndexedMutableStorage backingStorage = new NonIndexedMutableStorage(10);
        StorageMonitor monitor = new StorageMonitor(new MonitorTestSupport.ReadOnlyNetwork(backingStorage));
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        assertEquals(1, backingStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        backingStorage.amount = 14;
        monitor.onDirtyKey(KEY);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(14, snapshot(monitor).getAmount(KEY));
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

        assertEquals(17, snapshot(monitor).getAmount(KEY));
        assertEquals(1, first.scans);
        assertEquals(1, second.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        first.amount = 12;
        second.amount = 8;
        network.notifyDirtyKeyChanged(KEY);

        assertEquals(1, monitor.getPendingDirtyKeyCount());

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, first.scans);
        assertEquals(1, second.scans);
        assertEquals(20, snapshot(monitor).getAmount(KEY));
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

        assertEquals(17, snapshot(monitor).getAmount(KEY));
        assertEquals(1, indexed.scans);
        assertEquals(1, nonIndexed.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        indexed.amount = 12;
        nonIndexed.amount = 8;
        network.notifyDirtyKeyChanged(KEY);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, indexed.scans);
        assertEquals(1, nonIndexed.scans);
        assertEquals(20, snapshot(monitor).getAmount(KEY));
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
        LinkedStorageConnection bridgeStorage = new LinkedStorageConnection(child);
        NetworkStorage root = networkWith(rootStorage);
        root.mount(bridgeStorage, StorageMountOptions.builder().build());
        StorageMonitor monitor = monitorFor(root);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(17, snapshot(monitor).getAmount(KEY));
        assertEquals(1, rootStorage.scans);
        assertEquals(1, childStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        rootStorage.amount = 12;
        childStorage.amount = 8;
        root.notifyDirtyKeyChanged(KEY);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, rootStorage.scans);
        assertEquals(1, childStorage.scans);
        assertEquals(20, snapshot(monitor).getAmount(KEY));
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
        storageBus.setConnectedStorage(child.getStorageAccess());
        NetworkStorage root = networkWith(rootStorage);
        root.mount(storageBus, StorageMountOptions.builder().build());
        StorageMonitor monitor = monitorFor(root);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(17, snapshot(monitor).getAmount(KEY));
        assertEquals(1, rootStorage.scans);
        assertEquals(1, childStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(3, child.insert(KEY, 3, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, rootStorage.scans);
        assertEquals(1, childStorage.scans);
        assertEquals(20, snapshot(monitor).getAmount(KEY));
        assertEquals(20, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(1, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(1, monitor.getLastExactFlushChangedKeyCount());
    }

    @Test
    public void storageBusLinkedNetworkSwapUpdatesParentDirtyPropagation() {
        MutableStorage rootStorage = new MutableStorage(10);
        MutableStorage oldChildStorage = new MutableStorage(7);
        MutableStorage newChildStorage = new MutableStorage(11);
        NetworkStorage oldChild = networkWith(oldChildStorage);
        NetworkStorage newChild = networkWith(newChildStorage);
        StorageBusStorage storageBus = new StorageBusStorage();
        storageBus.setConnectedStorage(oldChild.getStorageAccess());
        NetworkStorage root = networkWith(rootStorage);
        root.mount(storageBus, StorageMountOptions.builder().build());
        StorageMonitor monitor = monitorFor(root);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(17, snapshot(monitor).getAmount(KEY));
        assertEquals(1, rootStorage.scans);
        assertEquals(1, oldChildStorage.scans);
        assertEquals(0, newChildStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        storageBus.setConnectedStorage(newChild.getStorageAccess());

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(21, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, rootStorage.scans);
        assertEquals(1, oldChildStorage.scans);
        assertEquals(1, newChildStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(3, oldChild.insert(KEY, 3, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(0, host.notifications);

        assertEquals(2, newChild.insert(KEY, 2, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(23, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, rootStorage.scans);
        assertEquals(1, oldChildStorage.scans);
        assertEquals(1, newChildStorage.scans);
    }

    @Test
    public void mountedReportingStorageDirtyKeyUpdatesNetworkWithoutFullRescan() {
        ReportingStorage reportingStorage = new ReportingStorage(10, false);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        assertEquals(1, reportingStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        reportingStorage.setAmountAndReportDirty(15);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, reportingStorage.scans);
        assertEquals(15, snapshot(monitor).getAmount(KEY));
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getLastExactFlushPendingKeyCount());
        assertEquals(1, monitor.getLastExactFlushChangedKeyCount());
        assertEquals(1, monitor.getFullRebuildCount());
    }

    @Test
    public void mountedReportingStorageExactDeltaDuringNetworkMutationIsNotDoubleCounted() {
        ReportingStorage reportingStorage = new ReportingStorage(10, true);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(15, reportingStorage.amount);
        assertEquals(15, snapshot(monitor).getAmount(KEY));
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

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        assertEquals(20, snapshot(monitor).getAmount(OTHER_KEY));
        keyHost.resetNotifications();
        otherHost.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(15, keyHost.lastAmount);
        assertEquals(23, otherHost.lastAmount);
        assertEquals(1, keyHost.notifications);
        assertEquals(1, otherHost.notifications);
    }

    @Test
    public void mountedReportingStorageFullDirtyWithWatchAllAppliesDiffWithoutFullRebuild() {
        ReportingStorage reportingStorage = new ReportingStorage(10, false);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchAll(monitor);

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        assertEquals(1, reportingStorage.scans);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        reportingStorage.amount = 15;
        reportingStorage.reportFullDirty();

        appeng.me.storage.StorageUpdateCoordinator.publish();

        // The local mount is rescanned once and its diff reaches the monitor as an exact change.
        assertEquals(2, reportingStorage.scans);
        assertEquals(15, snapshot(monitor).getAmount(KEY));
        assertEquals(15, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getFullDirtyCount(StorageFullChangeReason.MOUNTED_STORAGE_FULL_DIRTY));
    }

    @Test
    public void localMountAndUnmountWithWatchAllApplyDiffWithoutFullRebuild() {
        MutableStorage backingStorage = new MutableStorage(10);
        MutableStorage mountedStorage = new MutableStorage(7);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchAll(monitor);

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        network.mount(mountedStorage, StorageMountOptions.priority(0));
        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(17, snapshot(monitor).getAmount(KEY));
        assertEquals(17, host.lastAmount);
        assertEquals(1, host.notifications);

        host.resetNotifications();
        network.unmount(mountedStorage);
        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        assertEquals(10, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(1, backingStorage.scans);
        assertEquals(1, mountedStorage.scans);
        assertEquals(1, monitor.getFullRebuildCount());
        assertEquals(0, monitor.getFullDirtyCount(StorageFullChangeReason.MOUNT_CHANGED));
        assertEquals(0, monitor.getFullDirtyCount(StorageFullChangeReason.UNMOUNT_CHANGED));
    }

    @Test
    public void unmountClearsReportingStorageSink() {
        ReportingStorage reportingStorage = new ReportingStorage(10, false);
        NetworkStorage network = networkWith(reportingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        network.unmount(reportingStorage);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(0, snapshot(monitor).getAmount(KEY));
        assertEquals(1, host.notifications);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        reportingStorage.setAmountAndReportDirty(15);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(0, monitor.getPendingDirtyKeyCount());
        assertEquals(0, snapshot(monitor).getAmount(KEY));
        assertEquals(0, host.notifications);
    }

    @Test
    public void exactExtractToZeroNotifiesWatchers() {
        MutableStorage backingStorage = new MutableStorage(10);
        NetworkStorage network = networkWith(backingStorage);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(10, network.extract(KEY, 10, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(0, host.lastAmount);
        assertEquals(1, host.notifications);
        assertEquals(0, snapshot(monitor).getAmount(KEY));
    }

    @Test
    public void exactInsertAcrossMultipleMountsCoalescesVisibleDelta() {
        CapacityStorage first = new CapacityStorage(0, 4, false);
        CapacityStorage second = new CapacityStorage(0, 10, false);
        NetworkStorage network = networkWith(first);
        network.mount(second, StorageMountOptions.priority(0));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(9, network.insert(KEY, 9, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        assertEquals(11, snapshot(monitor).getAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(9, network.extract(KEY, 9, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 8, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(8, network.insert(KEY, 8, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(8, network.insert(KEY, 8, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(10, network.insert(KEY, 10, SOURCE));
        assertEquals(4, network.extract(KEY, 4, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);

        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(1, removingHost.notifications);
        assertEquals(1, remainingHost.notifications);
        remainingHost.resetNotifications();

        assertEquals(1, network.insert(KEY, 1, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);

        assertEquals(5, network.insert(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        KeyCounter available = new KeyCounter();
        snapshot(monitor).visitAmounts(available::add);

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.simulateInsert(KEY, 5, SOURCE));
        assertEquals(5, network.simulateExtract(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        monitor.invalidateCache();
        assertEquals(2, network.insert(KEY, 2, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        network.mount(mountedStorage, StorageMountOptions.priority(0));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(1, backingStorage.scans);
        assertEquals(1, mountedStorage.scans);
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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(3, network.insert(KEY, 3, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(3, network.insert(KEY, 3, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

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
        long creativeAmount = creativeCell.readAmount(KEY);

        assertEquals(creativeAmount, snapshot(monitor).getAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(3, network.insert(KEY, 3, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(creativeAmount, snapshot(monitor).getAmount(KEY));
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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(3, network.insert(KEY, 3, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(0, snapshot(monitor).getAmount(KEY));
        assertEquals(0, host.notifications);
        assertEquals(0, monitor.getExactFlushCount());
    }

    @Test
    public void actualOverflowCellReportsOnlyStoredVisibleDelta() {
        ItemExtremeStorageCell cellItem = new ItemExtremeStorageCell("test_overflow", 100, 1, 8, 0);
        ItemStack cellStack = new ItemStack(cellItem);
        IInventory upgrades = cellItem.getUpgradesInventory(cellStack);
        upgrades.setInventorySlotContents(
                0,
                appeng.api.AEApi.instance().definitions().materials().cardVoidOverflow().maybeStack(1).get());
        StorageCell overflowCell = CellInventory.getCell(cellStack, null, AEItemStackType.ITEM_STACK_TYPE);
        NetworkStorage network = networkWith(overflowCell);
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchKey(monitor, KEY);

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(1000, network.insert(KEY, 1000, SOURCE));
        long storedAmount = ((MEStorage) overflowCell).readAmount(KEY);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(storedAmount, snapshot(monitor).getAmount(KEY));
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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, cell.insert(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(5, snapshot(monitor).getAmount(KEY));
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

        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(5, snapshot(monitor).getAmount(KEY));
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

        assertEquals(10, snapshot(monitor).getAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        delegatingStorage.swapDelegate(newDelegate);
        oldDelegate.setAmountAndReportDirty(20);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(7, snapshot(monitor).getAmount(KEY));
        assertEquals(1, host.notifications);
        host.resetNotifications();

        newDelegate.setAmountAndReportDirty(9);

        appeng.me.storage.StorageUpdateCoordinator.publish();

        assertEquals(9, snapshot(monitor).getAmount(KEY));
        assertEquals(9, host.lastAmount);
        assertEquals(1, host.notifications);
    }

    @Test
    public void publicationRetainsZeroAndReturnToOriginalAmountAfterIntermediateReads() {
        NetworkStorage network = networkWith(new MutableStorage(10));
        StorageMonitor monitor = monitorFor(network);
        RecordingWatcherHost host = watchAll(monitor);
        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        host.resetNotifications();

        assertEquals(5, network.insert(KEY, 5, SOURCE));
        assertEquals(15, monitor.readAmount(KEY));
        assertEquals(5, network.extract(KEY, 5, SOURCE));
        assertEquals(10, monitor.readAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(1, host.notifications);
        assertEquals(10, host.lastAmount);
        host.resetNotifications();

        assertEquals(1, network.insert(KEY, 1, SOURCE));
        assertEquals(11, monitor.readAmount(KEY));
        assertEquals(11, network.extract(KEY, 11, SOURCE));
        assertEquals(0, monitor.readAmount(KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(1, host.notifications);
        assertEquals(0, host.lastAmount);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(1, host.notifications);
    }

    @Test
    public void publicationKeepsFirstChangeOrderAndFreezesEachKeysFinalAmount() {
        NetworkStorage network = networkWith(new MultiKeyReportingStorage(10, 20));
        StorageMonitor monitor = monitorFor(network);
        java.util.List<AEKey> keys = new java.util.ArrayList<>();
        java.util.List<Long> amounts = new java.util.ArrayList<>();
        monitor.createStackWatcher(new IStackWatcherHost() {

            @Override
            public void updateWatcher(IStackWatcher watcher) {}

            @Override
            public void onStackChange(AEKey key, long amount) {
                keys.add(key);
                amounts.add(amount);
            }
        }).watchAll(true);
        snapshot(monitor);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        keys.clear();
        amounts.clear();

        assertEquals(1, network.insert(KEY, 1, SOURCE));
        assertEquals(23, monitor.readAmount(OTHER_KEY));
        assertEquals(11, monitor.readAmount(KEY));
        assertEquals(2, network.insert(KEY, 2, SOURCE));
        assertEquals(13, monitor.readAmount(KEY));
        assertEquals(26, monitor.readAmount(OTHER_KEY));
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(java.util.Arrays.asList(OTHER_KEY, KEY), keys);
        assertEquals(java.util.Arrays.asList(26L, 13L), amounts);
    }

    @Test
    public void idleMonitorStopsPreparingAfterPendingWorkIsDrained() {
        NetworkStorage network = networkWith(new MutableStorage(10));
        int[] preparations = { 0 };
        StorageMonitor monitor = new StorageMonitor(network) {

            @Override
            public void preparePublication() {
                preparations[0]++;
                super.preparePublication();
            }
        };

        watchKey(monitor, KEY);
        for (int i = 0; i < 3; i++) appeng.me.storage.StorageUpdateCoordinator.publish();
        int settled = preparations[0];
        for (int i = 0; i < 100; i++) appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(settled, preparations[0]);
    }

    @Test
    public void callbackMutationIsPublishedOnTheNextPublicationWithoutTickReservation() {
        NetworkStorage network = networkWith(new MutableStorage(10));
        StorageMonitor monitor = monitorFor(network);
        java.util.List<Long> amounts = new java.util.ArrayList<>();
        monitor.createStackWatcher(new IStackWatcherHost() {

            @Override
            public void updateWatcher(IStackWatcher watcher) {}

            @Override
            public void onStackChange(AEKey key, long amount) {
                amounts.add(amount);
                if (amount == 11) network.insert(KEY, 1, SOURCE);
            }
        }).watch(KEY);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        amounts.clear();
        network.insert(KEY, 1, SOURCE);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(java.util.Arrays.asList(11L), amounts);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(java.util.Arrays.asList(11L, 12L), amounts);
    }

    @Test
    public void reservationCreatedByAnotherMonitorsPreparationIsRetained() {
        StorageMonitor[] pair = new StorageMonitor[2];
        int[] prepared = { 0, 0 };
        boolean[] trigger = { false };
        for (int i = 0; i < 2; i++) {
            final int own = i;
            pair[i] = new StorageMonitor(new NetworkStorage(new MockGrid())) {

                @Override
                public void preparePublication() {
                    prepared[own]++;
                    super.preparePublication();
                    if (trigger[0] && prepared[1 - own] > 0) {
                        trigger[0] = false;
                        appeng.me.storage.StorageUpdateCoordinator.schedulePublication(pair[1 - own]);
                    }
                }
            };
        }
        // Both orders of the identity set are valid: the second preparation reserves the first again.
        trigger[0] = true;
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(2, prepared[0] + prepared[1]);
        appeng.me.storage.StorageUpdateCoordinator.publish();
        assertEquals(3, prepared[0] + prepared[1]);
    }

    private static NetworkStorage networkWith(MountableStorage storage) {
        return networkWith(storage, StorageMountOptions.priority(0));
    }

    private static NetworkStorage networkWith(MountableStorage storage, StorageMountOptions options) {
        NetworkStorage network = new NetworkStorage(new MockGrid());
        network.mount(storage, options);
        return network;
    }

    private static StorageMonitor monitorFor(NetworkStorage network) {
        StorageMonitor monitor = new StorageMonitor(network);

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

    private static final class MutableStorage implements MEStorage, MountableStorage {

        private long amount;
        private int scans;
        private @Nullable StorageChangeSink sink;

        private MutableStorage(long amount) {
            this.amount = amount;
        }

        @Override
        public long readAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long insert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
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
        public long extract(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateExtract(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long extractInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            long extracted = Math.min(this.amount, amount);
            if (mode == Actionable.MODULATE) {
                this.amount -= extracted;
                if (this.sink != null) {
                    this.sink.recordDirtyKey(what);
                }
            }
            return extracted;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.scans++;
            if (this.amount > 0) {
                if (!out.visit(KEY, this.amount)) return;
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Mutable Storage");
        }
    }

    private static final class CapacityStorage implements MEStorage, MountableStorage {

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
        public long readAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long insert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            long inserted = Math.min(amount, this.capacity - this.amount);
            if (mode == Actionable.MODULATE) {
                this.amount += inserted;
                if (this.sink != null) {
                    this.sink.recordDirtyKey(what);
                }
            }
            return inserted;
        }

        @Override
        public long extract(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateExtract(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long extractInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            long extracted = Math.min(this.amount, amount);
            if (mode == Actionable.MODULATE) {
                this.amount -= extracted;
                if (this.sink != null) {
                    this.sink.recordDirtyKey(what);
                }
            }
            return extracted;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.scans++;
            if (this.amount > 0) {
                if (!out.visit(KEY, this.amount)) return;
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Capacity Storage");
        }
    }

    private static final class NonIndexedMutableStorage implements MountableStorage {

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

        private long amount;
        private int scans;
        private @Nullable StorageChangeSink sink;

        private NonIndexedMutableStorage(long amount) {
            this.amount = amount;
        }

        @Override
        public long insert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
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
        public long readAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.scans++;
            if (this.amount > 0) {
                if (!out.visit(KEY, this.amount)) return;
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Non Indexed Mutable Storage");
        }
    }

    private static final class ReportingStorage implements MEStorage, MountableStorage {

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
        public long readAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public long insert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            if (mode == Actionable.MODULATE) {
                this.amount += amount;
                if (this.reportExactDeltaDuringMutation && this.sink != null) {
                    this.sink.recordDirtyKey(what);
                }
            }
            return amount;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.scans++;
            if (this.amount > 0) {
                if (!out.visit(KEY, this.amount)) return;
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

    private static final class MultiKeyReportingStorage implements MEStorage, MountableStorage {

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
        public long readAmount(AEKey key) {
            if (KEY.equals(key)) {
                return this.keyAmount;
            }
            if (OTHER_KEY.equals(key)) {
                return this.otherAmount;
            }
            return 0;
        }

        @Override
        public long insert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!KEY.equals(what)) {
                return 0;
            }
            if (mode == Actionable.MODULATE) {
                this.keyAmount += amount;
                this.otherAmount += 3;
                if (this.sink != null) {
                    this.sink.recordDirtyKey(KEY);
                    this.sink.recordDirtyKey(OTHER_KEY);
                }
            }
            return amount;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            if (this.keyAmount > 0) {
                if (!out.visit(KEY, this.keyAmount)) return;
            }
            if (this.otherAmount > 0) {
                if (!out.visit(OTHER_KEY, this.otherAmount)) return;
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Multi Key Reporting Storage");
        }
    }

    private static final class TestDelegatingStorage extends DelegatingMountableStorage {

        private TestDelegatingStorage(MEStorage delegate) {
            super(delegate);
        }

        private void swapDelegate(MEStorage delegate) {
            this.setDelegate(delegate);
        }
    }

    private static final class VoidLikeStorage implements MEStorage, MountableStorage {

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

        private int scans;
        private @Nullable StorageChangeSink sink;

        @Override
        public long readAmount(AEKey key) {
            return 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long insert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey what, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(what, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            long inserted = KEY.equals(what) ? amount : 0;
            if (mode == Actionable.MODULATE && inserted > 0 && this.sink != null) {
                this.sink.recordDirtyKey(what);
            }
            return inserted;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.scans++;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Void Like Storage");
        }
    }

    private static final class LinkedStorageConnection implements StorageConnection {

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.linkedNetwork.visitAmounts(out);
        }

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

        private final NetworkStorage linkedNetwork;
        private @Nullable StorageChangeSink sink;

        private LinkedStorageConnection(NetworkStorage linkedNetwork) {
            this.linkedNetwork = linkedNetwork;
        }

        @Override
        public NetworkStorage getLinkedNetwork() {
            return this.linkedNetwork;
        }

        @Override
        public long readAmount(AEKey key) {
            return this.linkedNetwork.readAmount(key);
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
            this.cachedAmountDuringNotification = snapshot(this.monitor).getAmount(what);
            this.notifications++;
        }

        private void resetNotifications() {
            this.notifications = 0;
        }
    }
}
