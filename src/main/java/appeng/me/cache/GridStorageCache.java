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

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypeFilter;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.IStorageProvider;
import appeng.api.storage.IStorageScanProvider;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageCandidateQuery;
import appeng.api.storage.StorageMountOptions;
import appeng.api.storage.StorageMounts;
import appeng.api.storage.StorageScanTargets;
import appeng.core.AEConfig;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageMonitor;

@NullMarked
public class GridStorageCache implements IStorageGrid {

    private final IGrid myGrid;
    private final Map<IGridNode, ProviderState> nodeStorageProviders = new IdentityHashMap<>();
    private final List<ProviderState> globalStorageProviders = new LinkedList<>();
    private final NetworkStorage storage;
    private final StorageMonitor storageMonitor;
    private final HashMap<IGridNode, IStackWatcher> stackWatchers = new HashMap<>();
    private final HashMap<IGridNode, IStorageAmountWatcher> amountWatchers = new HashMap<>();
    private final NetworkCellStatistics cellStatistics = new NetworkCellStatistics();
    private int ticksCount;
    private int networkBytesUpdateFrequency;

    public GridStorageCache(final IGrid g) {
        this.myGrid = g;
        this.storage = new NetworkStorage(g);
        this.networkBytesUpdateFrequency = (int) (AEConfig.instance.networkBytesUpdateFrequency * 20);
        this.ticksCount = this.networkBytesUpdateFrequency;

        this.storageMonitor = new StorageMonitor(this.storage);

    }

    @Override
    public void onDestroy() {
        this.storage.close();
    }

    @Override
    public void onUpdateTick() {
        this.storageMonitor.tick();
        this.storage.tick();
        // update every 1s by default
        if (this.ticksCount < this.networkBytesUpdateFrequency) {
            this.ticksCount++;
        } else {
            this.ticksCount = 0;
            this.cellStatistics.update(this.myGrid);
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

    public void setReshuffleLocked(AEKeyTypeFilter typeFilters, final boolean locked) {
        for (final AEKeyType type : typeFilters.getEnabledKeyTypes()) {
            this.storage.setReshuffleLocked(type, locked);
        }
    }

    @Override
    public MEStorage getInventory() {
        return this.storage;
    }

    @Override
    public void refresh() {
        this.storage.refresh();
    }

    @Override
    public appeng.api.storage.StorageConnection getStorageAccess() {
        return getNetworkStorage().getStorageAccess();
    }

    public NetworkStorage getNetworkStorage() {
        return this.storage;
    }

    public StorageMonitor getStorageMonitor() {
        return this.storageMonitor;
    }

    @Override
    public long getFuzzyStoredAmount(AEKey key, FuzzyMode mode, long stopAfter) {
        return this.storageMonitor.getFuzzyStoredAmount(key, mode, stopAfter);
    }

    @Override
    public long getTypeStoredAmount(AEKeyTypeFilter types, long stopAfter) {
        return this.storageMonitor.getTypeStoredAmount(types, stopAfter);
    }

    @Override
    public void forEachStoredCandidate(StorageCandidateQuery query, AmountVisitor sink) {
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
        private final Set<MEStorage> mountedStorages = Collections.newSetFromMap(new IdentityHashMap<>());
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
            for (MEStorage storage : this.mountedStorages) {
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
        public void mount(appeng.api.storage.MountableStorage storage, StorageMountOptions options) {
            if (!this.mounted) {
                throw new IllegalStateException("Cannot mount storage after provider was unmounted");
            }
            if (!this.mountedStorages.add(storage)) {
                throw new IllegalStateException("Cannot mount the same storage twice");
            }
            GridStorageCache.this.storage.mount(storage, options);
        }
    }

    public NetworkCellStatistics.Totals getCellStatistics(@Nullable AEKeyType type) {
        return this.cellStatistics.get(type);
    }
}
