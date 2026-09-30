package appeng.util.inv;

import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.AdvancedBlockingMode;
import appeng.api.config.InsertionMode;
import appeng.api.config.Settings;
import appeng.api.config.Upgrades;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.MEStorage;
import appeng.api.storage.data.IAEStack;
import appeng.helpers.DualityInterface;
import appeng.helpers.IInterfaceHost;

public class AdaptorDualityInterface extends AdaptorIInventory {

    public final IInterfaceHost interfaceHost;

    public AdaptorDualityInterface(IInventory s, IInterfaceHost interfaceHost) {
        super(s);
        this.interfaceHost = interfaceHost;
    }

    @Override
    public ItemStack addItems(ItemStack toBeAdded, InsertionMode insertionMode) {
        // Ignore insertion mode since injecting into a ME system doesn't have this concept
        return addItemsToStorage(toBeAdded, Actionable.MODULATE);
    }

    @Override
    public ItemStack simulateAdd(ItemStack toBeSimulated, InsertionMode insertionMode) {
        // Ignore insertion mode since injecting into a ME system doesn't have this concept
        return addItemsToStorage(toBeSimulated, Actionable.SIMULATE);
    }

    @Override
    public IAEStack<?> addStack(IAEStack<?> toBeAdded, InsertionMode insertionMode) {
        return addStackToMonitor(toBeAdded, Actionable.MODULATE);
    }

    @Override
    public IAEStack<?> simulateAddStack(IAEStack<?> toBeSimulated, InsertionMode insertionMode) {
        return addStackToMonitor(toBeSimulated, Actionable.SIMULATE);
    }

    private ItemStack addItemsToStorage(ItemStack stack, Actionable act) {
        final DualityInterface dual = interfaceHost.getInterfaceDuality();
        final AEItemKey key = AEItemKey.of(stack);
        if (key == null) {
            return stack;
        }

        final long inserted = ((act) == appeng.api.config.Actionable.SIMULATE
                ? dual.getInventory().simulateInsert(key, stack.stackSize, dual.getActionSource())
                : dual.getInventory().insert(key, stack.stackSize, dual.getActionSource()));
        return inserted >= stack.stackSize ? null : key.toStack(stack.stackSize - inserted);
    }

    private IAEStack<?> addStackToMonitor(IAEStack<?> aes, Actionable act) {
        final DualityInterface dual = interfaceHost.getInterfaceDuality();
        if (aes == null) return null;
        final AEKey key = aes.getKey();

        final long inserted = ((act) == appeng.api.config.Actionable.SIMULATE
                ? dual.getInventory().simulateInsert(key, aes.getStackSize(), dual.getActionSource())
                : dual.getInventory().insert(key, aes.getStackSize(), dual.getActionSource()));
        return inserted >= aes.getStackSize() ? null : key.toAEStack(aes.getStackSize() - inserted);
    }

    @Override
    public boolean containsItems() {
        final DualityInterface dual = interfaceHost.getInterfaceDuality();
        if (dual.getInstalledUpgrades(Upgrades.ADVANCED_BLOCKING) > 0) {
            final MEStorage storage = dual.getInventory();
            boolean[] contains = { false };
            storage.visitAmounts((key, amount) -> {
                if (key instanceof AEItemKey itemKey) {
                    if (dual.getConfigManager().getSetting(Settings.ADVANCED_BLOCKING_MODE)
                            == AdvancedBlockingMode.DEFAULT) {
                        if (!AEApi.instance().registries().blockingModeIgnoreItem()
                                .isIgnored(itemKey.toStack(amount))) {
                            contains[0] = true;
                        }
                    } else {
                        contains[0] = true;
                    }
                } else {
                    contains[0] = true;
                }
                return !contains[0];
            });
            if (contains[0]) return true;
        }
        return super.containsItems();
    }
}
