package appeng.api.storage;

import java.util.Objects;

import org.jspecify.annotations.NullMarked;

import appeng.me.storage.NetworkStorage;

@NullMarked
public final class NetworkStorageAccess {

    private final MEStorage storage;
    private final NetworkStorage networkStorage;

    public NetworkStorageAccess(MEStorage storage, NetworkStorage networkStorage) {
        this.storage = Objects.requireNonNull(storage, "storage");
        this.networkStorage = Objects.requireNonNull(networkStorage, "networkStorage");
    }

    public MEStorage storage() {
        return this.storage;
    }

    public NetworkStorage networkStorage() {
        return this.networkStorage;
    }
}
