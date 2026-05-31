package appeng.api.storage.data;

import javax.annotation.Nullable;

import appeng.api.stacks.AEKey;

public final class TerminalInventoryEntry {

    private final long serial;
    @Nullable
    private final AEKey what;
    private final long storedAmount;
    private final boolean craftable;

    public TerminalInventoryEntry(long serial, @Nullable AEKey what, long storedAmount, boolean craftable) {
        this.serial = serial;
        this.what = what;
        this.storedAmount = storedAmount;
        this.craftable = craftable;
    }

    public long serial() {
        return this.serial;
    }

    @Nullable
    public AEKey what() {
        return this.what;
    }

    public long storedAmount() {
        return this.storedAmount;
    }

    public boolean craftable() {
        return this.craftable;
    }

    public boolean isMeaningful() {
        return this.storedAmount > 0 || this.craftable;
    }
}
