package addon.storage;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.CellState;
import appeng.api.storage.StorageCellRouting;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.Subscription;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStackType;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

/** A cell compiled against appeng.api only, with no CellInventory inheritance. */
@NullMarked
public final class ExampleRoutingCell implements StorageCellRouting {

    private final long capacity;
    private final Object2LongOpenHashMap<AEKey> amounts = new Object2LongOpenHashMap<>();
    private final List<PresenceListener> listeners = new ArrayList<>();
    private @Nullable StorageChangeSink sink;
    public int scans;
    public int preferences;
    public int transfers;

    public ExampleRoutingCell(long capacity) {
        this.capacity = capacity;
    }

    public void set(AEKey key, long amount) {
        long before = amounts.getLong(key);
        if (amount == 0) amounts.removeLong(key);
        else amounts.put(key, amount);
        if ((before > 0) != (amount > 0)) {
            for (PresenceListener listener : listeners) listener.presenceChanged(key, amount > 0);
        }
        if (sink != null) sink.recordDirtyKey(key);
    }

    public int listenerCount() {
        return listeners.size();
    }

    public void resetCounts() {
        scans = preferences = transfers = 0;
    }

    @Override
    public Subscription subscribePresence(PresenceListener listener) {
        listeners.add(listener);
        return new Subscription() {

            private boolean closed;

            @Override
            public void close() {
                if (!closed) listeners.remove(listener);
                closed = true;
            }
        };
    }

    @Override
    public boolean isPreferredOnlyWhenPresent() {
        return true;
    }

    @Override
    public boolean isPreferredStorageFor(AEKey key, BaseActionSource source) {
        preferences++;
        return readAmount(key) > 0;
    }

    @Override
    public boolean canExtractAfterInsert(AEKey key, BaseActionSource source) {
        return true;
    }

    @Override
    public boolean isPreferredAfterInsert(AEKey key, BaseActionSource source) {
        return true;
    }

    @Override
    public long readAmount(AEKey key) {
        return amounts.getLong(key);
    }

    @Override
    public void visitAmounts(AmountVisitor visitor) {
        scans++;
        for (var entry : amounts.object2LongEntrySet()) {
            if (!visitor.visit(entry.getKey(), entry.getLongValue())) return;
        }
    }

    @Override
    public long simulateInsert(AEKey key, long amount, BaseActionSource source) {
        transfers++;
        return Math.min(amount, Math.max(0, capacity - readAmount(key)));
    }

    @Override
    public long insert(AEKey key, long amount, BaseActionSource source) {
        long accepted = simulateInsert(key, amount, source);
        if (accepted > 0) set(key, readAmount(key) + accepted);
        return accepted;
    }

    @Override
    public long simulateExtract(AEKey key, long amount, BaseActionSource source) {
        transfers++;
        return Math.min(amount, readAmount(key));
    }

    @Override
    public long extract(AEKey key, long amount, BaseActionSource source) {
        long extracted = simulateExtract(key, amount, source);
        if (extracted > 0) set(key, readAmount(key) - extracted);
        return extracted;
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {
        this.sink = sink;
    }

    @Override
    public IAEStackType<?> getStackType() {
        return java.util.Objects.requireNonNull(AEStackTypeRegistry.getType("item"));
    }

    @Override
    public CellState getStatus() {
        return amounts.isEmpty() ? CellState.EMPTY : CellState.NOT_EMPTY;
    }

    @Override
    public double getIdleDrain() {
        return 0;
    }

    @Override
    public void persist() {}

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("Example routing cell");
    }
}
