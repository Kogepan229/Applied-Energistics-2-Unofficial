package appeng.me.storage;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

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

    /** Visibility signatures cached between topology events before the cache starts over. */
    private static final int MAX_CACHED_SIGNATURES = 64;

    private final NetworkStorage root;
    private final StorageChangeListener sink;
    private final Map<NetworkStorage, Node> nodes = new IdentityHashMap<>();
    // The graph as of the last topology event. Every mount, unmount or link change of a reached network is one.
    private List<List<Edge>> outgoing = new ArrayList<>();
    private StorageConnection[] conditions = new StorageConnection[0];
    private BitSet unconditional = new BitSet();
    private final Map<BitSet, BitSet> reachableBySignature = new HashMap<>();
    private final BitSet signature = new BitSet();
    private boolean closed;

    NetworkObservation(NetworkStorage root, StorageChangeListener sink) {
        this.root = root;
        this.sink = sink;
        rebuild();
    }

    private void rebuild() {
        Map<NetworkStorage, Integer> indices = new IdentityHashMap<>();
        List<NetworkStorage> reached = new ArrayList<>();
        List<List<Edge>> edges = new ArrayList<>();
        List<StorageConnection> conditional = new ArrayList<>();
        indices.put(root, 0);
        reached.add(root);
        edges.add(new ArrayList<>());
        for (int from = 0; from < reached.size(); from++) {
            for (NetworkStorage.MountedStorage mount : reached.get(from).getMountedStorages()) {
                StorageConnection connection = mount.connection();
                NetworkStorage linked = mount.linkedNetwork();
                if (linked == null || connection == null || !connection.canListAvailableContents()) continue;
                Integer to = indices.get(linked);
                if (to == null) {
                    to = reached.size();
                    indices.put(linked, to);
                    reached.add(linked);
                    edges.add(new ArrayList<>());
                }
                int condition = -1;
                if (connection.hasVisibilityFilter()) {
                    condition = conditional.size();
                    conditional.add(connection);
                }
                edges.get(from).add(new Edge(to, condition));
            }
        }
        outgoing = edges;
        conditions = conditional.toArray(new StorageConnection[0]);
        reachableBySignature.clear();
        // These networks are visible for every key, even when other paths have filters.
        unconditional = findReachable(new BitSet());
        for (NetworkStorage previous : new ArrayList<>(nodes.keySet())) {
            if (!indices.containsKey(previous)) {
                Node node = nodes.remove(previous);
                node.index = -1;
                previous.removeSourceListener(node);
            }
        }
        for (int index = 0; index < reached.size(); index++) {
            NetworkStorage network = reached.get(index);
            Node node = nodes.get(network);
            if (node == null) {
                node = new Node(network);
                nodes.put(network, node);
                network.addSourceListener(node);
            }
            node.index = index;
        }
    }

    private BitSet findReachable(BitSet visible) {
        BitSet reached = new BitSet(outgoing.size());
        reached.set(0);
        int[] queue = new int[outgoing.size()];
        int head = 0;
        int tail = 1;
        while (head < tail) {
            int node = queue[head++];
            for (Edge edge : outgoing.get(node)) {
                if (!reached.get(edge.to) && (edge.condition < 0 || visible.get(edge.condition))) {
                    reached.set(edge.to);
                    queue[tail++] = edge.to;
                }
            }
        }
        return reached;
    }

    private boolean visibleFrom(Node origin, AEKey key) {
        if (origin.index < 0) return false;
        if (unconditional.get(origin.index)) return true;
        // Keys that every filtered connection treats alike share one reachable set.
        signature.clear();
        for (int i = 0; i < conditions.length; i++) {
            if (conditions[i].isVisible(key)) signature.set(i);
        }
        BitSet reached = reachableBySignature.get(signature);
        if (reached == null) {
            if (reachableBySignature.size() >= MAX_CACHED_SIGNATURES) reachableBySignature.clear();
            reached = findReachable(signature);
            reachableBySignature.put((BitSet) signature.clone(), reached);
        }
        return reached.get(origin.index);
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
        /** Position in the current graph, or -1 once this network is no longer reached. */
        private int index = -1;

        Node(NetworkStorage network) {
            this.network = network;
        }

        @Override
        public void onExactChange(AEKey key, long delta) {
            if (delta != 0) onDirtyKey(key);
        }

        @Override
        public void onDirtyKey(AEKey key) {
            if (!closed && visibleFrom(this, key)) sink.onDirtyKey(key);
        }

        @Override
        public void onFullChange() {
            if (closed) return;
            rebuild();
            sink.onFullChange();
        }
    }

    @com.github.bsideup.jabel.Desugar
    private record Edge(int to, int condition) {}
}
