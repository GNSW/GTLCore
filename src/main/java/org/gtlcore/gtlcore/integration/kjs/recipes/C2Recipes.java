package org.gtlcore.gtlcore.integration.kjs.recipes;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.data.recipe.GenerateDisassembly;

import com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer;
import com.gregtechceu.gtceu.api.recipe.ingredient.IntCircuitIngredient;
import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import net.minecraft.Util;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraftforge.fml.loading.FMLEnvironment;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.latvian.mods.kubejs.bindings.event.ServerEvents;
import dev.latvian.mods.kubejs.core.ItemKJS;
import dev.latvian.mods.kubejs.event.IEventHandler;
import dev.latvian.mods.kubejs.recipe.RecipeJS;
import dev.latvian.mods.kubejs.recipe.RecipesEventJS;
import dev.latvian.mods.kubejs.script.ScriptType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.atomic.AtomicReference;

public final class C2Recipes {

    private static final Set<ResourceLocation> AD_ASTRA_TYPES = Set.of(
            new ResourceLocation("ad_astra", "compressing"), new ResourceLocation("ad_astra", "alloying"),
            new ResourceLocation("ad_astra", "cryo_freezing"), new ResourceLocation("ad_astra", "nasa_workbench"),
            new ResourceLocation("ad_astra", "oxygen_loading"), new ResourceLocation("ad_astra", "refining"));
    private static final Set<String> LASER_TOOLS = Set.of("laserio:laser_wrench", "laserio:card_holder", "laserio:card_cloner");
    private static final AtomicReference<List<CompletableFuture<List<Prepared>>>> PREPARED = new AtomicReference<>();

    private record Prepared(GTRecipeBuilder deferred, Recipe<?> ready) {

        static Prepared prepare(GTRecipeBuilder builder) {
            if (!C2MachineRecipe.canPrepare(builder)) return new Prepared(builder, null);
            // Keep GT's duration adjustments and the same NBT conversion as normal world registration.
            var finished = builder.build();
            var recipe = GTRecipeSerializer.SERIALIZER.fromJson(finished.getId(), finished.serializeRecipe());
            return new Prepared(null, recipe);
        }
    }

    private record Serialized(int position, ResourceLocation id, JsonObject data) {}

    private C2Recipes() {}

    public static void prepare() {
        Util.backgroundExecutor().execute(C2Recipes::loadWorldClasses);
        PREPARED.set(prepareGroups());
    }

    // These classes spend time in ModLauncher's transformers on the world-open
    // path. Use one worker during loading. Do not run static initializers, build
    // world state or wait for the worker before starting a connection.
    private static void loadWorldClasses() {
        preload(
                "com.gregtechceu.gtceu.data.recipe.generated.MaterialRecipeHandler",
                "com.gregtechceu.gtceu.data.recipe.generated.OreRecipeHandler",
                "com.gregtechceu.gtceu.data.recipe.generated.PartsRecipeHandler",
                "com.gregtechceu.gtceu.data.recipe.generated.RecyclingRecipeHandler",
                "com.gregtechceu.gtceu.data.recipe.serialized.chemistry.NaquadahRecipes",
                "com.gregtechceu.gtceu.data.recipe.serialized.chemistry.PlatGroupMetalsRecipes",
                "com.gregtechceu.gtceu.data.recipe.misc.MetaTileEntityMachineRecipeLoader",
                "com.gregtechceu.gtceu.data.recipe.misc.MachineRecipeLoader",
                "com.hepdd.gtmthings.data.GTMTRecipe",
                "com.gregtechceu.gtceu.api.data.worldgen.ores.OreGenCache",
                "dev.latvian.mods.kubejs.recipe.RecipesEventJS",
                "dev.latvian.mods.kubejs.util.Tags",
                "net.minecraft.world.level.storage.loot.LootDataManager",
                "net.minecraft.world.level.chunk.LevelChunkSection",
                "net.minecraft.world.entity.ai.Brain",
                "net.minecraft.server.level.ServerChunkCache",
                "net.minecraft.server.level.ChunkMap",
                "net.minecraft.server.level.ChunkHolder",
                "net.minecraft.world.level.chunk.storage.IOWorker",
                "net.minecraft.world.level.chunk.storage.RegionFile",
                "net.minecraft.world.level.chunk.PalettedContainer");
        if (FMLEnvironment.dist.isClient()) {
            preload(
                    "com.gregtechceu.gtceu.integration.jei.multipage.MultiblockInfoCategory",
                    "com.gregtechceu.gtceu.integration.jei.recipe.GTRecipeTypeCategory",
                    "appeng.integration.modules.jei.CertusGrowthCategory",
                    "appeng.integration.modules.jei.transfer.EncodePatternTransferHandler",
                    "mezz.jei.gui.overlay.ingredients.IngredientGrid",
                    "mezz.jei.gui.overlay.ingredients.IngredientGridWithNavigation");
        }
    }

    private static void preload(String... classes) {
        var loader = C2Recipes.class.getClassLoader();
        for (String name : classes) {
            try {
                Class.forName(name, false, loader);
            } catch (ClassNotFoundException | NoClassDefFoundError ignored) {
                // Optional addons and other GT versions can have different loaders.
                GTLCore.LOGGER.debug("Skipping absent class during recipe warmup: {}", name);
            }
        }
    }

    private static List<CompletableFuture<List<Prepared>>> prepareGroups() {
        // GT lazily fills a shared array. Initialize it before workers build independent batches.
        for (int i = IntCircuitIngredient.CIRCUIT_MIN; i <= IntCircuitIngredient.CIRCUIT_MAX; i++) {
            IntCircuitIngredient.circuitInput(i);
        }
        return C2Catalog.MACHINES.stream().map(group -> CompletableFuture.supplyAsync(() -> {
            List<GTRecipeBuilder> builders = new ArrayList<>();
            group.collect(builders::add);
            // Split large groups such as space mining across Minecraft's existing workers.
            var stream = ForkJoinTask.inForkJoinPool() ? builders.parallelStream() : builders.stream();
            return stream.map(Prepared::prepare).toList();
        }, Util.backgroundExecutor())).toList();
    }

    static final IEventHandler EDITS = raw -> {
        var event = (RecipesEventJS) raw;
        for (var entry : event.originalRecipes.entrySet()) {
            var id = entry.getKey();
            var recipe = entry.getValue();
            if (C2Catalog.REMOVED.contains(id) || AD_ASTRA_TYPES.contains(recipe.getType())) {
                recipe.remove();
            } else if ("laserio".equals(id.getNamespace())) {
                adjustLaserRecipe(recipe);
            }
        }
        return null;
    };

    public static void register() {
        ServerEvents.RECIPES.listenJava(ScriptType.SERVER, null, EDITS);
    }

    private static void adjustLaserRecipe(RecipeJS recipe) {
        var result = recipe.getOriginalRecipeResult();
        if (result.isEmpty() || LASER_TOOLS.contains(BuiltInRegistries.ITEM.getKey(result.getItem()).toString())) return;
        var inputs = recipe.getOriginalRecipeIngredients();
        if (inputs.isEmpty()) return;
        var first = inputs.get(0).getItems();
        if (first.length != 0 && first[0].is(result.getItem())) return;
        ((ItemKJS) result.getItem()).kjs$setMaxStackSize(64);
        result.setCount(64);
    }

    public static void addTo(Map<ResourceLocation, Recipe<?>> recipes) {
        // Builder callbacks resolve tags, generate related recipes and update GT's research tables.
        // Run them in declaration order, once per builder, after the world has installed its tags.
        var groups = PREPARED.getAndSet(null);
        if (groups == null) groups = prepareGroups();
        var ordered = new ArrayList<Recipe<?>>();
        var jobs = new ArrayList<Serialized>();
        var sink = GenerateDisassembly.forWorld(finished -> {
            jobs.add(new Serialized(ordered.size(), finished.getId(), finished.serializeRecipe()));
            ordered.add(null);
        });
        for (var group : groups) {
            for (var entry : group.join()) {
                if (entry.deferred() != null) entry.deferred().save(sink);
                else ordered.add(entry.ready());
            }
        }

        var decoded = ordered.toArray(Recipe<?>[]::new);
        RecipesEventJS.runInParallel(() -> {
            jobs.parallelStream().forEach(job -> {
                decoded[job.position()] = GTRecipeSerializer.SERIALIZER.fromJson(job.id(), job.data());
            });
        });
        for (var recipe : decoded) recipes.put(recipe.getId(), recipe);
        C2Catalog.registerCrafting(recipes);
    }

    static void crafting(Map<ResourceLocation, Recipe<?>> recipes, String name, JsonObject data) {
        var id = new ResourceLocation(name);
        recipes.put(id, RecipeManager.fromJson(id, data));
    }

    static JsonObject object(Object... entries) {
        var object = new JsonObject();
        for (int i = 0; i < entries.length; i += 2) {
            object.add((String) entries[i], element(entries[i + 1]));
        }
        return object;
    }

    static JsonArray array(Object... entries) {
        var array = new JsonArray();
        for (var value : entries) array.add(element(value));
        return array;
    }

    private static JsonElement element(Object value) {
        if (value instanceof JsonElement element) return element;
        if (value instanceof Number number) return new JsonPrimitive(number);
        if (value instanceof Boolean bool) return new JsonPrimitive(bool);
        return new JsonPrimitive((String) value);
    }
}
