package appeng.me.storage;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import org.jspecify.annotations.NullMarked;

@NullMarked
public final class StorageAmountQueryContext {

    private final Set<NetworkStorage> visitedNetworks = Collections.newSetFromMap(new IdentityHashMap<>());

    boolean enter(NetworkStorage network) {
        return this.visitedNetworks.add(network);
    }
}
