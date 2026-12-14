package org.gtlcore.gtlcore.integration.jei.grouping;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToIntFunction;
import java.util.regex.Pattern;

/** Select one canonical tag per item, without joining overlapping tag sets. */
public final class TagGroupingRules {

    public static final AtomicLong TAG_GENERATION = new AtomicLong();
    private static final Set<String> CATEGORY_ROOTS = Set.of(
            "logs", "planks", "leaves", "saplings", "wool", "wool_carpets", "carpets",
            "flowers", "small_flowers", "tall_flowers", "mushrooms", "sand", "sandstone", "red_sandstone",
            "stone", "stone_bricks", "cobblestone", "deepslate", "terracotta", "glazed_terracotta", "concrete", "concrete_powder",
            "glass", "stained_glass", "glass_panes", "stained_glass_panes", "chests", "barrels", "shulker_boxes",
            "stairs", "wooden_stairs", "slabs", "wooden_slabs", "walls", "fences", "wooden_fences", "fence_gates",
            "doors", "wooden_doors", "trapdoors", "wooden_trapdoors", "buttons", "wooden_buttons", "stone_buttons",
            "pressure_plates", "wooden_pressure_plates", "beds", "banners", "candles", "signs", "hanging_signs",
            "boats", "chest_boats", "swords", "pickaxes", "axes", "shovels", "hoes", "rails",
            "ingots", "hot_ingots", "nuggets", "dusts", "gems", "plates", "rods", "wires", "storage_blocks",
            "ores", "raw_materials", "circuits", "dyes", "seeds", "crops", "eggs", "bookshelves");
    private static final Set<String> METAL_FORMS = Set.of("ingots", "hot_ingots", "nuggets", "dusts", "plates", "foils",
            "rods", "bolts", "screws", "rings", "springs", "wires", "fine_wires", "cables", "gears", "rotors",
            "rounds", "storage_blocks", "frames", "pipes", "tool_heads", "small_dusts", "tiny_dusts", "dense_plates",
            "double_plates", "long_rods", "small_springs", "small_gears");

    private final List<String> preferredTags;
    private final Patterns categoryTags;
    private final Patterns tagBlacklist;
    private final Patterns itemBlacklist;
    private final Patterns ignoredTags;

    public TagGroupingRules(List<String> preferredTags, List<String> tagBlacklist,
                            List<String> itemBlacklist, List<String> ignoredTags) {
        this(preferredTags, List.of(), tagBlacklist, itemBlacklist, ignoredTags);
    }

    public TagGroupingRules(List<String> preferredTags, List<String> categoryTags, List<String> tagBlacklist,
                            List<String> itemBlacklist, List<String> ignoredTags) {
        this.preferredTags = preferredTags;
        this.categoryTags = new Patterns(categoryTags);
        this.tagBlacklist = new Patterns(tagBlacklist);
        this.itemBlacklist = new Patterns(itemBlacklist);
        this.ignoredTags = new Patterns(ignoredTags);
    }

    public String selectTag(String itemId, List<String> tags, ToIntFunction<String> tagSize) {
        return selectTag(itemId, tags, null, tagSize);
    }

    public String selectTag(String itemId, List<String> tags, String itemTypeTag, ToIntFunction<String> tagSize) {
        if (itemBlacklist.matches(itemId) || itemTypeTag != null && tagBlacklist.matches(itemTypeTag)) return null;
        for (String tag : tags) if (tagBlacklist.matches(tag)) return null;
        // A functional tag shared by a whole armor set must not override its slot.
        // Some mods omit Forge's slot tags, so the source also classifies ArmorItem.
        if (itemTypeTag != null && !ignoredTags.matches(itemTypeTag)) {
            return itemTypeTag;
        }
        for (String preferred : preferredTags) {
            if (tags.contains(preferred) && !ignoredTags.matches(preferred)) {
                return preferred;
            }
        }
        // Evaluate each tag once. Configuration order wins, then the shallower
        // tool category and finally lexical order for ties under the same glob.
        String best = null;
        int rank = Integer.MAX_VALUE;
        for (String tag : tags) {
            int candidate = categoryTags.rank(tag);
            if (candidate == Integer.MAX_VALUE || candidate > rank || ignoredTags.matches(tag)) continue;
            if (candidate < rank || depth(tag) < depth(best) || depth(tag) == depth(best) && tag.compareTo(best) < 0) {
                best = tag;
                rank = candidate;
            }
        }
        if (best != null) return best;
        // Keep material-specific tags even when they contain only one item. Falling back
        // to a parent would combine different metals merely because they are all ingots.
        Comparator<String> order = Comparator.comparingInt(TagGroupingRules::depth).reversed()
                .thenComparingInt(tagSize).thenComparing(Comparator.naturalOrder());
        String standardTag = tags.stream().filter(tag -> isStandardCategory(tag) && !ignoredTags.matches(tag))
                .min(order).orElse(null);
        if (standardTag != null) return standardTag;
        // A tag's existence or namespace does not make it an item category.
        // Unknown/functional tags only participate when explicitly configured.
        return "@" + itemId;
    }

    public List<String> includeConfiguredBlockTags(List<String> itemTags, List<String> blockTags) {
        List<String> tags = new ArrayList<>(itemTags);
        // Some useful categories (notably shulker_boxes in 1.20.1) exist only
        // in the block registry. Import configured categories, not mining tags.
        for (String tag : blockTags) {
            if ((preferredTags.contains(tag) || categoryTags.matches(tag)) && !tags.contains(tag)) tags.add(tag);
        }
        return List.copyOf(tags);
    }

    public static <T> List<Group<T>> group(List<T> elements, java.util.function.Function<T, String> tagOf) {
        Map<String, List<T>> groups = new LinkedHashMap<>();
        var labels = new ArrayList<String>(elements.size());
        for (T element : elements) {
            String tag = tagOf.apply(element);
            labels.add(tag);
            if (tag != null) groups.computeIfAbsent(tag, ignored -> new ArrayList<>()).add(element);
        }
        List<Group<T>> result = new ArrayList<>();
        int index = 0;
        for (T element : elements) {
            String tag = labels.get(index++);
            if (tag == null) {
                result.add(new Group<>(null, List.of(element)));
            } else {
                List<T> members = groups.remove(tag);
                if (members != null) result.add(new Group<>(tag, List.copyOf(members)));
            }
        }
        return List.copyOf(result);
    }

    public static boolean hasMetalTag(List<String> tags, Set<String> metalNames) {
        return tags.stream().anyMatch(tag -> {
            if (tag.equals("forge:ingots") || tag.equals("forge:nuggets")) return true;
            int slash = tag.indexOf('/');
            return tag.startsWith("forge:") && slash >= 0 && METAL_FORMS.contains(tag.substring("forge:".length(), slash)) &&
                    metalNames.contains(tag.substring(tag.lastIndexOf('/') + 1));
        });
    }

    private static int depth(String tag) {
        int depth = 0;
        for (int i = 0; i < tag.length(); i++) if (tag.charAt(i) == '/') depth++;
        return depth;
    }

    private static boolean isStandardCategory(String tag) {
        if (!tag.startsWith("minecraft:") && !tag.startsWith("forge:")) return false;
        String path = tag.substring(tag.indexOf(':') + 1);
        if (path.startsWith("tools/") || path.startsWith("armors/")) return true;
        int slash = path.indexOf('/');
        return CATEGORY_ROOTS.contains(slash < 0 ? path : path.substring(0, slash));
    }

    private static final class Patterns {

        private record Glob(int rank, String prefix, Pattern pattern) {}

        private final Map<String, Integer> exact = new HashMap<>();
        private final List<Glob> globs = new ArrayList<>();

        Patterns(List<String> patterns) {
            for (int i = 0; i < patterns.size(); i++) {
                String value = patterns.get(i).trim();
                if (value.isEmpty()) continue;
                int star = value.indexOf('*');
                if (star < 0) {
                    exact.putIfAbsent(value, i);
                } else {
                    // Resource IDs have no line breaks. A trailing wildcard is a prefix test.
                    Pattern pattern = star == value.length() - 1 ? null :
                            Pattern.compile(Pattern.quote(value).replace("*", "\\E.*\\Q"));
                    globs.add(new Glob(i, value.substring(0, star), pattern));
                }
            }
        }

        int rank(String value) {
            int rank = exact.getOrDefault(value, Integer.MAX_VALUE);
            for (var glob : globs) {
                if (glob.rank >= rank) break;
                if (value.startsWith(glob.prefix) && (glob.pattern == null || glob.pattern.matcher(value).matches())) return glob.rank;
            }
            return rank;
        }

        boolean matches(String value) {
            return rank(value) != Integer.MAX_VALUE;
        }
    }

    public record Group<T>(String tag, List<T> elements) {

        public T representative() {
            return elements.get(0);
        }
    }
}
