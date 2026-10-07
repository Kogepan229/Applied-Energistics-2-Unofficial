package appeng.me.storage;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.storage.AmountVisitor;
import appeng.api.storage.StorageConnection;
import appeng.api.storage.StorageFullChangeReason;

/** Complete read view with one reachable-network set per actual edge acceptance signature. */
@NullMarked
final class InventoryView {

    /** Distinct keys read individually before the view switches to complete quantities. */
    static final int MAX_TRACKED_KEYS = 32;
    /** Server ticks without a complete read before complete quantities are released. */
    static final int RELEASE_AFTER_IDLE_TICKS = 1200;

    private final NetworkStorage root;
    private final List<LocalInventory> networks = new ArrayList<>();
    private final Map<LocalInventory, Integer> indices = new IdentityHashMap<>();
    private final List<Edge> edges = new ArrayList<>();
    private final Map<BitSet, Reachability> classes = new HashMap<>();
    private final List<List<Edge>> outgoing = new ArrayList<>();
    private BitSet unconditional = new BitSet();
    private final Map<AEKey, Reachability> keyClasses = new HashMap<>();
    private final ExactAmounts amounts = new ExactAmounts();
    /** The root when it is the only reachable network. Its local quantities are then the view, without a copy. */
    private @Nullable LocalInventory direct;
    private long[] positions = new long[0];
    private int conditionalEdges;
    private boolean valid;
    private boolean complete;
    private final Set<AEKey> trackedKeys = new HashSet<>();
    /** Server ticks since the last complete read. */
    private int idleTicks;

    InventoryView(NetworkStorage root) {
        this.root = root;
    }

    void close() {
        for (LocalInventory local : networks) local.unsubscribe(this, complete, trackedKeys);
        networks.clear();
        indices.clear();
        edges.clear();
        outgoing.clear();
        keyClasses.clear();
        classes.clear();
        trackedKeys.clear();
        unconditional.clear();
        amounts.clear();
        direct = null;
        valid = false;
        complete = false;
    }

    void invalidate() {
        invalidate(StorageFullChangeReason.EXPLICIT_INVALIDATION, "InventoryView");
    }

    void invalidate(StorageFullChangeReason reason, String source) {
        if (valid) {
            valid = false;
            root.viewFullChanged(reason, source);
        }
    }

    long amount(AEKey key) {
        if (!complete && trackedKeys.size() >= MAX_TRACKED_KEYS && !trackedKeys.contains(key)) requireComplete();
        ensureReady();
        if (!complete && !trackedKeys.contains(key)) {
            for (LocalInventory local : networks) local.watchKey(key);
            StorageUpdateCoordinator.flush();
            // This is a new read demand outside batch application, with an atomic snapshot position.
            if (direct == null) {
                for (int i = 0; i < networks.size(); i++) {
                    if (isReachable(key, i)) amounts.addExact(networks.get(i).amounts, key);
                }
            }
            trackedKeys.add(key);
        }
        return direct != null ? direct.amounts.amount(key) : amounts.amount(key);
    }

    /**
     * Returns to key tracking once no complete read happened for a while, releasing the complete quantities this view
     * and its networks' local inventories hold. Listeners are told to reread, since only tracked keys report changes
     * afterwards. {@code releasable} is false while a listener still depends on complete change reports.
     */
    void tickIdle(boolean releasable) {
        if (!complete) return;
        if (idleTicks < RELEASE_AFTER_IDLE_TICKS) idleTicks++;
        if (!releasable || idleTicks < RELEASE_AFTER_IDLE_TICKS) return;
        idleTicks = 0;
        close();
        root.viewFullChanged(StorageFullChangeReason.COMPLETE_VIEW_RELEASED, "InventoryView");
    }

    void visitAmounts(AmountVisitor sink) {
        idleTicks = 0;
        requireComplete();
        ensureReady();
        if (direct != null) direct.amounts.visitAmounts(sink);
        else amounts.visitAmounts(sink);
    }

    private void requireComplete() {
        if (complete) return;
        for (LocalInventory local : networks) local.unsubscribe(this, false, trackedKeys);
        networks.clear();
        complete = true;
        idleTicks = 0;
        valid = false;
    }

    private void ensureReady() {
        StorageUpdateCoordinator.flush();
        if (!valid) rebuild();
    }

    private void rebuild() {
        List<LocalInventory> previous = new ArrayList<>(networks);
        networks.clear();
        indices.clear();
        edges.clear();
        outgoing.clear();
        unconditional.clear();
        classes.clear();
        keyClasses.clear();
        amounts.clear();
        conditionalEdges = 0;
        add(root.localInventory());
        for (int i = 0; i < networks.size(); i++) {
            LocalInventory local = networks.get(i);
            for (NetworkStorage.MountedStorage mount : local.network.mountedStorages()) {
                NetworkStorage target = mount.linkedNetwork();
                StorageConnection connection = mount.connection();
                if (target != null && connection != null && connection.canListAvailableContents()) {
                    int to = add(target.localInventory());
                    int condition = connection.hasVisibilityFilter() ? conditionalEdges++ : -1;
                    Edge edge = new Edge(to, condition, connection);
                    edges.add(edge);
                    outgoing.get(i).add(edge);
                }
            }
        }
        // These networks are reachable for every key, even when other paths have filters.
        unconditional = findReachable(new BitSet());
        for (LocalInventory local : networks) {
            if (!previous.remove(local)) local.subscribe(this, complete, trackedKeys);
        }
        for (LocalInventory local : previous) local.unsubscribe(this, complete, trackedKeys);
        StorageUpdateCoordinator.flush();
        positions = new long[networks.size()];
        // Without another reachable network the root's local quantities already equal this view.
        direct = networks.size() == 1 ? networks.get(0) : null;
        if (direct != null) {
            positions[0] = direct.revision();
            valid = true;
            return;
        }
        for (int i = 0; i < networks.size(); i++) {
            int index = i;
            LocalInventory local = networks.get(i);
            positions[i] = local.revision();
            // Enumerate real local entries, including previously unseen keys behind filtered edges.
            local.amounts.forEach(
                    (key, value) -> { if (includes(key, index)) amounts.add(key, value); },
                    (key, value) -> { if (includes(key, index)) amounts.add(key, value); });
        }
        valid = true;
    }

    private int add(LocalInventory network) {
        Integer old = indices.get(network);
        if (old != null) return old;
        int index = networks.size();
        networks.add(network);
        outgoing.add(new ArrayList<>());
        indices.put(network, index);
        return index;
    }

    /** Whether this view counts the key's quantity in the network at {@code index}. */
    private boolean includes(AEKey key, int index) {
        return (complete || trackedKeys.contains(key)) && isReachable(key, index);
    }

    private boolean isReachable(AEKey key, int index) {
        return unconditional.get(index) || reachable(key).get(index);
    }

    private BitSet reachable(AEKey key) {
        Reachability existing = keyClasses.get(key);
        if (existing != null) return existing.networks;
        BitSet signature = new BitSet(conditionalEdges);
        for (Edge edge : edges) {
            if (edge.condition >= 0 && edge.connection.isVisible(key)) signature.set(edge.condition);
        }
        Reachability group = classes.get(signature);
        if (group == null) {
            group = new Reachability(signature, findReachable(signature));
            classes.put(signature, group);
        }
        keyClasses.put(key, group);
        group.keys++;
        return group.networks;
    }

    private BitSet findReachable(BitSet signature) {
        BitSet reached = new BitSet(networks.size());
        reached.set(0);
        int[] queue = new int[networks.size()];
        int head = 0;
        int tail = 1;
        while (head < tail) {
            int node = queue[head++];
            for (Edge edge : outgoing.get(node)) {
                if (!reached.get(edge.to) && (edge.condition < 0 || signature.get(edge.condition))) {
                    reached.set(edge.to);
                    queue[tail++] = edge.to;
                }
            }
        }
        return reached;
    }

    void apply(LocalInventory.Batch batch) {
        if (!valid) return;
        Integer index = indices.get(batch.source());
        if (index == null || batch.to() <= positions[index]) return;
        if (batch.from() != positions[index]) {
            invalidate();
            return;
        }
        int size = batch.size();
        if (direct != null) {
            // The local quantities are already updated, so forward the batch's own exposed differences.
            for (int i = 0; i < size; i++) {
                AEKey key = batch.key(i);
                if (complete || trackedKeys.contains(key)) {
                    long delta = batch.exposedDelta(i);
                    if (delta != 0) root.viewAmountChanged(key, delta);
                }
            }
            positions[index] = batch.to();
            return;
        }
        for (int i = 0; i < size; i++) {
            AEKey key = batch.key(i);
            // New classes derive reachability only; other networks may already contain later batch quantities.
            if (includes(key, index)) {
                long before = amounts.amount(key);
                batch.applyTo(amounts, i);
                long after = amounts.amount(key);
                if (before != after) root.viewAmountChanged(key, after - before);
            }
        }
        positions[index] = batch.to();
        for (int i = 0; i < size; i++) {
            AEKey key = batch.key(i);
            if (amounts.amount(key) == 0) {
                Reachability group = keyClasses.remove(key);
                if (group != null && --group.keys == 0) classes.remove(group.signature);
            }
        }
    }

    private static final class Reachability {

        final BitSet signature;
        final BitSet networks;
        int keys;

        Reachability(BitSet signature, BitSet networks) {
            this.signature = signature;
            this.networks = networks;
        }
    }

    @com.github.bsideup.jabel.Desugar
    private record Edge(int to, int condition, StorageConnection connection) {}
}
