package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.common.util.ForgeDirection;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.networking.events.MENetworkEventSubscribe;
import appeng.api.networking.events.MENetworkPowerStatusChange;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKey;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.IStorageScanProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageMounts;
import appeng.api.storage.StorageScanTargets;
import appeng.api.storage.data.IAEStackType;
import appeng.api.util.DimensionalCoord;
import appeng.me.GridConnection;
import appeng.me.GridNode;
import appeng.me.cache.GridStorageCache;
import appeng.test.mockme.MockGridBlock;
import appeng.test.mockme.MockGridMachine;
import appeng.tile.inventory.IAEStackInventory;

@NullMarked
public class GridStorageCacheFunctionalTest {

    @Test
    public void requestUpdateRefreshesOnlyTheRequestedNodeProvider() throws Exception {
        TestStorageProvider first = new TestStorageProvider("first");
        TestStorageProvider second = new TestStorageProvider("second");
        GridNode firstNode = new GridNode(new ProviderGridBlock(first));
        GridNode secondNode = new GridNode(new ProviderGridBlock(second));

        new GridConnection(firstNode, secondNode, ForgeDirection.UNKNOWN);

        assertEquals(1, first.mounts);
        assertEquals(1, second.mounts);

        IStorageProvider.requestUpdate(firstNode);

        assertEquals(2, first.mounts);
        assertEquals(1, second.mounts);
    }

    @Test
    public void refreshNodeStorageProviderRejectsNodesWithoutStorageProvider() {
        GridNode node = new GridNode(new MockGridBlock());
        node.updateState();

        IStorageGrid storageGrid = node.getGrid().getCache(IStorageGrid.class);

        assertThrows(IllegalArgumentException.class, () -> storageGrid.refreshNodeStorageProvider(node));
    }

    @Test
    public void storageProviderCanRefreshDuringInitialPowerStatusEvent() {
        EventRefreshingStorageProvider provider = new EventRefreshingStorageProvider("provider");
        GridNode node = new GridNode(new ProviderGridBlock(provider));
        provider.node = node;

        node.updateState();

        assertEquals(1, provider.powerEvents);
        assertEquals(2, provider.getMounts());
    }

    @Test
    public void collectStorageScanTargetsVisitsScanProviders() throws Exception {
        TestScanStorageProvider first = new TestScanStorageProvider("first");
        TestStorageProvider second = new TestStorageProvider("second");
        GridNode firstNode = new GridNode(new ProviderGridBlock(first));
        GridNode secondNode = new GridNode(new ProviderGridBlock(second));

        new GridConnection(firstNode, secondNode, ForgeDirection.UNKNOWN);

        GridStorageCache storageGrid = firstNode.getGrid().getCache(IStorageGrid.class);
        storageGrid.collectStorageScanTargets(NOOP_SCAN_TARGETS);

        assertEquals(1, first.scans);
    }

    @Test
    public void networkInventoryUsesNetworkStorageDirectly() {
        GridNode node = new GridNode(new MockGridBlock());
        node.updateState();

        GridStorageCache storageGrid = node.getGrid().getCache(IStorageGrid.class);

        assertSame(storageGrid.getNetworkStorage(), storageGrid.getInventory());
    }

    private static final class ProviderGridBlock extends MockGridBlock {

        private final TestStorageProvider provider;

        private ProviderGridBlock(TestStorageProvider provider) {
            this.provider = provider;
        }

        @Override
        public TestStorageProvider getMachine() {
            return this.provider;
        }
    }

    private static class TestStorageProvider extends MockGridMachine implements IStorageProvider {

        private final MountableStorage storage;
        private int mounts;

        private TestStorageProvider(String name) {
            this.storage = new NamedStorage(name);
        }

        @Override
        public void mountInventories(StorageMounts storageMounts) {
            this.mounts++;
            storageMounts.mount(this.storage);
        }

        int getMounts() {
            return this.mounts;
        }
    }

    private static final class TestScanStorageProvider extends TestStorageProvider implements IStorageScanProvider {

        private int scans;

        private TestScanStorageProvider(String name) {
            super(name);
        }

        @Override
        public void collectStorageScanTargets(StorageScanTargets targets) {
            this.scans++;
        }
    }

    public static final class EventRefreshingStorageProvider extends TestStorageProvider {

        @Nullable
        private GridNode node;
        private int powerEvents;

        private EventRefreshingStorageProvider(String name) {
            super(name);
        }

        @MENetworkEventSubscribe
        public void powerStatusChanged(MENetworkPowerStatusChange event) {
            this.powerEvents++;
            IStorageProvider.requestUpdate(this.node);
        }
    }

    private static final class NamedStorage implements MountableStorage {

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

        private final String name;

        private NamedStorage(String name) {
            this.name = name;
        }

        @Override
        public long readAmount(AEKey key) {
            return 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {}

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText(this.name);
        }
    }

    private static final StorageScanTargets NOOP_SCAN_TARGETS = new StorageScanTargets() {

        @Override
        public void addCell(ItemStack displayStack, MEStorage storage, IAEStackType<?> type, int slot,
                @Nullable IAEStackInventory configInv, DimensionalCoord location, long typesUsed, long typesTotal,
                long bytesUsed, long bytesTotal) {}

        @Override
        public void addPartitionedStorage(ItemStack displayStack, IAEStackType<?> type, IAEStackInventory configInv,
                DimensionalCoord location) {}
    };
}
