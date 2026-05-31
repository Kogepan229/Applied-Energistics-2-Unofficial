package appeng.integration.modules.NEIHelpers;

import java.util.function.Predicate;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.ItemStack;

import appeng.api.stacks.AEItemKey;
import appeng.client.gui.implementations.GuiOreFilter;
import appeng.util.prioritylist.OreKeyFilter;
import codechicken.nei.api.ItemFilter;
import codechicken.nei.api.ItemFilter.ItemFilterProvider;

public class NEIOreDictionaryFilter implements ItemFilterProvider {

    @Override
    public ItemFilter getFilter() {
        GuiScreen currentScreen = Minecraft.getMinecraft().currentScreen;

        if (currentScreen instanceof GuiOreFilter) {
            GuiOreFilter oreScreen = (GuiOreFilter) currentScreen;

            if (oreScreen.useNEIFilter() && !oreScreen.getText().isEmpty()) {
                return new Filter(oreScreen.getText());
            }
        }

        return null;
    }

    public static class Filter implements ItemFilter {

        private Predicate<AEItemKey> list;

        public Filter(String pattern) {
            this.list = OreKeyFilter.makeFilter(pattern);
        }

        @Override
        public boolean matches(ItemStack itemStack) {
            AEItemKey key = AEItemKey.of(itemStack);
            return this.list == null || key != null && list.test(key);
        }
    }
}
