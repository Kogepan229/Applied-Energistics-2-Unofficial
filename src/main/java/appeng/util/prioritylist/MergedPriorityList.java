package appeng.util.prioritylist;

import java.util.ArrayList;
import java.util.Collection;

import appeng.api.stacks.AEKey;

public final class MergedPriorityList implements IPartitionList {

    private final Collection<IPartitionList> positive = new ArrayList<>();
    private final Collection<IPartitionList> negative = new ArrayList<>();

    public void addNewList(IPartitionList list, boolean isWhitelist) {
        if (isWhitelist) {
            this.positive.add(list);
        } else {
            this.negative.add(list);
        }
    }

    @Override
    public boolean isListed(AEKey input) {
        for (IPartitionList list : this.negative) {
            if (list.isListed(input)) {
                return false;
            }
        }

        if (!this.positive.isEmpty()) {
            for (IPartitionList list : this.positive) {
                if (list.isListed(input)) {
                    return true;
                }
            }

            return false;
        }

        return true;
    }

    @Override
    public boolean isEmpty() {
        return this.positive.isEmpty() && this.negative.isEmpty();
    }

    @Override
    public Iterable<AEKey> getItems() {
        throw new UnsupportedOperationException();
    }
}
