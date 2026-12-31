package org.gtlcore.gtlcore.config;

import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Moves legacy YAML keys before registration, preserving existing category values. */
final class ConfigCategoryMigration {

    private static final String GRAPH_PLANNER_OPTIONS = "ae2GraphPlannerTimeoutMs ae2GraphPlannerThreads ae2GraphPlannerMaxRequests ae2GraphPlannerMaxSteps ae2GraphCompilerMaxSteps ae2GraphCachePreparationMaxSteps ae2GraphPlannerParallelWorkBudget ae2GraphFallback ae2GraphFallbackTimeoutMs ae2GraphFallbackMaxSteps ae2GraphFallbackMemoryMiB ae2GraphPlannerMemoryMiB ae2GraphPlannerParallelMemoryBudget ae2GraphPlannerWorkerMemoryMiB ae2GraphGlobalMemoryMiB ae2GraphCacheMemoryMiB ae2GraphSnapshotMicros ae2GraphSliceSteps ae2GraphSliceMicros";
    private static final Map<String, String> CATEGORIES = Map.ofEntries(
            Map.entry("gameplay", "disableDrift travelStaffCD ftbUltimineRange minimumBlockMiningTicks sendUpdateMessages"),
            Map.entry("content", "enableSkyBlokeMode enablePrimitiveVoidOre oreMultiplier durationMultiplier"),
            Map.entry("machines", "cellType spacetimePip exPatternProvider patternBoxPages patternBufferCapacityMultiplier MEPatternOutputMin MEPatternOutputMax enableUltimateMEStocking filterHatch batchProcessingTimeLimitTicks batchProcessingEnabledByDefault mobList1 mobList2"),
            Map.entry("ae", "enableAe2ManualCraftingInventoryLock ae2GraphInventoryLockBehavior enableAe2MissingCrafting ae2CalculationMode ae2CraftingEngine ae2CgseNextUnitFlow ae2JitGraph ae2JitGraphTemplates ae2JitGraphAdvanced ae2JitGraphWorkers ae2GraphIntelligentScheduling ae2GraphSeedPolicy ae2GraphByteCostMode ae2GraphDiscoverByproducts ae2GraphMaxExtraCatalystCopies ae2PatternProviderAutoExpandDefault " + GRAPH_PLANNER_OPTIONS),
            Map.entry("performance", "ae2CraftingServiceUpdateInterval ae2StorageServiceUpdateInterval enableMachineStartupTickBudget machineStartupTickBudgetPerLevel machineStartupAeTickBudgetPerLevel machineStartupTickTimeBudgetMillis optimizeGtceuJeiRegistration"),
            Map.entry("graphics", "enableSmoothAnimations multiblockPreview bloom"),
            Map.entry("diagnostics", "debugLogging ae2GraphDiagnosticLogging"),
            Map.entry("interaction", "ae2CgseNextProgressMs ae2CgseNextRateDelayMs blackBlockList"));

    // Capture unknown keys as their own blocks, including keys with punctuation. Removing a
    // retired scalar must never take a following third-party option or its children with it.
    private static final Pattern KEY = Pattern.compile("(?m)^([^\\s#][^\\n]*?):(?=\\s|$)");

    static void migrate() {
        Path file = FMLPaths.CONFIGDIR.get().resolve("gtlcore.yaml");
        if (!Files.isRegularFile(file)) return;
        try {
            String original = Files.readString(file, Charset.defaultCharset());
            String migrated = migrateContent(original);
            if (original.equals(migrated)) return;
            Path backup = Files.createTempFile(file.getParent(), "gtlcore-pre-categories-", ".yaml.bak");
            Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING);
            Path temporary = Files.createTempFile(file.getParent(), "gtlcore-categories-", ".tmp");
            try {
                Files.writeString(temporary, migrated, Charset.defaultCharset());
                try {
                    Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("Could not migrate GTLCore configuration categories", exception);
        }
    }

    static String migrateContent(String original) {
        String marker = original.startsWith("\uFEFF") ? "\uFEFF" : "";
        String normalized = original.substring(marker.length()).replace("\r\n", "\n");
        Map<String, String> root = blocks(normalized);
        Map<String, Map<String, String>> categories = new LinkedHashMap<>();
        CATEGORIES.keySet().forEach(category -> categories.put(category, children(root.get(category))));
        var originalCategories = new LinkedHashMap<String, Map<String, String>>();
        categories.forEach((key, values) -> originalCategories.put(key, new LinkedHashMap<>(values)));
        // Remove only the retired planner selection and its original rate delay. The executor,
        // unit-flow hint and current progress options remain independent, including explicit opt-outs.
        boolean changed = false;
        for (String field : new String[] { "ae2CgseNext", "ae2GraphPlannerNoticeAfterMs" }) {
            changed |= root.remove(field) != null;
            for (String category : new String[] { "ae", "interaction", "performance" }) {
                changed |= categories.get(category).remove(field) != null;
            }
        }
        // New AE settings take precedence, then the former performance category,
        // then the oldest flat keys. Never silently replace a user's budget.
        for (String field : GRAPH_PLANNER_OPTIONS.split(" ")) {
            String legacy = categories.get("performance").remove(field);
            if (legacy != null) {
                categories.get("ae").putIfAbsent(field, legacy);
                changed = true;
            }
        }
        for (var entry : CATEGORIES.entrySet()) {
            Map<String, String> target = categories.get(entry.getKey());
            for (String field : entry.getValue().split(" ")) {
                String legacy = root.remove(field);
                if (legacy != null) {
                    target.putIfAbsent(field, legacy);
                    changed = true;
                }
            }
        }
        // The previous default was a disabled, capped work multiplier.
        // Install the new defaults once, after merging all old namespaces.
        // Either memory setting marks the new format, including opt-outs.
        var ae = categories.get("ae");
        String work = "ae2GraphPlannerParallelWorkBudget";
        String memory = "ae2GraphPlannerParallelMemoryBudget";
        if (ae.containsKey(work) && !ae.containsKey(memory) && !ae.containsKey("ae2GraphPlannerWorkerMemoryMiB")) {
            ae.put(work, ae.get(work).replaceFirst("(?i)^([^:\\n]+:[ \\t]*)false(?=[ \\t]*(?:#|\\n|$))", "$1true"));
            ae.put(memory, memory + ": true\n");
            changed = true;
        }
        String smooth = categories.get("gameplay").remove("enableSmoothAnimations");
        if (smooth != null) {
            categories.get("graphics").putIfAbsent("enableSmoothAnimations", smooth);
            changed = true;
        }
        if (!changed) return original;
        var first = KEY.matcher(normalized);
        StringBuilder result = new StringBuilder(marker);
        if (first.find()) result.append(normalized, 0, first.start());
        for (var entry : categories.entrySet()) {
            if (entry.getValue().equals(originalCategories.get(entry.getKey()))) continue;
            var key = entry.getKey();
            var previous = root.get(key);
            String header = previous == null ? key + ":" : previous.lines().findFirst().orElseThrow();
            // The host writes block mappings. Keep comments and YAML anchors
            // when editing a block. Never replace a populated flow mapping or
            // alias with just the fields recognized by this line-based reader.
            String value = header.substring(header.indexOf(':') + 1).stripLeading();
            if (!value.isEmpty() && !value.startsWith("#") && !value.matches("&[\\w.-]+(?:\\s+#.*)?")) return original;
            if (!entry.getValue().isEmpty()) {
                root.put(key, header + "\n" + indent(String.join("", entry.getValue().values())));
            } else if (value.startsWith("&")) {
                int comment = header.indexOf('#');
                String body = comment < 0 ? header : header.substring(0, comment);
                root.put(key, body.stripTrailing() + " {}" + (comment < 0 ? "" : " " + header.substring(comment)) + "\n");
            } else root.remove(key);
        }
        root.values().forEach(result::append);
        return original.contains("\r\n") ? result.toString().replace("\n", "\r\n") : result.toString();
    }

    private static Map<String, String> children(String block) {
        if (block == null) return new LinkedHashMap<>();
        int newline = block.indexOf('\n');
        if (newline < 0) return new LinkedHashMap<>();
        String body = block.substring(newline + 1);
        String first = body.lines().filter(line -> !line.isBlank() && !line.stripLeading().startsWith("#"))
                .findFirst().orElse("");
        int width = first.length() - first.stripLeading().length();
        return blocks(body.replaceAll("(?m)^" + " ".repeat(width), ""));
    }

    private static Map<String, String> blocks(String text) {
        Map<String, String> result = new LinkedHashMap<>();
        var matcher = KEY.matcher(text);
        String key = null;
        int start = 0;
        while (matcher.find()) {
            if (key != null) result.put(key, text.substring(start, matcher.start()));
            key = matcher.group(1).stripTrailing();
            if (key.length() >= 2 && (key.charAt(0) == '\'' || key.charAt(0) == '"') && key.charAt(0) == key.charAt(key.length() - 1))
                key = key.substring(1, key.length() - 1);
            start = matcher.start();
        }
        if (key != null) result.put(key, text.substring(start) + (text.endsWith("\n") ? "" : "\n"));
        return result;
    }

    private static String indent(String text) {
        return text.replaceAll("(?m)^", "  ");
    }

    private ConfigCategoryMigration() {}
}
