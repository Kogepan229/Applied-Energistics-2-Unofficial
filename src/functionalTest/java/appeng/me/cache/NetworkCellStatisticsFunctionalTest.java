package appeng.me.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.CellState;
import appeng.me.storage.ItemCellInventory;
import appeng.test.mockme.MockGrid;
import appeng.test.stacks.StorageOnlyKey;

@NullMarked
class NetworkCellStatisticsFunctionalTest {

    @Test
    void groupsCellModelsWithoutContentsNbtAndReplacesTotalsOnRefresh() throws Exception {
        var empty = new ItemCellInventory(cellStack(), null);
        var occupied = new ItemCellInventory(cellStack(), null);
        occupied.insert(AEItemKey.of(new ItemStack(Items.stick)), 12, new BaseActionSource());
        NetworkCellStatistics statistics = new NetworkCellStatistics();
        statistics.add(empty);
        statistics.add(occupied);

        var totals = statistics.get(AEKeyType.items());
        assertEquals(2, totals.cellCount());
        assertEquals(1, totals.cellCount(CellState.EMPTY));
        assertEquals(1, totals.cellCount(CellState.NOT_EMPTY));
        assertEquals((double) empty.getTotalBytes() + occupied.getTotalBytes(), totals.bytesTotal());
        assertEquals((double) occupied.getUsedBytes(), totals.bytesUsed());
        assertEquals(empty.getTotalItemTypes() + occupied.getTotalItemTypes(), totals.typesTotal());
        assertEquals(1, totals.typesUsed());
        assertEquals(1, totals.cells().size());
        assertEquals(2, totals.cells().values().iterator().next().intValue());
        assertThrows(UnsupportedOperationException.class, () -> totals.cells().clear());

        var grid = new MockGrid();
        try {
            statistics.update(grid);
            assertEquals(0, statistics.get(AEKeyType.items()).cellCount());
            assertEquals(2, totals.cellCount(), "A retained result describes its original refresh");
        } finally {
            grid.getCache(appeng.api.networking.storage.IStorageGrid.class).onDestroy();
        }
    }

    @Test
    void customKeyTypesNeverContributeToEssentiaTotals() throws Exception {
        AEKeyType essentia = AEKeyType.fromId("essentia");
        assertNotNull(essentia);
        NetworkCellStatistics statistics = new NetworkCellStatistics();
        statistics.add(new ItemCellInventory(cellStack(), null) {

            @Override
            public AEKeyType getKeyType() {
                return StorageOnlyKey.TYPE;
            }
        });

        assertEquals(1, statistics.get(StorageOnlyKey.TYPE).cellCount());
        assertEquals(0, statistics.get(essentia).cellCount());
        assertEquals(0, statistics.get(AEKeyType.items()).cellCount());
        assertEquals(0, statistics.get(null).cellCount());
    }

    private static ItemStack cellStack() {
        return AEApi.instance().definitions().items().cell1k().maybeStack(1).get();
    }
}
