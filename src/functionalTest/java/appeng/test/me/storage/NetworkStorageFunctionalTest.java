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
import appeng.api.storage.MEStorage;
import appeng.api.storage.ObservableStorage;
import appeng.api.storage.StorageChangeListener;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageMountOptions;
import appeng.me.cache.SecurityCache;
import appeng.me.storage.NetworkBridge;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageBusStorage;
import appeng.me.storage.StorageGraphProjection;
import appeng.test.mockme.MockGrid;
import appeng.test.mockme.MockGridMachine;
import appeng.util.prioritylist.KeyFilter;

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

        assertEquals(1, network.extract(KEY, 1, Actionable.MODULATE, SOURCE));
        assertEquals(7, network.extract(KEY, 7, Actionable.MODULATE, SOURCE));
    }

    @Test
    public void availableStackScanFlushesQueuedMountsAfterScanCompletes() {
        NetworkStorage network = network();
        FixedStorage replacement = new FixedStorage(7);
        KeyCounter available = new KeyCounter();

        network.mount(new ReplacingOnScanStorage(network, replacement), StorageMountOptions.priority(0));

        network.getAvailableStacks(available);

        assertEquals(1, available.get(KEY));

        available.clear();
        network.getAvailableStacks(available);

        assertEquals(7, available.get(KEY));
    }

    @Test
    public void projectionPlanInvalidatesAfterMountChanges() {
        NetworkStorage network = network();
        KeyCounter available = new KeyCounter();

        network.mount(new FixedStorage(1), StorageMountOptions.priority(0));
        network.getAvailableStacks(available);
        assertEquals(1, available.get(KEY));

        network.mount(new FixedStorage(2), StorageMountOptions.priority(0));
        available.clear();
        network.getAvailableStacks(available);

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

        network.insert(KEY, 1, Actionable.MODULATE, SOURCE);
        storage.inserted = 0;
        network.insert(KEY, 1, Actionable.MODULATE, SOURCE);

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
        mountBridge(left, new TestNetworkBridgeStorage(leaf));
        mountBridge(right, new TestNetworkBridgeStorage(leaf));
        mountBridge(root, new TestNetworkBridgeStorage(left));
        mountBridge(root, new TestNetworkBridgeStorage(right));

        root.getAvailableStacks(available);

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
        mountBridge(root, new TestNetworkBridgeStorage(leaf, KEY::equals));
        mountBridge(root, new TestNetworkBridgeStorage(leaf, OTHER_KEY::equals));

        root.getAvailableStacks(available);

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
        mountBridge(root, new TestNetworkBridgeStorage(leaf, key -> false));
        mountBridge(root, new TestNetworkBridgeStorage(leaf, KEY::equals));

        root.getAvailableStacks(available);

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

        root.getAvailableStacks(available);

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
    public void bridgeImplementationWithoutMountMetadataIsScannedAsLocalStorage() {
        NetworkStorage network = network();
        KeyCounter available = new KeyCounter();

        network.mount(new NullLinkedNetworkBridgeStorage(5), StorageMountOptions.priority(0));

        network.getAvailableStacks(available);

        assertEquals(5, available.get(KEY));
        assertEquals(5, priorityAmount(network));
    }

    @Test
    public void bridgeMetadataWithNullLinkedNetworkIsScannedAsLocalStorage() {
        NetworkStorage network = network();
        NullLinkedNetworkBridgeStorage storage = new NullLinkedNetworkBridgeStorage(5);
        KeyCounter available = new KeyCounter();

        mountBridge(network, storage);

        network.getAvailableStacks(available);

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

        storageBus.setConnectedStorage(localStorage, null);
        mountBridge(root, storageBus);
        root.getAvailableStacks(available);
        assertEquals(4, available.get(KEY));
        assertEquals(1, localStorage.scans);

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(new CountingAvailableStorage(0), leaf);
        available.clear();
        root.getAvailableStacks(available);

        assertEquals(7, available.get(KEY));
        assertEquals(1, leafStorage.scans);

        storageBus.setConnectedStorage(replacementLocalStorage, null);
        available.clear();
        root.getAvailableStacks(available);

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
        storageBus.setConnectedStorage(new CountingAvailableStorage(0), leaf);
        storageBus.setExtractFilter(filterMatching(KEY));
        storageBus.setFilterAvailableContents(true);
        mountBridge(root, storageBus);

        root.getAvailableStacks(available);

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
        storageBus.setConnectedStorage(new CountingAvailableStorage(0), leaf);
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
        storageBus.setConnectedStorage(new CountingAvailableStorage(0), leaf);
        storageBus.setStorageFilter(typeFilter(AEKeyType.items()));
        mountBridge(root, storageBus);

        root.getAvailableStacks(available);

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
        mountBridge(left, new TestNetworkBridgeStorage(leaf));
        mountBridge(right, new TestNetworkBridgeStorage(leaf));
        mountBridge(root, new TestNetworkBridgeStorage(left));
        mountBridge(root, new TestNetworkBridgeStorage(right));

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
        mountBridge(root, new TestNetworkBridgeStorage(leaf, KEY::equals));
        mountBridge(root, new TestNetworkBridgeStorage(leaf, key -> true));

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
        mountBridge(root, new TestNetworkBridgeStorage(leaf, key -> false));
        mountBridge(root, new TestNetworkBridgeStorage(leaf, KEY::equals));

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
        TestNetworkBridgeStorage keyBridge = new TestNetworkBridgeStorage(leaf, KEY::equals);
        TestNetworkBridgeStorage otherBridge = new TestNetworkBridgeStorage(leaf, OTHER_KEY::equals);
        root.mount(keyBridge, StorageMountOptions.builder().priority(5).bridge(keyBridge).build());
        root.mount(otherBridge, StorageMountOptions.builder().priority(1).bridge(otherBridge).build());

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
        mountBridge(root, new TestNetworkBridgeStorage(leaf));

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
    public void dirtyKeyAmountResolutionReusesSubnetworkAcrossDiamondPaths() {
        NetworkStorage root = network();
        NetworkStorage left = network();
        NetworkStorage right = network();
        NetworkStorage leaf = network();
        IndexedAvailableStorage leafStorage = new IndexedAvailableStorage(5, 0);

        leaf.mount(leafStorage, StorageMountOptions.priority(0));
        mountBridge(left, new TestNetworkBridgeStorage(leaf));
        mountBridge(right, new TestNetworkBridgeStorage(leaf));
        mountBridge(root, new TestNetworkBridgeStorage(left));
        mountBridge(root, new TestNetworkBridgeStorage(right));

        assertEquals(5, root.getStoredAmount(KEY));
        assertEquals(0, leafStorage.scans);
    }

    @Test
    public void dirtyKeyAmountResolutionHandlesBridgeCycles() {
        NetworkStorage root = network();
        NetworkStorage child = network();

        root.mount(new IndexedAvailableStorage(2, 0), StorageMountOptions.priority(0));
        child.mount(new IndexedAvailableStorage(3, 0), StorageMountOptions.priority(0));
        mountBridge(root, new TestNetworkBridgeStorage(child));
        mountBridge(child, new TestNetworkBridgeStorage(root));

        assertEquals(5, root.getStoredAmount(KEY));
    }

    @Test
    public void storageBusChangeNotificationsHandleBridgeCycles() {
        NetworkStorage root = network();
        NetworkStorage child = network();
        StorageBusStorage rootToChild = new StorageBusStorage();
        StorageBusStorage childToRoot = new StorageBusStorage();
        CountingChangeListener rootListener = new CountingChangeListener();
        CountingChangeListener childListener = new CountingChangeListener();

        rootToChild.setConnectedStorage(new CountingAvailableStorage(0), child);
        childToRoot.setConnectedStorage(new CountingAvailableStorage(0), root);
        root.addChangeListener(rootListener);
        child.addChangeListener(childListener);

        mountBridge(root, rootToChild);
        mountBridge(child, childToRoot);
        root.mount(new FixedStorage(1), StorageMountOptions.priority(0));
        root.notifyDirtyKeyChanged(KEY);

        assertEquals(3, rootListener.fullChanges);
        assertEquals(2, childListener.fullChanges);
        assertEquals(1, rootListener.dirtyKeys);
        assertEquals(1, childListener.dirtyKeys);
    }

    @Test
    public void storageBusDirtyKeyAmountResolutionAppliesAvailableContentFilter() {
        NetworkStorage root = network();
        NetworkStorage leaf = network();
        StorageBusStorage storageBus = new StorageBusStorage();

        leaf.mount(new IndexedAvailableStorage(2, 3), StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(new CountingAvailableStorage(0), leaf);
        storageBus.setExtractFilter(filterMatching(KEY));
        storageBus.setFilterAvailableContents(true);
        mountBridge(root, storageBus);

        assertEquals(2, root.getStoredAmount(KEY));
        assertEquals(0, root.getStoredAmount(OTHER_KEY));
    }

    @Test
    public void selfLinkedStorageBusDoesNotCountOwnNetwork() {
        NetworkStorage root = network();
        StorageBusStorage storageBus = new StorageBusStorage();
        KeyCounter available = new KeyCounter();

        root.mount(new IndexedAvailableStorage(2, 0), StorageMountOptions.priority(0));
        storageBus.setConnectedStorage(new CountingAvailableStorage(0), root);
        mountBridge(root, storageBus);

        root.getAvailableStacks(available);

        assertEquals(2, available.get(KEY));
        assertEquals(2, root.getStoredAmount(KEY));
    }

    @Test
    public void stickyStorageDoesNotAcceptUnmatchedKeysBeforeNormalStorage() {
        NetworkStorage network = network();
        InsertingStorage sticky = new InsertingStorage(10, false);
        InsertingStorage normal = new InsertingStorage(10, false);

        network.mount(sticky, StorageMountOptions.builder().sticky(true).build());
        network.mount(normal, StorageMountOptions.priority(0));

        assertEquals(8, network.insert(KEY, 8, Actionable.MODULATE, SOURCE));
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

        assertEquals(5, network.insert(KEY, 8, Actionable.MODULATE, SOURCE));
        assertEquals(5, sticky.inserted);
        assertEquals(0, normal.inserted);
    }

    @Test
    public void nonPreferredStorageCanReceiveInsertedKeysAsFallback() {
        NetworkStorage network = network();
        InsertingStorage fallback = new InsertingStorage(10, false);

        network.mount(fallback, StorageMountOptions.builder().build());

        assertEquals(6, network.insert(KEY, 6, Actionable.MODULATE, SOURCE));
        assertEquals(6, fallback.inserted);
    }

    @Test
    public void preferredStorageIsNotTriedAgainAsFallback() {
        NetworkStorage network = network();
        InsertingStorage preferred = new InsertingStorage(3, true);
        InsertingStorage fallback = new InsertingStorage(10, false);

        network.mount(preferred, StorageMountOptions.priority(0));
        network.mount(fallback, StorageMountOptions.priority(0));

        assertEquals(8, network.insert(KEY, 8, Actionable.MODULATE, SOURCE));
        assertEquals(3, preferred.inserted);
        assertEquals(5, fallback.inserted);
    }

    @Test
    public void removedCraftingOutputInterceptorIsSkippedDuringCurrentInsert() {
        NetworkStorage network = network();
        InsertingStorage removed = new InsertingStorage(10, false);

        network.addCraftingOutputInterceptor(new RemovingCraftingOutputInterceptor(network, removed));
        network.addCraftingOutputInterceptor(removed);

        assertEquals(0, network.insert(KEY, 4, Actionable.MODULATE, SOURCE));
        assertEquals(0, removed.inserted);
    }

    @Test
    public void addedCraftingOutputInterceptorIsAppliedAfterCurrentInsert() {
        NetworkStorage network = network();
        InsertingStorage added = new InsertingStorage(10, false);

        network.addCraftingOutputInterceptor(new AddingCraftingOutputInterceptor(network, added));

        assertEquals(0, network.insert(KEY, 4, Actionable.MODULATE, SOURCE));
        assertEquals(0, added.inserted);

        assertEquals(4, network.insert(KEY, 4, Actionable.MODULATE, SOURCE));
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

        assertEquals(0, network.insert(KEY, 1, Actionable.MODULATE, new MachineSource(new TestActionHost(sourceGrid))));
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

        assertEquals(1, network.insert(KEY, 1, Actionable.MODULATE, new MachineSource(new TestActionHost(sourceGrid))));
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

        assertEquals(
                0,
                network.extract(KEY, 1, Actionable.MODULATE, new MachineSource(new TestActionHost(sourceGrid))));
    }

    private static long priorityAmount(NetworkStorage network) {
        KeyCounter out = new KeyCounter();
        network.forEachAvailableStacksByPriority(false, out::add);
        return out.get(KEY);
    }

    private static NetworkStorage network() {
        return new NetworkStorage(new MockGrid());
    }

    private static void mountBridge(NetworkStorage network, ObservableStorage storage) {
        if (!(storage instanceof NetworkBridge bridge)) {
            throw new IllegalArgumentException("Storage does not implement NetworkBridge");
        }
        network.mount(storage, StorageMountOptions.builder().bridge(bridge).build());
    }

    private static StorageBusStorage filteredStorageBus(NetworkStorage linkedNetwork, KeyFilter filter) {
        StorageBusStorage storageBus = new StorageBusStorage();
        storageBus.setConnectedStorage(new CountingAvailableStorage(0), linkedNetwork);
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

    private static final class ReplacingStorage implements ObservableStorage {

        private final NetworkStorage network;
        private final ObservableStorage replacement;
        private boolean replaced;
        private @Nullable StorageChangeSink sink;

        private ReplacingStorage(NetworkStorage network, ObservableStorage replacement) {
            this.network = network;
            this.replacement = replacement;
        }

        @Override
        public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            if (!this.replaced) {
                this.replaced = true;
                this.network.unmount(this);
                this.network.mount(this.replacement, StorageMountOptions.priority(0));
            }
            return Math.min(amount, 1);
        }

        @Override
        public long getStoredAmount(AEKey key) {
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

    private static final class ReplacingOnScanStorage implements ObservableStorage {

        private final NetworkStorage network;
        private final ObservableStorage replacement;
        private boolean replaced;
        private @Nullable StorageChangeSink sink;

        private ReplacingOnScanStorage(NetworkStorage network, ObservableStorage replacement) {
            this.network = network;
            this.replacement = replacement;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            if (!this.replaced) {
                this.replaced = true;
                this.network.unmount(this);
                this.network.mount(this.replacement, StorageMountOptions.priority(0));
            }
            out.add(KEY, 1);
        }

        @Override
        public long getStoredAmount(AEKey key) {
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

    private static final class FixedStorage implements ObservableStorage {

        private long amount;
        private @Nullable StorageChangeSink sink;

        private FixedStorage(long amount) {
            this.amount = amount;
        }

        @Override
        public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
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
            if (this.amount > 0) {
                out.add(KEY, this.amount);
            }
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
        public IChatComponent getDescription() {
            return new ChatComponentText("Fixed Storage");
        }
    }

    private static final class CountingAvailableStorage implements ObservableStorage {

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
        public void getAvailableStacks(KeyCounter out) {
            this.scans++;
            out.addAll(this.stacks);
        }

        @Override
        public long getStoredAmount(AEKey key) {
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

    private static final class IndexedAvailableStorage implements ObservableStorage {

        private final long keyAmount;
        private final long otherKeyAmount;
        private int scans;
        private @Nullable StorageChangeSink sink;

        private IndexedAvailableStorage(long keyAmount, long otherKeyAmount) {
            this.keyAmount = keyAmount;
            this.otherKeyAmount = otherKeyAmount;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            if (KEY.equals(key)) {
                return this.keyAmount;
            }
            if (OTHER_KEY.equals(key)) {
                return this.otherKeyAmount;
            }
            return 0;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            this.scans++;
            if (this.keyAmount > 0) {
                out.add(KEY, this.keyAmount);
            }
            if (this.otherKeyAmount > 0) {
                out.add(OTHER_KEY, this.otherKeyAmount);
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

    private static final class MixedAvailableStorage implements ObservableStorage {

        private @Nullable StorageChangeSink sink;

        @Override
        public void getAvailableStacks(KeyCounter out) {
            out.add(KEY, 2);
            out.add(FLUID_KEY, 3);
        }

        @Override
        public long getStoredAmount(AEKey key) {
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

    private static final class TestNetworkBridgeStorage implements ObservableStorage, NetworkBridge {

        private final NetworkStorage externalNetwork;
        private final Optional<Predicate<AEKey>> availableFilter;
        private @Nullable StorageChangeSink sink;

        private TestNetworkBridgeStorage(NetworkStorage externalNetwork) {
            this(externalNetwork, Optional.empty());
        }

        private TestNetworkBridgeStorage(NetworkStorage externalNetwork, Predicate<AEKey> availableFilter) {
            this(externalNetwork, Optional.of(availableFilter));
        }

        private TestNetworkBridgeStorage(NetworkStorage externalNetwork, Optional<Predicate<AEKey>> availableFilter) {
            this.externalNetwork = externalNetwork;
            this.availableFilter = availableFilter;
        }

        @Override
        public NetworkStorage getLinkedNetwork() {
            return this.externalNetwork;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return this.externalNetwork.getStoredAmount(key);
        }

        @Override
        public void projectAvailableStacks(StorageGraphProjection projection, StorageGraphProjection.Branch branch,
                Optional<Predicate<AEKey>> filter) {
            projection.projectAvailableStacks(this.externalNetwork, branch, combine(filter));
        }

        @Override
        public void projectAvailableStacksByPriority(StorageGraphProjection projection,
                StorageGraphProjection.Branch branch, Optional<Predicate<AEKey>> filter) {
            projection.projectAvailableStacksByPriority(this.externalNetwork, branch, combine(filter));
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Test Network Bridge Storage");
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        private Optional<Predicate<AEKey>> combine(Optional<Predicate<AEKey>> inheritedFilter) {
            if (!this.availableFilter.isPresent()) {
                return inheritedFilter;
            }

            Predicate<AEKey> localFilter = this.availableFilter.get();
            return Optional.of(inheritedFilter.map(existing -> existing.and(localFilter)).orElse(localFilter));
        }
    }

    private static final class NullLinkedNetworkBridgeStorage implements ObservableStorage, NetworkBridge {

        private final long amount;
        private @Nullable StorageChangeSink sink;

        private NullLinkedNetworkBridgeStorage(long amount) {
            this.amount = amount;
        }

        @Override
        public NetworkStorage getLinkedNetwork() {
            return null;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            out.add(KEY, this.amount);
        }

        @Override
        public long getStoredAmount(AEKey key) {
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

    private static final class InsertingStorage implements ObservableStorage {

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
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            long accepted = Math.min(this.capacity - this.inserted, amount);
            if (mode == Actionable.MODULATE) {
                this.inserted += accepted;
                if (this.sink != null) {
                    this.sink.recordExactDelta(what, accepted);
                }
            }
            return accepted;
        }

        @Override
        public long getStoredAmount(AEKey key) {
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

    private static final class RemovingCraftingOutputInterceptor implements MEStorage {

        private final NetworkStorage network;
        private final MEStorage removed;

        private RemovingCraftingOutputInterceptor(NetworkStorage network, MEStorage removed) {
            this.network = network;
            this.removed = removed;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            this.network.removeCraftingOutputInterceptor(this.removed);
            return 0;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Removing Crafting Output Interceptor");
        }
    }

    private static final class AddingCraftingOutputInterceptor implements MEStorage {

        private final NetworkStorage network;
        private final MEStorage added;

        private AddingCraftingOutputInterceptor(NetworkStorage network, MEStorage added) {
            this.network = network;
            this.added = added;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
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

    private static final class CountingChangeListener implements StorageChangeListener {

        private int fullChanges;
        private int dirtyKeys;

        @Override
        public void onExactChange(AEKey key, long delta) {}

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
