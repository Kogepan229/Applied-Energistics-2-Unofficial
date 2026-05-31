package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.Test;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.me.storage.NetworkKeyCounter;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.PrioritizedNetworkKeyCounter;
import appeng.test.mockme.MockGrid;

public class NetworkKeyCounterFunctionalTest {

    private static final AEItemKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey OTHER_KEY = AEItemKey.of(new ItemStack(Items.apple));

    @Test
    public void nestedNetworksContributeOnce() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        NetworkKeyCounter first = new NetworkKeyCounter(firstNetwork);
        NetworkKeyCounter second = new NetworkKeyCounter(secondNetwork);

        first.addNetworkStacks(firstNetwork, stacks(1));
        second.addNetworkStacks(secondNetwork, stacks(2));
        first.addNested(secondNetwork, second);
        first.addNested(secondNetwork, second);

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out);

        assertEquals(3, sum(out));
    }

    @Test
    public void emptyNestedPathDoesNotHideVisibleSiblingPath() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        NetworkKeyCounter first = new NetworkKeyCounter(firstNetwork);
        NetworkKeyCounter emptyPath = new NetworkKeyCounter(secondNetwork);
        NetworkKeyCounter visiblePath = new NetworkKeyCounter(secondNetwork);

        visiblePath.addNetworkStacks(secondNetwork, stacks(2));
        first.addNested(secondNetwork, emptyPath);
        first.addNested(secondNetwork, visiblePath);

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out);

        assertEquals(2, out.get(KEY));
    }

    @Test
    public void siblingNestedFiltersAreCombinedAsOr() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        NetworkKeyCounter first = new NetworkKeyCounter(firstNetwork);
        NetworkKeyCounter second = new NetworkKeyCounter(secondNetwork);

        second.addNetworkStacks(secondNetwork, stacks(2, 3));
        first.addNested(secondNetwork, second.createFilteredView(KEY::equals));
        first.addNested(secondNetwork, second.createFilteredView(OTHER_KEY::equals));

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out);

        assertEquals(2, out.get(KEY));
        assertEquals(3, out.get(OTHER_KEY));
    }

    @Test
    public void filteredViewSeesSegmentsAddedAfterCreation() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        NetworkKeyCounter first = new NetworkKeyCounter(firstNetwork);
        NetworkKeyCounter second = new NetworkKeyCounter(secondNetwork);
        NetworkKeyCounter filtered = second.createFilteredView(KEY::equals);

        second.addNetworkStacks(secondNetwork, stacks(2, 3));
        first.addNested(secondNetwork, filtered);

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out);

        assertEquals(2, out.get(KEY));
        assertEquals(0, out.get(OTHER_KEY));
    }

    @Test
    public void cyclesDoNotDuplicateVisitedNetworks() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        NetworkKeyCounter first = new NetworkKeyCounter(firstNetwork);
        NetworkKeyCounter second = new NetworkKeyCounter(secondNetwork);

        first.addNetworkStacks(firstNetwork, stacks(1));
        second.addNetworkStacks(secondNetwork, stacks(2));
        first.addNested(secondNetwork, second);
        second.addNested(firstNetwork, first);

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out);

        assertEquals(3, sum(out));
    }

    @Test
    public void cycleBeforeFlatSegmentDoesNotRecurse() {
        NetworkStorage firstNetwork = network();
        NetworkKeyCounter first = new NetworkKeyCounter(firstNetwork);

        first.addNested(firstNetwork, first);
        first.addNetworkStacks(firstNetwork, stacks(1));

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out);

        assertEquals(1, sum(out));
    }

    @Test
    public void prioritizedNestedNetworksContributeOnce() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);
        PrioritizedNetworkKeyCounter second = new PrioritizedNetworkKeyCounter(secondNetwork);

        first.addNetworkStacks(firstNetwork, 0, stacks(1));
        second.addNetworkStacks(secondNetwork, 1, stacks(2));
        first.addNested(secondNetwork, 2, second);
        first.addNested(secondNetwork, 3, second);
        second.addNested(firstNetwork, 4, first);

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out, true);

        assertEquals(3, sum(out));
    }

    @Test
    public void prioritizedEmptyNestedPathDoesNotHideVisibleSiblingPath() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);
        PrioritizedNetworkKeyCounter emptyPath = new PrioritizedNetworkKeyCounter(secondNetwork);
        PrioritizedNetworkKeyCounter visiblePath = new PrioritizedNetworkKeyCounter(secondNetwork);

        visiblePath.addNetworkStacks(secondNetwork, 1, stacks(2));
        first.addNested(secondNetwork, 0, emptyPath);
        first.addNested(secondNetwork, 0, visiblePath);

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out, true);

        assertEquals(2, sum(out));
    }

    @Test
    public void prioritizedSiblingNestedFiltersAreCombinedAsOr() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);
        PrioritizedNetworkKeyCounter second = new PrioritizedNetworkKeyCounter(secondNetwork);

        second.addNetworkStacks(secondNetwork, 1, stacks(2, 3));
        first.addNested(secondNetwork, 0, second.createFilteredView(KEY::equals));
        first.addNested(secondNetwork, 0, second.createFilteredView(OTHER_KEY::equals));

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out, true);

        assertEquals(5, sum(out));
    }

    @Test
    public void prioritizedFilteredViewSeesSegmentsAddedAfterCreation() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);
        PrioritizedNetworkKeyCounter second = new PrioritizedNetworkKeyCounter(secondNetwork);
        PrioritizedNetworkKeyCounter filtered = second.createFilteredView(KEY::equals);

        second.addNetworkStacks(secondNetwork, 1, stacks(2, 3));
        first.addNested(secondNetwork, 0, filtered);

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out, true);

        assertEquals(2, out.get(KEY));
        assertEquals(0, out.get(OTHER_KEY));
    }

    @Test
    public void prioritizedNestedParentPriorityOrdersEntries() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);
        PrioritizedNetworkKeyCounter second = new PrioritizedNetworkKeyCounter(secondNetwork);

        second.addNetworkStacks(secondNetwork, 0, stacks(2, 3));
        first.addNested(secondNetwork, 5, second.createFilteredView(KEY::equals));
        first.addNested(secondNetwork, 1, second.createFilteredView(OTHER_KEY::equals));

        List<AEKey> ascending = new ArrayList<>();
        first.forEach(true, (key, amount) -> ascending.add(key));
        assertEquals(Arrays.asList(OTHER_KEY, KEY), ascending);

        List<AEKey> descending = new ArrayList<>();
        first.forEach(false, (key, amount) -> descending.add(key));
        assertEquals(Arrays.asList(KEY, OTHER_KEY), descending);
    }

    @Test
    public void prioritizedNestedChildPriorityOrdersEntries() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);
        PrioritizedNetworkKeyCounter second = new PrioritizedNetworkKeyCounter(secondNetwork);

        second.addNetworkStacks(secondNetwork, 10, stack(KEY, 2));
        second.addNetworkStacks(secondNetwork, 2, stack(OTHER_KEY, 3));
        first.addNested(secondNetwork, 0, second);

        List<AEKey> ascending = new ArrayList<>();
        first.forEach(true, (key, amount) -> ascending.add(key));
        assertEquals(Arrays.asList(OTHER_KEY, KEY), ascending);

        List<AEKey> descending = new ArrayList<>();
        first.forEach(false, (key, amount) -> descending.add(key));
        assertEquals(Arrays.asList(KEY, OTHER_KEY), descending);
    }

    @Test
    public void prioritizedDuplicateKeysRemainAvailablePerPriorityEntry() {
        NetworkStorage firstNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);

        first.addNetworkStacks(firstNetwork, 10, stack(KEY, 10));
        first.addNetworkStacks(firstNetwork, 2, stack(KEY, 2));

        KeyCounter ascending = new KeyCounter();
        first.forEach(true, ascending::add);
        assertEquals(12, ascending.get(KEY));

        KeyCounter descending = new KeyCounter();
        first.forEach(false, descending::add);
        assertEquals(12, descending.get(KEY));
    }

    @Test
    public void prioritizedSiblingNetworksDoNotOrderByChildPriority() {
        NetworkStorage firstNetwork = network();
        NetworkStorage secondNetwork = network();
        NetworkStorage thirdNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);
        PrioritizedNetworkKeyCounter second = new PrioritizedNetworkKeyCounter(secondNetwork);
        PrioritizedNetworkKeyCounter third = new PrioritizedNetworkKeyCounter(thirdNetwork);

        second.addNetworkStacks(secondNetwork, 10, stack(KEY, 2));
        third.addNetworkStacks(thirdNetwork, 2, stack(OTHER_KEY, 3));
        first.addNested(secondNetwork, 0, second);
        first.addNested(thirdNetwork, 0, third);

        List<AEKey> ascending = new ArrayList<>();
        first.forEach(true, (key, amount) -> ascending.add(key));

        List<AEKey> descending = new ArrayList<>();
        first.forEach(false, (key, amount) -> descending.add(key));

        assertEquals(2, ascending.size());
        assertEquals(ascending, descending);
    }

    @Test
    public void prioritizedCycleBeforeFlatSegmentDoesNotRecurse() {
        NetworkStorage firstNetwork = network();
        PrioritizedNetworkKeyCounter first = new PrioritizedNetworkKeyCounter(firstNetwork);

        first.addNested(firstNetwork, 0, first);
        first.addNetworkStacks(firstNetwork, 0, stacks(1));

        KeyCounter out = new KeyCounter();
        first.buildFinalList(out, true);

        assertEquals(1, sum(out));
    }

    private static KeyCounter stacks(long amount) {
        KeyCounter stacks = new KeyCounter();
        stacks.add(KEY, amount);
        return stacks;
    }

    private static KeyCounter stacks(long keyAmount, long otherAmount) {
        KeyCounter stacks = new KeyCounter();
        stacks.add(KEY, keyAmount);
        stacks.add(OTHER_KEY, otherAmount);
        return stacks;
    }

    private static KeyCounter stack(AEKey key, long amount) {
        KeyCounter stacks = new KeyCounter();
        stacks.add(key, amount);
        return stacks;
    }

    private static NetworkStorage network() {
        return new NetworkStorage(new MockGrid());
    }

    private static long sum(KeyCounter stacks) {
        long amount = 0;
        for (var entry : stacks) {
            amount += entry.getLongValue();
        }
        return amount;
    }
}
