package org.gtlcore.gtlcore.integration.ae2.pattern;

import com.gregtechceu.gtceu.api.machine.MachineDefinition;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.registry.GTRegistries;

import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

public interface PatternProviderBindings {

    String KEY = "gtlcore:pattern_recipe_types";

    Set<ResourceLocation> gtlcore$bindings();

    void gtlcore$setBindings(Set<ResourceLocation> bindings);

    Set<Direction> gtlcore$outputSides();

    interface Menu {

        int SYNC_BINDINGS = 9;

        String gtlcore$bindingData();

        void gtlcore$saveBindings(String data);
    }

    static Set<ResourceLocation> availableTypes() {
        Set<GTRecipeType> expanded = new LinkedHashSet<>();
        for (MachineDefinition machine : GTRegistries.MACHINES) {
            GTRecipeType[] recipeTypes = machine.getRecipeTypes();
            if (recipeTypes == null) continue;
            for (GTRecipeType recipeType : recipeTypes) {
                if (recipeType != null) PatternQuickUploadService.addExpandedRecipeType(expanded, recipeType);
            }
        }
        Set<ResourceLocation> types = new LinkedHashSet<>();
        for (GTRecipeType type : expanded) {
            if (type.registryName != null) types.add(type.registryName);
        }
        BuiltInRegistries.RECIPE_TYPE.keySet().stream()
                .filter(PatternQuickUploadRecipeTypeResolver::isMolecularRecipeTypeId).forEach(types::add);
        return types;
    }

    static String encode(Set<ResourceLocation> types) {
        return types.stream().map(ResourceLocation::toString).sorted().collect(Collectors.joining(","));
    }

    static Set<ResourceLocation> decode(String data) {
        Set<ResourceLocation> types = new LinkedHashSet<>();
        if (!data.isEmpty()) {
            for (String token : data.split(",")) {
                ResourceLocation type = ResourceLocation.tryParse(token);
                if (type != null) types.add(type);
            }
        }
        return types;
    }
}
