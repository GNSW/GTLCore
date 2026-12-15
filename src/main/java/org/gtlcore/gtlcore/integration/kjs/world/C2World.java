package org.gtlcore.gtlcore.integration.kjs.world;

import org.gtlcore.gtlcore.GTLCore;
import org.gtlcore.gtlcore.integration.kjs.C2Pack;

import com.gregtechceu.gtceu.api.data.tag.TagPrefix;
import com.gregtechceu.gtceu.api.data.worldgen.SimpleWorldGenLayer;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.structure.templatesystem.TagMatchTest;
import net.minecraftforge.common.world.BiomeModifier;
import net.minecraftforge.common.world.ModifiableBiomeInfo;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;

import com.mojang.serialization.Codec;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class C2World {

    static final TagKey<Block> LAYER_TARGETS = BlockTags.create(GTLCore.id("all_layer_replaceables"));
    static final ResourceLocation[] STONES = ids(
            "ad_astra:moon_stone", "ad_astra:mars_stone", "ad_astra:venus_stone", "ad_astra:mercury_stone",
            "ad_astra:glacio_stone", "kubejs:titanstone", "kubejs:plutostone", "kubejs:iostone",
            "kubejs:ganymedestone", "kubejs:enceladusstone", "kubejs:ceresstone");

    private C2World() {}

    public static void register(IEventBus modBus) {
        modBus.addListener((RegisterEvent event) -> event.register(ForgeRegistries.Keys.BIOME_MODIFIER_SERIALIZERS,
                GTLCore.id("remove_planet_ores"), () -> RemovePlanetOres.CODEC));
    }

    static ResourceLocation[] ids(String... ids) {
        return Arrays.stream(ids).map(ResourceLocation::new).toArray(ResourceLocation[]::new);
    }

    public static void registerPrefixes() {
        if (!C2Pack.ENABLED) return;
        for (var id : STONES) {
            TagPrefix.oreTagPrefix(id.getPath(), BlockTags.MINEABLE_WITH_PICKAXE)
                    .registerOre(() -> BuiltInRegistries.BLOCK.get(id).defaultBlockState(), null,
                            BlockBehaviour.Properties.of().requiresCorrectToolForDrops().strength(3.0f, 3.0f),
                            new ResourceLocation(id.getNamespace(), "block/" + id.getPath()));
        }
    }

    public static void registerLayer() {
        if (!C2Pack.ENABLED) return;
        new SimpleWorldGenLayer("all_layer", () -> new TagMatchTest(LAYER_TARGETS), Set.of(ids(
                "minecraft:overworld", "minecraft:the_nether", "minecraft:the_end", "kubejs:ancient_world",
                "ad_astra:moon", "ad_astra:mars", "ad_astra:venus", "ad_astra:mercury", "ad_astra:glacio",
                "kubejs:titan", "kubejs:pluto", "kubejs:io", "kubejs:ganymede", "kubejs:enceladus", "kubejs:ceres",
                "kubejs:barnarda")));
    }

    public static void registerVeins() {
        if (C2Pack.ENABLED) C2Veins.register();
    }

    public static void applyTags(Map<ResourceLocation, List<TagLoader.EntryWithSource>> tags, Registry<?> registry) {
        if (C2Pack.ENABLED) C2Tags.apply(tags, registry);
    }

    private enum RemovePlanetOres implements BiomeModifier {

        INSTANCE;

        private static final Codec<RemovePlanetOres> CODEC = Codec.unit(INSTANCE);
        private static final Set<ResourceLocation> ORES = Set.of(ids(
                "ad_astra:moon_desh_ore", "ad_astra:moon_iron_ore", "ad_astra:moon_ice_shard_ore",
                "ad_astra:mars_iron_ore", "ad_astra:mars_diamond_ore", "ad_astra:mars_ostrum_ore",
                "ad_astra:mars_ice_shard_ore", "ad_astra:venus_coal_ore", "ad_astra:venus_gold_ore",
                "ad_astra:venus_diamond_ore", "ad_astra:venus_calorite_ore", "ad_astra:glacio_ice_shard_ore",
                "ad_astra:glacio_coal_ore", "ad_astra:glacio_copper_ore", "ad_astra:glacio_iron_ore",
                "ad_astra:mercury_iron_ore", "ad_astra:glacio_deepslate_lapis_ore", "ad_astra:glacio_deepslate_iron_ore",
                "ad_astra:glacio_lapis_ore", "ad_astra:glacio_deepslate_copper_ore", "ad_astra:glacio_deepslate_coal_ore"));

        @Override
        public void modify(Holder<Biome> biome, Phase phase, ModifiableBiomeInfo.BiomeInfo.Builder builder) {
            if (phase != Phase.REMOVE || !C2Pack.ENABLED) return;
            builder.getGenerationSettings().getFeatures(GenerationStep.Decoration.UNDERGROUND_ORES)
                    .removeIf(feature -> feature.unwrapKey().map(key -> ORES.contains(key.location())).orElse(false));
        }

        @Override
        public Codec<? extends BiomeModifier> codec() {
            return CODEC;
        }
    }
}
