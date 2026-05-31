package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface IStorageScanProvider {

    void collectStorageScanTargets(StorageScanTargets targets);
}
