package appeng.api.storage;

import java.util.Objects;
import java.util.function.Function;

import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.AEKeyTypeRegistry;

/**
 * Read/transfer view selecting one storage per key type. The provider may return null for unsupported types and is
 * consulted on every operation. Enumeration emits only the selected type's keys, even when several types share a
 * storage. This view is not mountable and does not own observations: expose real endpoints via IMEStorageAccess.
 * Providers must not change their selection during an operation or enumeration callback.
 */
@NullMarked
public final class KeyTypeStorageView extends AbstractRoutedStorage {

    private final Function<AEKeyType, @Nullable MEStorage> provider;
    private final IChatComponent description;

    public KeyTypeStorageView(Function<AEKeyType, @Nullable MEStorage> provider, IChatComponent description) {
        this.provider = Objects.requireNonNull(provider);
        this.description = Objects.requireNonNull(description);
    }

    @Override
    public long routeInsert(AEKey key, long amount, BaseActionSource source, TransferContext context) {
        return transfer(key, amount, context);
    }

    @Override
    public long routeExtract(AEKey key, long amount, BaseActionSource source, TransferContext context) {
        return transfer(key, amount, context);
    }

    private long transfer(AEKey key, long amount, TransferContext context) {
        MEStorage target = provider.apply(key.getType());
        return target == null ? 0 : context.transfer(target, amount);
    }

    @Override
    public boolean canExtract(AEKey key, BaseActionSource source, @Nullable TransferContext context) {
        MEStorage target = provider.apply(key.getType());
        return target != null && (context == null ? target.canExtract(key, source) : context.canExtract(target));
    }

    @Override
    public boolean isPreferredStorageFor(AEKey key, BaseActionSource source, @Nullable TransferContext context) {
        MEStorage target = provider.apply(key.getType());
        return target != null
                && (context == null ? target.isPreferredStorageFor(key, source) : context.isPreferred(target));
    }

    @Override
    public long readAmount(AEKey key) {
        MEStorage target = provider.apply(key.getType());
        return target == null ? 0 : target.readAmount(key);
    }

    @Override
    public void visitAmounts(AmountVisitor visitor) {
        boolean[] continuing = { true };
        for (AEKeyType type : AEKeyTypeRegistry.getAllTypes()) {
            MEStorage target = provider.apply(type);
            if (target == null) continue;
            target.visitAmounts((key, amount) -> {
                if (key.getType() == type) continuing[0] = visitor.visit(key, amount);
                return continuing[0];
            });
            if (!continuing[0]) return;
        }
    }

    @Override
    public IChatComponent getDescription() {
        return description;
    }
}
