package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidRegistry;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.Actionable;
import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGridNode;
import appeng.api.networking.events.MENetworkSecurityChange;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.IActionHost;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.ISecurityProvider;
import appeng.api.networking.security.MachineSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.KeyFilter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageBusStorage;
import appeng.api.storage.StorageChangeListener;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.StorageMountOptions;
import appeng.me.cache.SecurityCache;
import appeng.me.storage.NetworkStorage;
import appeng.test.mockme.MockGrid;
import appeng.test.mockme.MockGridMachine;

@NullMarked
public class NetworkStorageFunctionalTest {

    private static final AEItemKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey OTHER_KEY = AEItemKey.of(new ItemStack(Items.apple));
    private static final AEFluidKey FLUID_KEY = AEFluidKey.of(FluidRegistry.WATER);
    private static final BaseActionSource SOURCE = new BaseActionSource();

    @Test
    public void extractFlushesQueuedMountsAfterRequestedAmountWasSatisfied() {
        NetworkStorage network = network();
        FixedStorage replacement = new FixedStorage(7);

        network.mount(new ReplacingStorage(network, replacement), StorageMountOptions.priority(0));
        network.mount(new FixedStorage(0), StorageMountOptions.priority(0));

        assertEquals(1, network.extract(KEY, 1, SOURCE));
        assertEquals(7, network.extract(KEY, 7, SOURCE));
    }

    @Test
    public void availableStackScanFlushesQueuedMountsAfterScanCompletes() {
        NetworkStorage network = network();
        FixedStorage replacement = new FixedStorage(7);
        KeyCounter available = new KeyCounter();

        network.mount(new ReplacingOnScanStorage(network, replacement), StorageMountOptions.priority(0));

        network.visitAmounts(available::add);

        assertEquals(7, available.get(KEY));

        available.clear();
        network.visitAmounts(available::add);

        assertEquals(7, available.get(KEY));
    }

    @Test
    public void projectionPlanInvalidatesAfterMountChanges() {
        NetworkStorage network = network();
        KeyCounter available = new KeyCounter();

        network.mount(new FixedStorage(1), StorageMountOptions.priority(0));
        network.visitAmounts(available::add);
        assertEquals(1, available.get(KEY));

        network.mount(new FixedStorage(2), StorageMountOptions.priority(0));
        available.clear();
        network.visitAmounts(available::add);

        assertEquals(3, available.get(KEY));
    }

    @Test
    public void storageChangeListenersCanRemoveThemselvesDuringCallback() {
        NetworkStorage network = network();
        InsertingStorage storage = new InsertingStorage(1, false);
        int[] firstCalls = { 0 };
        int[] secondCalls = { 0 };

        StorageChangeListener first = new StorageChangeListener() {

            @Override
            public void onExactChange(AEKey key, long delta) {}

            @Override
            public void onDirtyKey(AEKey key) {
                firstCalls[0]++;
                network.removeChangeListener(this);
            }

            @Override
            public void onFullChange() {}
        };
        StorageChangeListener second = new StorageChangeListener() {

            @Override
            public void onExactChange(AEKey key, long delta) {}

            @Override
            public void onDirtyKey(AEKey key) {
                secondCalls[0]++;
            }

            @Override
            public void onFullChange() {}
        };

        network.mount(storage, StorageMountOptions.priority(0));
        network.addChangeListener(first);
        network.addChangeListener(second);

        network.notifyDirtyKeyChanged(KEY);
        network.notifyDirtyKeyChanged(KEY);

        assertEquals(1, firstCalls[0]);
        assertEquals(2, secondCalls[0]);
    }

    @Test
    public void priorityScanFlushesQueuedMountsAfterScanCompletes() {
        NetworkStorage network = network();
        FixedStorage replacement = new FixedStorage(7);

        network.mount(new ReplacingOnScanStorage(network, replacement), StorageMountOptions.priority(0));

        assertEquals(1, priorityAmount(network));
        assertEquals(7, priorityAmount(network));
    }

    @Test
    public void availableStackScanReusesCompletedSubnetworkAcrossDiamondPaths() {
        NetworkStorage root = network();
        NetworkStorage left = network();
        NetworkStorage right = network();
        NetworkStorage leaf = network();
        CountingAvailableStorage leafStorage = new CountingAvailableStorage(5);
        KeyCounter available = new KeyCounter();

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(left, new TestStorageConnection(leaf));
        mountBridge(right, new TestStorageConnection(leaf));
        mountBridge(root, new TestStorageConnection(left));
        mountBridge(root, new TestStorageConnection(right));

        root.visitAmounts(available::add);

        assertEquals(5, available.get(KEY));
        assertEquals(1, leafStorage.scans);
    }

    @Test
    public void availableStackScanReusesUnfilteredCompletedSubnetworkForFilteredPaths() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        CountingAvailableStorage leafStorage = new CountingAvailableStorage(2, 3);
        KeyCounter available = new KeyCounter();

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(root, new TestStorageConnection(leaf, KEY::equals));
        mountBridge(root, new TestStorageConnection(leaf, OTHER_KEY::equals));

        root.visitAmounts(available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(3, available.get(OTHER_KEY));
        assertEquals(1, leafStorage.scans);
    }

    @Test
    public void availableStackScanEmptyFilteredPathDoesNotHideVisibleSiblingPath() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        CountingAvailableStorage leafStorage = new CountingAvailableStorage(2, 3);
        KeyCounter available = new KeyCounter();

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(root, new TestStorageConnection(leaf, key -> false));
        mountBridge(root, new TestStorageConnection(leaf, KEY::equals));

        root.visitAmounts(available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(0, available.get(OTHER_KEY));
        assertEquals(1, leafStorage.scans);
    }

    @Test
    public void storageBusFilteredEdgesShareSubnetworkScanAndPreserveDistinctKeys() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        StorageBusStorage keyBus = filteredStorageBus(leaf, filterMatching(KEY));
        StorageBusStorage otherBus = filteredStorageBus(leaf, filterMatching(OTHER_KEY));
        CountingAvailableStorage leafStorage = new CountingAvailableStorage(2, 3);
        KeyCounter available = new KeyCounter();

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(root, keyBus);
        mountBridge(root, otherBus);

        root.visitAmounts(available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(3, available.get(OTHER_KEY));
        assertEquals(1, leafStorage.scans);

        available.clear();
        root.forEachAvailableStacksByPriority(true, available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(3, available.get(OTHER_KEY));
        assertEquals(2, leafStorage.scans);
    }

    @Test
    public void disconnectedConnectionIsScannedAsLocalStorage() {
        NetworkStorage network = network();
        KeyCounter available = new KeyCounter();

        network.mount(new NullLinkedStorageConnection(5), StorageMountOptions.priority(0));

        network.visitAmounts(available::add);

        assertEquals(5, available.get(KEY));
        assertEquals(5, priorityAmount(network));
    }

    @Test
    public void disconnectedConnectionHelperIsScannedAsLocalStorage() {
        NetworkStorage network = network();
        NullLinkedStorageConnection storage = new NullLinkedStorageConnection(5);
        KeyCounter available = new KeyCounter();

        mountBridge(network, storage);

        network.visitAmounts(available::add);

        assertEquals(5, available.get(KEY));
        assertEquals(5, priorityAmount(network));
    }

    @Test
    public void storageBusDelegateCanSwitchFromLocalToSubnetworkWithoutRemount() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        StorageBusStorage storageBus = new StorageBusStorage();
        CountingAvailableStorage localStorage = new CountingAvailableStorage(4);
        CountingAvailableStorage leafStorage = new CountingAvailableStorage(7);
        CountingAvailableStorage replacementLocalStorage = new CountingAvailableStorage(9);
        KeyCounter available = new KeyCounter();

        storageBus.setConnectedStorage(localStorage);
        mountBridge(root, storageBus);
        root.visitAmounts(available::add);
        assertEquals(4, available.get(KEY));
        assertEquals(1, localStorage.scans);

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(leaf.getStorageAccess());
        available.clear();
        root.visitAmounts(available::add);

        assertEquals(7, available.get(KEY));
        KeyCounter directlyListed = new KeyCounter();
        storageBus.visitAmounts(directlyListed::add);
        assertEquals(7, directlyListed.get(KEY));
        assertEquals(7, storageBus.readAmount(KEY));
        assertEquals(7, storageBus.copySnapshot().getAmount(KEY));
        assertEquals(1, leafStorage.scans);

        storageBus.setConnectedStorage(replacementLocalStorage);
        available.clear();
        root.visitAmounts(available::add);

        assertEquals(9, available.get(KEY));
        assertEquals(1, replacementLocalStorage.scans);
        assertEquals(1, leafStorage.scans);
    }

    @Test
    public void storageBusFiltersAvailableSubnetworkContents() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        StorageBusStorage storageBus = new StorageBusStorage();
        KeyCounter available = new KeyCounter();

        leaf.mount(new CountingAvailableStorage(2, 3), StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(leaf.getStorageAccess());
        storageBus.setExtractFilter(filterMatching(KEY));
        storageBus.setFilterAvailableContents(true);
        mountBridge(root, storageBus);

        root.visitAmounts(available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(0, available.get(OTHER_KEY));
    }

    @Test
    public void storageBusFiltersPrioritySubnetworkContents() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        StorageBusStorage storageBus = new StorageBusStorage();
        KeyCounter available = new KeyCounter();

        leaf.mount(new CountingAvailableStorage(2, 3), StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(leaf.getStorageAccess());
        storageBus.setExtractFilter(filterMatching(KEY));
        storageBus.setFilterAvailableContents(true);
        mountBridge(root, storageBus);

        root.forEachAvailableStacksByPriority(false, available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(0, available.get(OTHER_KEY));
    }

    @Test
    public void storageBusStorageFilterLimitsSubnetworkContents() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        StorageBusStorage storageBus = new StorageBusStorage();
        KeyCounter available = new KeyCounter();

        leaf.mount(new MixedAvailableStorage(), StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(leaf.getStorageAccess());
        storageBus.setStorageFilter(typeFilter(AEKeyType.items()));
        mountBridge(root, storageBus);

        root.visitAmounts(available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(0, available.get(FLUID_KEY));

        available.clear();
        root.forEachAvailableStacksByPriority(false, available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(0, available.get(FLUID_KEY));
    }

    @Test
    public void priorityScanReusesCompletedSubnetworkAcrossDiamondPaths() {
        NetworkStorage root = network();
        NetworkStorage left = network();
        NetworkStorage right = network();
        NetworkStorage leaf = network();
        CountingAvailableStorage leafStorage = new CountingAvailableStorage(5);
        KeyCounter available = new KeyCounter();

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(left, new TestStorageConnection(leaf));
        mountBridge(right, new TestStorageConnection(leaf));
        mountBridge(root, new TestStorageConnection(left));
        mountBridge(root, new TestStorageConnection(right));

        root.forEachAvailableStacksByPriority(true, available::add);

        assertEquals(5, available.get(KEY));
        assertEquals(1, leafStorage.scans);
    }

    @Test
    public void priorityScanReusesUnfilteredCompletedSubnetworkForFilteredPaths() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        CountingAvailableStorage leafStorage = new CountingAvailableStorage(2, 3);
        KeyCounter available = new KeyCounter();

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(root, new TestStorageConnection(leaf, KEY::equals));
        mountBridge(root, new TestStorageConnection(leaf, key -> true));

        root.forEachAvailableStacksByPriority(true, available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(3, available.get(OTHER_KEY));
        assertEquals(1, leafStorage.scans);
    }

    @Test
    public void priorityScanEmptyFilteredPathDoesNotHideVisibleSiblingPath() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        CountingAvailableStorage leafStorage = new CountingAvailableStorage(2, 3);
        KeyCounter available = new KeyCounter();

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(root, new TestStorageConnection(leaf, key -> false));
        mountBridge(root, new TestStorageConnection(leaf, KEY::equals));

        root.forEachAvailableStacksByPriority(true, available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(0, available.get(OTHER_KEY));
        assertEquals(1, leafStorage.scans);
    }

    @Test
    public void projectedPriorityScanOrdersByNestedParentPriority() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        List<AEKey> ascending = new ArrayList<>();
        List<AEKey> descending = new ArrayList<>();

        leaf.mount(new CountingAvailableStorage(2, 3), StorageMountOptions.priority(0));
        TestStorageConnection keyBridge = new TestStorageConnection(leaf, KEY::equals);
        TestStorageConnection otherBridge = new TestStorageConnection(leaf, OTHER_KEY::equals);
        root.mount(keyBridge, StorageMountOptions.builder().priority(5).build());
        root.mount(otherBridge, StorageMountOptions.builder().priority(1).build());

        root.forEachAvailableStacksByPriority(true, (key, amount) -> ascending.add(key));
        root.forEachAvailableStacksByPriority(false, (key, amount) -> descending.add(key));

        assertEquals(Arrays.asList(OTHER_KEY, KEY), ascending);
        assertEquals(Arrays.asList(KEY, OTHER_KEY), descending);
    }

    @Test
    public void projectedPriorityScanOrdersByNestedChildPriority() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        List<AEKey> ascending = new ArrayList<>();
        List<AEKey> descending = new ArrayList<>();

        leaf.mount(new CountingAvailableStorage(2, 0), StorageMountOptions.priority(10));
        leaf.mount(new CountingAvailableStorage(0, 3), StorageMountOptions.priority(2));
        mountBridge(root, new TestStorageConnection(leaf));

        root.forEachAvailableStacksByPriority(true, (key, amount) -> ascending.add(key));
        root.forEachAvailableStacksByPriority(false, (key, amount) -> descending.add(key));

        assertEquals(Arrays.asList(OTHER_KEY, KEY), ascending);
        assertEquals(Arrays.asList(KEY, OTHER_KEY), descending);
    }

    @Test
    public void projectedPriorityScanKeepsDuplicateKeysPerPriority() {
        NetworkStorage root = network();
        KeyCounter ascending = new KeyCounter();
        KeyCounter descending = new KeyCounter();

        root.mount(new CountingAvailableStorage(10), StorageMountOptions.priority(10));
        root.mount(new CountingAvailableStorage(2), StorageMountOptions.priority(2));

        root.forEachAvailableStacksByPriority(true, ascending::add);
        root.forEachAvailableStacksByPriority(false, descending::add);

        assertEquals(12, ascending.get(KEY));
        assertEquals(12, descending.get(KEY));
    }

    @Test
    public void ordinaryAndPriorityReadsAgreeAcrossFilteredPathsAndCycles() {
        NetworkStorage root = network();
        NetworkStorage left = network();
        NetworkStorage right = network();
        NetworkStorage leaf = network();
        try {
            root.mount(new CountingAvailableStorage(7), StorageMountOptions.priority(5));
            leaf.mount(new CountingAvailableStorage(2, 3), StorageMountOptions.priority(10));
            leaf.mount(new CountingAvailableStorage(3), StorageMountOptions.priority(-1));
            root.mount(new TestStorageConnection(left, KEY::equals), StorageMountOptions.priority(20));
            mountBridge(left, new TestStorageConnection(leaf, OTHER_KEY::equals));
            root.mount(new TestStorageConnection(right, OTHER_KEY::equals), StorageMountOptions.priority(10));
            mountBridge(right, new TestStorageConnection(leaf));
            root.mount(new TestStorageConnection(leaf, KEY::equals), StorageMountOptions.priority(0));
            mountBridge(leaf, new TestStorageConnection(root));
            assertInventoryAmounts(root, 12, 3);
        } finally {
            root.close();
            left.close();
            right.close();
            leaf.close();
        }
    }

    @Test
    public void hiddenConnectionSkipsScanningAndBothReadPathsFollowVisibilityChanges() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        CountingAvailableStorage contents = new CountingAvailableStorage(2, 3);
        StorageBusStorage bus = new StorageBusStorage();
        try {
            leaf.mount(contents, StorageMountOptions.priority(0));
            bus.setConnectedStorage(leaf.getStorageAccess());
            bus.setAccessRestriction(appeng.api.config.AccessRestriction.WRITE);
            bus.setVisibleWithoutReadAccess(false);
            mountBridge(root, bus);
            assertInventoryAmounts(root, 0, 0);
            assertEquals(0, contents.scans);

            bus.setVisibleWithoutReadAccess(true);
            assertInventoryAmounts(root, 2, 3);
            bus.setExtractFilter(filterMatching(KEY));
            bus.setFilterAvailableContents(true);
            assertInventoryAmounts(root, 2, 0);
            bus.setExtractFilter(filterMatching(OTHER_KEY));
            assertInventoryAmounts(root, 0, 3);
            bus.setVisibleWithoutReadAccess(false);
            int scans = contents.scans;
            assertInventoryAmounts(root, 0, 0);
            assertEquals(scans, contents.scans);
            bus.setAccessRestriction(appeng.api.config.AccessRestriction.READ_WRITE);
            assertInventoryAmounts(root, 0, 3);
        } finally {
            root.close();
            leaf.close();
        }
    }

    @Test
    public void priorityTieOrderSurvivesDirectionChangesAndUpdatesAfterRemount() {
        NetworkStorage root = network();
        NetworkStorage first = network();
        NetworkStorage second = network();
        TestStorageConnection firstLink = new TestStorageConnection(first);
        try {
            first.mount(new CountingAvailableStorage(2), StorageMountOptions.priority(0));
            second.mount(new CountingAvailableStorage(0, 3), StorageMountOptions.priority(0));
            root.mount(firstLink, StorageMountOptions.priority(5));
            root.mount(new TestStorageConnection(second), StorageMountOptions.priority(5));
            for (boolean ascending : new boolean[] { true, false }) {
                List<AEKey> keys = new ArrayList<>();
                root.forEachAvailableStacksByPriority(ascending, (key, amount) -> keys.add(key));
                assertEquals(Arrays.asList(KEY, OTHER_KEY), keys);
            }
            root.unmount(firstLink);
            root.mount(firstLink, StorageMountOptions.priority(5));
            for (boolean ascending : new boolean[] { true, false }) {
                List<AEKey> keys = new ArrayList<>();
                root.forEachAvailableStacksByPriority(ascending, (key, amount) -> keys.add(key));
                assertEquals(Arrays.asList(OTHER_KEY, KEY), keys);
            }
            assertInventoryAmounts(root, 2, 3);
        } finally {
            root.close();
            first.close();
            second.close();
        }
    }

    @Test
    public void priorityCallbacksMayRemountWithoutChangingCapturedEntries() {
        NetworkStorage root = network();
        CountingAvailableStorage second = new CountingAvailableStorage(0, 3);
        try {
            root.mount(new CountingAvailableStorage(2), StorageMountOptions.priority(10));
            root.mount(second, StorageMountOptions.priority(0));
            List<AEKey> keys = new ArrayList<>();
            List<Long> amounts = new ArrayList<>();
            root.forEachAvailableStacksByPriority(false, (key, amount) -> {
                keys.add(key);
                amounts.add(amount);
                if (key.equals(KEY)) {
                    root.unmount(second);
                    root.mount(new CountingAvailableStorage(5), StorageMountOptions.priority(-1));
                }
            });
            assertEquals(Arrays.asList(KEY, OTHER_KEY), keys);
            assertEquals(Arrays.asList(2L, 3L), amounts);
            assertInventoryAmounts(root, 7, 0);
        } finally {
            root.close();
        }
    }

    @Test
    public void priorityGroupsSaturateOverflowAndKeepSeparatePriorityEntries() {
        NetworkStorage root = network();
        try {
            root.mount(new CountingAvailableStorage(Long.MAX_VALUE), StorageMountOptions.priority(10));
            root.mount(new CountingAvailableStorage(Long.MAX_VALUE), StorageMountOptions.priority(10));
            root.mount(new CountingAvailableStorage(4), StorageMountOptions.priority(0));
            List<Long> amounts = new ArrayList<>();
            root.forEachAvailableStacksByPriority(false, (key, amount) -> amounts.add(amount));
            assertEquals(Arrays.asList(Long.MAX_VALUE, 4L), amounts);
            assertInventoryAmounts(root, Long.MAX_VALUE, 0);
        } finally {
            root.close();
        }
    }

    private static void assertInventoryAmounts(NetworkStorage root, long keyAmount, long otherAmount) {
        KeyCounter ordinary = new KeyCounter();
        root.visitAmounts(ordinary::add);
        assertEquals(keyAmount, ordinary.get(KEY));
        assertEquals(otherAmount, ordinary.get(OTHER_KEY));
        for (boolean ascending : new boolean[] { true, false }) {
            KeyCounter ordered = new KeyCounter();
            root.forEachAvailableStacksByPriority(ascending, (key, amount) -> {
                org.junit.jupiter.api.Assertions.assertTrue(amount > 0);
                long previous = ordered.get(key);
                ordered.set(key, previous > Long.MAX_VALUE - amount ? Long.MAX_VALUE : previous + amount);
            });
            assertEquals(ordinary.size(), ordered.size());
            for (var entry : ordinary) assertEquals(entry.getLongValue(), ordered.get(entry.getKey()));
        }
    }

    @Test
    public void dirtyKeyAmountResolutionReusesSubnetworkAcrossDiamondPaths() {
        NetworkStorage root = network();
        NetworkStorage left = network();
        NetworkStorage right = network();
        NetworkStorage leaf = network();
        IndexedAvailableStorage leafStorage = new IndexedAvailableStorage(5, 0);

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(left, new TestStorageConnection(leaf));
        mountBridge(right, new TestStorageConnection(leaf));
        mountBridge(root, new TestStorageConnection(left));
        mountBridge(root, new TestStorageConnection(right));

        assertEquals(5, root.readAmount(KEY));
        assertEquals(0, leafStorage.scans);
    }

    @Test
    public void dirtyKeyAmountResolutionHandlesBridgeCycles() {
        NetworkStorage root = network();
        NetworkStorage child = network();

        root.mount(new IndexedAvailableStorage(2, 0), StorageMountOptions.priority(0));
        child.mount(new IndexedAvailableStorage(3, 0), StorageMountOptions.priority(0));
        mountBridge(root, new TestStorageConnection(child));
        mountBridge(child, new TestStorageConnection(root));

        assertEquals(5, root.readAmount(KEY));
    }

    @Test
    public void storageBusChangeNotificationsHandleBridgeCycles() {
        NetworkStorage root = network();
        NetworkStorage child = network();
        StorageBusStorage rootToChild = new StorageBusStorage();
        StorageBusStorage childToRoot = new StorageBusStorage();
        CountingChangeListener rootListener = new CountingChangeListener();
        CountingChangeListener childListener = new CountingChangeListener();

        rootToChild.setConnectedStorage(child.getStorageAccess());
        childToRoot.setConnectedStorage(root.getStorageAccess());
        root.addChangeListener(rootListener);
        child.addChangeListener(childListener);

        mountBridge(root, rootToChild);
        mountBridge(child, childToRoot);
        root.mount(new InsertingStorage(10, false), StorageMountOptions.priority(0));
        assertEquals(0, root.readAmount(KEY));
        assertEquals(0, child.readAmount(KEY));
        assertEquals(1, root.insert(KEY, 1, SOURCE));
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertEquals(1, root.readAmount(KEY));
        assertEquals(1, child.readAmount(KEY));
        assertEquals(1, rootListener.exactChanges);
        assertEquals(1, childListener.exactChanges);
    }

    @Test
    public void oneCommitCoalescesViewNotificationsFromSeveralLocalBatches() {
        NetworkStorage root = network();
        NetworkStorage child = network();
        AdjustableStorage local = new AdjustableStorage(0);
        AdjustableStorage remote = new AdjustableStorage(0);
        CountingChangeListener listener = new CountingChangeListener();

        root.mount(local, StorageMountOptions.priority(0));
        child.mount(remote, StorageMountOptions.priority(0));
        mountBridge(root, new TestStorageConnection(child));
        assertEquals(0, root.readAmount(KEY));
        root.addChangeListener(listener);

        local.setAmount(2);
        remote.setAmount(3);
        appeng.me.storage.StorageUpdateCoordinator.flush();

        assertEquals(5, root.readAmount(KEY));
        assertEquals(1, listener.exactChanges);
        assertEquals(5, listener.exactDelta);
    }

    @Test
    public void coalescedViewNotificationsSkipCancelledDeltasAndReuseState() {
        NetworkStorage root = network();
        NetworkStorage child = network();
        AdjustableStorage local = new AdjustableStorage(4);
        AdjustableStorage remote = new AdjustableStorage(0);
        CountingChangeListener listener = new CountingChangeListener();

        root.mount(local, StorageMountOptions.priority(0));
        child.mount(remote, StorageMountOptions.priority(0));
        mountBridge(root, new TestStorageConnection(child));
        assertEquals(4, root.readAmount(KEY));
        root.addChangeListener(listener);

        local.setAmount(1);
        remote.setAmount(3);
        appeng.me.storage.StorageUpdateCoordinator.flush();

        assertEquals(4, root.readAmount(KEY));
        assertEquals(0, listener.exactChanges);

        for (int amount = 1; amount <= 3; amount++) {
            local.setAmount(1 + amount);
            appeng.me.storage.StorageUpdateCoordinator.flush();
            assertEquals(4 + amount, root.readAmount(KEY));
            assertEquals(amount, listener.exactChanges);
            assertEquals(amount, listener.exactDelta);
        }
        assertEquals(0, listener.fullChanges);
    }

    @Test
    public void singleNetworkViewSaturatesOverflowAndSwitchesWithLinks() {
        NetworkStorage root = network();
        NetworkStorage child = network();
        AdjustableStorage first = new AdjustableStorage(Long.MAX_VALUE);
        AdjustableStorage second = new AdjustableStorage(0);
        AdjustableStorage remote = new AdjustableStorage(3);
        CountingChangeListener listener = new CountingChangeListener();

        root.mount(first, StorageMountOptions.priority(0));
        root.mount(second, StorageMountOptions.priority(0));
        child.mount(remote, StorageMountOptions.priority(0));
        assertEquals(Long.MAX_VALUE, root.readAmount(KEY));
        root.addChangeListener(listener);

        // An overflowing total stays saturated and returns once it fits a long again.
        second.setAmount(5);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertEquals(Long.MAX_VALUE, root.readAmount(KEY));
        assertEquals(0, listener.exactChanges);
        first.setAmount(1);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertEquals(6, root.readAmount(KEY));
        assertEquals(1, listener.exactChanges);
        assertEquals(6 - Long.MAX_VALUE, listener.exactDelta);

        // A link adds another reachable network, and removing it leaves the root alone again.
        TestStorageConnection link = new TestStorageConnection(child);
        mountBridge(root, link);
        assertEquals(9, root.readAmount(KEY));
        remote.setAmount(4);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertInventoryAmounts(root, 10, 0);
        root.unmount(link);
        assertInventoryAmounts(root, 6, 0);

        int changes = listener.exactChanges;
        long delta = listener.exactDelta;
        first.setAmount(2);
        remote.setAmount(7);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertInventoryAmounts(root, 7, 0);
        assertEquals(changes + 1, listener.exactChanges);
        assertEquals(delta + 1, listener.exactDelta);
    }

    @Test
    public void linkedViewAppliesLocalOverflowAndItsReturn() {
        NetworkStorage root = network();
        NetworkStorage child = network();
        AdjustableStorage first = new AdjustableStorage(Long.MAX_VALUE);
        AdjustableStorage second = new AdjustableStorage(0);
        AdjustableStorage remote = new AdjustableStorage(3);
        CountingChangeListener listener = new CountingChangeListener();

        root.mount(first, StorageMountOptions.priority(0));
        root.mount(second, StorageMountOptions.priority(0));
        child.mount(remote, StorageMountOptions.priority(0));
        mountBridge(root, new TestStorageConnection(child));
        assertEquals(Long.MAX_VALUE, root.readAmount(KEY));
        root.addChangeListener(listener);

        second.setAmount(5);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertEquals(Long.MAX_VALUE, root.readAmount(KEY));
        assertEquals(0, listener.exactChanges);

        first.setAmount(1);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertInventoryAmounts(root, 9, 0);
        assertEquals(1, listener.exactChanges);
        assertEquals(9 - Long.MAX_VALUE, listener.exactDelta);

        // The complete view rebuilt by the last read also applies an overflow and its return.
        first.setAmount(Long.MAX_VALUE);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertInventoryAmounts(root, Long.MAX_VALUE, 0);
        remote.setAmount(0);
        first.setAmount(2);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertInventoryAmounts(root, 7, 0);
        assertEquals(0, listener.fullChanges);
    }

    @Test
    public void reusedDirtyKeySetsKeepKeysRecordedDuringReadsAndDropDrainedKeys() {
        NetworkStorage root = network();
        ScriptedStorage storage = new ScriptedStorage();

        root.mount(storage, StorageMountOptions.priority(0));
        assertEquals(0, root.readAmount(KEY));
        assertEquals(0, root.readAmount(OTHER_KEY));

        // Reading KEY changes OTHER_KEY while the drained key sets are still in use.
        storage.onRead = () -> {
            storage.onRead = null;
            storage.set(OTHER_KEY, 5);
        };
        storage.set(KEY, 2);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertEquals(2, root.readAmount(KEY));
        assertEquals(5, root.readAmount(OTHER_KEY));

        storage.reads.clear();
        storage.set(OTHER_KEY, 6);
        appeng.me.storage.StorageUpdateCoordinator.flush();
        assertEquals(6, root.readAmount(OTHER_KEY));
        assertEquals(Collections.singletonList(OTHER_KEY), storage.reads);
    }

    @Test
    public void mountedStoragesFollowPriorityAndSkipQueuedRemovals() {
        NetworkStorage root = network();
        ScriptedStorage low = new ScriptedStorage();
        AdjustableStorage high = new AdjustableStorage(0);
        List<List<MountableStorage>> seen = new ArrayList<>();

        root.mount(low, StorageMountOptions.priority(0));
        root.mount(high, StorageMountOptions.priority(10));
        assertEquals(Arrays.asList(high, low), storagesOf(root));

        // Reading low happens while mounts are in use, so its removal is queued until the read ends.
        low.onRead = () -> {
            low.onRead = null;
            root.unmount(low);
            seen.add(storagesOf(root));
        };
        assertEquals(0, root.readAmount(KEY));
        assertEquals(Collections.singletonList(Collections.singletonList(high)), seen);
        assertEquals(Collections.singletonList(high), storagesOf(root));
    }

    private static List<MountableStorage> storagesOf(NetworkStorage network) {
        List<MountableStorage> storages = new ArrayList<>();
        for (NetworkStorage.MountedStorage mount : network.getMountedStorages()) storages.add(mount.storage());
        return storages;
    }

    @Test
    public void storageBusDirtyKeyAmountResolutionAppliesAvailableContentFilter() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        StorageBusStorage storageBus = new StorageBusStorage();

        leaf.mount(new IndexedAvailableStorage(2, 3), StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(leaf.getStorageAccess());
        storageBus.setExtractFilter(filterMatching(KEY));
        storageBus.setFilterAvailableContents(true);
        mountBridge(root, storageBus);

        assertEquals(2, root.readAmount(KEY));
        assertEquals(0, root.readAmount(OTHER_KEY));
    }

    @Test
    public void selfLinkedStorageBusDoesNotCountOwnNetwork() {
        NetworkStorage root = network();
        StorageBusStorage storageBus = new StorageBusStorage();
        KeyCounter available = new KeyCounter();

        root.mount(new IndexedAvailableStorage(2, 0), StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(root.getStorageAccess());
        mountBridge(root, storageBus);

        root.visitAmounts(available::add);

        assertEquals(2, available.get(KEY));
        assertEquals(2, root.readAmount(KEY));
    }

    @Test
    public void stickyStorageDoesNotAcceptUnmatchedKeysBeforeNormalStorage() {
        NetworkStorage network = network();
        InsertingStorage sticky = new InsertingStorage(10, false);
        InsertingStorage normal = new InsertingStorage(10, false);

        network.mount(sticky, StorageMountOptions.builder().sticky(true).build());
        network.mount(normal, StorageMountOptions.priority(0));

        assertEquals(8, network.insert(KEY, 8, SOURCE));
        assertEquals(0, sticky.inserted);
        assertEquals(8, normal.inserted);
    }

    @Test
    public void matchedStickyStoragePreventsFallbackToNormalStorage() {
        NetworkStorage network = network();
        InsertingStorage sticky = new InsertingStorage(5, true);
        InsertingStorage normal = new InsertingStorage(10, false);

        network.mount(sticky, StorageMountOptions.builder().sticky(true).build());
        network.mount(normal, StorageMountOptions.priority(0));

        assertEquals(5, network.insert(KEY, 8, SOURCE));
        assertEquals(5, sticky.inserted);
        assertEquals(0, normal.inserted);
    }

    @Test
    public void nonPreferredStorageCanReceiveInsertedKeysAsFallback() {
        NetworkStorage network = network();
        InsertingStorage fallback = new InsertingStorage(10, false);

        network.mount(fallback, StorageMountOptions.builder().build());

        assertEquals(6, network.insert(KEY, 6, SOURCE));
        assertEquals(6, fallback.inserted);
    }

    @Test
    public void stickyRoutingTracksUnmountAndRemount() {
        NetworkStorage network = network();
        InsertingStorage sticky = new InsertingStorage(5, true);
        InsertingStorage normal = new InsertingStorage(100, false);
        network.mount(normal, StorageMountOptions.priority(0));
        assertEquals(8, network.insert(KEY, 8, SOURCE));
        network.mount(sticky, StorageMountOptions.builder().sticky(true).build());
        assertEquals(5, network.insert(KEY, 8, SOURCE));
        assertEquals(8, normal.inserted);
        network.unmount(sticky);
        assertEquals(8, network.insert(KEY, 8, SOURCE));
        assertEquals(16, normal.inserted);
        network.mount(sticky, StorageMountOptions.builder().sticky(true).build());
        // Even a full matched sticky storage prevents fallback.
        assertEquals(0, network.insert(KEY, 8, SOURCE));
        assertEquals(16, normal.inserted);
    }

    @Test
    public void preferredStorageIsNotTriedAgainAsFallback() {
        NetworkStorage network = network();
        InsertingStorage preferred = new InsertingStorage(3, true);
        InsertingStorage fallback = new InsertingStorage(10, false);

        network.mount(preferred, StorageMountOptions.priority(0));
        network.mount(fallback, StorageMountOptions.priority(0));

        assertEquals(8, network.insert(KEY, 8, SOURCE));
        assertEquals(3, preferred.inserted);
        assertEquals(5, fallback.inserted);
    }

    @Test
    public void removedCraftingOutputInterceptorIsSkippedDuringCurrentInsert() {
        NetworkStorage network = network();
        InsertingStorage removed = new InsertingStorage(10, false);

        network.addCraftingOutputInterceptor(new RemovingCraftingOutputInterceptor(network, removed));
        network.addCraftingOutputInterceptor(removed);

        assertEquals(0, network.insert(KEY, 4, SOURCE));
        assertEquals(0, removed.inserted);
    }

    @Test
    public void addedCraftingOutputInterceptorIsAppliedAfterCurrentInsert() {
        NetworkStorage network = network();
        InsertingStorage added = new InsertingStorage(10, false);

        network.addCraftingOutputInterceptor(new AddingCraftingOutputInterceptor(network, added));

        assertEquals(0, network.insert(KEY, 4, SOURCE));
        assertEquals(0, added.inserted);

        assertEquals(4, network.insert(KEY, 4, SOURCE));
        assertEquals(4, added.inserted);
    }

    @Test
    public void machineFromDifferentNetworkCannotInsertWithoutOwnerPermission() {
        MockGrid targetGrid = new MockGrid();
        NetworkStorage network = new NetworkStorage(targetGrid);
        InsertingStorage storage = new InsertingStorage(10, true);
        MockGrid sourceGrid = new MockGrid();
        sourceGrid.rootNode.setPlayerID(42);

        enableSecurity(targetGrid);
        network.mount(storage, StorageMountOptions.priority(0));

        assertEquals(0, network.insert(KEY, 1, new MachineSource(new TestActionHost(sourceGrid))));
        assertEquals(0, storage.inserted);
    }

    @Test
    public void machineFromDifferentNetworkCanInsertWithOwnerPermission() {
        MockGrid targetGrid = new MockGrid();
        NetworkStorage network = new NetworkStorage(targetGrid);
        InsertingStorage storage = new InsertingStorage(10, true);
        MockGrid sourceGrid = new MockGrid();
        sourceGrid.rootNode.setPlayerID(42);

        TestSecurityProvider provider = enableSecurity(targetGrid);
        provider.setPermissions(42, EnumSet.of(SecurityPermissions.INJECT));
        refreshSecurity(targetGrid);
        network.mount(storage, StorageMountOptions.priority(0));

        assertEquals(1, network.insert(KEY, 1, new MachineSource(new TestActionHost(sourceGrid))));
        assertEquals(1, storage.inserted);
    }

    @Test
    public void machineFromDifferentNetworkCannotExtractWithoutOwnerPermission() {
        MockGrid targetGrid = new MockGrid();
        NetworkStorage network = new NetworkStorage(targetGrid);
        MockGrid sourceGrid = new MockGrid();
        sourceGrid.rootNode.setPlayerID(42);

        enableSecurity(targetGrid);
        network.mount(new FixedStorage(1), StorageMountOptions.priority(0));

        assertEquals(0, network.extract(KEY, 1, new MachineSource(new TestActionHost(sourceGrid))));
    }

    @Test
    public void guardCoversSecurityLookupReentryAndIsReleasedAfterExceptions() {
        class ReentrantGrid extends MockGrid {

            @Nullable
            Runnable onSecurityLookup;

            @Override
            public <C extends appeng.api.networking.IGridCache> C getCache(
                    Class<? extends appeng.api.networking.IGridCache> type) {
                if (type == ISecurityGrid.class && onSecurityLookup != null) {
                    Runnable callback = onSecurityLookup;
                    onSecurityLookup = null;
                    callback.run();
                }
                return super.getCache(type);
            }
        }
        ReentrantGrid grid = new ReentrantGrid();
        NetworkStorage network = new NetworkStorage(grid);
        try {
            network.mount(new FixedStorage(10), StorageMountOptions.priority(0));
            grid.onSecurityLookup = () -> {
                assertEquals(0, network.extract(KEY, 1, SOURCE));
                org.junit.jupiter.api.Assertions.assertFalse(network.canExtract(KEY, SOURCE));
            };
            assertEquals(1, network.extract(KEY, 1, SOURCE));
            grid.onSecurityLookup = () -> { throw new IllegalStateException("fixture"); };
            org.junit.jupiter.api.Assertions
                    .assertThrows(IllegalStateException.class, () -> network.extract(KEY, 1, SOURCE));
            assertEquals(1, network.extract(KEY, 1, SOURCE));
        } finally {
            network.close();
        }
    }

    private static long priorityAmount(NetworkStorage network) {
        KeyCounter out = new KeyCounter();
        network.forEachAvailableStacksByPriority(false, out::add);
        return out.get(KEY);
    }

    private static NetworkStorage network() {
        return new NetworkStorage(new MockGrid());
    }

    private static void mountBridge(NetworkStorage network, StorageConnection storage) {
        network.mount(storage, StorageMountOptions.builder().build());
    }

    private static StorageBusStorage filteredStorageBus(NetworkStorage linkedNetwork, KeyFilter filter) {
        StorageBusStorage storageBus = new StorageBusStorage();
        storageBus.setConnectedStorage(linkedNetwork.getStorageAccess());
        storageBus.setExtractFilter(filter);
        storageBus.setFilterAvailableContents(true);
        return storageBus;
    }

    private static KeyFilter filterMatching(AEKey key) {
        return new KeyFilter() {

            @Override
            public boolean matches(AEKey input) {
                return key.equals(input);
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterable<AEKey> getKeys() {
                return Collections.singleton(key);
            }
        };
    }

    private static KeyFilter typeFilter(AEKeyType keyType) {
        return new KeyFilter() {

            @Override
            public boolean matches(AEKey input) {
                return keyType.contains(input);
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterable<AEKey> getKeys() {
                return Collections.emptyList();
            }
        };
    }

    private static TestSecurityProvider enableSecurity(MockGrid grid) {
        TestSecurityProvider provider = new TestSecurityProvider();
        SecurityCache security = (SecurityCache) grid.getCache(ISecurityGrid.class);
        security.addNode(grid.rootNode, provider);
        for (int i = 0; i < 20; i++) {
            security.onUpdateTick();
        }
        refreshSecurity(grid);
        return provider;
    }

    private static void refreshSecurity(MockGrid grid) {
        SecurityCache security = (SecurityCache) grid.getCache(ISecurityGrid.class);
        security.updatePermissions(new MENetworkSecurityChange());
    }

    private static final class ReplacingStorage implements MountableStorage {

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {}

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

        private final NetworkStorage network;
        private final MountableStorage replacement;
        private boolean replaced;
        private @Nullable StorageChangeSink sink;

        private ReplacingStorage(NetworkStorage network, MountableStorage replacement) {
            this.network = network;
            this.replacement = replacement;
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
            if (!this.replaced) {
                this.replaced = true;
                this.network.unmount(this);
                this.network.mount(this.replacement, StorageMountOptions.priority(0));
            }
            return Math.min(amount, 1);
        }

        @Override
        public long readAmount(AEKey key) {
            return 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Replacing Storage");
        }
    }

    private static final class ReplacingOnScanStorage implements MountableStorage {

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

        private final NetworkStorage network;
        private final MountableStorage replacement;
        private boolean replaced;
        private @Nullable StorageChangeSink sink;

        private ReplacingOnScanStorage(NetworkStorage network, MountableStorage replacement) {
            this.network = network;
            this.replacement = replacement;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            if (!this.replaced) {
                this.replaced = true;
                this.network.unmount(this);
                this.network.mount(this.replacement, StorageMountOptions.priority(0));
            }
            if (!out.visit(KEY, 1)) return;
        }

        @Override
        public long readAmount(AEKey key) {
            return KEY.equals(key) ? 1 : 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Replacing On Scan Storage");
        }
    }

    private static final class FixedStorage implements MountableStorage {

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

        private long amount;
        private @Nullable StorageChangeSink sink;

        private FixedStorage(long amount) {
            this.amount = amount;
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
            if (this.amount > 0) {
                if (!out.visit(KEY, this.amount)) return;
            }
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
        public IChatComponent getDescription() {
            return new ChatComponentText("Fixed Storage");
        }
    }

    private static final class CountingAvailableStorage implements MountableStorage {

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

        private final KeyCounter stacks = new KeyCounter();
        private int scans;
        private @Nullable StorageChangeSink sink;

        private CountingAvailableStorage(long keyAmount) {
            this(keyAmount, 0);
        }

        private CountingAvailableStorage(long keyAmount, long otherKeyAmount) {
            if (keyAmount > 0) {
                this.stacks.add(KEY, keyAmount);
            }
            if (otherKeyAmount > 0) {
                this.stacks.add(OTHER_KEY, otherKeyAmount);
            }
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.scans++;
            for (var entry : this.stacks) {
                if (!out.visit(entry.getKey(), entry.getLongValue())) return;
            }
        }

        @Override
        public long readAmount(AEKey key) {
            return this.stacks.get(key);
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Counting Available Storage");
        }
    }

    private static final class IndexedAvailableStorage implements MountableStorage {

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

        private final long keyAmount;
        private final long otherKeyAmount;
        private int scans;
        private @Nullable StorageChangeSink sink;

        private IndexedAvailableStorage(long keyAmount, long otherKeyAmount) {
            this.keyAmount = keyAmount;
            this.otherKeyAmount = otherKeyAmount;
        }

        @Override
        public long readAmount(AEKey key) {
            if (KEY.equals(key)) {
                return this.keyAmount;
            }
            if (OTHER_KEY.equals(key)) {
                return this.otherKeyAmount;
            }
            return 0;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.scans++;
            if (this.keyAmount > 0) {
                if (!out.visit(KEY, this.keyAmount)) return;
            }
            if (this.otherKeyAmount > 0) {
                if (!out.visit(OTHER_KEY, this.otherKeyAmount)) return;
            }
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Indexed Available Storage");
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }
    }

    private static final class MixedAvailableStorage implements MountableStorage {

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

        private @Nullable StorageChangeSink sink;

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            if (!out.visit(KEY, 2)) return;
            if (!out.visit(FLUID_KEY, 3)) return;
        }

        @Override
        public long readAmount(AEKey key) {
            if (KEY.equals(key)) {
                return 2;
            }
            if (FLUID_KEY.equals(key)) {
                return 3;
            }
            return 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Mixed Available Storage");
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }
    }

    private static final class TestStorageConnection implements StorageConnection {

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            this.externalNetwork.visitAmounts(out);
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

        private final NetworkStorage externalNetwork;
        private final Optional<Predicate<AEKey>> availableFilter;
        private @Nullable StorageChangeSink sink;

        private TestStorageConnection(NetworkStorage externalNetwork) {
            this(externalNetwork, Optional.empty());
        }

        private TestStorageConnection(NetworkStorage externalNetwork, Predicate<AEKey> availableFilter) {
            this(externalNetwork, Optional.of(availableFilter));
        }

        private TestStorageConnection(NetworkStorage externalNetwork, Optional<Predicate<AEKey>> availableFilter) {
            this.externalNetwork = externalNetwork;
            this.availableFilter = availableFilter;
        }

        @Override
        public boolean hasVisibilityFilter() {
            return availableFilter.isPresent();
        }

        @Override
        public boolean isVisible(AEKey key) {
            return !availableFilter.isPresent() || availableFilter.get().test(key);
        }

        @Override
        public NetworkStorage getLinkedNetwork() {
            return this.externalNetwork;
        }

        @Override
        public long readAmount(AEKey key) {
            return this.externalNetwork.readAmount(key);
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Test Network Bridge Storage");
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

    }

    private static final class NullLinkedStorageConnection implements StorageConnection {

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

        private final long amount;
        private @Nullable StorageChangeSink sink;

        private NullLinkedStorageConnection(long amount) {
            this.amount = amount;
        }

        @Override
        public NetworkStorage getLinkedNetwork() {
            return null;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            if (!out.visit(KEY, this.amount)) return;
        }

        @Override
        public long readAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Null Linked Network Bridge Storage");
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }
    }

    private static final class InsertingStorage implements MountableStorage {

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {}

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

        private final long capacity;
        private final boolean preferred;
        private long inserted;
        private @Nullable StorageChangeSink sink;

        private InsertingStorage(long capacity, boolean preferred) {
            this.capacity = capacity;
            this.preferred = preferred;
        }

        @Override
        public boolean isPreferredStorageFor(AEKey what, BaseActionSource source) {
            return this.preferred;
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
            long accepted = Math.min(this.capacity - this.inserted, amount);
            if (mode == Actionable.MODULATE) {
                this.inserted += accepted;
                if (this.sink != null) {
                    this.sink.recordDirtyKey(what);
                }
            }
            return accepted;
        }

        @Override
        public long readAmount(AEKey key) {
            return KEY.equals(key) ? this.inserted : 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Inserting Storage");
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }
    }

    private static final class RemovingCraftingOutputInterceptor implements appeng.api.storage.MountableStorage {

        @Override
        public long readAmount(AEKey key) {
            return 0;
        }

        @Override
        public void setChangeSink(appeng.api.storage.@org.jspecify.annotations.Nullable StorageChangeSink sink) {}

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {}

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

        private final NetworkStorage network;
        private final MEStorage removed;

        private RemovingCraftingOutputInterceptor(NetworkStorage network, MEStorage removed) {
            this.network = network;
            this.removed = removed;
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
            this.network.removeCraftingOutputInterceptor(this.removed);
            return 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Removing Crafting Output Interceptor");
        }
    }

    private static final class AddingCraftingOutputInterceptor implements appeng.api.storage.MountableStorage {

        @Override
        public long readAmount(AEKey key) {
            return 0;
        }

        @Override
        public void setChangeSink(appeng.api.storage.@org.jspecify.annotations.Nullable StorageChangeSink sink) {}

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {}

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

        private final NetworkStorage network;
        private final MEStorage added;

        private AddingCraftingOutputInterceptor(NetworkStorage network, MEStorage added) {
            this.network = network;
            this.added = added;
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
            this.network.addCraftingOutputInterceptor(this.added);
            return 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Adding Crafting Output Interceptor");
        }
    }

    private static final class TestActionHost extends MockGridMachine implements IActionHost {

        private final MockGrid grid;

        private TestActionHost(MockGrid grid) {
            this.grid = grid;
        }

        @Override
        public IGridNode getGridNode(ForgeDirection dir) {
            return this.grid.rootNode;
        }

        @Override
        public IGridNode getActionableNode() {
            return this.grid.rootNode;
        }
    }

    private static final class TestSecurityProvider extends MockGridMachine implements ISecurityProvider {

        private final HashMap<Integer, EnumSet<SecurityPermissions>> permissions = new HashMap<>();

        private void setPermissions(int playerId, EnumSet<SecurityPermissions> permissions) {
            this.permissions.put(playerId, permissions);
        }

        @Override
        public long getSecurityKey() {
            return 1;
        }

        @Override
        public void readPermissions(HashMap<Integer, EnumSet<SecurityPermissions>> playerPerms) {
            playerPerms.putAll(this.permissions);
        }

        @Override
        public boolean isSecurityEnabled() {
            return true;
        }

        @Override
        public int getOwner() {
            return 1;
        }
    }

    /** Holds an amount of KEY that tests change directly, reporting each change as a dirty key. */
    private static final class AdjustableStorage implements MountableStorage {

        private long amount;
        private @Nullable StorageChangeSink sink;

        private AdjustableStorage(long amount) {
            this.amount = amount;
        }

        void setAmount(long amount) {
            this.amount = amount;
            if (this.sink != null) this.sink.recordDirtyKey(KEY);
        }

        @Override
        public long readAmount(AEKey key) {
            return KEY.equals(key) ? this.amount : 0;
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            if (this.amount > 0) out.visit(KEY, this.amount);
        }

        @Override
        public long insert(AEKey key, long amount, BaseActionSource source) {
            return 0;
        }

        @Override
        public long extract(AEKey key, long amount, BaseActionSource source) {
            return 0;
        }

        @Override
        public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
            return 0;
        }

        @Override
        public long simulateExtract(AEKey key, long amount, BaseActionSource source) {
            return 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Adjustable Storage");
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }
    }

    /** Holds quantities that tests change directly and records every single-key read. */
    private static final class ScriptedStorage implements MountableStorage {

        private final it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap<AEKey> amounts = new it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap<>();
        private final List<AEKey> reads = new ArrayList<>();
        private @Nullable Runnable onRead;
        private @Nullable StorageChangeSink sink;

        void set(AEKey key, long amount) {
            this.amounts.put(key, amount);
            if (this.sink != null) this.sink.recordDirtyKey(key);
        }

        @Override
        public long readAmount(AEKey key) {
            this.reads.add(key);
            Runnable action = this.onRead;
            if (action != null) action.run();
            return this.amounts.getLong(key);
        }

        @Override
        public void visitAmounts(appeng.api.storage.AmountVisitor out) {
            for (var entry : this.amounts.object2LongEntrySet()) {
                if (entry.getLongValue() > 0 && !out.visit(entry.getKey(), entry.getLongValue())) return;
            }
        }

        @Override
        public long insert(AEKey key, long amount, BaseActionSource source) {
            return 0;
        }

        @Override
        public long extract(AEKey key, long amount, BaseActionSource source) {
            return 0;
        }

        @Override
        public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
            return 0;
        }

        @Override
        public long simulateExtract(AEKey key, long amount, BaseActionSource source) {
            return 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Scripted Storage");
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }
    }

    private static final class CountingChangeListener implements StorageChangeListener {

        private int fullChanges;
        private int exactChanges;
        private int dirtyKeys;
        private long exactDelta;

        @Override
        public void onExactChange(AEKey key, long delta) {
            this.exactChanges++;
            this.exactDelta += delta;
        }

        @Override
        public void onDirtyKey(AEKey key) {
            this.dirtyKeys++;
        }

        @Override
        public void onFullChange() {
            this.fullChanges++;
        }
    }
}
