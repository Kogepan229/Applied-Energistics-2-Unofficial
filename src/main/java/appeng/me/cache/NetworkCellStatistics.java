package appeng.me.cache;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import com.gtnewhorizon.gtnhlib.util.map.ItemStackMap;

import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.CellState;
import appeng.api.storage.ICellInventory;
import appeng.tile.storage.TileChest;
import appeng.tile.storage.TileDrive;

/** Cell capacity and occupancy for the network status display, grouped by the actual stored key type. */
@NullMarked
public final class NetworkCellStatistics {

    private final Map<AEKeyType, Totals> byType = new IdentityHashMap<>();

    void update(IGrid grid) {
        byType.clear();
        for (IGridNode node : grid.getMachines(TileDrive.class)) {
            if (node.getMachine() instanceof TileDrive drive) {
                for (int slot = 0; slot < drive.getCellCount(); slot++) {
                    if (drive.getCellInventory(slot) instanceof ICellInventory cell) {
                        add(cell);
                    }
                }
            }
        }
        for (IGridNode node : grid.getMachines(TileChest.class)) {
            if (node.getMachine() instanceof TileChest chest && chest.getStorageCell() instanceof ICellInventory cell) {
                add(cell);
            }
        }
    }

    void add(ICellInventory cell) {
        byType.computeIfAbsent(cell.getKeyType(), ignored -> new Totals()).add(cell);
    }

    public Totals get(@Nullable AEKeyType type) {
        return byType.getOrDefault(type, Totals.EMPTY);
    }

    /** Read-only totals from one refresh. The next refresh builds new totals. */
    public static final class Totals {

        private static final Totals EMPTY = new Totals();

        private double bytesTotal;
        private double bytesUsed;
        private long typesTotal;
        private long typesUsed;
        private long cellCount;
        private final long[] states = new long[CellState.values().length];
        private final ItemStackMap<Integer> cells = new ItemStackMap<>();
        private final Map<ItemStack, Integer> cellView = Collections.unmodifiableMap(cells);

        private Totals() {}

        private void add(ICellInventory cell) {
            bytesTotal += cell.getTotalBytes();
            bytesUsed += cell.getUsedBytes();
            typesTotal += cell.getTotalItemTypes();
            typesUsed += cell.getStoredItemTypes();
            cellCount++;
            states[cell.getStatus().ordinal()]++;
            // Display cell models together regardless of their stored contents or configuration NBT.
            ItemStack stack = cell.getItemStack();
            ItemStack model = new ItemStack(stack.getItem(), 1, stack.getItemDamage());
            cells.merge(model, 1, Integer::sum);
        }

        public double bytesTotal() {
            return bytesTotal;
        }

        public double bytesUsed() {
            return bytesUsed;
        }

        public long typesTotal() {
            return typesTotal;
        }

        public long typesUsed() {
            return typesUsed;
        }

        public long cellCount() {
            return cellCount;
        }

        public long cellCount(CellState state) {
            return states[state.ordinal()];
        }

        public Map<ItemStack, Integer> cells() {
            return cellView;
        }
    }
}
