/*
 * This file is part of Applied Energistics 2. Copyright (c) 2013 - 2014, AlgorithmX2, All rights reserved. Applied
 * Energistics 2 is free software: you can redistribute it and/or modify it under the terms of the GNU Lesser General
 * Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any
 * later version. Applied Energistics 2 is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General
 * Public License for more details. You should have received a copy of the GNU Lesser General Public License along with
 * Applied Energistics 2. If not, see <http://www.gnu.org/licenses/lgpl>.
 */

package appeng.me.cache;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemStack;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import com.gtnewhorizon.gtnhlib.util.map.ItemStackMap;

import appeng.api.config.FuzzyMode;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridHost;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IGridStorage;
import appeng.api.networking.storage.IStackWatcher;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.networking.storage.IStorageAmountWatcher;
import appeng.api.networking.storage.IStorageAmountWatcherHost;
import appeng.api.networking.storage.IStorageGrid;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.AmountIndexedStorage;
import appeng.api.storage.CellState;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.IStorageScanProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.ObservableStorage;
import appeng.api.storage.StorageCandidateQuery;
import appeng.api.storage.StorageMonitor;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.StorageMounts;
import appeng.api.storage.StorageScanTargets;
import appeng.api.storage.StoredCandidateSink;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStackType;
import appeng.core.AEConfig;
import appeng.me.storage.NetworkStorage;
import appeng.tile.storage.TileChest;
import appeng.tile.storage.TileDrive;
import appeng.util.AEStackTypeFilter;

@NullMarked
public class GridStorageCache implements IStorageGrid {

    private final IGrid myGrid;
    private final Map<IGridNode, ProviderState> nodeStorageProviders = new IdentityHashMap<>();
    private final List<ProviderState> globalStorageProviders = new LinkedList<>();
    private final NetworkStorage storage;
    private final StorageMonitor storageMonitor;
    private final HashMap<IGridNode, IStackWatcher> stackWatchers = new HashMap<>();
    private final HashMap<IGridNode, IStorageAmountWatcher> amountWatchers = new HashMap<>();
    private double itemBytesTotal;
    private double itemBytesUsed;
    private long itemTypesTotal;
    private long itemTypesUsed;
    private long itemCellG;
    private long itemCellB;
    private long itemCellO;
    private long itemCellR;
    private long itemCellCount;
    private double fluidBytesTotal;
    private double fluidBytesUsed;
    private long fluidTypesTotal;
    private long fluidTypesUsed;
    private long fluidCellG;
    private long fluidCellB;
    private long fluidCellO;
    private long fluidCellR;
    private long fluidCellCount;
    private double essentiaBytesTotal;
    private double essentiaBytesUsed;
    private long essentiaTypesTotal;
    private long essentiaTypesUsed;
    private long essentiaCellG;
    private long essentiaCellB;
    private long essentiaCellO;
    private long essentiaCellR;
    private long essentiaCellCount;
    private int ticksCount;
    private int networkBytesUpdateFrequency;

    private final ItemStackMap<Integer> itemCells = new ItemStackMap<>();
    private final ItemStackMap<Integer> fluidCells = new ItemStackMap<>();
    private final ItemStackMap<Integer> essentiaCells = new ItemStackMap<>();

    public GridStorageCache(final IGrid g) {
        this.myGrid = g;
        this.storage = new NetworkStorage(g);
        this.networkBytesUpdateFrequency = (int) (AEConfig.instance.networkBytesUpdateFrequency * 20);
        this.ticksCount = this.networkBytesUpdateFrequency;

        this.storageMonitor = new StorageMonitor(this.storage);
        this.storage.addChangeListener(this.storageMonitor);

    }

    @Override
    public void onUpdateTick() {
        this.storageMonitor.onTick();

        // update every 1s by default
        if (this.ticksCount < this.networkBytesUpdateFrequency) {
            this.ticksCount++;
        } else {
            this.ticksCount = 0;
            this.updateBytesInfo();
        }
    }

    @Override
    public void removeNode(final IGridNode node, final IGridHost machine) {
        final IStackWatcher stackWatcher = this.stackWatchers.remove(node);
        if (stackWatcher != null) {
            this.storageMonitor.destroyStackWatcher(stackWatcher);
        }

        final IStorageAmountWatcher amountWatcher = this.amountWatchers.remove(node);
        if (amountWatcher != null) {
            this.storageMonitor.destroyAmountWatcher(amountWatcher);
        }

        final ProviderState providerState = this.nodeStorageProviders.remove(node);
        if (providerState != null) {
            providerState.unmount();
        }
    }

    @Override
    public void addNode(final IGridNode node, final IGridHost machine) {
        if (machine instanceof IStackWatcherHost swh) {
            final IStackWatcher iw = this.storageMonitor.createStackWatcher(swh);
            this.stackWatchers.put(node, iw);
            swh.updateWatcher(iw);
        }

        if (machine instanceof IStorageAmountWatcherHost awh) {
            final IStorageAmountWatcher iw = this.storageMonitor.createAmountWatcher(awh);
            this.amountWatchers.put(node, iw);
            awh.updateWatcher(iw);
        }

        if (machine instanceof IStorageProvider storageProvider) {
            ProviderState state = new ProviderState(storageProvider);
            this.nodeStorageProviders.put(node, state);
            state.mount();
        }
    }

    @Override
    public void onSplit(final IGridStorage storageB) {}

    @Override
    public void onJoin(final IGridStorage storageB) {}

    @Override
    public void populateGridStorage(final IGridStorage storage) {}

    public void setReshuffleLocked(AEStackTypeFilter typeFilters, final boolean locked) {
        for (final IAEStackType<?> type : typeFilters.getEnabledTypes()) {
            this.storage.setReshuffleLocked(type, locked);
        }
    }

    @Override
    public AmountIndexedStorage getInventory() {
        return this.storage;
    }

    public NetworkStorage getNetworkStorage() {
        return this.storage;
    }

    public StorageMonitor getStorageMonitor() {
        return this.storageMonitor;
    }

    @Override
    public KeyCounter getCachedInventory() {
        return this.storageMonitor.getCachedStacks();
    }

    @Override
    public long getStoredAmount(AEKey key) {
        return this.storageMonitor.getStoredAmount(key);
    }

    @Override
    public long getFuzzyStoredAmount(AEKey key, FuzzyMode mode, long stopAfter) {
        return this.storageMonitor.getFuzzyStoredAmount(key, mode, stopAfter);
    }

    @Override
    public long getTypeStoredAmount(AEStackTypeFilter types, long stopAfter) {
        return this.storageMonitor.getTypeStoredAmount(types, stopAfter);
    }

    @Override
    public void forEachStoredCandidate(StorageCandidateQuery query, StoredCandidateSink sink) {
        this.storageMonitor.forEachStoredCandidate(query, sink);
    }

    @Override
    public IStackWatcher createStackWatcher(IStackWatcherHost host) {
        IStackWatcher watcher = this.storageMonitor.createStackWatcher(host);
        host.updateWatcher(watcher);
        return watcher;
    }

    @Override
    public void destroyStackWatcher(IStackWatcher watcher) {
        this.storageMonitor.destroyStackWatcher(watcher);
    }

    @Override
    public IStorageAmountWatcher createAmountWatcher(IStorageAmountWatcherHost host) {
        IStorageAmountWatcher watcher = this.storageMonitor.createAmountWatcher(host);
        host.updateWatcher(watcher);
        return watcher;
    }

    @Override
    public void destroyAmountWatcher(IStorageAmountWatcher watcher) {
        this.storageMonitor.destroyAmountWatcher(watcher);
    }

    @Override
    public boolean hasActiveStoragePollConsumers() {
        return this.storageMonitor.hasActiveStoragePollConsumers();
    }

    @Override
    public void invalidateCache() {
        this.storageMonitor.invalidateCache();
    }

    @Override
    public void setCraftingOutputStorage(@Nullable MEStorage storage) {
        this.storage.setCraftingOutputInterceptor(storage);
    }

    @Override
    public void addCraftingOutputStorage(MEStorage storage) {
        this.storage.addCraftingOutputInterceptor(storage);
    }

    @Override
    public void removeCraftingOutputStorage(MEStorage storage) {
        this.storage.removeCraftingOutputInterceptor(storage);
    }

    @Override
    public void addGlobalStorageProvider(IStorageProvider provider) {
        for (ProviderState state : this.globalStorageProviders) {
            if (state.provider == provider) {
                throw new IllegalArgumentException("Duplicate storage provider registration");
            }
        }
        ProviderState state = new ProviderState(provider);
        this.globalStorageProviders.add(state);
        state.mount();
    }

    @Override
    public void removeGlobalStorageProvider(IStorageProvider provider) {
        Iterator<ProviderState> it = this.globalStorageProviders.iterator();
        while (it.hasNext()) {
            ProviderState state = it.next();
            if (state.provider == provider) {
                it.remove();
                state.unmount();
            }
        }
    }

    @Override
    public void refreshNodeStorageProvider(IGridNode node) {
        ProviderState state = this.nodeStorageProviders.get(node);
        if (state == null) {
            throw new IllegalArgumentException("The given node is not part of this grid or has no storage provider.");
        }
        state.update();
    }

    @Override
    public void refreshGlobalStorageProvider(IStorageProvider provider) {
        for (ProviderState state : this.globalStorageProviders) {
            if (state.provider == provider) {
                state.update();
                return;
            }
        }
        throw new IllegalArgumentException("Storage provider is not registered");
    }

    IGrid getGrid() {
        return this.myGrid;
    }

    public void collectStorageScanTargets(StorageScanTargets targets) {
        for (ProviderState state : this.nodeStorageProviders.values()) {
            state.collectStorageScanTargets(targets);
        }
        for (ProviderState state : this.globalStorageProviders) {
            state.collectStorageScanTargets(targets);
        }
    }

    private class ProviderState implements StorageMounts {

        private final IStorageProvider provider;
        private final Set<ObservableStorage> mountedStorages = Collections.newSetFromMap(new IdentityHashMap<>());
        private boolean mounted;

        private ProviderState(IStorageProvider provider) {
            this.provider = provider;
        }

        private void mount() {
            if (this.mounted) {
                throw new IllegalStateException("Storage provider is already mounted");
            }
            this.mounted = true;
            this.provider.mountInventories(this);
        }

        private void update() {
            unmount();
            mount();
        }

        private void unmount() {
            if (!this.mounted) {
                return;
            }
            this.mounted = false;
            for (ObservableStorage storage : this.mountedStorages) {
                GridStorageCache.this.storage.unmount(storage);
            }
            this.mountedStorages.clear();
        }

        private void collectStorageScanTargets(StorageScanTargets targets) {
            if (this.mounted && this.provider instanceof IStorageScanProvider scanProvider) {
                scanProvider.collectStorageScanTargets(targets);
            }
        }

        @Override
        public void mount(ObservableStorage storage, StorageMountOptions options) {
            if (!this.mounted) {
                throw new IllegalStateException("Cannot mount storage after provider was unmounted");
            }
            if (!this.mountedStorages.add(storage)) {
                throw new IllegalStateException("Cannot mount the same storage twice");
            }
            GridStorageCache.this.storage.mount(storage, options);
        }
    }

    private void updateItemCellStatus(final double bytesTotalToAdd, final double bytesUsedToAdd,
            final CellState cellStatus, final double typesTotalToAdd, final double typesUsedToAdd) {
        this.itemBytesTotal += bytesTotalToAdd;
        this.itemBytesUsed += bytesUsedToAdd;
        switch (cellStatus) {
            case EMPTY -> itemCellG++;
            case NOT_EMPTY -> itemCellB++;
            case TYPES_FULL -> itemCellO++;
            case FULL -> itemCellR++;
            default -> {}
        }
        this.itemTypesTotal += typesTotalToAdd;
        this.itemTypesUsed += typesUsedToAdd;
        this.itemCellCount++;
    }

    private void updateFluidCellStatus(final double bytesTotalToAdd, final double bytesUsedToAdd,
            final CellState cellStatus, final double typesTotalToAdd, final double typesUsedToAdd) {
        this.fluidBytesTotal += bytesTotalToAdd;
        this.fluidBytesUsed += bytesUsedToAdd;
        switch (cellStatus) {
            case EMPTY -> fluidCellG++;
            case NOT_EMPTY -> fluidCellB++;
            case TYPES_FULL -> fluidCellO++;
            case FULL -> fluidCellR++;
            default -> {}
        }
        this.fluidTypesTotal += typesTotalToAdd;
        this.fluidTypesUsed += typesUsedToAdd;
        this.fluidCellCount++;
    }

    private void updateEssentiaCellStatus(final double bytesTotalToAdd, final double bytesUsedToAdd,
            final CellState cellStatus, final double typesTotalToAdd, final double typesUsedToAdd) {
        this.essentiaBytesTotal += bytesTotalToAdd;
        this.essentiaBytesUsed += bytesUsedToAdd;
        switch (cellStatus) {
            case EMPTY -> essentiaCellG++;
            case NOT_EMPTY -> essentiaCellB++;
            case TYPES_FULL -> essentiaCellO++;
            case FULL -> essentiaCellR++;
            default -> {}
        }
        this.essentiaTypesTotal += typesTotalToAdd;
        this.essentiaTypesUsed += typesUsedToAdd;
        this.essentiaCellCount++;
    }

    private void updateCellsStatusFromInventory(final appeng.api.storage.ICellInventory cell,
            final ItemStack newCellStack) {
        if (cell.getStackType() == appeng.util.item.AEItemStackType.ITEM_STACK_TYPE) {
            this.updateItemCellStatus(
                    cell.getTotalBytes(),
                    cell.getUsedBytes(),
                    cell.getStatus(),
                    cell.getTotalItemTypes(),
                    cell.getStoredItemTypes());
            this.putItemStackIntoMap(itemCells, newCellStack);
        } else if (cell.getStackType() == appeng.util.item.AEFluidStackType.FLUID_STACK_TYPE) {
            this.updateFluidCellStatus(
                    cell.getTotalBytes(),
                    cell.getUsedBytes(),
                    cell.getStatus(),
                    cell.getTotalItemTypes(),
                    cell.getStoredItemTypes());
            this.putItemStackIntoMap(fluidCells, newCellStack);
        } else {
            this.updateEssentiaCellStatus(
                    cell.getTotalBytes(),
                    cell.getUsedBytes(),
                    cell.getStatus(),
                    cell.getTotalItemTypes(),
                    cell.getStoredItemTypes());
            this.putItemStackIntoMap(essentiaCells, newCellStack);
        }
    }

    private void updateBytesInfo() {
        this.resetCellInfo();
        try {
            for (IGridNode node : this.myGrid.getMachines(TileDrive.class)) {
                if (node.getMachine() instanceof TileDrive td) {
                    for (int index = 0; index < td.getCellCount(); index++) {
                        if (td.getCellInventory(index) instanceof appeng.api.storage.ICellInventory cell) {
                            this.updateCellsStatusFromInventory(cell, td.getStackInSlot(index));
                        }
                    }
                }
            }

            for (IGridNode node : this.myGrid.getMachines(TileChest.class)) {
                if (node.getMachine() instanceof TileChest tc) {
                    ItemStack stack = tc.getStackInSlot(1);
                    if (stack == null) continue;

                    for (IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
                        try {
                            if (tc.getStorageCell(type) instanceof appeng.api.storage.ICellInventory cell) {
                                this.updateCellsStatusFromInventory(cell, stack);
                            }
                            break;
                        } catch (Exception ignored) {}
                    }
                }
            }
        } catch (Exception e) {
            // XD Normally won't be here, just normally..
        }
    }

    private void putItemStackIntoMap(final ItemStackMap<Integer> map, final ItemStack stack) {
        ItemStack newStack = new ItemStack(stack.getItem(), 1, stack.getItemDamage());
        if (map.computeIfPresent(newStack, (currentStack, stackCount) -> stackCount + 1) == null) {
            map.put(newStack, 1);
        }
    }

    private void resetCellInfo() {
        this.itemBytesTotal = 0;
        this.itemBytesUsed = 0;
        this.itemTypesTotal = 0;
        this.itemTypesUsed = 0;
        this.itemCellG = 0;
        this.itemCellB = 0;
        this.itemCellO = 0;
        this.itemCellR = 0;
        this.itemCellCount = 0;
        this.fluidBytesTotal = 0;
        this.fluidBytesUsed = 0;
        this.fluidTypesTotal = 0;
        this.fluidTypesUsed = 0;
        this.fluidCellG = 0;
        this.fluidCellB = 0;
        this.fluidCellO = 0;
        this.fluidCellR = 0;
        this.fluidCellCount = 0;
        this.essentiaBytesTotal = 0;
        this.essentiaBytesUsed = 0;
        this.essentiaTypesTotal = 0;
        this.essentiaTypesUsed = 0;
        this.essentiaCellG = 0;
        this.essentiaCellB = 0;
        this.essentiaCellO = 0;
        this.essentiaCellR = 0;
        this.essentiaCellCount = 0;

        this.itemCells.clear();
        this.fluidCells.clear();
        this.essentiaCells.clear();
    }

    public ItemStackMap<Integer> getItemCells() {
        return itemCells;
    }

    public ItemStackMap<Integer> getFluidCells() {
        return fluidCells;
    }

    public ItemStackMap<Integer> getEssentiaCells() {
        return essentiaCells;
    }

    public double getItemBytesTotal() {
        return itemBytesTotal;
    }

    public double getItemBytesUsed() {
        return itemBytesUsed;
    }

    public long getItemTypesTotal() {
        return itemTypesTotal;
    }

    public long getItemTypesUsed() {
        return itemTypesUsed;
    }

    public long getItemCellG() {
        return itemCellG;
    }

    public long getItemCellB() {
        return itemCellB;
    }

    public long getItemCellO() {
        return itemCellO;
    }

    public long getItemCellR() {
        return itemCellR;
    }

    public long getItemCellCount() {
        return itemCellCount;
    }

    public double getFluidBytesTotal() {
        return fluidBytesTotal;
    }

    public double getFluidBytesUsed() {
        return fluidBytesUsed;
    }

    public long getFluidTypesTotal() {
        return fluidTypesTotal;
    }

    public long getFluidTypesUsed() {
        return fluidTypesUsed;
    }

    public long getFluidCellG() {
        return fluidCellG;
    }

    public long getFluidCellB() {
        return fluidCellB;
    }

    public long getFluidCellO() {
        return fluidCellO;
    }

    public long getFluidCellR() {
        return fluidCellR;
    }

    public long getFluidCellCount() {
        return fluidCellCount;
    }

    public double getEssentiaBytesTotal() {
        return essentiaBytesTotal;
    }

    public double getEssentiaBytesUsed() {
        return essentiaBytesUsed;
    }

    public long getEssentiaTypesTotal() {
        return essentiaTypesTotal;
    }

    public long getEssentiaTypesUsed() {
        return essentiaTypesUsed;
    }

    public long getEssentiaCellG() {
        return essentiaCellG;
    }

    public long getEssentiaCellB() {
        return essentiaCellB;
    }

    public long getEssentiaCellO() {
        return essentiaCellO;
    }

    public long getEssentiaCellR() {
        return essentiaCellR;
    }

    public long getEssentiaCellCount() {
        return essentiaCellCount;
    }
}
