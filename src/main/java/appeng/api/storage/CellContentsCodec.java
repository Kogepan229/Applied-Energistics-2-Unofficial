package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import appeng.api.stacks.AEKey;

/** Persistent slots for a cell. Implementations may retain a channel's existing NBT representation. */
@NullMarked
public interface CellContentsCodec {

    int size();

    @Nullable
    AEKey key(int slot);

    long amount(int slot);

    void append(int slot, AEKey key, long amount);

    void quantity(int slot, long amount);

    void remove(int slot, int last);

    void totals(int size, long amount);
}
