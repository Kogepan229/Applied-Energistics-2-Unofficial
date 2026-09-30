package appeng.me.storage;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;
import appeng.api.storage.StorageChangeListener;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.Subscription;

/**
 * Demand-independent graph invalidation subscription. Does not read quantities or activate complete inventory views.
 * Source topology events rebuild the reachable subscriptions; key events honor every connection on the path.
 */
@NullMarked
final class NetworkObservation implements Subscription {

    private final NetworkStorage root;
    private final StorageChangeListener sink;
    private final Map<NetworkStorage, Node> nodes = new IdentityHashMap<>();
    private boolean closed;

    NetworkObservation(NetworkStorage root, StorageChangeListener sink) {
        this.root = root;
        this.sink = sink;
        rebuild();
    }

    private void rebuild() {
        Set<NetworkStorage> reached = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<NetworkStorage> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            NetworkStorage network = pending.remove();
            if (!reached.add(network)) continue;
            for (NetworkStorage.MountedStorage mount : network.getMountedStorages()) {
                StorageConnection connection = mount.connection();
                NetworkStorage linked = mount.linkedNetwork();
                if (linked != null && connection != null && connection.canListAvailableContents()) pending.add(linked);
            }
        }
        for (NetworkStorage previous : new ArrayList<>(nodes.keySet())) {
            if (!reached.contains(previous)) previous.removeSourceListener(nodes.remove(previous));
        }
        for (NetworkStorage network : reached) {
            if (!nodes.containsKey(network)) {
                Node node = new Node(network);
                nodes.put(network, node);
                network.addSourceListener(node);
            }
        }
    }

    private boolean visibleFrom(NetworkStorage origin, AEKey key) {
        if (origin == root) return true;
        Set<NetworkStorage> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<NetworkStorage> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            NetworkStorage network = pending.remove();
            if (!visited.add(network)) continue;
            if (network == origin) return true;
            for (NetworkStorage.MountedStorage mount : network.getMountedStorages()) {
                StorageConnection connection = mount.connection();
                NetworkStorage linked = mount.linkedNetwork();
                if (linked != null && connection != null
                        && connection.canListAvailableContents()
                        && (!connection.hasVisibilityFilter() || connection.isVisible(key)))
                    pending.add(linked);
            }
        }
        return false;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        nodes.forEach(NetworkStorage::removeSourceListener);
        nodes.clear();
    }

    private final class Node implements StorageChangeListener {

        private final NetworkStorage network;

        Node(NetworkStorage network) {
            this.network = network;
        }

        @Override
        public void onExactChange(AEKey key, long delta) {
            if (delta != 0) onDirtyKey(key);
        }

        @Override
        public void onDirtyKey(AEKey key) {
            if (!closed && visibleFrom(network, key)) sink.onDirtyKey(key);
        }

        @Override
        public void onFullChange() {
            if (closed) return;
            rebuild();
            sink.onFullChange();
        }
    }
}
