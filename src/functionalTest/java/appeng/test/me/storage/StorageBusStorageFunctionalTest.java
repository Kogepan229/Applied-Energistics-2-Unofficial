package appeng.test.me.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;

import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import appeng.api.config.AccessRestriction;
import appeng.api.config.Actionable;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.MEStorage;
import appeng.me.storage.StorageBusStorage;
import appeng.util.prioritylist.KeyFilter;

@NullMarked
public class StorageBusStorageFunctionalTest {

    private static final AEItemKey KEY = AEItemKey.of(new ItemStack(Items.stick));
    private static final AEItemKey OTHER_KEY = AEItemKey.of(new ItemStack(Items.diamond));
    private static final BaseActionSource SOURCE = new BaseActionSource();

    @Test
    public void writeOnlyStorageBusDoesNotPreferStoredKeys() {
        StorageBusStorage storage = storageWithStoredKey();
        storage.setAccessRestriction(AccessRestriction.WRITE);

        assertFalse(storage.isPreferredStorageFor(KEY, SOURCE));
    }

    @Test
    public void extractFilterRejectsStoredKeysForPreferredStorage() {
        StorageBusStorage storage = storageWithStoredKey();
        storage.setAccessRestriction(AccessRestriction.READ_WRITE);
        storage.setExtractFilter(filterMatching(OTHER_KEY));

        assertFalse(storage.isPreferredStorageFor(KEY, SOURCE));
    }

    @Test
    public void readableExtractableStoredKeysArePreferred() {
        StorageBusStorage storage = storageWithStoredKey();
        storage.setAccessRestriction(AccessRestriction.READ_WRITE);
        storage.setExtractFilter(filterMatching(KEY));

        assertTrue(storage.isPreferredStorageFor(KEY, SOURCE));
    }

    @Test
    public void storageFilterRejectsOperationsAndListingEvenWithoutExtractFilter() {
        StorageBusStorage storage = storageWithStoredKey();
        storage.setAccessRestriction(AccessRestriction.READ_WRITE);
        storage.setStorageFilter(filterMatching(OTHER_KEY));

        KeyCounter available = new KeyCounter();
        storage.getAvailableStacks(available);

        assertEquals(0, available.get(KEY));
        assertFalse(storage.isPreferredStorageFor(KEY, SOURCE));
        assertEquals(0, storage.insert(KEY, 1, Actionable.MODULATE, SOURCE));
        assertEquals(0, storage.extract(KEY, 1, Actionable.MODULATE, SOURCE));
    }

    private static StorageBusStorage storageWithStoredKey() {
        StorageBusStorage storage = new StorageBusStorage();
        storage.setDelegateStorage(new StoredKeyStorage());
        return storage;
    }

    private static KeyFilter filterMatching(AEKey key) {
        return new KeyFilter() {

            @Override
            public boolean matches(AEKey input) {
                return key.equals(input);
            }

            @Override
            public boolean isEmpty() {
                return false;
            }

            @Override
            public Iterable<AEKey> getKeys() {
                return Collections.singleton(key);
            }
        };
    }

    private static final class StoredKeyStorage implements MEStorage {

        @Override
        public long extract(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            return KEY.equals(what) ? Math.min(1, amount) : 0;
        }

        @Override
        public long insert(AEKey what, long amount, Actionable mode, BaseActionSource source) {
            return KEY.equals(what) ? amount : 0;
        }

        @Override
        public void getAvailableStacks(KeyCounter out) {
            out.add(KEY, 1);
        }

        @Override
        public IChatComponent getDescription() {
            return new ChatComponentText("Stored Key Storage");
        }
    }
}
