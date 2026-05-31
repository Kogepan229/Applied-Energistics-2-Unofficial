package appeng.container.implementations;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import javax.annotation.Nullable;

import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;

import appeng.api.stacks.AEKey;

final class IncrementalUpdateHelper implements Iterable<AEKey> {

    private final BiMap<AEKey, Long> serialByKey = HashBiMap.create();
    private final Set<AEKey> changes = new HashSet<>();

    private long nextSerial = 1;
    private boolean fullUpdate = true;

    boolean isFullUpdate() {
        return this.fullUpdate;
    }

    boolean hasChanges() {
        return this.fullUpdate || !this.changes.isEmpty();
    }

    void addChange(AEKey key) {
        this.changes.add(key);
    }

    void reset() {
        this.serialByKey.clear();
        this.changes.clear();
        this.fullUpdate = true;
        this.nextSerial = 1;
    }

    void commitChanges() {
        this.changes.clear();
        this.fullUpdate = false;
    }

    long getOrAssignSerial(AEKey key) {
        Long serial = this.serialByKey.get(key);
        if (serial != null) {
            return serial;
        }

        long newSerial = this.nextSerial++;
        this.serialByKey.put(key, newSerial);
        return newSerial;
    }

    @Nullable
    Long getSerial(AEKey key) {
        return this.serialByKey.get(key);
    }

    @Nullable
    AEKey getBySerial(long serial) {
        return this.serialByKey.inverse().get(serial);
    }

    void removeSerial(long serial) {
        this.serialByKey.inverse().remove(serial);
    }

    @Override
    public Iterator<AEKey> iterator() {
        return this.changes.iterator();
    }
}
