package org.gtlcore.gtlcore.integration.ae2.pattern;

import com.gregtechceu.gtceu.api.machine.MultiblockMachineDefinition;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;

import appeng.api.stacks.GenericStack;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

import static org.gtlcore.gtlcore.config.ConfigHolder.INSTANCE;

/** The inputs and output shared by structure pattern encoding and its material preview. */
public final class MultiblockPatternEncoding {

    private MultiblockPatternEncoding() {}

    public static List<List<GenericStack>> inputs(List<List<GenericStack>> ingredients) {
        if (INSTANCE.machines.filterHatch.length == 0) return ingredients;
        var filtered = new ObjectArrayList<List<GenericStack>>();
        for (var options : ingredients) {
            var included = options.stream()
                    .filter(stack -> Arrays.stream(INSTANCE.machines.filterHatch)
                            .noneMatch(filter -> stack.what().getId().toString().contains(filter)))
                    .toList();
            if (!included.isEmpty()) filtered.add(included);
        }
        return filtered;
    }

    public static List<GenericStack> outputs(MultiblockMachineDefinition definition) {
        return outputs(definition, true, new BitSet());
    }

    public static List<GenericStack> outputs(MultiblockMachineDefinition definition, boolean includeHost, BitSet selectedModules) {
        var name = Component.translatable(definition.getId().toLanguageKey("block"));
        if (!selectedModules.isEmpty()) {
            name = Component.translatable(includeHost ? "gui.gtlcore.preview.host_module_count" :
                    "gui.gtlcore.preview.module_count_only", name, selectedModules.cardinality());
        }
        var output = Items.WRITTEN_BOOK.getDefaultInstance().kjs$withName(name.withStyle(style -> style.withColor(16536828)));
        // AE2 keys include NBT. Keep different selections distinct even when their displayed counts match.
        if (!selectedModules.isEmpty()) output.getOrCreateTag().putLongArray("gtlcore:module_slots", selectedModules.toLongArray());
        var book = GenericStack.fromItemStack(output);
        return book == null ? List.of() : List.of(book);
    }
}
