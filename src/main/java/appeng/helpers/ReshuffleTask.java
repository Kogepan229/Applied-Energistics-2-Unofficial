package appeng.helpers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants.NBT;

import appeng.api.config.Actionable;
import appeng.api.config.ReshufflePhase;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IItemList;
import appeng.me.cache.GridStorageCache;
import appeng.me.storage.NetworkBridge;
import appeng.me.storage.NetworkStorage;
import appeng.util.AEStackTypeFilter;
import appeng.util.Platform;
import appeng.util.item.IAEStackList;

public class ReshuffleTask {

    // slowdown because working too fast, nobody gonna believe that real working
    public static final long stacks_per_tick = 8;

    private final BaseActionSource src;
    private final GridStorageCache storageGrid;

    private final AEStackTypeFilter typeFilters;
    private final boolean includeSubnets;
    private final boolean insertOrder;

    private ReshufflePhase phase = ReshufflePhase.IDLE;

    private int extractedTypes, injectedTypes = 0;
    private long startTime, endTime;
    private double extractedItems, injectedItems = 0;

    private final IItemList<IAEStack<?>> extracted = new IAEStackList();
    private final IItemList<IAEStack<?>> cantExtract = new IAEStackList();
    private final IItemList<IAEStack<?>> cantInject;

    private final IItemList<IAEStack<?>> beforeSnapshot = new IAEStackList();
    private final IItemList<IAEStack<?>> afterSnapshot = new IAEStackList();
    private final IItemList<IAEStack<?>> stackLookup = new IAEStackList();

    private final List<IAEStack<?>> injectQueue = new ArrayList<>();

    private Iterator<MEStorage> storageIterator = null;

    private Iterator<IAEStack<?>> injectIterator = null;

    public ReshuffleTask(AEStackTypeFilter typeFilters, GridStorageCache storageGrid, IItemList<IAEStack<?>> cantInject,
            BaseActionSource src, boolean includeSubnets, boolean insertOrder) {
        this.src = src;
        this.storageGrid = storageGrid;
        this.cantInject = cantInject;
        this.typeFilters = typeFilters;
        this.includeSubnets = includeSubnets;
        this.insertOrder = insertOrder;
    }

    public void initialize() {
        this.startTime = System.currentTimeMillis();
        this.setupIterator();
        this.phase = ReshufflePhase.BEFORE_SNAPSHOT;
    }

    private boolean snapshotBefore() {
        return this.handlerProcessor(this.beforeSnapshot, false);
    }

    private boolean snapshotAfter() {
        return this.handlerProcessor(this.afterSnapshot, false);
    }

    private void setupIterator() {
        this.storageIterator = this.collectStorages(this.storageGrid.getNetworkStorage(), new ArrayList<>()).iterator();
    }

    private void resetIterators() {
        this.storageIterator = null;
    }

    private boolean handlerProcessor(final IItemList<IAEStack<?>> target, final boolean extract) {
        if (this.storageIterator == null) {
            this.setupIterator();
        }

        while (this.storageIterator.hasNext()) {
            final MEStorage storage = this.storageIterator.next();
            final appeng.api.stacks.KeyCounter available = new appeng.api.stacks.KeyCounter();
            storage.getAvailableStacks(available);
            for (var entry : available) {
                if (!this.typeFilters.isEnabled(entry.getKey().toAEStack(1).getStackType())) {
                    continue;
                }
                IAEStack<?> aes = entry.getKey().toAEStack(entry.getLongValue());
                if (extract) {
                    final long extracted = storage
                            .extract(entry.getKey(), entry.getLongValue(), Actionable.MODULATE, this.src);

                    if (extracted <= 0) {
                        this.cantExtract.add(aes);
                    } else if (extracted != entry.getLongValue()) {
                        IAEStack<?> remainder = entry.getKey().toAEStack(entry.getLongValue() - extracted);
                        this.cantExtract.add(remainder);
                        target.add(entry.getKey().toAEStack(extracted));
                    } else {
                        target.add(aes);
                    }

                    if (extracted > 0) {
                        this.extractedItems += extracted;
                    }
                    this.extractedTypes = this.extracted.size();
                } else {
                    this.stackLookup.add(aes);
                    target.add(aes);
                }
            }
            return false;
        }

        return true;
    }

    private List<MEStorage> collectStorages(NetworkStorage networkStorage, List<MEStorage> result) {
        for (NetworkStorage.MountedStorage mount : networkStorage.getMountedStorages()) {
            MEStorage storage = mount.storage();
            NetworkBridge bridge = mount.bridge();
            if (bridge != null) {
                NetworkStorage externalNetwork = bridge.getLinkedNetwork();
                if (this.includeSubnets && externalNetwork != null && externalNetwork != networkStorage) {
                    this.collectStorages(externalNetwork, result);
                } else if (externalNetwork == null) {
                    result.add(storage);
                }
            } else {
                result.add(storage);
            }
        }
        return result;
    }

    private void toQueueList() {
        final Iterator<IAEStack<?>> i = this.extracted.iterator();
        while (i.hasNext()) {
            final IAEStack<?> item = i.next();
            this.injectQueue.add(item);
            i.remove();
        }
        this.injectQueue
                .sort(Comparator.comparingLong(aes -> this.insertOrder ? -aes.getStackSize() : aes.getStackSize()));
    }

    public void processNextBatch() {
        switch (this.phase) {
            case BEFORE_SNAPSHOT -> {
                if (this.snapshotBefore()) {
                    this.setupIterator();
                    this.phase = ReshufflePhase.EXTRACTION;
                }
            }

            case EXTRACTION -> {
                if (this.handlerProcessor(this.extracted, true)) {
                    this.setupIterator();
                    this.toQueueList();
                    this.phase = ReshufflePhase.INJECTION;
                }
            }

            case INJECTION -> {
                int operations = 0;
                if (this.injectIterator == null) this.injectIterator = this.injectQueue.iterator();

                while (this.injectIterator.hasNext()) {
                    final IAEStack<?> aes = this.injectIterator.next();
                    final AEKey key = aes.getKey();

                    final long inserted = this.storageGrid.getInventory()
                            .insert(key, aes.getStackSize(), Actionable.MODULATE, this.src);

                    if (inserted < aes.getStackSize()) {
                        final IAEStack<?> remainder = aes.copy();
                        remainder.setStackSize(aes.getStackSize() - inserted);
                        this.cantInject.add(remainder);
                    }

                    if (inserted > 0) {
                        this.injectedTypes += 1;
                        this.injectedItems += inserted;
                    }
                    this.injectIterator.remove();

                    operations++;

                    if (operations == stacks_per_tick) return;
                }

                this.injectIterator = null;
                this.phase = ReshufflePhase.AFTER_SNAPSHOT;
            }

            case AFTER_SNAPSHOT -> {
                if (this.snapshotAfter()) {
                    this.setupIterator();
                    this.finalizeReport();
                }
            }
        }
    }

    public void cancel() {
        this.phase = ReshufflePhase.CANCEL;
        this.returnPendingItems(this.extracted.iterator());
        this.returnPendingItems(this.injectQueue.iterator());
    }

    public void nbt(NBTTagCompound tag) {
        final NBTTagList tagListExtracted = Platform.writeAEStackListNBT(this.extracted);
        tag.setTag("extracted", tagListExtracted);

        final NBTTagList tagListInjectQueue = new NBTTagList();
        this.injectQueue
                .forEach(aes -> tagListInjectQueue.appendTag(Platform.writeStackNBT(aes, new NBTTagCompound())));

        tag.setTag("injectQueue", tagListInjectQueue);
    }

    public static void nbtLoad(NBTTagCompound tag, IItemList<IAEStack<?>> list) {
        Platform.readAEStackListNBT(tag.getTagList("extracted", NBT.TAG_COMPOUND)).forEach(list::add);
        NBTTagList tagList = tag.getTagList("injectQueue", NBT.TAG_COMPOUND);
        for (int i = 0; i < tagList.tagCount(); i++) list.add(Platform.readStackNBT(tagList.getCompoundTagAt(i)));
    }

    public void error() {
        this.phase = ReshufflePhase.ERROR;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private void returnPendingItems(Iterator<IAEStack<?>> i) {
        while (i.hasNext()) {
            final IAEStack<?> aes = i.next();
            final AEKey key = aes.getKey();

            final long inserted = this.storageGrid.getInventory()
                    .insert(key, aes.getStackSize(), Actionable.MODULATE, this.src);
            if (inserted < aes.getStackSize()) {
                final IAEStack<?> remainder = aes.copy();
                remainder.setStackSize(aes.getStackSize() - inserted);
                this.cantInject.add(remainder);
            }

            i.remove();
        }
    }

    private void finalizeReport() {
        this.phase = ReshufflePhase.DONE;
        this.endTime = System.currentTimeMillis();
    }

    public ReshuffleReport getReport() {
        return new ReshuffleReport(
                this.typeFilters,
                this.includeSubnets,
                this.phase,
                this.extractedTypes,
                this.injectedTypes,
                this.startTime,
                this.endTime,
                this.extractedItems,
                this.injectedItems,
                this.cantExtract,
                this.cantInject,
                this.beforeSnapshot,
                this.afterSnapshot,
                this.stackLookup);
    }

    public boolean isRunning() {
        return this.phase == ReshufflePhase.EXTRACTION || this.phase == ReshufflePhase.INJECTION
                || this.phase == ReshufflePhase.AFTER_SNAPSHOT
                || this.phase == ReshufflePhase.BEFORE_SNAPSHOT;
    }
}
