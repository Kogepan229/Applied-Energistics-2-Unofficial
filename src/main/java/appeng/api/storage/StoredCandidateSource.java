package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
@FunctionalInterface
public interface StoredCandidateSource {

    /**
     * Captures matching candidates before invoking the sink, which may transfer items or refresh storage. Amounts
     * describe the capture and do not reserve stock; callers must use the quantities actually transferred.
     */
    void forEachStoredCandidate(StorageCandidateQuery query, AmountVisitor sink);
}
