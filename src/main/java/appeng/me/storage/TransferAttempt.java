package appeng.me.storage;

import java.util.Collections;
import java.util.Objects;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.RoutedStorage;
import appeng.api.storage.StorageCell;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

/**
 * One synchronous, single-key, single-direction routing attempt. Only forwarding calls share it; independent public
 * calls always start another attempt. Successful leaves are visited once in both simulation and modulation. Probes
 * returning zero and preference queries do not consume a leaf. Storage and topology must stay stable during simulation.
 */
@ApiStatus.Internal
@NullMarked
final class TransferAttempt implements appeng.api.storage.TransferContext {

    private static final ThreadLocal<Pool> POOL = ThreadLocal.withInitial(Pool::new);
    private Actionable mode = Actionable.SIMULATE;
    private boolean insert;
    private @Nullable AEKey key;
    private @Nullable BaseActionSource source;

    static @Nullable TransferAttempt from(appeng.api.storage.@Nullable TransferContext context) {
        return (TransferAttempt) context;
    }

    @Override
    public AEKey key() {
        return Objects.requireNonNull(key, "Expired transfer context");
    }

    @Override
    public BaseActionSource source() {
        return Objects.requireNonNull(source, "Expired transfer context");
    }

    private @Nullable Object firstOwner;
    private @Nullable ReferenceOpenHashSet<Object> otherOwners;
    private @Nullable StorageCell firstInsertedCell;
    private @Nullable ReferenceOpenHashSet<StorageCell> otherInsertedCells;

    static long run(MEStorage storage, AEKey key, long amount, BaseActionSource source, Actionable mode,
            boolean insert) {
        MEStorage.checkPreconditions(key, amount, source);
        if (amount == 0) return 0;
        Pool pool = POOL.get();
        TransferAttempt attempt = pool.size == 0 ? new TransferAttempt()
                : Objects.requireNonNull(pool.idle[--pool.size]);
        if (pool.size < pool.idle.length) pool.idle[pool.size] = null;
        attempt.mode = mode;
        attempt.insert = insert;
        attempt.key = key;
        attempt.source = source;
        try {
            return attempt.transfer(storage, amount);
        } finally {
            attempt.key = null;
            attempt.source = null;
            attempt.firstOwner = null;
            attempt.otherOwners = null;
            attempt.firstInsertedCell = null;
            attempt.otherInsertedCells = null;
            if (pool.size < pool.idle.length) pool.idle[pool.size++] = attempt;
        }
    }

    private TransferAttempt() {}

    public boolean isSimulation() {
        return mode == Actionable.SIMULATE;
    }

    public long transfer(MEStorage storage, long amount) {
        AEKey key = key();
        BaseActionSource source = source();
        MEStorage.checkPreconditions(key, amount, source);
        if (amount == 0) return 0;
        if (storage instanceof RoutedStorage routed) {
            return insert ? routed.routeInsert(key, amount, source, this)
                    : routed.routeExtract(key, amount, source, this);
        }
        Object owner = storage.getTransferIdentity();
        if (succeeded(owner)) return 0;
        long result = insert
                ? (isSimulation() ? storage.simulateInsert(key, amount, source) : storage.insert(key, amount, source))
                : (isSimulation() ? storage.simulateExtract(key, amount, source)
                        : storage.extract(key, amount, source));
        if (result > 0) {
            if (firstOwner == null) firstOwner = owner;
            else {
                if (otherOwners == null) otherOwners = new ReferenceOpenHashSet<>(2);
                otherOwners.add(owner);
            }
            if (isSimulation() && insert && storage instanceof CellInventory cell) recordInsertedCell(cell);
        }
        return result;
    }

    private boolean succeeded(Object owner) {
        return owner == firstOwner || otherOwners != null && otherOwners.contains(owner);
    }

    public boolean canExtract(MEStorage storage) {
        AEKey key = key();
        BaseActionSource source = source();
        if (storage instanceof RoutedStorage routed) return routed.canExtract(key, source, this);
        if (isSimulation() && insert && succeeded(storage.getTransferIdentity()))
            return storage.canExtractAfterInsert(key, source);
        return storage.canExtract(key, source);
    }

    public boolean isPreferred(MEStorage storage) {
        AEKey key = key();
        BaseActionSource source = source();
        if (storage instanceof RoutedStorage routed) return routed.isPreferredStorageFor(key, source, this);
        if (isSimulation() && insert && succeeded(storage.getTransferIdentity()))
            return storage.isPreferredAfterInsert(key, source);
        return storage.isPreferredStorageFor(key, source);
    }

    private void recordInsertedCell(StorageCell cell) {
        if (firstInsertedCell == null) firstInsertedCell = cell;
        else if (cell != firstInsertedCell) {
            if (otherInsertedCells == null) {
                otherInsertedCells = new ReferenceOpenHashSet<>(2);
                otherInsertedCells.add(firstInsertedCell);
            }
            otherInsertedCells.add(cell);
        }
    }

    Iterable<StorageCell> insertedCells() {
        return otherInsertedCells != null ? otherInsertedCells
                : firstInsertedCell == null ? Collections.emptyList() : Collections.singleton(firstInsertedCell);
    }

    private static final class Pool {

        final @Nullable TransferAttempt[] idle = new TransferAttempt[2];
        int size;
    }
}
