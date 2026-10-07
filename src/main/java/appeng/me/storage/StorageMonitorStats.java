package appeng.me.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.storage.StorageFullChangeReason;

@NullMarked
final class StorageMonitorStats {

    private final long[] fullDirtyCounts = new long[StorageFullChangeReason.values().length];

    long fullRebuildCount;
    long exactChangeCount;
    StorageFullChangeReason lastFullDirtyReason = StorageFullChangeReason.UNSPECIFIED;
    String lastFullDirtySource = "";
    int lastFullRebuildKeyCount;
    int lastDirtyKeyFlushChangedKeyCount;
    int lastDirtyKeyFlushPendingKeyCount;

    void recordFullDirty(StorageFullChangeReason reason, String source) {
        StorageFullChangeReason actualReason = reason == null ? StorageFullChangeReason.UNSPECIFIED : reason;
        this.fullDirtyCounts[actualReason.ordinal()]++;
        this.lastFullDirtyReason = actualReason;
        this.lastFullDirtySource = source == null ? "" : source;
    }

    long getFullDirtyCount(StorageFullChangeReason reason) {
        return this.fullDirtyCounts[reason.ordinal()];
    }

    void recordFullRebuild(int keyCount) {
        this.fullRebuildCount++;
        this.lastFullRebuildKeyCount = keyCount;
        this.lastDirtyKeyFlushChangedKeyCount = 0;
        this.lastDirtyKeyFlushPendingKeyCount = 0;
    }

    void recordExactChange() {
        this.exactChangeCount++;
    }

    void startDirtyKeyFlush(int pendingKeyCount) {
        this.lastDirtyKeyFlushPendingKeyCount = pendingKeyCount;
        this.lastDirtyKeyFlushChangedKeyCount = 0;
    }

    void recordDirtyKeyChanged() {
        this.lastDirtyKeyFlushChangedKeyCount++;
    }
}
