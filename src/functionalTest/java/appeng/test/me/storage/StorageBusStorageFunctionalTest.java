package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.config.IncludeExclude;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.ObservableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageFullChangeReason;
import appeng.me.storage.DebugPolledExternalStorage;
import appeng.me.storage.StorageBusStorage;
import appeng.util.prioritylist.KeyFilter;

@NullMarked
public class StorageBusStorageFunctionalTest {

    private static final AEItemKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey OTHER_KEY = AEItemKey.of(new ItemStack(Items.diamond));
    private static final BaseActionSource SOURCE = new BaseActionSource();

    @Test
    public void writeOnlyStorageBusDoesNotPreferStoredKeys() {
        StorageBusStorage storage = storageWithStoredKey();
        storage.setAccessRestriction(AccessRestriction.WRITE);

        assertFalse(storage.isPreferredStorageFor(KEY, SOURCE));
    }

    @Test
    public void extractFilterRejectsStoredKeysForPreferredStorage() {
        StorageBusStorage storage = storageWithStoredKey();
        storage.setAccessRestriction(AccessRestriction.READ_WRITE);
        storage.setExtractFilter(filterMatching(OTHER_KEY));

        assertFalse(storage.isPreferredStorageFor(KEY, SOURCE));
    }

    @Test
    public void readableExtractableStoredKeysArePreferred() {
        StorageBusStorage storage = storageWithStoredKey();
        storage.setAccessRestriction(AccessRestriction.READ_WRITE);
        storage.setExtractFilter(filterMatching(KEY));

        assertTrue(storage.isPreferredStorageFor(KEY, SOURCE));
    }

    @Test
    public void storageFilterRejectsOperationsAndListingEvenWithoutExtractFilter() {
        StorageBusStorage storage = storageWithStoredKey();
        storage.setAccessRestriction(AccessRestriction.READ_WRITE);
        storage.setStorageFilter(filterMatching(OTHER_KEY));

        KeyCounter available = new KeyCounter();
        storage.getAvailableStacks(available);

        assertEquals(0, available.get(KEY));
        assertFalse(storage.isPreferredStorageFor(KEY, SOURCE));
        assertEquals(0, storage.insert(KEY, 1, Actionable.MODULATE, SOURCE));
        assertEquals(0, storage.extract(KEY, 1, Actionable.MODULATE, SOURCE));
    }

    @Test
    public void polledExternalStorageChangeReportsFullDirty() {
        StorageBusStorage storage = storageWithStoredKey();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setChangeSink(sink);

        storage.reportPolledExternalStorageChanged();

        assertEquals(1, sink.fullDirty);
    }

    @Test
    public void unchangedSettingsDoNotReportFullDirty() {
        StorageBusStorage storage = new StorageBusStorage();
        ObservableStorage backingStorage = new StoredKeyStorage();
        KeyFilter filter = filterMatching(KEY);
        CountingChangeSink sink = new CountingChangeSink();
        storage.setConnectedStorage(backingStorage, null);
        storage.setChangeSink(sink);

        storage.setAccessRestriction(AccessRestriction.WRITE);
        storage.setPartitionMode(IncludeExclude.BLACKLIST);
        storage.setStorageFilter(filter);
        storage.setInsertFilter(filter);
        storage.setExtractFilter(filter);
        storage.setFilterAvailableContents(true);
        storage.setVisibleWithoutReadAccess(true);

        assertEquals(7, sink.fullDirty);
        assertEquals(StorageFullChangeReason.STORAGE_BUS_SETTINGS_CHANGED, sink.lastFullDirtyReason);

        storage.setConnectedStorage(backingStorage, null);
        storage.setAccessRestriction(AccessRestriction.WRITE);
        storage.setPartitionMode(IncludeExclude.BLACKLIST);
        storage.setStorageFilter(filter);
        storage.setInsertFilter(filter);
        storage.setExtractFilter(filter);
        storage.setFilterAvailableContents(true);
        storage.setVisibleWithoutReadAccess(true);

        assertEquals(7, sink.fullDirty);
    }

    @Test
    public void debugPolledSnapshotValidationAcceptsMatchingVisibleContents() {
        StorageBusStorage storage = new StorageBusStorage();
        StoredKeyStorage backingStorage = new StoredKeyStorage();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setConnectedStorage(backingStorage, null);
        storage.setChangeSink(sink);

        assertTrue(storage.validatePolledExternalStorageSnapshot(backingStorage));
        assertEquals(0, sink.fullDirty);
    }

    @Test
    public void debugPolledSnapshotValidationReportsFullDirtyForMismatch() {
        StorageBusStorage storage = new StorageBusStorage();
        MismatchedDebugStorage backingStorage = new MismatchedDebugStorage();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setConnectedStorage(backingStorage, null);
        storage.setChangeSink(sink);

        assertFalse(storage.validatePolledExternalStorageSnapshot(backingStorage));
        assertEquals(1, sink.fullDirty);
    }

    @Test
    public void delegateExactDeltaIsForwardedForVisibleKeys() {
        StorageBusStorage storage = new StorageBusStorage();
        ReportingStorage backingStorage = new ReportingStorage();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setConnectedStorage(backingStorage, null);
        storage.setStorageFilter(filterMatching(KEY));
        storage.setChangeSink(sink);

        backingStorage.reportExact(KEY, 3);

        assertEquals(3, sink.exactDelta);
        assertEquals(0, sink.dirtyKeys);
    }

    @Test
    public void delegateExactDeltaIsSuppressedForHiddenKeys() {
        StorageBusStorage storage = new StorageBusStorage();
        ReportingStorage backingStorage = new ReportingStorage();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setConnectedStorage(backingStorage, null);
        storage.setStorageFilter(filterMatching(OTHER_KEY));
        storage.setChangeSink(sink);

        backingStorage.reportExact(KEY, 3);
        backingStorage.reportDirty(KEY);

        assertEquals(0, sink.exactDelta);
        assertEquals(0, sink.dirtyKeys);
    }

    @Test
    public void delegateFullDirtyIsSuppressedWhenStorageBusCannotListContents() {
        StorageBusStorage storage = new StorageBusStorage();
        ReportingStorage backingStorage = new ReportingStorage();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setConnectedStorage(backingStorage, null);
        storage.setAccessRestriction(AccessRestriction.WRITE);
        storage.setChangeSink(sink);

        backingStorage.reportFullDirty();

        assertEquals(0, sink.fullDirty);
    }

    @Test
    public void delegateReplacementMaintainsFilteredChangeSink() {
        StorageBusStorage storage = new StorageBusStorage();
        ReportingStorage first = new ReportingStorage();
        ReportingStorage second = new ReportingStorage();
        CountingChangeSink sink = new CountingChangeSink();
        storage.setConnectedStorage(first, null);
        storage.setChangeSink(sink);

        storage.setConnectedStorage(second, null);
        first.reportExact(KEY, 1);
        second.reportExact(KEY, 2);

        assertEquals(2, sink.exactDelta);
    }

    @Test
    public void amountIndexedAccessIsFilteredForDirectStorageBusQueries() {
        StorageBusStorage storage = new StorageBusStorage();
        storage.setConnectedStorage(new ReportingStorage(), null);
        storage.setStorageFilter(filterMatching(OTHER_KEY));

        assertEquals(0, storage.getStoredAmount(KEY));
    }

    private static StorageBusStorage storageWithStoredKey() {
        StorageBusStorage storage = new StorageBusStorage();
        storage.setConnectedStorage(new StoredKeyStorage(), null);
        return storage;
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

    private static final class StoredKeyStorage implements ObservableStorage, DebugPolledExternalStorage {

        @Override
        public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            return KEY.equals(what) ? Math.min(1, amount) : 0;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            return KEY.equals(what) ? amount : 0;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            out.add(KEY, 1);
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return KEY.equals(key) ? 1 : 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {}

        @Override
        public void debugCollectFreshAvailableStacks(KeyCounter out) {
            out.add(KEY, 1);
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Stored Key Storage");
        }
    }

    private static final class MismatchedDebugStorage implements ObservableStorage, DebugPolledExternalStorage {

        @Override
        public void getAvailableStacks(KeyCounter out) {
            out.add(KEY, 1);
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return KEY.equals(key) ? 1 : 0;
        }

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {}

        @Override
        public void debugCollectFreshAvailableStacks(KeyCounter out) {
            out.add(KEY, 2);
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Mismatched Debug Storage");
        }
    }

    private static final class ReportingStorage implements ObservableStorage, DebugPolledExternalStorage {

        private @Nullable StorageChangeSink sink;

        @Override
        public void setChangeSink(@Nullable StorageChangeSink sink) {
            this.sink = sink;
        }

        @Override
        public long getStoredAmount(AEKey key) {
            return KEY.equals(key) ? 1 : 0;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            out.add(KEY, 1);
        }

        @Override
        public void debugCollectFreshAvailableStacks(KeyCounter out) {
            out.add(KEY, 1);
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Reporting Storage");
        }

        private void reportExact(AEKey key, long delta) {
            StorageChangeSink currentSink = this.sink;
            if (currentSink != null) {
                currentSink.recordExactDelta(key, delta);
            }
        }

        private void reportDirty(AEKey key) {
            StorageChangeSink currentSink = this.sink;
            if (currentSink != null) {
                currentSink.recordDirtyKey(key);
            }
        }

        private void reportFullDirty() {
            StorageChangeSink currentSink = this.sink;
            if (currentSink != null) {
                currentSink.recordFullDirty();
            }
        }
    }

    private static final class CountingChangeSink implements StorageChangeSink {

        private long exactDelta;
        private int dirtyKeys;
        private int fullDirty;
        private @Nullable StorageFullChangeReason lastFullDirtyReason;

        @Override
        public void recordExactDelta(AEKey key, long delta) {
            this.exactDelta += delta;
        }

        @Override
        public void recordDirtyKey(AEKey key) {
            this.dirtyKeys++;
        }

        @Override
        public void recordFullDirty() {
            this.fullDirty++;
        }

        @Override
        public void recordFullDirty(StorageFullChangeReason reason, String source) {
            this.fullDirty++;
            this.lastFullDirtyReason = reason;
        }
    }
}
