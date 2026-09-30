package appeng.api.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Storage that can be registered with a network. In local mode, reads must not flush network views or publish
 * callbacks. Connections exposing a network are excluded from local aggregation by the framework.
 */
@NullMarked
public interface MountableStorage extends MEStorage {

    /**
     * Framework-only sole sink attachment; null detaches. Not a subscription API. Record changes after updating
     * observed state and before returning from a mutation or poll.
     */
    void setChangeSink(@Nullable StorageChangeSink sink);

    /**
     * Provider enumeration with the same non-mutating callback contract as MEStorage.visitAmounts. In local mode, this
     * must not flush network views or publish callbacks.
     */
    @Override
    void visitAmounts(AmountVisitor consumer);

}
