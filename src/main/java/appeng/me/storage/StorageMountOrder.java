package appeng.me.storage;

import java.util.List;
import java.util.NavigableMap;

import org.jspecify.annotations.NullMarked;

import appeng.me.storage.NetworkStorage.MountedStorage;

/** Cached local mount order, shared by transfers and priority inventory traversal. */
@NullMarked
final class StorageMountOrder {

    private final PriorityGroup[] descendingGroups;
    private final PriorityGroup[] ascendingGroups;
    private final MountedStorage[] mounts;

    /** The network's map orders priorities from highest to lowest. */
    StorageMountOrder(NavigableMap<Integer, List<MountedStorage>> mountsByPriority) {
        descendingGroups = new PriorityGroup[mountsByPriority.size()];
        ascendingGroups = new PriorityGroup[descendingGroups.length];
        int groupIndex = 0;
        int firstMountOrder = 0;
        for (var entry : mountsByPriority.entrySet()) {
            MountedStorage[] groupMounts = entry.getValue().toArray(new MountedStorage[0]);
            PriorityGroup group = new PriorityGroup(entry.getKey(), groupMounts, firstMountOrder);
            descendingGroups[groupIndex] = group;
            ascendingGroups[descendingGroups.length - 1 - groupIndex] = group;
            firstMountOrder += groupMounts.length;
            groupIndex++;
        }
        mounts = new MountedStorage[firstMountOrder];
        int next = 0;
        for (PriorityGroup group : descendingGroups) {
            System.arraycopy(group.mounts, 0, mounts, next, group.mounts.length);
            next += group.mounts.length;
        }
    }

    /** Every mount, highest priority first. Shared with every caller; never modify it. */
    MountedStorage[] mounts() {
        return mounts;
    }

    PriorityGroup[] priorityGroups(boolean ascending) {
        return ascending ? ascendingGroups : descendingGroups;
    }

    /** Transfer insertion order, highest priority first. */
    PriorityGroup[] priorityGroups() {
        return descendingGroups;
    }

    static final class PriorityGroup {

        private final int priority;
        private final MountedStorage[] mounts;
        private final int firstMountOrder;

        private PriorityGroup(int priority, MountedStorage[] mounts, int firstMountOrder) {
            this.priority = priority;
            this.mounts = mounts;
            this.firstMountOrder = firstMountOrder;
        }

        int priority() {
            return priority;
        }

        MountedStorage[] mounts() {
            return mounts;
        }

        int mountOrder(int index) {
            return firstMountOrder + index;
        }
    }
}
