package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.IGridNode;
import appeng.api.networking.storage.IStorageGrid;

@NullMarked
public interface IStorageProvider {

    void mountInventories(StorageMounts storageMounts);

    static void requestUpdate(@Nullable IGridNode node) {
        if (node != null && node.getGrid() != null) {
            ((IStorageGrid) node.getGrid().getCache(IStorageGrid.class)).refreshNodeStorageProvider(node);
        }
    }
}
