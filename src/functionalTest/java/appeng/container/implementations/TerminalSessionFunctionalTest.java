package appeng.container.implementations;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Collections;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.Test;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.CraftingIndex;
import appeng.api.storage.data.TerminalInventoryEntry;
import appeng.me.storage.NullMEStorage;

public class TerminalSessionFunctionalTest {

    @Test
    void packetKeepsCapturedQuantitiesWhenTheSinkMutatesStorage() throws Exception {
        var stack = appeng.api.AEApi.instance().definitions().items().cell1k().maybeStack(1).get();
        var cell = new appeng.me.storage.ItemCellInventory(stack, null);
        var source = new appeng.api.networking.security.BaseActionSource();
        AEKey key = AEItemKey.of(new ItemStack(Items.stick));
        cell.insert(key, 5, source);
        TerminalSession session = new TerminalSession(cell, ignored -> true);
        java.util.List<Long> amounts = new java.util.ArrayList<>();
        session.emitUpdate(CraftingIndex.EMPTY, new TerminalSession.EntrySink() {

            @Override
            public void begin(boolean full) {
                cell.insert(key, 2, source);
            }

            @Override
            public void accept(TerminalInventoryEntry entry) {
                amounts.add(entry.storedAmount());
            }

            @Override
            public void finish() {}
        });
        assertEquals(Collections.singletonList(5L), amounts);
        assertEquals(7, cell.readAmount(key));
        assertTrue(session.emitUpdate(CraftingIndex.EMPTY, new CountingSink()));
    }

    @Test
    void craftabilitySnapshotIsSharedAndOnlyChangesWhenVisibleMembershipChanges() {
        AEKey key = AEItemKey.of(new ItemStack(Items.stick));
        CraftingIndex index = new CraftingIndex();
        index.replace(Collections.singleton(key), Collections.emptySet());
        CraftingIndex.Snapshot first = index.snapshot();
        index.replace(Collections.emptySet(), Collections.singleton(key));
        assertSame(first, index.snapshot());
        TerminalSession session = new TerminalSession(NullMEStorage.INSTANCE, ignored -> true);
        CountingSink sink = new CountingSink();
        assertTrue(session.emitUpdate(first, sink));
        assertEquals(1, sink.entries);
        assertFalse(session.emitUpdate(first, sink));
        assertEquals(1, sink.entries);
        index.replace(Collections.emptySet(), Collections.emptySet());
        assertNotSame(first, index.snapshot());
        assertTrue(session.emitUpdate(index.snapshot(), sink));
        assertEquals(2, sink.entries);
    }

    private static final class CountingSink implements TerminalSession.EntrySink {

        int entries;

        @Override
        public void begin(boolean full) {}

        @Override
        public void accept(TerminalInventoryEntry entry) {
            entries++;
        }

        @Override
        public void finish() {}
    }
}
