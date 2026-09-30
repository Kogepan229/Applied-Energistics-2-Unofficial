package appeng.util.prioritylist;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import javax.annotation.Nullable;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.storage.KeyFilter;

public class FuzzyKeyFilter implements KeyFilter {

    private final List<AEKey> keys = new ArrayList<>();
    private final FuzzyMode mode;

    public FuzzyKeyFilter(Iterable<? extends AEKey> keys, FuzzyMode mode) {
        this.mode = Objects.requireNonNull(mode, "mode");
        for (AEKey key : keys) {
            if (key != null) {
                this.keys.add(key);
            }
        }
    }

    public FuzzyKeyFilter(AEKey key, FuzzyMode mode) {
        this.mode = Objects.requireNonNull(mode, "mode");
        if (key != null) {
            this.keys.add(key);
        }
    }

    @Override
    public boolean matches(@Nullable AEKey input) {
        if (input == null) {
            return false;
        }

        for (AEKey key : this.keys) {
            if (key.fuzzyEquals(input, this.mode)) {
                return true;
            }
        }

        return false;
    }

    @Override
    public boolean isEmpty() {
        return this.keys.isEmpty();
    }

    @Override
    public Iterable<AEKey> getKeys() {
        return Collections.unmodifiableList(this.keys);
    }
}
