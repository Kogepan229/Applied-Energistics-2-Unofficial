package appeng.me.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.storage.DelegatingMEStorage;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageChangeSink;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.StorageNetwork;

/** An unrestricted, stable connection to an AE2 network. Contents are observed through the declared graph. */
@NullMarked
final class NetworkStorageEndpoint extends DelegatingMEStorage implements StorageConnection {

    private final NetworkStorage network;

    NetworkStorageEndpoint(NetworkStorage network) {
        super(network);
        this.network = network;
    }

    @Override
    public StorageNetwork getLinkedNetwork() {
        return network;
    }

    @Override
    public MEStorage getConnectedStorage() {
        return network;
    }

    @Override
    public void setChangeSink(@Nullable StorageChangeSink sink) {
        // This endpoint's identity and visibility never change. Network content/topology observations belong to
        // StorageUpdateCoordinator, not the endpoint's source-policy subscription.
    }
}
