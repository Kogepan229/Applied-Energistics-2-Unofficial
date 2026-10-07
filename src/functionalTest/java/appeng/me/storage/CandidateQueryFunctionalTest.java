package appeng.me.storage;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidRegistry;

import org.junit.jupiter.api.Test;

import appeng.api.AEApi;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.storage.StorageCandidateQuery;

public class CandidateQueryFunctionalTest {

    private static final AEKey STICK = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEKey APPLE = AEItemKey.of(new ItemStack(Items.apple));
    private static final AEKey DIAMOND = AEItemKey.of(new ItemStack(Items.diamond));
    private static final AEKey WATER = AEFluidKey.of(FluidRegistry.WATER);
    private static final AEKey LAVA = AEFluidKey.of(FluidRegistry.LAVA);

    @Test
    void indexedCandidatesHonorTypeMinimumAndLimit() {
        AmountIndex index = new AmountIndex();
        index.updateAmount(STICK, 5);
        index.updateAmount(APPLE, 50);
        index.updateAmount(DIAMOND, 500);
        index.updateAmount(WATER, 1000);
        index.updateAmount(LAVA, 3);

        Map<AEKey, Long> fluids = new HashMap<>();
        index.forEachCandidate(StorageCandidateQuery.ofType(AEKeyType.fluids()), collect(fluids));
        assertEquals(amounts(WATER, 1000L, LAVA, 3L), fluids);

        Map<AEKey, Long> items = new HashMap<>();
        index.forEachCandidate(StorageCandidateQuery.ofType(AEKeyType.items()).withMinAmount(50), collect(items));
        assertEquals(amounts(APPLE, 50L, DIAMOND, 500L), items);

        Map<AEKey, Long> limited = new HashMap<>();
        index.forEachCandidate(StorageCandidateQuery.ofType(AEKeyType.items()).withLimit(2), collect(limited));
        assertEquals(2, limited.size());
        assertFalse(limited.containsKey(WATER) || limited.containsKey(LAVA));

        Map<AEKey, Long> everything = new HashMap<>();
        index.forEachCandidate(StorageCandidateQuery.all(), collect(everything));
        assertEquals(5, everything.size());
    }

    @Test
    void unindexedCandidatesHonorMinimumAndLimit() throws Exception {
        var cell = new ItemCellInventory(AEApi.instance().definitions().items().cell1k().maybeStack(1).get(), null);
        BaseActionSource source = new BaseActionSource();
        cell.insert(STICK, 5, source);
        cell.insert(APPLE, 50, source);
        cell.insert(DIAMOND, 500, source);

        Map<AEKey, Long> items = new HashMap<>();
        StorageAmounts.forEachStoredCandidate(
                cell,
                StorageCandidateQuery.ofType(AEKeyType.items()).withMinAmount(50),
                collect(items));
        assertEquals(amounts(APPLE, 50L, DIAMOND, 500L), items);

        Map<AEKey, Long> limited = new HashMap<>();
        StorageAmounts.forEachStoredCandidate(cell, StorageCandidateQuery.all().withLimit(1), collect(limited));
        assertEquals(1, limited.size());

        Map<AEKey, Long> fluids = new HashMap<>();
        StorageAmounts.forEachStoredCandidate(cell, StorageCandidateQuery.ofType(AEKeyType.fluids()), collect(fluids));
        assertTrue(fluids.isEmpty());
    }

    @Test
    void invalidLimitIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> StorageCandidateQuery.all().withLimit(0));
    }

    private static Map<AEKey, Long> amounts(Object... keysAndAmounts) {
        Map<AEKey, Long> result = new HashMap<>();
        for (int i = 0; i < keysAndAmounts.length; i += 2) {
            result.put((AEKey) keysAndAmounts[i], (Long) keysAndAmounts[i + 1]);
        }
        return result;
    }

    private static appeng.api.storage.AmountVisitor collect(Map<AEKey, Long> out) {
        return (key, amount) -> {
            assertNull(out.put(key, amount), "Each candidate is delivered once");
            return true;
        };
    }
}
