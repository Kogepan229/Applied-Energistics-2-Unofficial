package appeng.me.storage;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public interface ExternalStorageChangeNotifier {

    void setChangeListener(@Nullable Runnable listener);
}
