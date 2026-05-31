package appeng.api.networking.crafting;

import java.util.List;

import org.jspecify.annotations.NullMarked;

import appeng.api.stacks.AEKey;

@NullMarked
public interface ICraftingCPUListener {

    void onStackChange(AEKey what);

    default void onFollowStatusChange(List<String> playersFollowingCurrentCraft) {}

    default void onCraftingCPUDestroyed() {}
}
