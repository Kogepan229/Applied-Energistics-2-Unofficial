package appeng.container.implementations;

import java.util.Iterator;

import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;

final class IncrementalUpdateHelper implements Iterable<AEKey> {

    private final Object2LongMap<AEKey> serialByKey = new Object2LongOpenHashMap<>();
    private final Long2ObjectMap<AEKey> keyBySerial = new Long2ObjectOpenHashMap<>();
    private final ObjectOpenHashSet<AEKey> changes = new ObjectOpenHashSet<>();

    private long nextSerial = 1;
    private boolean fullUpdate = true;

    IncrementalUpdateHelper() {
        this.serialByKey.defaultReturnValue(0);
    }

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
        this.keyBySerial.clear();
        this.changes.clear();
        this.fullUpdate = true;
        this.nextSerial = 1;
    }

    void commitChanges() {
        this.changes.clear();
        this.fullUpdate = false;
    }

    long getOrAssignSerial(AEKey key) {
        long serial = this.serialByKey.getLong(key);
        if (serial != 0) {
            return serial;
        }

        long newSerial = this.nextSerial++;
        this.serialByKey.put(key, newSerial);
        this.keyBySerial.put(newSerial, key);
        return newSerial;
    }

    long getSerial(AEKey key) {
        return this.serialByKey.getLong(key);
    }

    @Nullable
    AEKey getBySerial(long serial) {
        return this.keyBySerial.get(serial);
    }

    void removeSerial(long serial) {
        AEKey key = this.keyBySerial.remove(serial);
        if (key != null) {
            this.serialByKey.removeLong(key);
        }
    }

    @Override
    public Iterator<AEKey> iterator() {
        return this.changes.iterator();
    }
}
