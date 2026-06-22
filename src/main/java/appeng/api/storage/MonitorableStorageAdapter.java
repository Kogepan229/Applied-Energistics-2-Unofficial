package appeng.api.storage;

import java.util.Objects;
import java.util.function.Function;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.data.AEStackTypeRegistry;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;

@NullMarked
public final class MonitorableStorageAdapter implements MEStorage, ObservableStorage {

    private final Function<IAEStackType<?>, AmountIndexedStorage> inventoryProvider;
    private final IChatComponent description;
    private @Nullable StorageChangeSink changeSink;

    public MonitorableStorageAdapter(Function<IAEStackType<?>, AmountIndexedStorage> inventoryProvider,
            IChatComponent description) {
        this.inventoryProvider = Objects.requireNonNull(inventoryProvider, "inventoryProvider");
        this.description = Objects.requireNonNull(description, "description");
    }

    @Override
    public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        IAEStack<?> stack = what.toAEStack(amount);
        MEStorage inventory = this.inventoryProvider.apply(stack.getStackType());
        if (inventory == null) {
            return 0;
        }

        long inserted = inventory.insert(what, amount, mode, source);
        if (inserted > 0 && mode == Actionable.MODULATE) {
            recordDirtyKey(what);
        }
        return inserted;
    }

    @Override
    public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
        MEStorage.checkPreconditions(what, amount, mode, source);
        IAEStack<?> stack = what.toAEStack(amount);
        MEStorage inventory = this.inventoryProvider.apply(stack.getStackType());
        if (inventory == null) {
            return 0;
        }

        long extracted = inventory.extract(what, amount, mode, source);
        if (extracted > 0 && mode == Actionable.MODULATE) {
            recordDirtyKey(what);
        }
        return extracted;
    }

    @Override
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void getAvailableStacks(KeyCounter out) {
        for (IAEStackType<?> type : AEStackTypeRegistry.getAllTypes()) {
            AmountIndexedStorage inventory = this.inventoryProvider.apply(type);
            if (inventory == null) {
                continue;
            }

            inventory.getAvailableStacks(out);
        }
    }

    @Override
    public long getStoredAmount(AEKey key) {
        AmountIndexedStorage inventory = this.getInventory(key);
        if (inventory == null) {
            return 0;
        }
        return inventory.getStoredAmount(key);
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

    private AmountIndexedStorage getInventory(AEKey key) {
        IAEStack<?> stack = key.toAEStack(1);
        return this.inventoryProvider.apply(stack.getStackType());
    }
}
