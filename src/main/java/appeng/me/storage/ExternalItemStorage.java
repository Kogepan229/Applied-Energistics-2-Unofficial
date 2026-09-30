package appeng.me.storage;

import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.Nullable;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.StorageFilter;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.ticking.TickRateModulation;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.TickingMEStorage;
import appeng.api.storage.data.IAEItemStack;
import appeng.util.InventoryAdaptor;
import appeng.util.Platform;
import appeng.util.inv.ItemSlot;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2LongMap;

public final class ExternalItemStorage extends AbstractMountableStorage
        implements TickingMEStorage, DebugPolledExternalStorage {

    private final InventoryAdaptor adaptor;
    private final Int2ObjectMap<CachedItemStack> memory = new Int2ObjectOpenHashMap<>();
    private final IntSet observedSlots = new IntOpenHashSet();
    private StorageFilter mode = StorageFilter.EXTRACTABLE_ONLY;
    private final it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap<AEKey> observedAmounts = new it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap<>();
    private boolean initialized;
    private boolean cacheDirty;

    public ExternalItemStorage(InventoryAdaptor adaptor) {
        this.adaptor = adaptor;
    }

    public void setMode(StorageFilter mode) {
        this.mode = mode;
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source) {
        return extractExternal(key, 1, Actionable.SIMULATE, source) > 0;
    }

    @Override
    public long insert(AEKey what, long amount, BaseActionSource source) {
        return insertExternal(what, amount, Actionable.MODULATE, source);
    }

    @Override
    public long simulateInsert(AEKey what, long amount, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, source);
        return insertExternal(what, amount, Actionable.SIMULATE, source);
    }

    private long insertExternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (!(what instanceof AEItemKey itemKey)) {
            return 0;
        }

        ItemStack input = itemKey.toStack(amount);
        ItemStack leftover = mode == Actionable.SIMULATE ? this.adaptor.simulateAdd(input)
                : this.adaptor.addItems(input);
        int inserted = leftover == null ? input.stackSize : input.stackSize - leftover.stackSize;
        if (inserted > 0 && mode == Actionable.MODULATE) {
            markCacheDirty();
            recordDirtyKey(what);
        }
        return inserted;
    }

    @Override
    public long extract(AEKey what, long amount, BaseActionSource source) {
        return extractExternal(what, amount, Actionable.MODULATE, source);
    }

    @Override
    public long simulateExtract(AEKey what, long amount, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, source);
        return extractExternal(what, amount, Actionable.SIMULATE, source);
    }

    private long extractExternal(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        if (!(what instanceof AEItemKey itemKey)) {
            return 0;
        }

        int toExtract = (int) Math.min(Integer.MAX_VALUE, amount);
        ItemStack request = itemKey.toStack(toExtract);
        ItemStack extracted = mode == Actionable.SIMULATE ? this.adaptor.simulateRemove(toExtract, request, null)
                : this.adaptor.removeItems(toExtract, request, null);
        if (extracted != null && extracted.stackSize > 0 && mode == Actionable.MODULATE) {
            markCacheDirty();
            recordDirtyKey(what);
        }
        return extracted == null ? 0 : extracted.stackSize;
    }

    @Override
    protected void prepareObserved() {
        if (!this.initialized || this.cacheDirty) this.refresh(null);
    }

    @Override
    protected void visitObserved(appeng.api.storage.AmountVisitor out) {
        var entries = observedAmounts.object2LongEntrySet().fastIterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            if (!out.visit(entry.getKey(), entry.getLongValue())) return;
        }
    }

    @Override
    protected long observedAmount(AEKey key) {
        return observedAmounts.getLong(key);
    }

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("External Item Storage");
    }

    @Override
    public void debugCollectFreshAvailableStacks(KeyCounter out) {
        for (ItemSlot slot : this.adaptor) {
            ItemStack stack = !slot.isExtractable() && this.mode == StorageFilter.EXTRACTABLE_ONLY ? null
                    : slot.getItemStack();
            if (stack != null && stack.stackSize > 0) {
                IAEItemStack aeStack = AEApi.instance().storage().createItemStack(stack);
                out.add(aeStack.getKey(), aeStack.getStackSize());
            }
        }
    }

    @Override
    public TickRateModulation onTick(StorageChangeSink changes) {
        return this.refresh(changes);
    }

    private TickRateModulation refresh(@Nullable StorageChangeSink changes) {
        this.observedSlots.clear();
        KeyCounter deltas = new KeyCounter();
        for (ItemSlot slot : this.adaptor) {
            int slotId = slot.getSlot();
            this.observedSlots.add(slotId);
            CachedItemStack old = this.memory.get(slotId);

            ItemStack newStack = !slot.isExtractable() && this.mode == StorageFilter.EXTRACTABLE_ONLY ? null
                    : slot.getItemStack();
            ItemStack oldStack = old == null ? null : old.itemStack;

            if (newStack == null) {
                if (old != null) {
                    this.memory.remove(slotId);
                    recordDelta(deltas, old, -1);
                }
            } else if (this.isDifferent(newStack, oldStack) || oldStack.stackSize != newStack.stackSize) {
                CachedItemStack current = new CachedItemStack(newStack);
                this.memory.put(slotId, current);
                recordDelta(deltas, old, -1);
                recordDelta(deltas, current, 1);
            }
        }

        for (IntIterator it = this.memory.keySet().iterator(); it.hasNext();) {
            int slotId = it.nextInt();
            if (!this.observedSlots.contains(slotId)) {
                recordDelta(deltas, this.memory.get(slotId), -1);
                it.remove();
            }
        }

        this.initialized = true;
        this.cacheDirty = false;
        return deliverDeltas(changes, deltas) ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
    }

    private static void recordDelta(@Nullable KeyCounter deltas, @Nullable CachedItemStack stack, long sign) {
        if (deltas != null && stack != null && stack.aeStack != null) {
            deltas.add(stack.aeStack.getKey(), sign * stack.aeStack.getStackSize());
        }
    }

    private boolean deliverDeltas(@Nullable StorageChangeSink sink, @Nullable KeyCounter deltas) {
        boolean changed = false;
        if (deltas == null) {
            return false;
        }
        deltas.removeZeros();
        for (Object2LongMap.Entry<AEKey> entry : deltas) {
            long delta = entry.getLongValue();
            if (delta != 0) {
                AEKey key = entry.getKey();
                long total = observedAmounts.getLong(key) + delta;
                if (total == 0) observedAmounts.removeLong(key);
                else observedAmounts.put(key, total);
                markChanged(key);
                if (sink != null) sink.recordExactDelta(key, delta);
                changed = true;
            }
        }
        return changed;
    }

    private void markCacheDirty() {
        this.cacheDirty = true;
    }

    private void recordDirtyKey(AEKey key) {
        markChanged(key);
    }

    private boolean isDifferent(ItemStack a, ItemStack b) {
        if (a == b && b == null) {
            return false;
        }
        if (a == null || b == null) {
            return true;
        }
        return !Platform.isSameItemPrecise(a, b);
    }

    private static final class CachedItemStack {

        private final ItemStack itemStack;
        private final IAEItemStack aeStack;

        private CachedItemStack(ItemStack stack) {
            this.itemStack = stack == null ? null : stack.copy();
            this.aeStack = stack == null ? null : AEApi.instance().storage().createItemStack(stack);
        }
    }
}
