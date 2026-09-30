package appeng.me.storage;

import java.util.Objects;

import javax.annotation.Nullable;

import net.minecraft.util.IChatComponent;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.MEStorage;
import appeng.api.storage.MountableStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.storage.data.IItemList;
import appeng.util.IterationCounter;

public final class IMEInventoryStorageAdapter implements MEStorage, MountableStorage {

    private final IMEInventory inventory;
    private final IAEStackType<?> type;
    private final IChatComponent description;
    private @Nullable StorageChangeSink changeSink;

    public IMEInventoryStorageAdapter(IMEInventory inventory, IAEStackType<?> type, IChatComponent description) {
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.type = Objects.requireNonNull(type, "type");
        this.description = Objects.requireNonNull(description, "description");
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
        IAEStack<?> stack = toStack(what, amount);
        if (stack == null) {
            return 0;
        }
        IAEStack<?> leftover = this.inventory.injectItems(stack, mode, source);
        long inserted = leftover == null ? amount : amount - leftover.getStackSize();
        if (inserted > 0 && mode == Actionable.MODULATE) {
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
        IAEStack<?> stack = toStack(what, amount);
        if (stack == null) {
            return 0;
        }
        IAEStack<?> extracted = this.inventory.extractItems(stack, mode, source);
        long extractedAmount = extracted == null ? 0 : extracted.getStackSize();
        if (extractedAmount > 0 && mode == Actionable.MODULATE) {
            recordDirtyKey(what);
        }
        return extractedAmount;
    }

    @Override
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void visitAmounts(appeng.api.storage.AmountVisitor out) {
        IItemList list = this.inventory
                .getAvailableItems((IItemList) this.type.createPrimitiveList(), IterationCounter.fetchNewId());
        for (Object value : list) {
            IAEStack<?> stack = (IAEStack<?>) value;
            AEKey key = stack.getKey();
            if (key != null) {
                if (!out.visit(key, stack.getStackSize())) return;
            }
        }
    }

    @Override
    public long readAmount(AEKey key) {
        IAEStack<?> request = toStack(key, 1);
        if (request == null) {
            return 0;
        }

        IAEStack<?> available = this.inventory.getAvailableItem(request, IterationCounter.fetchNewId());
        return available == null ? 0 : available.getStackSize();
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {
        this.changeSink = sink;
    }

    @Override
    public IChatComponent getDescription() {
        return this.description;
    }

    private void recordDirtyKey(AEKey key) {
        StorageChangeSink sink = this.changeSink;
        if (sink != null) {
            sink.recordDirtyKey(key);
        }
    }

    @Nullable
    private IAEStack<?> toStack(AEKey what, long amount) {
        IAEStack<?> stack = what.toAEStack(amount);
        return stack.getStackType() == this.type ? stack : null;
    }
}
