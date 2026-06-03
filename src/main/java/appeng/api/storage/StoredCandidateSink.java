package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

@NullMarked
@FunctionalInterface
public interface StoredCandidateSink {

    boolean accept(AEKey key, long amount);
}
