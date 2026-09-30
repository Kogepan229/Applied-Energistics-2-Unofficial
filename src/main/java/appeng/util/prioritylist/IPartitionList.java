package appeng.util.prioritylist;

import java.util.HashSet;
import java.util.Set;

import org.jetbrains.annotations.Nullable;

import appeng.api.config.FuzzyMode;
import appeng.api.config.IncludeExclude;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;

public interface IPartitionList extends appeng.api.storage.KeyFilter {

    @Override
    default boolean matches(AEKey input) {
        return isListed(input);
    }

    @Override
    default Iterable<AEKey> getKeys() {
        return getItems();
    }

    boolean isListed(AEKey input);

    boolean isEmpty();

    Iterable<AEKey> getItems();

    default boolean matchesFilter(AEKey key, IncludeExclude mode) {
        if (!this.isEmpty()) {
            switch (mode) {
                case WHITELIST -> {
                    if (!this.isListed(key)) {
                        return false;
                    }
                }
                case BLACKLIST -> {
                    if (this.isListed(key)) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    static Builder builder() {
        return new Builder(null);
    }

    class Builder {

        private final KeyCounter keys = new KeyCounter();
        @Nullable
        private FuzzyMode fuzzyMode;

        private Builder(@Nullable FuzzyMode fuzzyMode) {
            this.fuzzyMode = fuzzyMode;
        }

        public void add(@Nullable AEKey key) {
            if (key != null) {
                this.keys.add(key, 1);
            }
        }

        public void addAll(Iterable<AEKey> keys) {
            for (AEKey key : keys) {
                this.add(key);
            }
        }

        public void fuzzyMode(FuzzyMode mode) {
            this.fuzzyMode = mode;
        }

        public IPartitionList build() {
            if (this.keys.isEmpty()) {
                return DefaultPriorityList.INSTANCE;
            }

            if (this.fuzzyMode != null) {
                return new FuzzyPriorityList(this.keys, this.fuzzyMode);
            }

            Set<AEKey> preciseKeys = new HashSet<>(this.keys.size());
            this.keys.forEachEntry((key, amount) -> preciseKeys.add(key));
            return new PrecisePriorityList(preciseKeys);
        }
    }
}
