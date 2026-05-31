package appeng.api.storage;

import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.storage.data.IAEStackType;
import appeng.api.util.DimensionalCoord;
import appeng.tile.inventory.IAEStackInventory;

@NullMarked
public interface StorageScanTargets {

    void addCell(ItemStack displayStack, MEStorage storage, IAEStackType<?> type, int slot,
            @Nullable IAEStackInventory configInv, DimensionalCoord location, long typesUsed, long typesTotal,
            long bytesUsed, long bytesTotal);

    void addPartitionedStorage(ItemStack displayStack, IAEStackType<?> type, IAEStackInventory configInv,
            DimensionalCoord location);
}
