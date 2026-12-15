package org.gtlcore.gtlcore.integration.kjs.recipes;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.data.recipe.GenerateDisassembly;
import org.gtlcore.gtlcore.mixin.mc.C2ItemAccessor;

import com.gregtechceu.gtceu.api.recipe.GTRecipeSerializer;
import com.gregtechceu.gtceu.api.recipe.ingredient.IntCircuitIngredient;
import com.gregtechceu.gtceu.data.recipe.builder.GTRecipeBuilder;

import net.minecraft.Util;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraftforge.common.crafting.conditions.ICondition;
import net.minecraftforge.fml.loading.FMLEnvironment;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicReference;

public final class C2Recipes {

    private static final Set<String> AD_ASTRA_TYPES = Set.of("compressing", "alloying", "cryo_freezing",
            "nasa_workbench", "oxygen_loading", "refining");
    private static final Set<String> LASER_TOOLS = Set.of("laserio:laser_wrench", "laserio:card_holder", "laserio:card_cloner");
    private static final AtomicReference<List<CompletableFuture<List<Prepared>>>> PREPARED = new AtomicReference<>();

    private record Prepared(GTRecipeBuilder deferred, Recipe<?> ready, JsonObject data) {

        static Prepared prepare(GTRecipeBuilder builder) {
            if (!C2MachineRecipe.canPrepare(builder)) return new Prepared(builder, null, null);
            var finished = builder.build();
            var data = finished.serializeRecipe();
            return new Prepared(null, GTRecipeSerializer.SERIALIZER.fromJson(finished.getId(), data), data);
        }
    }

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
            // Resolve packet descriptors while the client is already loading. This links the
            // packet classes without starting networking or constructing a level.
            preloadPackets();
            preload(
                    "io.netty.channel.local.LocalChannel",
                    "io.netty.channel.local.LocalServerChannel",
                    "io.netty.channel.DefaultChannelPipeline",
                    "io.netty.channel.DefaultChannelHandlerContext",
                    "io.netty.channel.DefaultEventLoopGroup",
                    "io.netty.buffer.PooledByteBufAllocator",
                    "net.minecraft.server.network.ServerConnectionListener",
                    "net.minecraft.server.network.ServerGamePacketListenerImpl",
                    "net.minecraft.commands.Commands",
                    "net.minecraft.server.commands.ExecuteCommand",
                    "net.minecraft.server.commands.data.DataCommands",
                    "net.minecraft.server.commands.LootCommand",
                    "net.minecraft.server.commands.ScoreboardCommand",
                    "net.minecraft.server.commands.TeleportCommand",
                    "net.minecraft.server.commands.AdvancementCommands",
                    "net.minecraft.world.entity.ai.behavior.VillagerGoalPackages",
                    "net.minecraft.world.entity.npc.Villager",
                    "net.minecraft.world.inventory.AnvilMenu",
                    "net.minecraft.world.inventory.GrindstoneMenu",
                    "mezz.jei.library.load.PluginLoader",
                    "mezz.jei.library.recipes.RecipeManagerInternal",
                    "mezz.jei.library.ingredients.IngredientManager",
                    "mezz.jei.library.plugins.vanilla.VanillaPlugin",
                    "mezz.jei.gui.startup.JeiGuiStarter",
                    "mezz.jei.gui.ingredients.IngredientFilter",
                    "com.gregtechceu.gtceu.integration.jei.multipage.MultiblockInfoCategory",
                    "com.gregtechceu.gtceu.integration.jei.recipe.GTRecipeTypeCategory",
                    "appeng.integration.modules.jei.CertusGrowthCategory",
                    "appeng.integration.modules.jei.transfer.EncodePatternTransferHandler",
                    "mezz.jei.gui.overlay.ingredients.IngredientGrid",
                    "mezz.jei.gui.overlay.ingredients.IngredientGridWithNavigation");
        }
    }

    private static void preloadPackets() {
        try {
            net.minecraft.network.protocol.game.ClientGamePacketListener.class.getDeclaredMethods();
            net.minecraft.network.protocol.game.ServerGamePacketListener.class.getDeclaredMethods();
        } catch (LinkageError e) {
            GTLCore.LOGGER.debug("Could not preload packet descriptors", e);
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
            // Some packs give Minecraft a single background worker. Share the recipe
            // decoding pool instead, retaining declaration order even for large groups.
            return builders.parallelStream().map(Prepared::prepare).toList();
        }, ForkJoinPool.commonPool())).toList();
    }

    // Both the Forge loader and an installed script patch must see the same base recipes.
    // Remove originals first so a replacement can reuse an excluded ID.
    public static Set<ResourceLocation> apply(Map<ResourceLocation, JsonElement> recipes, ICondition.IContext context) {
        removeOriginals(recipes);
        var additions = new LinkedHashMap<ResourceLocation, JsonElement>();
        addTo(additions, context, null);
        recipes.putAll(additions);
        return additions.keySet();
    }

    static void removeOriginals(Map<ResourceLocation, JsonElement> recipes) {
        recipes.keySet().removeAll(C2Catalog.REMOVED);
        // Building Gadgets ships its optional book without a Forge mod-loaded condition.
        var book = new ResourceLocation("buildinggadgets2:my_book_recipe_shapeless");
        if (recipes.get(book) instanceof JsonObject data && data.get("type") instanceof JsonPrimitive type &&
                "patchouli:shapeless_book_recipe".equals(type.getAsString()) &&
                !BuiltInRegistries.RECIPE_SERIALIZER.containsKey(new ResourceLocation(type.getAsString()))) {
            recipes.remove(book);
        }
    }

    static void addTo(Map<ResourceLocation, JsonElement> recipes, ICondition.IContext context,
                      Map<ResourceLocation, Recipe<?>> prepared) {
        // GT callbacks can resolve tags and emit research or disassembly recipes.
        // Run them once per world, in declaration order, on the reload thread.
        var groups = PREPARED.getAndSet(null);
        if (groups == null) groups = prepareGroups();
        var sink = GenerateDisassembly.forWorld(context, finished -> {
            if (prepared != null) prepared.remove(finished.getId());
            recipes.put(finished.getId(), finished.serializeRecipe());
        });
        for (var group : groups) {
            for (var entry : group.join()) {
                if (entry.deferred() != null) {
                    entry.deferred().save(sink);
                } else if (prepared != null) {
                    recipes.remove(entry.ready().getId());
                    prepared.put(entry.ready().getId(), entry.ready());
                } else {
                    recipes.put(entry.ready().getId(), entry.data());
                }
            }
        }
        C2Catalog.registerCrafting(recipes);
    }

    // A forge:conditional wrapper hides the real type until its active branch has been decoded.
    public static boolean excluded(ResourceLocation serializer) {
        return serializer != null && "ad_astra".equals(serializer.getNamespace()) && AD_ASTRA_TYPES.contains(serializer.getPath());
    }

    public static void adjustLaserRecipe(Recipe<?> recipe) {
        if (recipe == null || !"laserio".equals(recipe.getId().getNamespace())) return;
        var result = recipe.getResultItem(RegistryAccess.EMPTY);
        if (result.isEmpty() || LASER_TOOLS.contains(BuiltInRegistries.ITEM.getKey(result.getItem()).toString())) return;
        var inputs = recipe.getIngredients();
        if (inputs.isEmpty()) return;
        var first = inputs.get(0).getItems();
        if (first.length != 0 && first[0].is(result.getItem())) return;
        ((C2ItemAccessor) result.getItem()).gtlcore$setMaxStackSize(64);
        result.setCount(64);
    }

    static void crafting(Map<ResourceLocation, JsonElement> recipes, String name, JsonObject data) {
        recipes.put(new ResourceLocation(name), data);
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
