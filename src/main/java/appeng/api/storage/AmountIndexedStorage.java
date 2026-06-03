package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

@NullMarked
public interface AmountIndexedStorage extends MEStorage {

    long getStoredAmount(AEKey key);
}
