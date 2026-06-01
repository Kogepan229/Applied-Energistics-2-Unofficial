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
import appeng.api.storage.data.IAEItemStack;
import appeng.util.InventoryAdaptor;
import appeng.util.Platform;
import appeng.util.inv.ItemSlot;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

public final class ExternalItemStorage implements MEStorage, TickingMEStorage, ExternalStorageChangeNotifier {

    private final InventoryAdaptor adaptor;
    private final Int2ObjectMap<CachedItemStack> memory = new Int2ObjectOpenHashMap<>();
    private final IntSet observedSlots = new IntOpenHashSet();
    private StorageFilter mode = StorageFilter.EXTRACTABLE_ONLY;
    private @Nullable Runnable changeListener;
    private boolean initialized;
    private boolean cacheDirty;

    public ExternalItemStorage(InventoryAdaptor adaptor) {
        this.adaptor = adaptor;
    }

    public void setMode(StorageFilter mode) {
        this.mode = mode;
    }

    @Override
    public void setChangeListener(@Nullable Runnable listener) {
        this.changeListener = listener;
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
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
        }
        return inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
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
        }
        return extracted == null ? 0 : extracted.stackSize;
    }

    @Override
    public void getAvailableStacks(KeyCounter out) {
        if (!this.initialized || this.cacheDirty) {
            this.onTick();
        }
        for (CachedItemStack stack : this.memory.values()) {
            if (stack.aeStack != null && stack.aeStack.getStackSize() > 0) {
                out.add(stack.aeStack.getKey(), stack.aeStack.getStackSize());
            }
        }
    }

    @Override
    public IChatComponent getDescription() {
        return new ChatComponentText("External Item Storage");
    }

    @Override
    public TickRateModulation onTick() {
        this.observedSlots.clear();
        boolean changed = false;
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
                    changed = true;
                }
            } else if (this.isDifferent(newStack, oldStack) || oldStack.stackSize != newStack.stackSize) {
                this.memory.put(slotId, new CachedItemStack(newStack));
                changed = true;
            }
        }

        for (IntIterator it = this.memory.keySet().iterator(); it.hasNext();) {
            int slotId = it.nextInt();
            if (!this.observedSlots.contains(slotId)) {
                it.remove();
                changed = true;
            }
        }

        this.initialized = true;
        this.cacheDirty = false;
        return changed ? TickRateModulation.URGENT : TickRateModulation.SLOWER;
    }

    private void markCacheDirty() {
        this.cacheDirty = true;
        Runnable listener = this.changeListener;
        if (listener != null) {
            listener.run();
        }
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
