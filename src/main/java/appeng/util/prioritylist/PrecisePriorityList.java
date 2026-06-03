package appeng.util.prioritylist;

import java.util.Set;

import appeng.api.stacks.AEKey;

public class PrecisePriorityList implements IPartitionList {

    private final Set<AEKey> list;

    public PrecisePriorityList(Set<AEKey> in) {
        this.list = in;
    }

    @Override
    public boolean isListed(AEKey input) {
        return this.list.contains(input);
    }

    @Override
    public boolean isEmpty() {
        return this.list.isEmpty();
    }

    @Override
    public Iterable<AEKey> getItems() {
        return this.list;
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof PrecisePriorityList other && this.list.equals(other.list);
    }

    @Override
    public int hashCode() {
        return this.list.hashCode();
    }
}
