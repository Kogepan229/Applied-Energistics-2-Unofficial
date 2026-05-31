package appeng.me.cluster.implementations;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import appeng.api.networking.crafting.ICraftingCPUListener;
import appeng.api.stacks.AEKey;
import appeng.api.util.WorldCoord;

@NullMarked
public class CraftingCPUClusterFunctionalTest {

    @Test
    public void destroyNotifiesAndClearsListeners() {
        CraftingCPUCluster cpu = new CraftingCPUCluster(new WorldCoord(0, 0, 0), new WorldCoord(0, 0, 0));
        RecordingListener listener = new RecordingListener();

        cpu.addListener(listener);
        cpu.destroy();
        cpu.togglePlayerFollowStatus("test");

        assertEquals(1, listener.destroyed);
        assertEquals(0, listener.followUpdates);
    }

    @Test
    public void addListenerToDestroyedCpuDoesNotRetainListener() {
        CraftingCPUCluster cpu = new CraftingCPUCluster(new WorldCoord(0, 0, 0), new WorldCoord(0, 0, 0));
        RecordingListener listener = new RecordingListener();

        cpu.destroy();
        cpu.addListener(listener);
        cpu.togglePlayerFollowStatus("test");

        assertEquals(1, listener.destroyed);
        assertEquals(0, listener.followUpdates);
    }

    private static final class RecordingListener implements ICraftingCPUListener {

        private int destroyed;
        private int followUpdates;

        @Override
        public void onStackChange(AEKey what) {}

        @Override
        public void onFollowStatusChange(List<String> playersFollowingCurrentCraft) {
            this.followUpdates++;
        }

        @Override
        public void onCraftingCPUDestroyed() {
            this.destroyed++;
        }
    }
}
