package appeng.me.storage;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.jspecify.annotations.NullMarked;

@NullMarked
public final class StorageAmountQueryContext {

    private static final ThreadLocal<StorageAmountQueryContext> ACTIVE_CONTEXT = new ThreadLocal<>();
    private final Set<NetworkStorage> visitedNetworks = Collections.newSetFromMap(new IdentityHashMap<>());

    public void reset() {
        this.visitedNetworks.clear();
    }

    boolean enter(NetworkStorage network) {
        return this.visitedNetworks.add(network);
    }

    static StorageAmountQueryContext activeOrNew() {
        StorageAmountQueryContext context = ACTIVE_CONTEXT.get();
        return context == null ? new StorageAmountQueryContext() : context;
    }

    static StorageAmountQueryContext activate(StorageAmountQueryContext context) {
        StorageAmountQueryContext previousContext = ACTIVE_CONTEXT.get();
        ACTIVE_CONTEXT.set(context);
        return previousContext;
    }

    static void restore(StorageAmountQueryContext previousContext) {
        if (previousContext == null) {
            ACTIVE_CONTEXT.remove();
        } else {
            ACTIVE_CONTEXT.set(previousContext);
        }
    }
}
