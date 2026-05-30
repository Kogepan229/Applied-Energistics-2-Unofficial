package appeng.util.prioritylist;

import appeng.api.stacks.AEKey;

public interface KeyFilter {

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
