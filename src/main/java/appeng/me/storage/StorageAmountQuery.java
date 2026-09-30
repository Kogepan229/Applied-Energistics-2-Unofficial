package appeng.me.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.config.FuzzyMode;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.util.AEStackTypeFilter;

/** Immutable identities for shared watcher aggregates. Thresholds belong to subscriptions, not quantities. */
@NullMarked
interface StorageAmountQuery {

    boolean matches(AEKey key, KeyCounter singleKey);

    default boolean requiresCompleteIndex() {
        return exactKey() == null;
    }

    default @Nullable AEKey exactKey() {
        return null;
    }

    @com.github.bsideup.jabel.Desugar
    record Exact(AEKey key) implements StorageAmountQuery {

        @Override
        public boolean matches(AEKey candidate, KeyCounter singleKey) {
            return key.equals(candidate);
        }

        @Override
        public AEKey exactKey() {
            return key;
        }
    }

    @com.github.bsideup.jabel.Desugar
    record Fuzzy(AEKey key, FuzzyMode mode) implements StorageAmountQuery {

        @Override
        public boolean matches(AEKey candidate, KeyCounter singleKey) {
            // Use the established candidate lookup, including OreDictionary and 1.7 durability rules.
            return !singleKey.findFuzzy(key, mode).isEmpty();
        }
    }

    final class Types implements StorageAmountQuery {

        private final AEStackTypeFilter types;

        Types(AEStackTypeFilter types) {
            this.types = new AEStackTypeFilter(types);
        }

        @Override
        public int hashCode() {
            return types.hashCode();
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Types query && types.equals(query.types);
        }

        @Override
        public boolean matches(AEKey key, KeyCounter singleKey) {
            return types.isEnabled(key.toAEStack().getStackType());
        }
    }
}
