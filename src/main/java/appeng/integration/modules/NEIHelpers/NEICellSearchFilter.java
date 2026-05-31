package appeng.integration.modules.NEIHelpers;

import java.util.regex.Pattern;

import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;

import appeng.api.AEApi;
import appeng.api.implementations.items.IStorageCell;
import appeng.api.stacks.KeyCounter;
import appeng.api.storage.ICellInventory;
import appeng.api.storage.StorageCell;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.api.storage.data.IItemList;
import codechicken.nei.SearchField;
import codechicken.nei.SearchTokenParser;
import codechicken.nei.api.ItemFilter;

public class NEICellSearchFilter implements SearchTokenParser.ISearchParserProvider {

    @Override
    public ItemFilter getFilter(String searchText) {
        Pattern pattern = SearchField.getPattern(searchText);
        return pattern == null ? null : new Filter(pattern);
    }

    @Override
    public char getPrefix() {
        return 0;
    }

    @Override
    public EnumChatFormatting getHighlightedColor() {
        return null;
    }

    @Override
    public SearchTokenParser.SearchMode getSearchMode() {
        return SearchTokenParser.SearchMode.ALWAYS;
    }

    public static class Filter implements ItemFilter {

        Pattern pattern;

        public Filter(Pattern pattern) {
            this.pattern = pattern;
        }

        @Override
        public boolean matches(ItemStack itemStack) {
            if (itemStack.getItem() instanceof IStorageCell storageCell) {
                IAEStackType<?> type = storageCell.getStackType();
                final StorageCell inventory = AEApi.instance().registries().cell()
                        .getCellInventory(itemStack, null, type);
                if (inventory instanceof final ICellInventory cellInventory) {
                        final IItemList<IAEStack<?>> out = AEApi.instance().storage().createAEStackList();
                        // Partitions
                        for (int i = 0; i < cellInventory.getConfigAEInventory().getSizeInventory(); i++) {
                            IAEStack<?> configured = cellInventory.getConfigAEInventory().getAEStackInSlot(i);
                            if (configured != null) {
                                out.add(configured);
                            }
                        }
                        // Stacks in the cell
                        KeyCounter keys = new KeyCounter();
                        cellInventory.getAvailableStacks(keys);
                        keys.iterator().forEachRemaining(entry -> out.add(entry.getKey().toAEStack(entry.getLongValue())));

                        for (IAEStack<?> item : out) {
                            boolean result = pattern.matcher(item.getDisplayName().toLowerCase())
                                    .find();
                            if (result) return true;
                        }
                }
            }

            return false;
        }

    }
}
