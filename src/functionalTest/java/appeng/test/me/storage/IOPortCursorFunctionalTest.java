package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import appeng.api.config.Actionable;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.StorageMountOptions;
import appeng.me.storage.AbstractMountableStorage;
import appeng.me.storage.NetworkStorage;
import appeng.me.storage.StorageUpdateCoordinator;
import appeng.test.mockme.MockGrid;
import appeng.tile.storage.TileIOPort;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

public class IOPortCursorFunctionalTest {

    @AfterEach
    void cleanup() {
        StorageUpdateCoordinator.shutdown();
    }

    @Test
    void transfersThousandKindsWithoutEnumeratingSourcePerKind() throws Exception {
        Source source = new Source();
        Source destination = new Source();
        for (int k = 0; k < 1000; k++) source.amounts.put(AEItemKey.of(new ItemStack(Items.stick, 1, k)), 10);
        transfer(new TileIOPort(), source, destination, null, 10000);
        assertEquals(10000, destination.total());
        assertEquals(0, source.total());
        assertTrue(source.scans <= 2, "Source was repeatedly enumerated: " + source.scans);
    }

    @Test
    void priorityCursorResumesWithinKeyAndRebuildsAfterTopologyChange() throws Exception {
        Source source = new Source();
        Source added = new Source();
        Source destination = new Source();
        AEKey stick = AEItemKey.of(new ItemStack(Items.stick));
        AEKey apple = AEItemKey.of(new ItemStack(Items.apple));
        source.amounts.put(stick, 10);
        added.amounts.put(apple, 5);
        NetworkStorage network = new NetworkStorage(new MockGrid());
        network.mount(source, StorageMountOptions.priority(1));
        TileIOPort port = new TileIOPort();
        transfer(port, network, destination, network, 3);
        assertEquals(3, destination.total());
        transfer(port, network, destination, network, 3);
        assertEquals(6, destination.total());
        network.mount(added, StorageMountOptions.priority(-1));
        transfer(port, network, destination, network, 9);
        assertEquals(15, destination.total());
        assertEquals(0, source.total());
        assertEquals(0, added.total());
    }

    private static void transfer(TileIOPort port, MEStorage source, MEStorage destination, NetworkStorage priority,
            long budget) throws Exception {
        Method method = TileIOPort.class.getDeclaredMethod(
                "transferContents",
                IEnergySource.class,
                MEStorage.class,
                MEStorage.class,
                NetworkStorage.class,
                long.class);
        method.setAccessible(true);
        IEnergySource energy = (amount, mode, multiplier) -> amount;
        method.invoke(port, energy, source, destination, priority, budget);
    }

    private static final class Source extends AbstractMountableStorage {

        final Object2LongOpenHashMap<AEKey> amounts = new Object2LongOpenHashMap<>();
        int scans;

        long total() {
            long sum = 0;
            for (long amount : amounts.values()) sum += amount;
            return sum;
        }

        @Override
        protected long observedAmount(AEKey key) {
            return amounts.getLong(key);
        }

        @Override
        protected void visitObserved(appeng.api.storage.AmountVisitor out) {
            scans++;
            var entries = amounts.object2LongEntrySet().fastIterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                if (!out.visit(entry.getKey(), entry.getLongValue())) return;
            }
        }

        @Override
        public long insert(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(key, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateInsert(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return insertInternal(key, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long insertInternal(AEKey key, long amount, Actionable mode, BaseActionSource source) {
            if (mode == Actionable.MODULATE) {
                amounts.addTo(key, amount);
                markChanged(key);
            }
            return amount;
        }

        @Override
        public long extract(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(key, amount, appeng.api.config.Actionable.MODULATE, source);
        }

        @Override
        public long simulateExtract(appeng.api.stacks.AEKey key, long amount,
                appeng.api.networking.security.BaseActionSource source) {
            return extractInternal(key, amount, appeng.api.config.Actionable.SIMULATE, source);
        }

        private long extractInternal(AEKey key, long amount, Actionable mode, BaseActionSource source) {
            long extracted = Math.min(amount, amounts.getLong(key));
            if (mode == Actionable.MODULATE && extracted > 0) {
                long remaining = amounts.getLong(key) - extracted;
                if (remaining == 0) amounts.removeLong(key);
                else amounts.put(key, remaining);
                markChanged(key);
            }
            return extracted;
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("I/O test inventory");
        }
    }
}
