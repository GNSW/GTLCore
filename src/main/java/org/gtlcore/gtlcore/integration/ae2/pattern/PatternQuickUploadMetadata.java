package org.gtlcore.gtlcore.integration.ae2.pattern;

import org.gtlcore.gtlcore.GTLCore;

import com.gregtechceu.gtceu.api.machine.MachineDefinition;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.registry.GTRegistries;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import org.apache.commons.lang3.StringUtils;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PatternQuickUploadMetadata {

    private static final String ROOT_KEY = GTLCore.MOD_ID;
    private static final String RECIPE_TYPES_KEY = "patternQuickUploadRecipeTypes";

    private PatternQuickUploadMetadata() {}

    public static void writeRecipeTypes(ItemStack patternStack, Collection<GTRecipeType> recipeTypes) {
        if (patternStack.isEmpty()) {
            return;
        }

        Set<ResourceLocation> seen = new LinkedHashSet<>();
        for (GTRecipeType recipeType : recipeTypes) {
            if (recipeType != null && isValidRecipeTypeId(recipeType.registryName)) {
                seen.add(recipeType.registryName);
            }
        }
        writeRecipeTypeIds(patternStack, seen);
    }

    public static void writeRecipeTypeId(ItemStack patternStack, ResourceLocation recipeTypeId) {
        if (!isValidRecipeTypeId(recipeTypeId)) {
            writeRecipeTypeIds(patternStack, List.of());
            return;
        }
        writeRecipeTypeIds(patternStack, List.of(recipeTypeId));
    }

    public static void writeRecipeTypeIds(ItemStack patternStack, Collection<ResourceLocation> recipeTypeIds) {
        if (patternStack.isEmpty()) {
            return;
        }

        ListTag recipeTypeTags = new ListTag();
        Set<ResourceLocation> seen = new LinkedHashSet<>();
        for (ResourceLocation recipeTypeId : recipeTypeIds) {
            if (isValidRecipeTypeId(recipeTypeId) && seen.add(recipeTypeId)) {
                recipeTypeTags.add(StringTag.valueOf(recipeTypeId.toString()));
            }
        }
        if (recipeTypeTags.isEmpty()) {
            removeRecipeTypes(patternStack);
            return;
        }

        CompoundTag tag = patternStack.getOrCreateTag();
        CompoundTag gtlcoreTag = tag.contains(ROOT_KEY, Tag.TAG_COMPOUND) ?
                tag.getCompound(ROOT_KEY) :
                new CompoundTag();
        gtlcoreTag.put(RECIPE_TYPES_KEY, recipeTypeTags);
        tag.put(ROOT_KEY, gtlcoreTag);
    }

    public static Set<ResourceLocation> readRecipeTypeIds(ItemStack patternStack) {
        CompoundTag tag = patternStack.getTag();
        if (tag == null || !tag.contains(ROOT_KEY, Tag.TAG_COMPOUND)) {
            return Set.of();
        }
        CompoundTag gtlcoreTag = tag.getCompound(ROOT_KEY);
        if (!gtlcoreTag.contains(RECIPE_TYPES_KEY, Tag.TAG_LIST)) {
            return Set.of();
        }

        ListTag recipeTypeIds = gtlcoreTag.getList(RECIPE_TYPES_KEY, Tag.TAG_STRING);
        Set<ResourceLocation> result = new LinkedHashSet<>();
        for (int i = 0; i < recipeTypeIds.size(); i++) {
            ResourceLocation id = parseRecipeTypeId(recipeTypeIds.getString(i));
            if (id != null) {
                result.add(id);
            }
        }
        return result;
    }

    public static ResourceLocation parseRecipeTypeId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            ResourceLocation recipeTypeId = new ResourceLocation(value);
            if (!isValidRecipeTypeId(recipeTypeId)) {
                return null;
            }
            return recipeTypeId;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static Component recipeTypeName(ResourceLocation recipeTypeId) {
        String fallback = StringUtils.capitalize(recipeTypeId.getPath().replace('_', ' '));
        MachineDefinition machine = recipeMachine(recipeTypeId);
        if (machine == null) return Component.translatableWithFallback(recipeTypeId.toLanguageKey(), fallback);
        // Resolve both keys in the receiving client's language, including on dedicated servers.
        return Component.translatableWithFallback(recipeTypeId.toLanguageKey(), "%s",
                Component.translatableWithFallback(machine.getDescriptionId(), fallback));
    }

    @Nullable
    public static MachineDefinition recipeMachine(ResourceLocation id) {
        return RecipeMachines.BY_TYPE.get(id);
    }

    // Build the same recipe-to-machine associations used by JEI after GT has registered its machines.
    private static class RecipeMachines {

        private static final Map<ResourceLocation, MachineDefinition> BY_TYPE = new HashMap<>();

        static {
            // Some add-ons register synthetic types separately from their machine's recipe list.
            // Use unambiguous machine names only as a display fallback, never for routing.
            Map<String, MachineDefinition> byName = new HashMap<>();
            for (MachineDefinition machine : GTRegistries.MACHINES) {
                String name = machine.getId().getPath();
                byName.put(name, byName.containsKey(name) ? null : machine);
                var types = machine.getRecipeTypes();
                if (types == null) continue;
                for (var type : types) {
                    if (type == null || type.registryName == null) continue;
                    if (machine.getId().getPath().equals(type.registryName.getPath())) BY_TYPE.put(type.registryName, machine);
                    else BY_TYPE.putIfAbsent(type.registryName, machine);
                }
            }
            for (GTRecipeType type : GTRegistries.RECIPE_TYPES) {
                var id = type.registryName;
                if (id == null || BY_TYPE.containsKey(id)) continue;
                String name = StringUtils.removeEnd(id.getPath(), "_type");
                var machine = GTRegistries.MACHINES.get(new ResourceLocation(id.getNamespace(), name));
                if (machine == null) machine = byName.get(name);
                if (machine != null) BY_TYPE.put(id, machine);
            }
        }
    }

    private static boolean isValidRecipeTypeId(ResourceLocation recipeTypeId) {
        return recipeTypeId != null && !recipeTypeId.getNamespace().isEmpty() && !recipeTypeId.getPath().isEmpty();
    }

    static void removeRecipeTypes(ItemStack patternStack) {
        CompoundTag tag = patternStack.getTag();
        if (tag == null || !tag.contains(ROOT_KEY, Tag.TAG_COMPOUND)) {
            return;
        }
        CompoundTag gtlcoreTag = tag.getCompound(ROOT_KEY);
        gtlcoreTag.remove(RECIPE_TYPES_KEY);
        if (gtlcoreTag.isEmpty()) {
            tag.remove(ROOT_KEY);
        } else {
            tag.put(ROOT_KEY, gtlcoreTag);
        }
    }
}
