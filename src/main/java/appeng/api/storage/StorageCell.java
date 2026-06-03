package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.storage.data.IAEStackType;

/**
 * AEKey based storage cell inventory.
 * <p>
 * Cell implementations are responsible for persisting their own backing item data when modified.
 */
@NullMarked
public interface StorageCell extends AmountIndexedStorage {

    IAEStackType<?> getStackType();

    CellState getStatus();

    double getIdleDrain();

    default boolean isSticky() {
        return false;
    }

    default boolean canFitInsideCell() {
        return true;
    }

    void persist();
}
