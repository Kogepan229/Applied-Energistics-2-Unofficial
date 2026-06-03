package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
@FunctionalInterface
public interface StoredCandidateSource {

    void forEachStoredCandidate(StorageCandidateQuery query, StoredCandidateSink sink);
}
