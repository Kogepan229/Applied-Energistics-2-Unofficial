package appeng.me.storage;

import java.util.IdentityHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class StorageScanContext {

    private static final AtomicInteger NEXT_ID = new AtomicInteger();

    private final int id;
    private final IdentityHashMap<NetworkStorage, NetworkKeyCounter> inProgress = new IdentityHashMap<>();
    private final IdentityHashMap<NetworkStorage, NetworkKeyCounter> completed = new IdentityHashMap<>();
    private final IdentityHashMap<NetworkStorage, PrioritizedNetworkKeyCounter> priorityInProgress = new IdentityHashMap<>();
    private final IdentityHashMap<NetworkStorage, PrioritizedNetworkKeyCounter> priorityCompleted = new IdentityHashMap<>();

    public StorageScanContext() {
        this.id = NEXT_ID.incrementAndGet();
    }

    public int id() {
        return this.id;
    }

    public NetworkKeyCounter getInProgress(NetworkStorage storage) {
        return this.inProgress.get(storage);
    }

    public NetworkKeyCounter getCompleted(NetworkStorage storage) {
        return this.completed.get(storage);
    }

    public void push(NetworkStorage storage, NetworkKeyCounter counter) {
        this.inProgress.put(storage, counter);
    }

    public void pop(NetworkStorage storage) {
        this.inProgress.remove(storage);
    }

    public void complete(NetworkStorage storage, NetworkKeyCounter counter) {
        this.completed.put(storage, counter);
    }

    public PrioritizedNetworkKeyCounter getPriorityInProgress(NetworkStorage storage) {
        return this.priorityInProgress.get(storage);
    }

    public PrioritizedNetworkKeyCounter getPriorityCompleted(NetworkStorage storage) {
        return this.priorityCompleted.get(storage);
    }

    public void pushPriority(NetworkStorage storage, PrioritizedNetworkKeyCounter counter) {
        this.priorityInProgress.put(storage, counter);
    }

    public void popPriority(NetworkStorage storage) {
        this.priorityInProgress.remove(storage);
    }

    public void completePriority(NetworkStorage storage, PrioritizedNetworkKeyCounter counter) {
        this.priorityCompleted.put(storage, counter);
    }
}
