package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKeyType;
import appeng.api.storage.data.IAEStackType;

/**
 * AEKey based storage cell inventory.
 * <p>
 * Cell implementations are responsible for persisting their own backing item data when modified.
 */
@NullMarked
public interface StorageCell extends MountableStorage {

    IAEStackType<?> getStackType();

    /** Storage routing and quantities use key types; getStackType remains the legacy cell integration boundary. */
    default AEKeyType getKeyType() {
        return getStackType().getKeyType();
    }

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
