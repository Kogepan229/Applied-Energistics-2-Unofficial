package appeng.container.implementations;

import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.NullMarked;

import appeng.api.storage.data.TerminalInventoryEntry;

@NullMarked
final class TerminalEntryBatcher implements TerminalSession.EntrySink {

    private static final int DEFAULT_MAX_ENTRIES_PER_PACKET = 2048;

    private final int maxEntriesPerPacket;
    private final ChunkSink sink;
    private final List<TerminalInventoryEntry> entries;
    private boolean fullUpdate;
    private boolean firstChunk;
    private boolean emittedChunk;

    TerminalEntryBatcher(ChunkSink sink) {
        this(DEFAULT_MAX_ENTRIES_PER_PACKET, sink);
    }

    TerminalEntryBatcher(int maxEntriesPerPacket, ChunkSink sink) {
        this.maxEntriesPerPacket = maxEntriesPerPacket;
        this.sink = sink;
        this.entries = new ArrayList<>(maxEntriesPerPacket);
    }

    @Override
    public void begin(boolean fullUpdate) {
        this.entries.clear();
        this.fullUpdate = fullUpdate;
        this.firstChunk = true;
        this.emittedChunk = false;
    }

    @Override
    public void accept(TerminalInventoryEntry entry) {
        this.entries.add(entry);
        if (this.entries.size() >= this.maxEntriesPerPacket) {
            this.flush();
        }
    }

    @Override
    public void finish() {
        if (!this.entries.isEmpty() || (this.fullUpdate && !this.emittedChunk)) {
            this.flush();
        }
    }

    private void flush() {
        this.sink.accept(this.fullUpdate && this.firstChunk, this.entries);
        this.entries.clear();
        this.firstChunk = false;
        this.emittedChunk = true;
    }

    interface ChunkSink {

        void accept(boolean fullUpdate, List<TerminalInventoryEntry> entries);
    }
}
