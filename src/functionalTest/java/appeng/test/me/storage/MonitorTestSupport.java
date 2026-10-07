package appeng.test.me.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.InventorySnapshot;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCandidateQuery;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageMonitor;
import appeng.test.mockme.MockGrid;

@NullMarked
public final class MonitorTestSupport {

    private MonitorTestSupport() {}

    public static InventorySnapshot snapshot(StorageMonitor monitor) {
        KeyCounter amounts = new KeyCounter();
        monitor.forEachStoredCandidate(StorageCandidateQuery.all(), (key, amount) -> {
            amounts.add(key, amount);
            return true;
        });
        return new InventorySnapshot(amounts);
    }

    /** Isolates monitor index and notification tests from network routing and source invalidation. */
    static class ReadOnlyNetwork extends NetworkStorage {

        private final MEStorage contents;

        ReadOnlyNetwork(MEStorage contents) {
            super(new MockGrid());
            this.contents = contents;
        }

        @Override
        public long readAmount(AEKey key) {
            return contents.readAmount(key);
        }

        @Override
        public void visitAmounts(AmountVisitor sink) {
            contents.visitAmounts(sink);
        }
    }
}
