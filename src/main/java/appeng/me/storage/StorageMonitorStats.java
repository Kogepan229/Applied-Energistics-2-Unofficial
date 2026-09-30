package appeng.me.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.storage.StorageFullChangeReason;

@NullMarked
final class StorageMonitorStats {

    private final long[] fullDirtyCounts = new long[StorageFullChangeReason.values().length];

    long fullRebuildCount;
    long exactFlushCount;
    StorageFullChangeReason lastFullDirtyReason = StorageFullChangeReason.UNSPECIFIED;
    String lastFullDirtySource = "";
    int lastFullRebuildKeyCount;
    int lastExactFlushChangedKeyCount;
    int lastExactFlushPendingKeyCount;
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
        this.lastExactFlushChangedKeyCount = 0;
        this.lastExactFlushPendingKeyCount = 0;
        this.lastDirtyKeyFlushChangedKeyCount = 0;
        this.lastDirtyKeyFlushPendingKeyCount = 0;
    }

    void recordExactFlush(int pendingKeyCount, int changedKeyCount) {
        this.exactFlushCount++;
        this.lastExactFlushPendingKeyCount = pendingKeyCount;
        this.lastExactFlushChangedKeyCount = changedKeyCount;
    }

    void startDirtyKeyFlush(int pendingKeyCount) {
        this.lastDirtyKeyFlushPendingKeyCount = pendingKeyCount;
        this.lastDirtyKeyFlushChangedKeyCount = 0;
    }

    void recordDirtyKeyChanged() {
        this.lastDirtyKeyFlushChangedKeyCount++;
    }
}
