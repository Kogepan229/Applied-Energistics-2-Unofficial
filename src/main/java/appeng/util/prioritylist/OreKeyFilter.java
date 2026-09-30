package appeng.util.prioritylist;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import javax.annotation.Nullable;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;
import net.minecraftforge.oredict.OreDictionary;

import org.apache.commons.lang3.StringUtils;

import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.storage.KeyFilter;
import appeng.core.AELog;
import codechicken.nei.FormattedTextField.TextFormatter;
import cpw.mods.fml.common.Optional;

public class OreKeyFilter implements KeyFilter, IPartitionList {

    @Optional.Interface(modid = "NotEnoughItems", iface = "codechicken.nei.FormattedTextField.TextFormatter")
    public static class OreFilterTextFormatter implements TextFormatter {

        public String format(String text) {

            if (notAWildcard(text)) {
                return text.replaceAll(
                        "([" + Pattern.quote("^$+()[].*?|:{}\\") + "])",
                        EnumChatFormatting.AQUA + "$1" + EnumChatFormatting.RESET);
            } else if (!text.isEmpty()) {
                final String[] parts = text.split("\\|");
                StringJoiner formattedText = new StringJoiner(EnumChatFormatting.GRAY + "|" + EnumChatFormatting.RESET);

                for (String filterText : parts) {
                    formattedText.add(formatRules(filterText));
                }

                if (text.endsWith("|")) {
                    formattedText.add("");
                }

                return formattedText.toString();
            }

            return text;
        }

        private String formatRules(String text) {
            final String[] parts = text.split("\\&");
            StringJoiner formattedText = new StringJoiner(EnumChatFormatting.GRAY + "&" + EnumChatFormatting.RESET);

            for (String filterText : parts) {
                formattedText.add(formatPattern(filterText));
            }

            if (text.endsWith("&")) {
                formattedText.add("");
            }

            return formattedText.toString();
        }

        private String formatPattern(String filter) {
            final Matcher filterMatcher = Pattern.compile("(\\s*)(!*)(.*)").matcher(filter);

            if (filterMatcher.find()) {
                StringBuilder formattedPart = new StringBuilder();
                formattedPart.append(filterMatcher.group(1));

                if ("!".equals(filterMatcher.group(2))) {
                    formattedPart.append(EnumChatFormatting.RED + "!" + EnumChatFormatting.RESET);
                }

                formattedPart.append(
                        filterMatcher.group(3).replace("*", EnumChatFormatting.AQUA + "*" + EnumChatFormatting.RESET));
                return formattedPart.toString();
            }

            return filter;
        }
    }

    private final Predicate<AEItemKey> filterPredicate;
    private final String filterText;

    public OreKeyFilter(String filter) {
        this.filterText = filter.trim();
        this.filterPredicate = makeFilter(this.filterText);
    }

    @Override
    public boolean matches(@Nullable AEKey input) {
        return this.isListed(input);
    }

    @Override
    public boolean isListed(@Nullable AEKey input) {
        return input instanceof AEItemKey itemKey && this.filterPredicate != null && this.filterPredicate.test(itemKey);
    }

    @Override
    public boolean isEmpty() {
        return this.filterPredicate == null;
    }

    @Override
    public Iterable<AEKey> getKeys() {
        return Collections.emptyList();
    }

    @Override
    public Iterable<AEKey> getItems() {
        return Collections.emptyList();
    }

    @Override
    public boolean equals(Object obj) {
        return obj instanceof OreKeyFilter other && Objects.equals(this.filterText, other.filterText);
    }

    @Override
    public int hashCode() {
        return this.filterText.hashCode();
    }

    public static Predicate<AEItemKey> makeFilter(String f) {
        try {
            Predicate<ItemStack> matcher = makeMatcher(f);
            if (matcher == null) return null;
            return new OreKeyMatcher(matcher);
        } catch (Exception ex) {
            AELog.debug(ex);
            return null;
        }
    }

    private static Predicate<ItemStack> makeMatcher(String f) {
        Predicate<ItemStack> matcher = null;
        if (notAWildcard(f)) {
            final Predicate<String> test = Pattern.compile(f).asPredicate();
            matcher = (is) -> is != null
                    && IntStream.of(OreDictionary.getOreIDs(is)).mapToObj(OreDictionary::getOreName).anyMatch(test);
        } else if (!f.isEmpty()) {
            String[] filters = f.split("[&|]");
            String lastFilter = null;

            for (String filter : filters) {
                filter = filter.trim();
                if (filter.isEmpty()) continue;
                boolean negated = filter.startsWith("!");
                if (negated) filter = filter.substring(1);

                Predicate<ItemStack> test = filterToItemStackPredicate(filter);

                if (negated) test = test.negate();

                if (matcher == null) {
                    matcher = test;
                    lastFilter = filter;
                } else {
                    int endLast = f.indexOf(lastFilter) + lastFilter.length();
                    int startThis = f.indexOf(filter);
                    lastFilter = filter;
                    if (startThis <= endLast) continue;
                    boolean or = f.substring(endLast, startThis).contains("|");
                    matcher = or ? matcher.or(test) : matcher.and(test);
                }
            }
        }
        return matcher;
    }

    private static class OreKeyMatcher implements Predicate<AEItemKey> {

        final Map<ItemRef, Boolean> cache = new ConcurrentHashMap<>();
        final Predicate<ItemStack> matcher;

        public OreKeyMatcher(Predicate<ItemStack> matcher) {
            this.matcher = matcher;
        }

        public boolean test(AEItemKey t) {
            if (t == null) return false;
            return this.cache.compute(new ItemRef(t), (k, v) -> (v != null) ? v : this.matcher.test(t.toStack()));
        }
    }

    private static boolean notAWildcard(String f) {
        return f.contains("\\") || f.contains("^")
                || f.contains("$")
                || f.contains("+")
                || f.contains("(")
                || f.contains(")")
                || f.contains("[")
                || f.contains("]");
    }

    private static class ItemRef {

        private final Item ref;
        private final int damage;
        private final int hash;

        ItemRef(final AEItemKey key) {
            this.ref = key.getItem();
            this.damage = key.getItem().isDamageable() ? 0 : key.getItemDamage();
            this.hash = this.ref.hashCode() ^ this.damage;
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(final Object obj) {
            if (obj == null || this.getClass() != obj.getClass()) return false;
            final ItemRef other = (ItemRef) obj;
            return this.damage == other.damage && this.ref == other.ref;
        }

        @Override
        public String toString() {
            return "ItemRef [ref=" + this.ref
                    .getUnlocalizedName() + ", damage=" + this.damage + ", hash=" + this.hash + ']';
        }
    }

    private static Predicate<ItemStack> filterToItemStackPredicate(String filter) {
        final Predicate<String> test = filterToPredicate(filter);
        return (is) -> is != null
                && IntStream.of(OreDictionary.getOreIDs(is)).mapToObj(OreDictionary::getOreName).anyMatch(test);
    }

    private static Predicate<String> filterToPredicate(String filter) {
        int numStars = StringUtils.countMatches(filter, "*");
        if (numStars == filter.length()) {
            return (str) -> true;
        } else if (filter.length() > 2 && filter.startsWith("*") && filter.endsWith("*") && numStars == 2) {
            final String pattern = filter.substring(1, filter.length() - 1);
            return (str) -> str.contains(pattern);
        } else if (filter.length() >= 2 && filter.startsWith("*") && numStars == 1) {
            final String pattern = filter.substring(1);
            return (str) -> str.endsWith(pattern);
        } else if (filter.length() >= 2 && filter.endsWith("*") && numStars == 1) {
            final String pattern = filter.substring(0, filter.length() - 1);
            return (str) -> str.startsWith(pattern);
        } else if (numStars == 0) {
            return (str) -> str.equals(filter);
        } else {
            String filterRegexFragment = filter.replace("*", ".*");
            String regexPattern = "^" + filterRegexFragment + "$";
            final Pattern pattern = Pattern.compile(regexPattern);
            return pattern.asPredicate();
        }
    }
}
