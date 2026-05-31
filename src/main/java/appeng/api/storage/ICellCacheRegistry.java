package appeng.api.storage;

/**
 * For storage cell inventories to easily get bytes informations
 */
public interface ICellCacheRegistry {

    boolean canGetInv();

    long getTotalBytes();

    long getFreeBytes();

    long getUsedBytes();

    long getTotalTypes();

    long getFreeTypes();

    long getUsedTypes();

    CellState getCellStatus();

    default StorageChannel getStorageChannel() {
        return StorageChannel.ITEMS;
    }

    TYPE getCellType();

    enum TYPE {
        ITEM,
        FLUID,
        ESSENTIA
    }

}
