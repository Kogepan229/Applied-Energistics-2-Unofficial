package appeng.util.prioritylist;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import javax.annotation.Nullable;

import appeng.api.stacks.AEKey;
import appeng.api.storage.KeyFilter;

public class PreciseKeyFilter implements KeyFilter {

    private final Set<AEKey> keys = new HashSet<>();

    public PreciseKeyFilter(Iterable<? extends AEKey> keys) {
        for (AEKey key : keys) {
            if (key != null) {
                this.keys.add(key);
            }
        }
    }

    public PreciseKeyFilter(AEKey key) {
        if (key != null) {
            this.keys.add(key);
        }
    }

    @Override
    public boolean matches(@Nullable AEKey input) {
        return input != null && this.keys.contains(input);
    }

    @Override
    public boolean isEmpty() {
        return this.keys.isEmpty();
    }

    @Override
    public Iterable<AEKey> getKeys() {
        return Collections.unmodifiableSet(this.keys);
    }
}
