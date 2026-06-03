package appeng.me.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.KeyCounter;

@NullMarked
public interface DebugPolledExternalStorage {

    void debugCollectFreshAvailableStacks(KeyCounter out);
}
