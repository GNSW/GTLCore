package org.gtlcore.gtlcore.integration.kjs.world;

import com.gregtechceu.gtceu.api.data.tag.TagPrefix;
import com.gregtechceu.gtceu.api.data.worldgen.IWorldGenLayer;
import com.gregtechceu.gtceu.integration.kjs.GTCEuServerEvents;
import com.gregtechceu.gtceu.integration.kjs.GTCEuStartupEvents;
import com.gregtechceu.gtceu.integration.kjs.builders.WorldGenLayerBuilder;
import com.gregtechceu.gtceu.integration.kjs.events.GTOreVeinEventJS;
import com.gregtechceu.gtceu.integration.kjs.events.GTRegistryEventJS;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.levelgen.GenerationStep;

import dev.latvian.mods.kubejs.bindings.event.ServerEvents;
import dev.latvian.mods.kubejs.bindings.event.WorldgenEvents;
import dev.latvian.mods.kubejs.block.state.BlockStatePredicate;
import dev.latvian.mods.kubejs.level.gen.RemoveWorldgenEventJS;
import dev.latvian.mods.kubejs.script.ScriptType;
import dev.latvian.mods.kubejs.server.tag.TagEventJS;

import java.util.Arrays;
import java.util.List;

public final class C2World {

    private static final List<String> STONES = List.of(
            "ad_astra:moon_stone", "ad_astra:mars_stone", "ad_astra:venus_stone", "ad_astra:mercury_stone",
            "ad_astra:glacio_stone", "kubejs:titanstone", "kubejs:plutostone", "kubejs:iostone",
            "kubejs:ganymedestone", "kubejs:enceladusstone", "kubejs:ceresstone");

    private C2World() {}

    public static void register(ScriptType type) {
        if (type == ScriptType.STARTUP) {
            WorldgenEvents.REMOVE.listenJava(type, null, event -> {
                removeOres((RemoveWorldgenEventJS) event);
                return null;
            });
            GTCEuStartupEvents.REGISTRY.listenJava(type, "gtceu:tag_prefix", event -> {
                registerPrefixes();
                return null;
            });
            GTCEuStartupEvents.REGISTRY.listenJava(type, "gtceu:world_gen_layer", event -> {
                registerLayer((GTRegistryEventJS<?, ?>) event);
                return null;
            });
        } else if (type == ScriptType.SERVER) {
            ServerEvents.TAGS.listenJava(type, "item", event -> {
                C2Tags.items((TagEventJS) event);
                return null;
            });
            ServerEvents.TAGS.listenJava(type, "fluid", event -> {
                C2Tags.fluids((TagEventJS) event);
                return null;
            });
            GTCEuServerEvents.ORE_VEIN_MODIFICATION.listenJava(type, null, event -> {
                C2Veins.register((GTOreVeinEventJS) event);
                return null;
            });
        }
    }

    static ResourceLocation[] ids(String... ids) {
        return Arrays.stream(ids).map(ResourceLocation::new).toArray(ResourceLocation[]::new);
    }

    private static void removeOres(RemoveWorldgenEventJS event) {
        event.removeFeatureById(GenerationStep.Decoration.UNDERGROUND_ORES, ids(
                "ad_astra:moon_desh_ore", "ad_astra:moon_iron_ore", "ad_astra:moon_ice_shard_ore",
                "ad_astra:mars_iron_ore", "ad_astra:mars_diamond_ore", "ad_astra:mars_ostrum_ore",
                "ad_astra:mars_ice_shard_ore", "ad_astra:venus_coal_ore", "ad_astra:venus_gold_ore",
                "ad_astra:venus_diamond_ore", "ad_astra:venus_calorite_ore", "ad_astra:glacio_ice_shard_ore",
                "ad_astra:glacio_coal_ore", "ad_astra:glacio_copper_ore", "ad_astra:glacio_iron_ore",
                "ad_astra:mercury_iron_ore", "ad_astra:glacio_deepslate_lapis_ore", "ad_astra:glacio_deepslate_iron_ore",
                "ad_astra:glacio_lapis_ore", "ad_astra:glacio_deepslate_copper_ore", "ad_astra:glacio_deepslate_coal_ore"));
    }

    private static void registerPrefixes() {
        for (String stone : STONES) {
            var id = new ResourceLocation(stone);
            TagPrefix.oreTagPrefix(id.getPath(), BlockTags.MINEABLE_WITH_PICKAXE)
                    .registerOre(() -> BuiltInRegistries.BLOCK.get(id).defaultBlockState(), null,
                            BlockBehaviour.Properties.of().requiresCorrectToolForDrops().strength(3.0f, 3.0f),
                            new ResourceLocation(id.getNamespace(), "block/" + id.getPath()));
        }
    }

    private static void registerLayer(GTRegistryEventJS<?, ?> registry) {
        var layer = (WorldGenLayerBuilder) registry.create("all_layer");
        // Preserve the legacy target strings and GTCEu's deferred rule conversion.
        layer.targets(target("#minecraft:stone_ore_replaceables"), target("minecraft:nerherstone"), target("minecraft:endstone"));
        for (String stone : STONES) {
            layer.targets(target(stone));
        }
        layer.dimensions(ids("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end", "kubejs:ancient_world",
                "ad_astra:moon", "ad_astra:mars", "ad_astra:venus", "ad_astra:mercury", "ad_astra:glacio",
                "kubejs:titan", "kubejs:pluto", "kubejs:io", "kubejs:ganymede", "kubejs:enceladus", "kubejs:ceres",
                "kubejs:barnarda"));
    }

    private static IWorldGenLayer.RuleTestSupplier target(String id) {
        return () -> BlockStatePredicate.ruleTestOf(id);
    }
}
