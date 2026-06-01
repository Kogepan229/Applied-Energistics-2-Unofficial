package appeng.api.storage;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;

import appeng.api.config.Actionable;
import appeng.api.networking.IStackWatcher;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStackWatcherHost;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

@NullMarked
public class StorageMonitor implements MEStorage {

    private final MEStorage storage;
    private final KeyCounter cachedStacks = new KeyCounter();
    private final KeyCounter.EntryConsumer updateCachedStack = this::updateCachedStack;
    private Object2LongMap<AEKey> cachedAmounts = new Object2LongOpenHashMap<>();
    private Object2LongMap<AEKey> newCachedAmounts = new Object2LongOpenHashMap<>();
    private final Map<AEKey, Set<StackWatcher>> interests = new HashMap<>();
    private final Set<StackWatcher> watchAll = newIdentitySet();
    private boolean cacheDirty = true;

    public StorageMonitor(MEStorage storage) {
        this.storage = storage;
    }

    public IStackWatcher createWatcher(IStackWatcherHost host) {
        return new StackWatcher(host);
    }

    public void destroyWatcher(IStackWatcher watcher) {
        if (watcher instanceof StackWatcher stackWatcher) {
            stackWatcher.destroy();
        } else {
            watcher.reset();
        }
    }

    public KeyCounter getCachedStacks() {
        if (this.cacheDirty) {
            updateCachedStacks();
        }
        return this.cachedStacks;
    }

    public void onTick() {
        if (this.hasWatchers()) {
            updateCachedStacks();
        } else {
            this.cacheDirty = true;
        }
    }

    public void invalidateCache() {
        this.cacheDirty = true;
    }

    public void updateCachedStacks() {
        this.cacheDirty = false;
        this.cachedStacks.clear();
        this.storage.getAvailableStacks(this.cachedStacks);
        this.cachedStacks.removeEmptySubmaps();

        this.cachedStacks.forEachEntry(this.updateCachedStack);

        for (AEKey key : this.cachedAmounts.keySet()) {
            postWatcherUpdate(key, 0);
        }

        this.cachedAmounts.clear();
        Object2LongMap<AEKey> previousAmounts = this.cachedAmounts;
        this.cachedAmounts = this.newCachedAmounts;
        this.newCachedAmounts = previousAmounts;
    }

    private void updateCachedStack(AEKey key, long newAmount) {
        long oldAmount = this.cachedAmounts.removeLong(key);
        this.newCachedAmounts.put(key, newAmount);
        if (oldAmount != newAmount) {
            postWatcherUpdate(key, newAmount);
        }
    }

    private void postWatcherUpdate(AEKey what, long newAmount) {
        Set<StackWatcher> watchers = this.interests.get(what);
        if (watchers != null) {
            for (StackWatcher watcher : watchers.toArray(new StackWatcher[0])) {
                watcher.notifyHost(what, newAmount);
            }
        }
        if (!this.watchAll.isEmpty()) {
            for (StackWatcher watcher : this.watchAll.toArray(new StackWatcher[0])) {
                watcher.notifyHost(what, newAmount);
            }
        }
    }

    private boolean hasWatchers() {
        return !this.watchAll.isEmpty() || !this.interests.isEmpty();
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        long inserted = this.storage.insert(what, amount, mode, source);
        if (inserted > 0 && mode == Actionable.MODULATE) {
            this.cacheDirty = true;
        }
        return inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        long extracted = this.storage.extract(what, amount, mode, source);
        if (extracted > 0 && mode == Actionable.MODULATE) {
            this.cacheDirty = true;
        }
        return extracted;
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        out.addAll(getCachedStacks());
    }

    @Override
    public IChatComponent getDescription() {
        return this.storage.getDescription();
    }

    private static <T> Set<T> newIdentitySet() {
        return java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private final class StackWatcher implements IStackWatcher {

        private final IStackWatcherHost host;
        private final Set<AEKey> watchedKeys = new HashSet<>();
        private boolean destroyed;

        private StackWatcher(IStackWatcherHost host) {
            this.host = host;
        }

        @Override
        public void setWatchAll(boolean watchAll) {
            if (this.destroyed) {
                return;
            }
            if (watchAll) {
                StorageMonitor.this.watchAll.add(this);
            } else {
                StorageMonitor.this.watchAll.remove(this);
            }
        }

        @Override
        public void add(AEKey key) {
            if (this.destroyed || !this.watchedKeys.add(key)) {
                return;
            }
            StorageMonitor.this.interests.computeIfAbsent(key, ignored -> newIdentitySet()).add(this);
        }

        @Override
        public void remove(AEKey key) {
            if (this.destroyed || !this.watchedKeys.remove(key)) {
                return;
            }
            Set<StackWatcher> watchers = StorageMonitor.this.interests.get(key);
            if (watchers != null) {
                watchers.remove(this);
                if (watchers.isEmpty()) {
                    StorageMonitor.this.interests.remove(key);
                }
            }
        }

        @Override
        public void reset() {
            this.setWatchAll(false);
            for (AEKey key : this.watchedKeys.toArray(new AEKey[0])) {
                this.remove(key);
            }
        }

        private void destroy() {
            this.reset();
            this.destroyed = true;
        }

        private void notifyHost(AEKey what, long amount) {
            if (!this.destroyed) {
                this.host.onStackChange(what, amount);
            }
        }
    }
}
