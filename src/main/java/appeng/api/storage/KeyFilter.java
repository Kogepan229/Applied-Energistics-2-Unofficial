package appeng.api.storage;

import appeng.api.stacks.AEKey;

@org.jspecify.annotations.NullMarked
public interface KeyFilter {

    /** Immutable exact-key filter. An empty filter imposes no restriction when used by StorageBusStorage. */
    static KeyFilter of(AEKey... keys) {
        if (keys.length == 0) return empty();
        java.util.Set<AEKey> values = new java.util.HashSet<>();
        for (AEKey key : keys) values.add(java.util.Objects.requireNonNull(key));
        java.util.Set<AEKey> snapshot = java.util.Collections.unmodifiableSet(values);
        return new KeyFilter() {

            @Override
            public boolean matches(AEKey key) {
                return snapshot.contains(key);
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterable<AEKey> getKeys() {
                return snapshot;
            }
        };
    }

    boolean matches(AEKey input);

    boolean isEmpty();

    Iterable<AEKey> getKeys();

    static KeyFilter empty() {
        return EmptyKeyFilter.INSTANCE;
    }

    final class EmptyKeyFilter implements KeyFilter {

        private static final EmptyKeyFilter INSTANCE = new EmptyKeyFilter();

        private EmptyKeyFilter() {}

        @Override
        public boolean matches(AEKey input) {
            return false;
        }

        @Override
        public boolean isEmpty() {
            return true;
        }

        @Override
        public Iterable<AEKey> getKeys() {
            return java.util.Collections.emptyList();
        }
    }
}
