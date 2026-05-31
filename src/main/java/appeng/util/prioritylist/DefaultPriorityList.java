package appeng.util.prioritylist;

import java.util.Collections;

import appeng.api.stacks.AEKey;

public class DefaultPriorityList implements IPartitionList {

    public static final DefaultPriorityList INSTANCE = new DefaultPriorityList();

    private DefaultPriorityList() {}

    @Override
    public boolean isListed(AEKey input) {
        return false;
    }

    @Override
    public boolean isEmpty() {
        return true;
    }

    @Override
    public Iterable<AEKey> getItems() {
        return Collections.emptyList();
    }
}
