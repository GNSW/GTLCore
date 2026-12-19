package org.gtlcore.gtlcore.integration.ae2.handler;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.api.recipe.ingredient.LongIngredient;
import org.gtlcore.gtlcore.integration.ae2.pattern.VirtualIngredientEncoding;
import org.gtlcore.gtlcore.utils.Registries;

import com.gregtechceu.gtceu.api.capability.recipe.FluidRecipeCapability;
import com.gregtechceu.gtceu.api.capability.recipe.ItemRecipeCapability;
import com.gregtechceu.gtceu.api.machine.feature.IRecipeLogicMachine;
import com.gregtechceu.gtceu.api.machine.feature.multiblock.IMultiController;
import com.gregtechceu.gtceu.api.recipe.GTRecipe;
import com.gregtechceu.gtceu.api.recipe.GTRecipeType;
import com.gregtechceu.gtceu.api.recipe.content.Content;
import com.gregtechceu.gtceu.api.recipe.ingredient.IntProviderIngredient;
import com.gregtechceu.gtceu.api.recipe.ingredient.SizedIngredient;
import com.gregtechceu.gtceu.common.item.IntCircuitBehaviour;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import appeng.api.crafting.IPatternDetails;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.*;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToLongFunction;

/** Converts the recipes of the active machine mode into ordinary, persistent AE2 processing patterns. */
@Mod.EventBusSubscriber(modid = GTLCore.MOD_ID)
public final class MERecipePatternHelper {

    private static long reloadGeneration;

    private MERecipePatternHelper() {}

    /** One non-consumed ({@code chance == 0}) catalyst slot and whether it originates from {@code tickInputs}. */
    public record CatalystGroup(List<GenericStack> stacks, boolean perTick) {

        public CatalystGroup {
            stacks = List.copyOf(stacks);
        }
    }

    public record RecipePattern(GTRecipe recipe, IPatternDetails pattern, int circuit, @Nullable AEKey primaryOutput,
                                List<List<AEKey>> nonConsumedInputs, List<List<GenericStack>> nonConsumedInputStacks,
                                List<CatalystGroup> catalystGroups, Set<AEItemKey> consumedItemKeys,
                                Set<AEFluidKey> consumedFluidKeys, Set<AEFluidKey> consumedBaseFluids,
                                boolean chancedInput, List<InputSlot> inputSlots) {

        public RecipePattern {
            nonConsumedInputs = List.copyOf(nonConsumedInputs);
            nonConsumedInputStacks = List.copyOf(nonConsumedInputStacks);
            catalystGroups = List.copyOf(catalystGroups);
            consumedItemKeys = Set.copyOf(consumedItemKeys);
            consumedFluidKeys = Set.copyOf(consumedFluidKeys);
            consumedBaseFluids = Set.copyOf(consumedBaseFluids);
            inputSlots = List.copyOf(inputSlots);
        }

        /** Backward-compatible constructor for callers passing stack-level catalyst lists. */
        public RecipePattern(GTRecipe recipe, IPatternDetails pattern, int circuit, @Nullable AEKey primaryOutput,
                             List<List<AEKey>> nonConsumedInputs, List<List<GenericStack>> nonConsumedInputStacks,
                             boolean chancedInput, List<InputSlot> inputSlots) {
            this(recipe, pattern, circuit, primaryOutput, nonConsumedInputs, nonConsumedInputStacks,
                    nonConsumedInputStacks.stream().map(stacks -> new CatalystGroup(stacks, false)).toList(),
                    recipe == null ? Set.of() : collectConsumedItemKeys(recipe),
                    recipe == null ? Set.of() : collectConsumedFluidKeys(recipe),
                    recipe == null ? Set.of() : collectConsumedBaseFluids(recipe),
                    chancedInput, inputSlots);
        }

        /** Backward-compatible constructor for callers passing key-only catalyst lists. */
        public RecipePattern(GTRecipe recipe, IPatternDetails pattern, int circuit, @Nullable AEKey primaryOutput,
                             List<List<AEKey>> nonConsumedInputs, boolean chancedInput, List<InputSlot> inputSlots) {
            this(recipe, pattern, circuit, primaryOutput, nonConsumedInputs,
                    nonConsumedInputs.stream()
                            .map(group -> group.stream().map(key -> new GenericStack(key, 1L)).toList())
                            .toList(),
                    chancedInput, inputSlots);
        }

        public String id() {
            return recipe.recipeType.registryName + "/" + recipe.id;
        }

        /**
         * Returns {@code true} if {@code material} is a fluid whose tagless base {@code Fluid} is also consumed
         * ({@code chance > 0}) by this recipe, matching {@code InternalSlot.testVirtualFluidInternal}'s tagless fluid
         * veto so a tagless virtual fluid token is never injected where it would veto or collide with the slot.
         */
        public boolean isVirtualTokenVetoed(@Nullable AEKey material) {
            return material instanceof AEFluidKey fluidKey &&
                    isVirtualFluidTokenVetoed(AEFluidKey.of(fluidKey.getFluid()), consumedBaseFluids);
        }
    }

    /** Original recipe positions stay distinct even when AE2 merges identical materials. */
    public record InputSlot(String id, long amount, List<AEKey> alternatives, AEKey defaultKey) {}

    public static long getReloadGeneration() {
        return reloadGeneration;
    }

    @SubscribeEvent
    public static void onReload(OnDatapackSyncEvent event) {
        if (event.getPlayer() == null) reloadGeneration++;
    }

    public static Set<GTRecipeType> getActiveRecipeTypes(List<IMultiController> controllers) {
        Set<GTRecipeType> types = new LinkedHashSet<>();
        for (IMultiController controller : controllers) {
            if (controller.isFormed() && controller.self() instanceof IRecipeLogicMachine machine) {
                GTRecipeType type = machine.getRecipeType();
                try {
                    Object multiType = machine.getClass().getMethod("getMultiRecipeType").invoke(machine);
                    if (multiType instanceof GTRecipeType recipeType) type = recipeType;
                } catch (ReflectiveOperationException ignored) {
                    // Ordinary GT controllers expose their current mode through getRecipeType().
                }
                addRecipeType(types, type, Collections.newSetFromMap(new IdentityHashMap<>()));
            }
        }
        return types;
    }

    private static void addRecipeType(Set<GTRecipeType> types, @Nullable GTRecipeType type, Set<GTRecipeType> visited) {
        if (type == null || !visited.add(type)) return;
        try {
            if (type.getClass().getMethod("getRecipeTypes").invoke(type) instanceof GTRecipeType[] children) {
                boolean expanded = false;
                for (GTRecipeType child : children) {
                    if (child != null && child != type) {
                        addRecipeType(types, child, visited);
                        expanded = true;
                    }
                }
                if (expanded) return;
            }
        } catch (ReflectiveOperationException ignored) {
            // A non-composite recipe type is already the leaf recipe map.
        }
        types.add(type);
    }

    public static List<GTRecipe> getRecipes(RecipeManager manager, Set<GTRecipeType> types) {
        Map<String, GTRecipe> recipes = new TreeMap<>();
        for (GTRecipeType type : types) {
            List<GTRecipe> candidates = new ArrayList<>(manager.getAllRecipesFor(type));
            type.getProxyRecipes().values().forEach(candidates::addAll);
            candidates.addAll(type.getRepresentativeRecipes());
            for (GTRecipe recipe : candidates) {
                recipes.putIfAbsent(type.registryName + "/" + recipe.id, recipe);
            }
        }
        return new ArrayList<>(recipes.values());
    }

    public static @Nullable RecipePattern createPattern(GTRecipe recipe, Level level) {
        Map<AEKey, Long> inputs = new LinkedHashMap<>();
        Map<AEKey, Long> outputs = new LinkedHashMap<>();
        int[] circuit = { -1 };
        List<InputSlot> inputSlots = new ArrayList<>();
        try {
            if (!appendItems(recipe.getInputContents(ItemRecipeCapability.CAP), inputs, 1, false, circuit, "item", inputSlots) ||
                    !appendFluids(recipe.getInputContents(FluidRecipeCapability.CAP), inputs, 1, false, "fluid", inputSlots) ||
                    !appendItems(recipe.getTickInputContents(ItemRecipeCapability.CAP), inputs, recipe.duration, false, circuit, "tick_item", inputSlots) ||
                    !appendFluids(recipe.getTickInputContents(FluidRecipeCapability.CAP), inputs, recipe.duration, false, "tick_fluid", inputSlots) ||
                    inputs.isEmpty())
                return null;

            // A chanced default primary stays unavailable until a guaranteed byproduct is selected in the UI.
            if (!hasChancedPrimaryOutput(recipe)) appendPrimaryOutput(recipe, outputs);
            AEKey primary = outputs.isEmpty() ? null : outputs.keySet().iterator().next();

            // The complete expansion retains guaranteed byproducts. The hatch applies the existing byproduct
            // switch only to the pattern it publishes for AE2 planning.
            outputs.clear();
            if (!appendItems(recipe.getOutputContents(ItemRecipeCapability.CAP), outputs, 1, true, circuit) ||
                    !appendFluids(recipe.getOutputContents(FluidRecipeCapability.CAP), outputs, 1, true) ||
                    !appendItems(recipe.getTickOutputContents(ItemRecipeCapability.CAP), outputs, recipe.duration, true, circuit) ||
                    !appendFluids(recipe.getTickOutputContents(FluidRecipeCapability.CAP), outputs, recipe.duration, true) || outputs.isEmpty())
                return null;

            ItemStack encoded = PatternDetailsHelper.encodeProcessingPattern(toStacks(inputs), toStacks(outputs));
            // Distinguish recipes with identical visible IO but different circuits or machine requirements.
            encoded.getOrCreateTag().putString("gtlcoreRecipe", recipe.recipeType.registryName + "/" + recipe.id);
            encoded.getOrCreateTag().putInt("gtlcoreRecipeCircuit", circuit[0]);
            IPatternDetails pattern = PatternDetailsHelper.decodePattern(encoded, level);
            // Keep a preview for search; recipes with probabilistic consumption are never published by the hatch.
            List<CatalystGroup> catalystGroups = getCatalystGroups(recipe);
            List<List<GenericStack>> nonConsumedStacks = catalystGroups.stream()
                    .map(CatalystGroup::stacks)
                    .toList();
            List<List<AEKey>> nonConsumedKeys = nonConsumedStacks.stream()
                    .map(group -> group.stream().map(GenericStack::what).toList())
                    .toList();
            return pattern == null ? null : new RecipePattern(recipe, pattern, circuit[0], primary,
                    nonConsumedKeys, nonConsumedStacks, catalystGroups,
                    collectConsumedItemKeys(recipe), collectConsumedFluidKeys(recipe), collectConsumedBaseFluids(recipe),
                    hasChancedInput(recipe), List.copyOf(inputSlots));
        } catch (ArithmeticException | IllegalArgumentException exception) {
            return null;
        }
    }

    public static boolean hasChancedInput(GTRecipe recipe) {
        // Zero chance means a reusable catalyst, not probabilistic consumption. Check normal and per-tick IO.
        for (List<Content> contents : List.of(recipe.getInputContents(ItemRecipeCapability.CAP),
                recipe.getInputContents(FluidRecipeCapability.CAP), recipe.getTickInputContents(ItemRecipeCapability.CAP),
                recipe.getTickInputContents(FluidRecipeCapability.CAP))) {
            for (Content content : contents) {
                if (content.chance > 0 && content.chance < content.maxChance) return true;
            }
        }
        return false;
    }

    public static boolean hasChancedPrimaryOutput(GTRecipe recipe) {
        // Use the same output order as appendPrimaryOutput; probabilistic byproducts do not exclude a recipe.
        for (List<Content> contents : List.of(recipe.getOutputContents(ItemRecipeCapability.CAP),
                recipe.getOutputContents(FluidRecipeCapability.CAP), recipe.getTickOutputContents(ItemRecipeCapability.CAP),
                recipe.getTickOutputContents(FluidRecipeCapability.CAP))) {
            if (contents.isEmpty()) continue;
            Content content = contents.get(0);
            if (content.chance < content.maxChance) return true;
            if (content.content instanceof Ingredient ingredient && unwrapIngredient(ingredient) instanceof IntProviderIngredient provider) {
                return provider.getCountProvider().getMinValue() <= 0;
            }
            return false;
        }
        return false;
    }

    /** Pure-Java predicate filtering non-catalyst items (empty stacks, research data items, integrated circuits). */
    public static boolean shouldExcludeCatalystItem(boolean empty, boolean alwaysDropped, boolean integratedCircuit) {
        return empty || alwaysDropped || integratedCircuit;
    }

    /**
     * Mirrors {@code CatalystItemStackHandlerMixin} and {@code CatalystFluidStackHandlerMixin}: if any consumed
     * ({@code chance > 0}) input key of the recipe is present in the shared catalyst handler, that handler aborts
     * before stripping ANY catalyst for the recipe.
     */
    public static <K> boolean isSharedHandlerVetoedByConsumedInputs(Collection<K> consumedKeys,
                                                                    Predicate<K> presentInSharedStorage) {
        if (consumedKeys.isEmpty()) return false;
        for (K key : consumedKeys) {
            if (key != null && presentInSharedStorage.test(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Evaluates whether a non-consumed catalyst group is covered by shared catalyst storage, accounting for
     * {@code tickInputs} ({@code perTick == true} is never stripped by {@code Catalyst*StackHandlerMixin}) and
     * whole-handler consumed-input collision vetoes.
     */
    public static <T> boolean isCatalystGroupCoveredByShared(boolean perTick, Iterable<T> alternatives,
                                                             Predicate<T> isItemAlternative,
                                                             boolean itemHandlerVetoed, boolean fluidHandlerVetoed,
                                                             ToLongFunction<T> requiredAmount,
                                                             ToLongFunction<T> availableSharedAmount) {
        if (perTick) return false;
        for (T alt : alternatives) {
            if (alt == null) continue;
            long required = requiredAmount.applyAsLong(alt);
            if (required <= 0L) continue;
            boolean isItem = isItemAlternative.test(alt);
            if (isItem ? itemHandlerVetoed : fluidHandlerVetoed) continue;
            if (availableSharedAmount.applyAsLong(alt) >= required) {
                return true;
            }
        }
        return false;
    }

    /**
     * Mirrors {@code MEPatternBufferPartMachineBase.InternalSlot.testVirtualFluidInternal}: a tagless virtual fluid
     * token cannot be used for a recipe that also consumes ({@code chance > 0}) the same base fluid under any NBT tag.
     */
    public static <B> boolean isVirtualFluidTokenVetoed(@Nullable B candidateBaseFluid, Set<B> consumedBaseFluids) {
        return candidateBaseFluid != null && !consumedBaseFluids.isEmpty() &&
                consumedBaseFluids.contains(candidateBaseFluid);
    }

    /**
     * Selects the virtual supply token for one non-consumed catalyst group: prefers already-sealed ME supply tokens
     * first, then falls back to an obtainable dynamic bridge token ({@code status != UNAVAILABLE}) when the group is
     * not already covered by shared catalysts, skipping any alternative vetoed by same-base-fluid consumption.
     */
    @Nullable
    public static <A, T> T selectCatalystVirtualToken(Iterable<A> alternatives,
                                                      Predicate<A> isVirtualTokenVetoed,
                                                      Function<A, @Nullable T> sealedTokenLookup,
                                                      @Nullable Function<A, @Nullable T> obtainableBridgeLookup,
                                                      BooleanSupplier coveredBySharedCatalysts) {
        for (A alt : alternatives) {
            if (alt == null || isVirtualTokenVetoed.test(alt)) continue;
            T sealed = sealedTokenLookup.apply(alt);
            if (sealed != null) {
                return sealed;
            }
        }
        if (obtainableBridgeLookup == null || coveredBySharedCatalysts.getAsBoolean()) {
            return null;
        }
        for (A alt : alternatives) {
            if (alt == null || isVirtualTokenVetoed.test(alt)) continue;
            T bridged = obtainableBridgeLookup.apply(alt);
            if (bridged != null) {
                return bridged;
            }
        }
        return null;
    }

    private static boolean isExcludedCatalystStack(ItemStack stack) {
        return shouldExcludeCatalystItem(stack.isEmpty(), VirtualIngredientEncoding.isAlwaysDropped(stack),
                IntCircuitBehaviour.isIntegratedCircuit(stack));
    }

    private static List<CatalystGroup> getCatalystGroups(GTRecipe recipe) {
        List<Content> normalItems = recipe.getInputContents(ItemRecipeCapability.CAP);
        List<Content> tickItems = recipe.getTickInputContents(ItemRecipeCapability.CAP);
        List<Content> normalFluids = recipe.getInputContents(FluidRecipeCapability.CAP);
        List<Content> tickFluids = recipe.getTickInputContents(FluidRecipeCapability.CAP);

        Set<AEKey> consumed = new HashSet<>();
        for (Content content : normalItems) {
            if (content.chance > 0) consumed.addAll(itemKeys(content));
        }
        for (Content content : tickItems) {
            if (content.chance > 0) consumed.addAll(itemKeys(content));
        }
        for (Content content : normalFluids) {
            if (content.chance > 0) consumed.addAll(fluidKeys(content));
        }
        for (Content content : tickFluids) {
            if (content.chance > 0) consumed.addAll(fluidKeys(content));
        }

        List<CatalystGroup> catalysts = new ArrayList<>();
        appendItemCatalystGroups(normalItems, false, consumed, catalysts);
        appendItemCatalystGroups(tickItems, true, consumed, catalysts);
        appendFluidCatalystGroups(normalFluids, false, consumed, catalysts);
        appendFluidCatalystGroups(tickFluids, true, consumed, catalysts);
        return List.copyOf(catalysts);
    }

    private static void appendItemCatalystGroups(List<Content> contents, boolean perTick, Set<AEKey> consumed,
                                                 List<CatalystGroup> out) {
        for (Content content : contents) {
            if (content.chance != 0) continue;
            List<GenericStack> stacks = itemStacks(content).stream()
                    .filter(stack -> !consumed.contains(stack.what()))
                    .toList();
            if (!stacks.isEmpty()) out.add(new CatalystGroup(stacks, perTick));
        }
    }

    private static void appendFluidCatalystGroups(List<Content> contents, boolean perTick, Set<AEKey> consumed,
                                                  List<CatalystGroup> out) {
        for (Content content : contents) {
            if (content.chance != 0) continue;
            List<GenericStack> stacks = fluidStacks(content).stream()
                    .filter(stack -> !consumed.contains(stack.what()))
                    .toList();
            if (!stacks.isEmpty()) out.add(new CatalystGroup(stacks, perTick));
        }
    }

    private static Set<AEItemKey> collectConsumedItemKeys(GTRecipe recipe) {
        Set<AEItemKey> keys = new LinkedHashSet<>();
        for (Content content : recipe.getInputContents(ItemRecipeCapability.CAP)) {
            if (content.chance <= 0) continue;
            Ingredient ingredient = unwrapIngredient(ItemRecipeCapability.CAP.of(content.content));
            if (ingredient instanceof IntProviderIngredient provider) {
                ingredient = unwrapIngredient(provider.getInner());
            }
            for (ItemStack stack : ingredient.getItems()) {
                if (!stack.isEmpty()) {
                    AEItemKey key = AEItemKey.of(stack);
                    if (key != null) keys.add(key);
                }
            }
        }
        return keys.isEmpty() ? Set.of() : Set.copyOf(keys);
    }

    private static Set<AEFluidKey> collectConsumedFluidKeys(GTRecipe recipe) {
        Set<AEFluidKey> keys = new LinkedHashSet<>();
        for (Content content : recipe.getInputContents(FluidRecipeCapability.CAP)) {
            if (content.chance <= 0) continue;
            for (var stack : FluidRecipeCapability.CAP.of(content.content).getStacks()) {
                if (!stack.isEmpty()) {
                    AEFluidKey key = AEFluidKey.of(stack.getFluid(), stack.getTag());
                    if (key != null) keys.add(key);
                }
            }
        }
        return keys.isEmpty() ? Set.of() : Set.copyOf(keys);
    }

    private static Set<AEFluidKey> collectConsumedBaseFluids(GTRecipe recipe) {
        Set<AEFluidKey> keys = new LinkedHashSet<>();
        for (List<Content> contents : List.of(recipe.getInputContents(FluidRecipeCapability.CAP),
                recipe.getTickInputContents(FluidRecipeCapability.CAP))) {
            for (Content content : contents) {
                if (content.chance <= 0) continue;
                for (var stack : FluidRecipeCapability.CAP.of(content.content).getStacks()) {
                    if (!stack.isEmpty()) {
                        AEFluidKey key = AEFluidKey.of(stack.getFluid());
                        if (key != null) keys.add(key);
                    }
                }
            }
        }
        return keys.isEmpty() ? Set.of() : Set.copyOf(keys);
    }

    private static List<AEKey> itemKeys(Content content) {
        Ingredient ingredient = unwrapIngredient(ItemRecipeCapability.CAP.of(content.content));
        // Count is irrelevant to consumed-key filtering. Do not sample the recipe's random-count cache.
        if (ingredient instanceof IntProviderIngredient provider) ingredient = unwrapIngredient(provider.getInner());
        return Arrays.stream(ingredient.getItems()).filter(stack -> !isExcludedCatalystStack(stack))
                .map(AEItemKey::of).distinct().map(key -> (AEKey) key).toList();
    }

    private static List<GenericStack> itemStacks(Content content) {
        Ingredient raw = ItemRecipeCapability.CAP.of(content.content);
        Ingredient ingredient = unwrapIngredient(raw);
        long wrapperAmount = raw instanceof LongIngredient longIngredient ? longIngredient.getActualAmount() :
                raw instanceof SizedIngredient sized ? sized.getAmount() : -1L;
        if (ingredient instanceof IntProviderIngredient provider) {
            // Do not mutate the recipe's random-count cache; upper bound guarantees shared catalyst coverage.
            wrapperAmount = Math.max(wrapperAmount, provider.getCountProvider().getMaxValue());
            ingredient = unwrapIngredient(provider.getInner());
        }
        Map<AEKey, Long> requiredByKey = new LinkedHashMap<>();
        for (ItemStack stack : ingredient.getItems()) {
            if (isExcludedCatalystStack(stack)) continue;
            long amount = wrapperAmount > 0L ? wrapperAmount : Math.max(1L, stack.getCount());
            requiredByKey.merge(AEItemKey.of(stack), amount, Math::max);
        }
        if (requiredByKey.isEmpty()) return List.of();
        List<GenericStack> result = new ArrayList<>(requiredByKey.size());
        requiredByKey.forEach((key, amount) -> result.add(new GenericStack(key, amount)));
        return List.copyOf(result);
    }

    private static List<AEKey> fluidKeys(Content content) {
        return Arrays.stream(FluidRecipeCapability.CAP.of(content.content).getStacks()).filter(stack -> !stack.isEmpty())
                .map(stack -> (AEKey) AEFluidKey.of(stack.getFluid(), stack.getTag())).distinct().toList();
    }

    private static List<GenericStack> fluidStacks(Content content) {
        var fluidIngredient = FluidRecipeCapability.CAP.of(content.content);
        long ingredientAmount = fluidIngredient.getAmount();
        Map<AEKey, Long> requiredByKey = new LinkedHashMap<>();
        for (var stack : fluidIngredient.getStacks()) {
            if (stack.isEmpty()) continue;
            long amount = Math.max(1L, Math.max(ingredientAmount, stack.getAmount()));
            requiredByKey.merge(AEFluidKey.of(stack.getFluid(), stack.getTag()), amount, Math::max);
        }
        if (requiredByKey.isEmpty()) return List.of();
        List<GenericStack> result = new ArrayList<>(requiredByKey.size());
        requiredByKey.forEach((key, amount) -> result.add(new GenericStack(key, amount)));
        return List.copyOf(result);
    }

    private static Ingredient unwrapIngredient(Ingredient ingredient) {
        while (ingredient instanceof SizedIngredient sized) ingredient = sized.getInner();
        return ingredient;
    }

    private static boolean appendPrimaryOutput(GTRecipe recipe, Map<AEKey, Long> outputs) {
        // Follow GT's display order: ordinary item outputs, fluids, then per-tick outputs.
        var items = recipe.getOutputContents(ItemRecipeCapability.CAP);
        if (!items.isEmpty()) return appendItems(List.of(items.get(0)), outputs, 1, true, new int[] { -1 });
        var fluids = recipe.getOutputContents(FluidRecipeCapability.CAP);
        if (!fluids.isEmpty()) return appendFluids(List.of(fluids.get(0)), outputs, 1, true);
        items = recipe.getTickOutputContents(ItemRecipeCapability.CAP);
        if (!items.isEmpty()) return appendItems(List.of(items.get(0)), outputs, recipe.duration, true, new int[] { -1 });
        fluids = recipe.getTickOutputContents(FluidRecipeCapability.CAP);
        return !fluids.isEmpty() && appendFluids(List.of(fluids.get(0)), outputs, recipe.duration, true);
    }

    private static boolean appendItems(List<Content> contents, Map<AEKey, Long> stacks, long multiplier,
                                       boolean output, int[] circuit) {
        return appendItems(contents, stacks, multiplier, output, circuit, "", null);
    }

    private static boolean appendItems(List<Content> contents, Map<AEKey, Long> stacks, long multiplier,
                                       boolean output, int[] circuit, String slotType, @Nullable List<InputSlot> slots) {
        for (int index = 0; index < contents.size(); index++) {
            Content content = contents.get(index);
            if (output && content.chance < content.maxChance) continue;
            Ingredient ingredient = ItemRecipeCapability.CAP.of(content.content);
            long amount = ingredient instanceof LongIngredient longIngredient ? longIngredient.getActualAmount() :
                    ingredient instanceof SizedIngredient sized ? sized.getAmount() : 1;
            Ingredient sample = ingredient;
            while (sample instanceof SizedIngredient sized) sample = sized.getInner();
            if (sample instanceof IntProviderIngredient provider) {
                int count = output ? provider.getCountProvider().getMinValue() : provider.getCountProvider().getMaxValue();
                // Sampling a representative must not alter the recipe's own random-count cache.
                IntProviderIngredient copy = new IntProviderIngredient(provider.getInner(), provider.getCountProvider());
                copy.setSampledCount(count);
                sample = copy;
                amount = count;
            }
            if (output && amount <= 0) continue;
            ItemStack[] options = sample.getItems();
            if (options.length == 0 || options[0].isEmpty()) return false;
            ItemStack stack = options[0];
            if (!output && IntCircuitBehaviour.isIntegratedCircuit(stack)) {
                if (content.chance != 0) return false;
                int config = IntCircuitBehaviour.getCircuitConfiguration(stack);
                if (circuit[0] >= 0 && circuit[0] != config) return false;
                circuit[0] = config;
                continue;
            }
            // Real catalysts stay out of consumable inputs; available virtual wrappers are added when publishing.
            if (!output && content.chance == 0) continue;
            if (amount > 0) {
                long total = Math.multiplyExact(amount, multiplier);
                AEKey key = AEItemKey.of(stack);
                if (slots != null) {
                    List<AEKey> alternatives = Arrays.stream(options).filter(option -> !option.isEmpty())
                            .map(option -> (AEKey) AEItemKey.of(option)).distinct().toList();
                    key = alternatives.stream().filter(alternative -> alternative instanceof AEItemKey item &&
                            Registries.getItemId(item.getItem()).contains("universal_circuit")).findFirst().orElse(key);
                    slots.add(new InputSlot(slotType + ":" + index, total, alternatives, key));
                }
                add(stacks, key, total);
            }
        }
        return true;
    }

    private static boolean appendFluids(List<Content> contents, Map<AEKey, Long> stacks, long multiplier, boolean output) {
        return appendFluids(contents, stacks, multiplier, output, "", null);
    }

    private static boolean appendFluids(List<Content> contents, Map<AEKey, Long> stacks, long multiplier, boolean output,
                                        String slotType, @Nullable List<InputSlot> slots) {
        for (int index = 0; index < contents.size(); index++) {
            Content content = contents.get(index);
            if (output ? content.chance < content.maxChance : content.chance == 0) continue;
            var ingredient = FluidRecipeCapability.CAP.of(content.content);
            var options = ingredient.getStacks();
            if (options.length == 0 || options[0].isEmpty()) return false;
            var stack = options[0];
            long total = Math.multiplyExact(ingredient.getAmount(), multiplier);
            AEKey key = AEFluidKey.of(stack.getFluid(), stack.getTag());
            if (slots != null && total > 0) {
                List<AEKey> alternatives = Arrays.stream(options).filter(option -> !option.isEmpty())
                        .map(option -> (AEKey) AEFluidKey.of(option.getFluid(), option.getTag())).distinct().toList();
                slots.add(new InputSlot(slotType + ":" + index, total, alternatives, key));
            }
            add(stacks, key, total);
        }
        return true;
    }

    private static void add(Map<AEKey, Long> stacks, AEKey key, long amount) {
        if (amount > 0) stacks.merge(key, amount, Math::addExact);
    }

    private static GenericStack[] toStacks(Map<AEKey, Long> stacks) {
        return stacks.entrySet().stream().map(entry -> new GenericStack(entry.getKey(), entry.getValue())).toArray(GenericStack[]::new);
    }
}
