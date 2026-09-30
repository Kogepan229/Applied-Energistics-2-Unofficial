package appeng.api.storage;

import org.jspecify.annotations.NullMarked;

@NullMarked
@FunctionalInterface
public interface Subscription extends AutoCloseable {

    @Override
    void close();
}
