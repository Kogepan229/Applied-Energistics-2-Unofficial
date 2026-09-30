package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.oredict.OreDictionary;

import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.config.FuzzyMode;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.storage.IStorageAmountWatcher;
import appeng.api.networking.storage.IStorageAmountWatcherHost;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyTypeFilter;
import appeng.test.stacks.StorageOnlyKey;
import appeng.util.AEStackTypeFilter;

public class AmountQueryFunctionalTest {

    private static final AEKey A = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEKey B = AEItemKey.of(new ItemStack(Items.apple));

    @Test
    void typeQueriesAndWatchersNeverRequireLegacyStackConversion() {
        AEKey key = StorageOnlyKey.INSTANCE;
        AEKeyTypeFilter selected = new AEKeyTypeFilter();
        selected.setOnlyEnabled(key.getType());
        AmountIndex index = new AmountIndex();
        index.updateAmount(key, 7);
        index.updateAmount(A, 100);
        assertEquals(7, index.getTypeAmount(selected, Long.MAX_VALUE));
        WatchRegistry registry = new WatchRegistry(index.getQueryIndex(), () -> {});
        Host host = new Host();
        try {
            registry.createAmountWatcher(host).watchTypeAmount(selected, Long.MAX_VALUE);
            publish(registry);
            assertTrue(host.amounts.isEmpty(), "Registration establishes the baseline without a change callback");
            selected.setEnabled(key.getType(), false);
            index.updateAmount(key, 11);
            publish(registry);
            index.updateAmount(A, 500);
            publish(registry);
            index.updateAmount(key, 0);
            publish(registry);
            assertEquals(java.util.Arrays.asList(11L, 0L), host.amounts);
        } finally {
            registry.close();
        }
    }

    @Test
    void queriesFollowRepeatedFullRebuildsAndSubsequentDeltas() throws Exception {
        var cell = new ItemCellInventory(AEApi.instance().definitions().items().cell1k().maybeStack(1).get(), null);
        BaseActionSource source = new BaseActionSource();
        AmountIndex index = new AmountIndex();
        WatchRegistry registry = new WatchRegistry(index.getQueryIndex(), () -> {});
        Host exact = new Host();
        Host fuzzy = new Host();
        Host types = new Host();
        registry.createAmountWatcher(exact).watchExactAmount(A);
        registry.createAmountWatcher(fuzzy).watchFuzzyAmount(A, FuzzyMode.IGNORE_ALL, 0);
        registry.createAmountWatcher(types).watchTypeAmount(new AEStackTypeFilter(), 0);
        StorageMonitorStats stats = new StorageMonitorStats();

        cell.insert(A, 10, source);
        cell.insert(B, 20, source);
        index.rebuildFrom(cell, AmountIndex.ChangeSink.IGNORE, stats);
        publish(registry);
        cell.extract(A, 10, source);
        cell.extract(B, 13, source);
        index.rebuildFrom(cell, AmountIndex.ChangeSink.IGNORE, stats);
        publish(registry);
        cell.insert(A, 5, source);
        index.rebuildFrom(cell, AmountIndex.ChangeSink.IGNORE, stats);
        publish(registry);
        index.updateAmount(B, 8);
        publish(registry);

        assertEquals(java.util.Arrays.asList(10L, 0L, 5L), exact.amounts);
        assertEquals(exact.amounts, fuzzy.amounts);
        assertEquals(java.util.Arrays.asList(30L, 7L, 12L, 13L), types.amounts);
        registry.close();
    }

    @Test
    void sharesEqualQueriesAndRetainsOverflowThroughDecreases() {
        AmountIndex index = new AmountIndex();
        index.updateAmount(A, Long.MAX_VALUE);
        index.updateAmount(B, Long.MAX_VALUE);
        AmountQueryIndex.Aggregate first = index.getQueryIndex()
                .acquire(new StorageAmountQuery.Types(new AEStackTypeFilter()));
        AmountQueryIndex.Aggregate second = index.getQueryIndex()
                .acquire(new StorageAmountQuery.Types(new AEStackTypeFilter()));
        assertSame(first, second);
        assertEquals(Long.MAX_VALUE, first.amount());
        index.updateAmount(A, 0);
        assertEquals(Long.MAX_VALUE, first.amount());
        index.getQueryIndex().release(first);
        index.updateAmount(B, 7);
        assertEquals(7, second.amount());
        index.getQueryIndex().release(second);
        assertNotSame(first, index.getQueryIndex().acquire(new StorageAmountQuery.Types(new AEStackTypeFilter())));
    }

    @Test
    void thresholdRangePreservesOrdinaryNotificationsAndInclusiveBoundaries() {
        AmountIndex index = new AmountIndex();
        WatchRegistry registry = new WatchRegistry(index.getQueryIndex(), () -> {});
        Host regular = new Host();
        Host atTen = new Host();
        Host atTwenty = new Host();
        registry.createAmountWatcher(regular).watchExactAmount(A);
        IStorageAmountWatcher ten = registry.createAmountWatcher(atTen);
        ten.watchExactAmount(A);
        ten.watchThreshold(10);
        IStorageAmountWatcher twenty = registry.createAmountWatcher(atTwenty);
        twenty.watchExactAmount(A);
        twenty.watchThreshold(20);
        for (long value : new long[] { 9, 10, 19, 20, 15, 9 }) {
            index.updateAmount(A, value);
            publish(registry);
        }
        assertEquals(java.util.Arrays.asList(9L, 10L, 19L, 20L, 15L, 9L), regular.amounts);
        assertEquals(java.util.Arrays.asList(10L, 9L), atTen.amounts);
        assertEquals(java.util.Arrays.asList(20L, 15L), atTwenty.amounts);
        ten.watchExactAmount(A);
        index.updateAmount(A, 8);
        publish(registry);
        assertEquals(java.util.Arrays.asList(10L, 9L, 8L), atTen.amounts);
    }

    @Test
    void cancelledFrozenNotificationDoesNotReachNewSubscriptionGeneration() {
        AmountIndex index = new AmountIndex();
        WatchRegistry registry = new WatchRegistry(index.getQueryIndex(), () -> {});
        Host host = new Host();
        IStorageAmountWatcher watcher = registry.createAmountWatcher(host);
        watcher.watchTypeAmount(new AEStackTypeFilter(), 10);
        index.updateAmount(A, 20);
        List<Runnable> callbacks = new ArrayList<>();
        registry.collectAmountNotifications(callbacks);
        watcher.clear();
        watcher.watchTypeAmount(new AEStackTypeFilter(), 10);
        callbacks.forEach(Runnable::run);
        assertTrue(host.amounts.isEmpty());
        index.updateAmount(B, 5);
        publish(registry);
        assertEquals(java.util.Arrays.asList(25L), host.amounts);
    }

    @Test
    void fuzzyAggregateTracksNewKeysAndOreRuleChanges() {
        // Unique metadata prevents this fixture from altering another test's ordinary item queries.
        ItemStack firstStack = new ItemStack(Items.stick, 1, 21001);
        ItemStack secondStack = new ItemStack(Items.apple, 1, 21002);
        AEKey firstKey = AEItemKey.of(firstStack);
        AEKey secondKey = AEItemKey.of(secondStack);
        AmountIndex index = new AmountIndex();
        index.updateAmount(firstKey, 10);
        index.updateAmount(secondKey, 20);
        AmountQueryIndex.Aggregate query = index.getQueryIndex()
                .acquire(new StorageAmountQuery.Fuzzy(firstKey, FuzzyMode.IGNORE_ALL));
        assertEquals(10, query.amount());
        OreDictionary.registerOre("ae2StorageQueryFixture", firstStack);
        OreDictionary.registerOre("ae2StorageQueryFixture", secondStack);
        index.getQueryIndex().drainChangedAggregates();
        assertEquals(30, query.amount());
        index.updateAmount(secondKey, 3);
        assertEquals(13, query.amount());
        index.updateAmount(firstKey, 0);
        assertEquals(3, query.amount());
    }

    private static void publish(WatchRegistry registry) {
        List<Runnable> callbacks = new ArrayList<>();
        registry.collectAmountNotifications(callbacks);
        callbacks.forEach(Runnable::run);
    }

    @Test
    void stackClearCancelsFrozenEventsAndClosedRegistryRejectsOldHandles() {
        WatchRegistry registry = new WatchRegistry(new AmountIndex().getQueryIndex(), () -> {});
        List<Long> amounts = new ArrayList<>();
        var watcher = registry.createStackWatcher(new appeng.api.networking.storage.IStackWatcherHost() {

            @Override
            public void updateWatcher(appeng.api.networking.storage.IStackWatcher watcher) {}

            @Override
            public void onStackChange(AEKey key, long amount) {
                amounts.add(amount);
            }
        });
        watcher.watch(A);
        List<Runnable> callbacks = new ArrayList<>();
        registry.collectStackNotifications(A, 5, callbacks);
        watcher.clear();
        callbacks.forEach(Runnable::run);
        assertTrue(amounts.isEmpty());
        watcher.watch(A);
        callbacks.forEach(Runnable::run);
        assertTrue(amounts.isEmpty());
        registry.close();
        watcher.watch(B);
        assertFalse(registry.hasAmountWatchers());
        assertFalse(registry.hasWatchAllWatchers());
        assertEquals(0, registry.getKeyedWatcherCount());
    }

    @Test
    void sharedExactQueriesEnumerateEachKeyOnceThroughMembershipChanges() {
        WatchRegistry registry = new WatchRegistry(new AmountIndex().getQueryIndex(), () -> {});
        var first = registry.createAmountWatcher(new Host());
        var second = registry.createAmountWatcher(new Host());
        first.watchExactAmount(A);
        second.watchExactAmount(A);
        second.watchThreshold(10);
        AEKey[] keys = new AEKey[1];
        assertEquals(1, registry.getWatchedKeyCount());
        assertEquals(1, registry.copyWatchedKeysTo(keys));
        assertEquals(A, keys[0]);
        assertFalse(registry.requiresCompleteIndex());
        first.clear();
        second.watchThreshold(20);
        assertTrue(registry.hasAmountWatchers());
        assertEquals(1, registry.getWatchedKeyCount());
        second.watchTypeAmount(new AEStackTypeFilter(), 0);
        assertEquals(0, registry.getWatchedKeyCount());
        assertTrue(registry.requiresCompleteIndex());
        second.clear();
        assertFalse(registry.hasAmountWatchers());
        assertFalse(registry.requiresCompleteIndex());
    }

    @Test
    void closeCancelsRegularAndThresholdNotificationsAndDisablesEmptyHandles() {
        AmountIndex index = new AmountIndex();
        WatchRegistry registry = new WatchRegistry(index.getQueryIndex(), () -> {});
        Host host = new Host();
        var regular = registry.createAmountWatcher(host);
        var threshold = registry.createAmountWatcher(host);
        var empty = registry.createAmountWatcher(host);
        regular.watchExactAmount(A);
        threshold.watchExactAmount(B);
        threshold.watchThreshold(10);
        index.updateAmount(A, 5);
        index.updateAmount(B, 15);
        List<Runnable> callbacks = new ArrayList<>();
        registry.collectAmountNotifications(callbacks);
        assertEquals(2, callbacks.size());
        registry.close();
        callbacks.forEach(Runnable::run);
        regular.watchExactAmount(A);
        threshold.watchExactAmount(B);
        empty.watchExactAmount(A);
        assertTrue(host.amounts.isEmpty());
        assertFalse(registry.hasAmountWatchers());
        assertEquals(0, registry.getWatchedKeyCount());
        assertThrows(IllegalStateException.class, () -> registry.createAmountWatcher(host));
    }

    @Test
    void stackRegistrationDeduplicatesKeysAndCancelsUnwatchedGenerations() {
        WatchRegistry registry = new WatchRegistry(new AmountIndex().getQueryIndex(), () -> {});
        List<Long> amounts = new ArrayList<>();
        var stack = registry.createStackWatcher(new appeng.api.networking.storage.IStackWatcherHost() {

            @Override
            public void updateWatcher(appeng.api.networking.storage.IStackWatcher watcher) {}

            @Override
            public void onStackChange(AEKey key, long amount) {
                amounts.add(amount);
            }
        });
        stack.watch(A);
        stack.watch(A);
        stack.watch(B);
        var quantity = registry.createAmountWatcher(new Host());
        quantity.watchExactAmount(A);
        assertEquals(2, registry.getWatchedKeyCount());
        assertEquals(2, registry.getKeyedWatcherCount());
        AEKey[] keys = new AEKey[2];
        assertEquals(2, registry.copyWatchedKeysTo(keys));
        assertNotEquals(keys[0], keys[1]);
        List<Runnable> callbacks = new ArrayList<>();
        registry.collectStackNotifications(A, 5, callbacks);
        stack.unwatch(A);
        stack.unwatch(A);
        stack.watch(A);
        callbacks.forEach(Runnable::run);
        assertTrue(amounts.isEmpty());
        callbacks.clear();
        registry.collectStackNotifications(A, 6, callbacks);
        callbacks.forEach(Runnable::run);
        assertEquals(java.util.Arrays.asList(6L), amounts);
        stack.clear();
        assertEquals(0, registry.getKeyedWatcherCount());
        assertEquals(1, registry.getWatchedKeyCount());
        quantity.clear();
        assertEquals(0, registry.getWatchedKeyCount());
    }

    private static final class Host implements IStorageAmountWatcherHost {

        final List<Long> amounts = new ArrayList<>();

        @Override
        public void updateWatcher(IStorageAmountWatcher watcher) {}

        @Override
        public void onAmountChange(long amount) {
            amounts.add(amount);
        }
    }
}
