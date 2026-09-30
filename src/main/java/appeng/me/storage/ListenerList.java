package appeng.me.storage;

import java.util.Objects;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ListenerList<T> {

    private @Nullable Object[] listeners = new Object[0];
    private int size;
    private int used;
    private int tombstones;
    private int notificationDepth;

    void add(T listener) {
        Objects.requireNonNull(listener, "listener");
        for (int i = 0; i < this.used; i++) {
            Object current = this.listeners[i];
            if (current == listener) {
                return;
            }
            if (current == null) {
                this.listeners[i] = listener;
                this.size++;
                this.tombstones--;
                return;
            }
        }

        if (this.used == this.listeners.length) {
            Object[] newListeners = new Object[this.listeners.length == 0 ? 1 : this.listeners.length * 2];
            System.arraycopy(this.listeners, 0, newListeners, 0, this.used);
            this.listeners = newListeners;
        }
        this.listeners[this.used++] = listener;
        this.size++;
    }

    void remove(T listener) {
        Objects.requireNonNull(listener, "listener");
        for (int i = 0; i < this.used; i++) {
            if (this.listeners[i] == listener) {
                this.listeners[i] = null;
                this.size--;
                this.tombstones++;
                if (this.notificationDepth == 0 && this.tombstones > this.used / 2) {
                    compact();
                }
                return;
            }
        }
    }

    boolean isEmpty() {
        return size == 0;
    }

    void notifyEach(ListenerConsumer<T> consumer) {
        this.notificationDepth++;
        try {
            int length = this.used;
            for (int i = 0; i < length; i++) {
                @SuppressWarnings("unchecked")
                T listener = (T) this.listeners[i];
                if (listener != null) {
                    consumer.accept(listener);
                }
            }
        } finally {
            this.notificationDepth--;
            if (this.notificationDepth == 0 && this.tombstones > this.used / 2) {
                compact();
            }
        }
    }

    private void compact() {
        if (this.tombstones == 0) {
            return;
        }
        Object[] compacted = new Object[this.size];
        int next = 0;
        for (int i = 0; i < this.used; i++) {
            Object listener = this.listeners[i];
            if (listener != null) {
                compacted[next++] = listener;
            }
        }
        this.listeners = compacted;
        this.used = this.size;
        this.tombstones = 0;
    }

    @FunctionalInterface
    interface ListenerConsumer<T> {

        void accept(T listener);
    }
}
