package appeng.helpers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

import net.minecraft.item.ItemStack;

import appeng.api.networking.IGrid;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageScanTargets;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.util.DimensionalCoord;
import appeng.container.guisync.IGuiPacketWritable;
import appeng.core.AELog;
import appeng.me.cache.GridStorageCache;
import appeng.tile.inventory.IAEStackInventory;
import appeng.util.Platform;
import appeng.util.item.AEItemStack;
import cpw.mods.fml.common.network.ByteBufUtils;
import io.netty.buffer.ByteBuf;

public class ScanTask implements IGuiPacketWritable, StorageScanTargets {

    private final Map<IAEStackType<?>, Map<IAEStack<?>, List<ScanRecord>>> scanData = new IdentityHashMap<>();
    private final List<ScanRecord> scanCellsData = new ArrayList<>();

    public ScanTask() {
        for (IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
            this.scanData.put(type, new HashMap<>());
        }
    }

    // For IGuiPacketWritable
    public ScanTask(final ByteBuf buf) {
        final int sizeScanData = buf.readInt();
        for (int i = 0; i < sizeScanData; i++) {
            final String typeId = ByteBufUtils.readUTF8String(buf);
            final Map<IAEStack<?>, List<ScanRecord>> stackPartitionsMap = new HashMap<>();
            final int mapSize = buf.readInt();

            for (int j = 0; j < mapSize; j++) {
                final IAEStack<?> aes = Platform.readStackByte(buf);
                final List<ScanRecord> scanRecords = new ArrayList<>();
                final int recordSize = buf.readInt();

                for (int k = 0; k < recordSize; k++) scanRecords.add(ScanRecord.read(buf));

                stackPartitionsMap.put(aes, scanRecords);
            }

            this.scanData.put(AEStackTypeRegistry.getType(typeId), stackPartitionsMap);
        }

        final int sizeScanCellsData = buf.readInt();
        for (int i = 0; i < sizeScanCellsData; i++) {
            this.scanCellsData.add(ScanRecord.read(buf));
        }
    }

    @Override
    public void writeToPacket(ByteBuf buf) {
        buf.writeInt(scanData.size());
        for (Entry<IAEStackType<?>, Map<IAEStack<?>, List<ScanRecord>>> entry : scanData.entrySet()) {
            ByteBufUtils.writeUTF8String(buf, entry.getKey().getId());
            final Map<IAEStack<?>, List<ScanRecord>> map = entry.getValue();
            buf.writeInt(map.size());

            for (Entry<IAEStack<?>, List<ScanRecord>> stackEntry : map.entrySet()) {
                Platform.writeStackByte(stackEntry.getKey(), buf);
                buf.writeInt(stackEntry.getValue().size());
                stackEntry.getValue().forEach(record -> record.write(buf));
            }
        }

        buf.writeInt(this.scanCellsData.size());
        this.scanCellsData.forEach(c -> c.write(buf));
    }

    public static class ScanRecord {

        public final ItemStack itemStack;
        public final int slot, x, y, z, dim;
        public final long typesUsed, typesTotal, bytesUsed, bytesTotal;
        public final List<IAEStack<?>> topStoredItems;

        public ScanRecord(int slot, ItemStack itemStack, long typesUsed, long typesTotal, long bytesUsed,
                long bytesTotal, DimensionalCoord dc, List<IAEStack<?>> topStoredItems) {
            this.slot = slot;
            this.itemStack = itemStack;
            this.typesUsed = typesUsed;
            this.typesTotal = typesTotal;
            this.bytesUsed = bytesUsed;
            this.bytesTotal = bytesTotal;
            this.x = dc.x;
            this.y = dc.y;
            this.z = dc.z;
            this.dim = dc.getDimension();
            this.topStoredItems = topStoredItems;
        }

        public void write(ByteBuf buf) {
            buf.writeInt(slot);
            Platform.writeStackByte(AEItemStack.create(itemStack), buf);
            buf.writeLong(typesUsed);
            buf.writeLong(typesTotal);
            buf.writeLong(bytesUsed);
            buf.writeLong(bytesTotal);
            buf.writeInt(x);
            buf.writeInt(y);
            buf.writeInt(z);
            buf.writeInt(dim);

            buf.writeInt(topStoredItems.size());
            topStoredItems.forEach(record -> Platform.writeStackByte(record, buf));
        }

        public static ScanRecord read(ByteBuf buf) {
            final int slot = buf.readInt();
            final ItemStack itemStack = Platform.readStackByte(buf).getItemStackForNEI();
            final long typesUsed = buf.readLong();
            final long typesTotal = buf.readLong();
            final long bytesUsed = buf.readLong();
            final long bytesTotal = buf.readLong();
            final int x = buf.readInt();
            final int y = buf.readInt();
            final int z = buf.readInt();
            final int dim = buf.readInt();

            final List<IAEStack<?>> topStoredItems = new ArrayList<>();
            final int recordSize = buf.readInt();
            for (int i = 0; i < recordSize; i++) {
                topStoredItems.add(Platform.readStackByte(buf));
            }

            return new ScanRecord(
                    slot,
                    itemStack,
                    typesUsed,
                    typesTotal,
                    bytesUsed,
                    bytesTotal,
                    new DimensionalCoord(x, y, z, dim),
                    topStoredItems);
        }
    }

    public void scanGrid(final IGrid grid) {
        if (grid.getCache(IStorageGrid.class) instanceof GridStorageCache storageGrid) {
            storageGrid.collectStorageScanTargets(this);
        }

        this.trimRecords();
    }

    @Override
    public void addPartitionedStorage(ItemStack displayStack, IAEStackType<?> type, IAEStackInventory configInv,
            DimensionalCoord location) {
        if (displayStack == null || configInv == null) {
            return;
        }

        for (int i = 0; i < configInv.getSizeInventory(); i++) {
            IAEStack<?> filterStack = configInv.getAEStackInSlot(i);
            if (filterStack == null) continue;

            final Map<IAEStack<?>, List<ScanRecord>> map = this.scanData.get(type);
            final List<ScanRecord> list = map.getOrDefault(filterStack, new ArrayList<>());
            list.add(new ScanRecord(-1, displayStack, -1, -1, -1, -1, location, new ArrayList<>()));
            map.put(filterStack, list);
        }
    }

    @Override
    public void addCell(ItemStack displayStack, MEStorage storage, IAEStackType<?> type, int slot,
            IAEStackInventory configInv, DimensionalCoord location, long typesUsed, long typesTotal, long bytesUsed,
            long bytesTotal) {
        if (displayStack == null || storage == null) {
            return;
        }

        if (configInv != null) {
            for (int i = 0; i < configInv.getSizeInventory(); i++) {
                IAEStack<?> filterStack = configInv.getAEStackInSlot(i);
                if (filterStack == null) continue;
                final Map<IAEStack<?>, List<ScanRecord>> map = this.scanData.get(type);
                final List<ScanRecord> list = map.getOrDefault(filterStack, new ArrayList<>());
                list.add(
                        new ScanRecord(
                                slot,
                                displayStack,
                                typesUsed,
                                typesTotal,
                                bytesUsed,
                                bytesTotal,
                                location,
                                new ArrayList<>()));
                map.put(filterStack, list);
            }
        }

        this.scanCellsData.add(
                new ScanRecord(
                        slot,
                        displayStack,
                        typesUsed,
                        typesTotal,
                        bytesUsed,
                        bytesTotal,
                        location,
                        collectTopStoredItems(storage, 5)));
    }

    private static List<IAEStack<?>> collectTopStoredItems(MEStorage cellInv, int maxItems) {
        final List<IAEStack<?>> entries = new ArrayList<>();
        try {

            final List<IAEStack<?>> allStacks = new ArrayList<>();
            KeyCounter available = new KeyCounter();
            cellInv.getAvailableStacks(available);
            for (var entry : available) {
                allStacks.add(entry.getKey().toAEStack(entry.getLongValue()));
            }

            allStacks.sort(Comparator.comparingLong(s -> -s.getStackSize()));

            for (int i = 0; i < Math.min(maxItems, allStacks.size()); i++) {
                entries.add(allStacks.get(i));
            }
        } catch (final Exception e) {
            AELog.debug(e);
        }
        return entries;
    }

    public void trimRecords() {
        this.scanData.forEach(
                (key, value) -> value.entrySet().removeIf(stackListEntry -> stackListEntry.getValue().size() < 2));
        this.scanData.entrySet().removeIf(stackType -> stackType.getValue().isEmpty());
    }

    public Map<IAEStackType<?>, Map<IAEStack<?>, List<ScanRecord>>> getScanData() {
        return this.scanData;
    }

    public List<ScanRecord> getScanCellsData() {
        return this.scanCellsData;
    }
}
