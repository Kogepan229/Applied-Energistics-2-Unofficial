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

    /** The network's map orders priorities from highest to lowest. */
    StorageMountOrder(NavigableMap<Integer, List<MountedStorage>> mountsByPriority) {
        descendingGroups = new PriorityGroup[mountsByPriority.size()];
        ascendingGroups = new PriorityGroup[descendingGroups.length];
        int groupIndex = 0;
        int firstMountOrder = 0;
        for (var entry : mountsByPriority.entrySet()) {
            MountedStorage[] mounts = entry.getValue().toArray(new MountedStorage[0]);
            PriorityGroup group = new PriorityGroup(entry.getKey(), mounts, firstMountOrder);
            descendingGroups[groupIndex] = group;
            ascendingGroups[descendingGroups.length - 1 - groupIndex] = group;
            firstMountOrder += mounts.length;
            groupIndex++;
        }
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
