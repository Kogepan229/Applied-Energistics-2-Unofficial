package appeng.api.storage;

import appeng.api.stacks.AEKey;

class NoOpKeyFilter implements AEKeyFilter {

    static final NoOpKeyFilter INSTANCE = new NoOpKeyFilter();

    private NoOpKeyFilter() {}

    @Override
    public boolean matches(AEKey what) {
        return true;
    }
}
